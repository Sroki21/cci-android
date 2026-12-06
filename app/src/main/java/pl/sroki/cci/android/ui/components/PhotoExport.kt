package pl.sroki.cci.android.ui.components

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/** Zapis do galerii przez MediaStore działa bez uprawnień dopiero od Androida 10. */
val canExportPhotos: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

/** Znaki zakazane w nazwach plików i nadmiarowe odstępy zamieniamy na pojedynczą spację. */
internal fun sanitizeFileName(raw: String): String =
    raw.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .take(80)
        .ifEmpty { "kapsel" }

/**
 * Kopiuje zdjęcie ([model] to [File] albo [Uri]) do galerii telefonu, do albumu „CCI".
 * Wpis jest najpierw oznaczony jako oczekujący, żeby galeria nie pokazała pliku w połowie
 * zapisu; przy błędzie wpis jest usuwany, a nie zostawiany jako pusty plik.
 * Wołać z wątku roboczego. Zwraca false, gdy się nie udało.
 */
fun exportPhotoToGallery(context: Context, model: Any, displayName: String): Boolean {
    if (!canExportPhotos) return false
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "${sanitizeFileName(displayName)}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CCI")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        val input = when (model) {
            is File -> model.inputStream()
            is Uri -> resolver.openInputStream(model)
            else -> null
        } ?: throw IOException("Nie można otworzyć zdjęcia")
        val output = resolver.openOutputStream(target) ?: throw IOException("Nie można zapisać w galerii")
        input.use { source -> output.use { sink -> source.copyTo(sink) } }
        resolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        true
    } catch (e: Exception) {
        resolver.delete(target, null, null)
        false
    }
}
