package pl.sroki.cci.android.data.datasource.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Kapsel spoza katalogu crowncaps. Nie ma id z serwera, więc ma własny, lokalny klucz;
 * zdjęcie to plik w `filesDir/custom_caps/` — w bazie jest tylko jego nazwa, żeby wpis
 * nie zależał od bezwzględnej ścieżki.
 */
@Entity(tableName = "custom_cap")
data class CustomCapEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "photo_file") val photoFile: String,
    @ColumnInfo(name = "name") val name: String? = null,
    @ColumnInfo(name = "country") val country: String? = null,
    @ColumnInfo(name = "year") val year: Int? = null,
    @ColumnInfo(name = "producer") val producer: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long
)
