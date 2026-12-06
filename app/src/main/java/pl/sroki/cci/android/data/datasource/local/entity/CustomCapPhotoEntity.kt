package pl.sroki.cci.android.data.datasource.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Dodatkowe zdjęcie kapsla spoza katalogu (etykieta z przodu/z tyłu itp.). Pliki leżą obok
 * zdjęcia głównego; kasowanie kapsla kasuje wiersze kaskadowo, a pliki usuwa repozytorium.
 */
@Entity(
    tableName = "custom_cap_photo",
    foreignKeys = [
        ForeignKey(
            entity = CustomCapEntity::class,
            parentColumns = ["id"],
            childColumns = ["cap_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("cap_id")]
)
data class CustomCapPhotoEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "cap_id") val capId: Long,
    @ColumnInfo(name = "photo_file") val photoFile: String,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "created_at") val createdAt: Long
)
