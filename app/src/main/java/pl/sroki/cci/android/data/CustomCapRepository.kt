package pl.sroki.cci.android.data

import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import pl.sroki.cci.android.data.datasource.local.CciDatabase
import pl.sroki.cci.android.data.datasource.local.dao.CustomCapDao
import pl.sroki.cci.android.data.datasource.local.entity.CustomCapEntity
import pl.sroki.cci.android.data.datasource.local.entity.CustomCapPhotoEntity
import pl.sroki.cci.android.model.CustomCap
import pl.sroki.cci.android.model.CustomCapDetails
import pl.sroki.cci.android.model.CustomCapPhoto
import pl.sroki.cci.android.model.CustomCapPhotoKind
import pl.sroki.cci.android.model.NewCustomCapPhoto
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Kapsle spoza katalogu crowncaps — wyłącznie lokalnie (Room + pliki), bez Firestore.
 * Nie mają nic wspólnego z `CollectionVerifier` ani z licznikiem „Zakupione".
 *
 * Kolejność przy zapisie: najpierw pliki, potem jedna transakcja w bazie, a pliki, które
 * przestały być potrzebne, kasujemy dopiero po jej udanym zakończeniu. Przy błędzie zostaje
 * więc spójny stan, a najgorszy skutek to osierocony plik, nie wpis wskazujący na nic.
 */
@Singleton
class CustomCapRepository @Inject constructor(
    private val database: CciDatabase,
    private val dao: CustomCapDao,
    private val photos: CustomCapPhotoStorage
) {
    val caps: Flow<List<CustomCap>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    val countFlow: Flow<Int> = dao.countFlow()

    suspend fun get(id: Long): CustomCap? {
        val entity = dao.getById(id) ?: return null
        val extras = dao.getPhotos(id).map {
            CustomCapPhoto(it.id, photos.fileFor(it.photoFile), CustomCapPhotoKind.fromName(it.kind))
        }
        return entity.toModel().copy(extraPhotos = extras)
    }

    suspend fun add(photo: Uri, details: CustomCapDetails, extras: List<NewCustomCapPhoto> = emptyList()): Long =
        withContext(Dispatchers.IO) {
            val saved = mutableListOf<String>()
            try {
                val main = photos.save(photo).also(saved::add)
                val extraFiles = extras.map { photos.save(it.uri, MAX_EXTRA_PHOTO_SIDE_PX).also(saved::add) to it.kind }
                val now = System.currentTimeMillis()
                database.withTransaction {
                    val id = dao.insert(details.toEntity(photoFile = main, createdAt = now))
                    extraFiles.forEach { (file, kind) -> dao.insertPhoto(photoEntity(id, file, kind, now)) }
                    id
                }
            } catch (e: Exception) {
                saved.forEach(photos::delete)
                throw e
            }
        }

    /**
     * [newPhoto] = null zostawia dotychczasowe zdjęcie główne; [addExtras] dokłada zdjęcia,
     * [removeExtraIds] usuwa wskazane dodatkowe.
     */
    suspend fun update(
        id: Long,
        details: CustomCapDetails,
        newPhoto: Uri?,
        addExtras: List<NewCustomCapPhoto> = emptyList(),
        removeExtraIds: Set<Long> = emptySet()
    ) = withContext(Dispatchers.IO) {
        val current = dao.getById(id) ?: return@withContext
        val toRemove = dao.getPhotos(id).filter { it.id in removeExtraIds }
        val saved = mutableListOf<String>()
        try {
            val mainFile = newPhoto?.let { photos.save(it).also(saved::add) }
            val extraFiles = addExtras.map { photos.save(it.uri, MAX_EXTRA_PHOTO_SIDE_PX).also(saved::add) to it.kind }
            val now = System.currentTimeMillis()
            database.withTransaction {
                dao.update(details.toEntity(mainFile ?: current.photoFile, current.createdAt, id))
                if (toRemove.isNotEmpty()) dao.deletePhotos(toRemove.map { it.id })
                extraFiles.forEach { (file, kind) -> dao.insertPhoto(photoEntity(id, file, kind, now)) }
            }
        } catch (e: Exception) {
            saved.forEach(photos::delete)
            throw e
        }
        if (newPhoto != null) photos.delete(current.photoFile)
        toRemove.forEach { photos.delete(it.photoFile) }
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        val current = dao.getById(id) ?: return@withContext
        val files = dao.getPhotos(id).map { it.photoFile } + current.photoFile
        dao.delete(id) // wiersze zdjęć dodatkowych znikają kaskadowo
        files.forEach(photos::delete)
    }

    private fun photoEntity(capId: Long, file: String, kind: CustomCapPhotoKind, now: Long) =
        CustomCapPhotoEntity(capId = capId, photoFile = file, kind = kind.name, createdAt = now)

    private fun CustomCapEntity.toModel() = CustomCap(
        id = id,
        photo = photos.fileFor(photoFile),
        name = name,
        country = country,
        year = year,
        producer = producer,
        createdAt = createdAt
    )

    private fun CustomCapDetails.toEntity(photoFile: String, createdAt: Long, id: Long = 0) = CustomCapEntity(
        id = id,
        photoFile = photoFile,
        name = name.trim().ifEmpty { null },
        country = country.trim().ifEmpty { null },
        year = year,
        producer = producer.trim().ifEmpty { null },
        createdAt = createdAt
    )
}
