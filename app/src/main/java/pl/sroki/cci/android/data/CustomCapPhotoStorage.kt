package pl.sroki.cci.android.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Największy bok zdjęcia głównego. Do rozpoznania kapsla w sklepie to aż nadto. */
internal const val MAX_PHOTO_SIDE_PX = 1024

/** Zdjęcia etykiet dostają więcej pikseli: drobny druk ma pozostać czytelny po powiększeniu. */
internal const val MAX_EXTRA_PHOTO_SIDE_PX = 2048

/**
 * Największa potęga dwójki, przy której oba boki wciąż są co najmniej [maxSide] —
 * dekoder zmniejsza wtedy obraz już przy wczytywaniu, bez trzymania pełnej matrycy w pamięci.
 */
internal fun computeSampleSize(width: Int, height: Int, maxSide: Int = MAX_PHOTO_SIDE_PX): Int {
    var sample = 1
    while (width / (sample * 2) >= maxSide && height / (sample * 2) >= maxSide) sample *= 2
    return sample
}

/**
 * Zdjęcia własnych kapsli leżą w `filesDir`, nie w `cacheDir`: cache system albo użytkownik
 * może wyczyścić w dowolnej chwili, a to są dane, których nie da się odtworzyć z katalogu.
 */
@Singleton
class CustomCapPhotoStorage @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dir: File get() = File(context.filesDir, DIR_NAME).also { it.mkdirs() }

    fun fileFor(name: String): File = File(dir, name)

    /** Wczytuje [source], zmniejsza, prostuje wg EXIF i zapisuje jako JPEG. Zwraca nazwę pliku. */
    fun save(source: Uri, maxSide: Int = MAX_PHOTO_SIDE_PX): String {
        val resolver = context.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // decodeStream przy inJustDecodeBounds zawsze zwraca null (wymiary lądują w [bounds]),
        // więc o braku strumienia nie wolno wnioskować z jego wyniku.
        val stream = resolver.openInputStream(source) ?: throw IOException("Nie można otworzyć zdjęcia")
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Nieprawidłowy obraz")

        val options = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
        val decoded = resolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Nie można odczytać zdjęcia")

        val rotation = resolver.openInputStream(source)?.use { readRotation(it) } ?: 0
        val ready = transform(decoded, rotation, maxSide)

        val name = "${UUID.randomUUID()}.jpg"
        try {
            fileFor(name).outputStream().use { ready.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        } catch (e: IOException) {
            fileFor(name).delete()
            throw e
        } finally {
            if (ready !== decoded) ready.recycle()
            decoded.recycle()
        }
        return name
    }

    fun delete(name: String) {
        fileFor(name).delete()
    }

    private fun readRotation(stream: java.io.InputStream): Int =
        when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }

    /** Skaluje do [maxSide] (dekoder schodzi tylko do potęgi dwójki) i obraca. */
    private fun transform(bitmap: Bitmap, rotation: Int, maxSide: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        val scale = if (longest > maxSide) maxSide.toFloat() / longest else 1f
        if (scale == 1f && rotation == 0) return bitmap
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotation.toFloat())
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private companion object {
        const val DIR_NAME = "custom_caps"
        const val JPEG_QUALITY = 90
    }
}
