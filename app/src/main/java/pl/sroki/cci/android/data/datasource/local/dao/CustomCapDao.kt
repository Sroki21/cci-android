package pl.sroki.cci.android.data.datasource.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import pl.sroki.cci.android.data.datasource.local.entity.CustomCapEntity
import pl.sroki.cci.android.data.datasource.local.entity.CustomCapPhotoEntity

@Dao
interface CustomCapDao {

    @Query("SELECT * FROM custom_cap ORDER BY created_at DESC, id DESC")
    fun observeAll(): Flow<List<CustomCapEntity>>

    @Query("SELECT COUNT(*) FROM custom_cap")
    fun countFlow(): Flow<Int>

    @Query("SELECT * FROM custom_cap WHERE id = :id")
    suspend fun getById(id: Long): CustomCapEntity?

    @Insert
    suspend fun insert(entity: CustomCapEntity): Long

    @Update
    suspend fun update(entity: CustomCapEntity)

    @Query("DELETE FROM custom_cap WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM custom_cap_photo WHERE cap_id = :capId ORDER BY created_at, id")
    suspend fun getPhotos(capId: Long): List<CustomCapPhotoEntity>

    @Insert
    suspend fun insertPhoto(photo: CustomCapPhotoEntity): Long

    @Query("DELETE FROM custom_cap_photo WHERE id IN (:ids)")
    suspend fun deletePhotos(ids: List<Long>)
}
