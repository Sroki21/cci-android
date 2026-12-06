package pl.sroki.cci.android.model

import android.net.Uri
import java.io.File

/** Rodzaj dodatkowego zdjęcia kapsla spoza katalogu. */
enum class CustomCapPhotoKind(val label: String) {
    FRONT_LABEL("Przód etykiety"),
    BACK_LABEL("Tył etykiety"),
    OTHER("Inne");

    companion object {
        /** Nieznana wartość z bazy (np. po zmianie nazw) nie może wywracać ekranu. */
        fun fromName(name: String): CustomCapPhotoKind = entries.firstOrNull { it.name == name } ?: OTHER
    }
}

/** Dodatkowe zdjęcie zapisane w prywatnym katalogu aplikacji. */
data class CustomCapPhoto(
    val id: Long,
    val file: File,
    val kind: CustomCapPhotoKind
)

/** Dodatkowe zdjęcie wybrane w formularzu, jeszcze niezapisane. */
data class NewCustomCapPhoto(
    val uri: Uri,
    val kind: CustomCapPhotoKind
)

/**
 * Kapsel spoza katalogu, widoczny dla UI. [photo] to zdjęcie główne (kadrowane do koła),
 * [extraPhotos] — dodatkowe, np. etykieta z przodu i z tyłu; wczytywane tylko przez
 * `CustomCapRepository.get`, na liście są puste.
 */
data class CustomCap(
    val id: Long,
    val photo: File,
    val name: String?,
    val country: String?,
    val year: Int?,
    val producer: String?,
    val createdAt: Long,
    val extraPhotos: List<CustomCapPhoto> = emptyList()
)

/** Pola formularza. Puste teksty znaczą „brak wartości" — repozytorium zamienia je na null. */
data class CustomCapDetails(
    val name: String = "",
    val country: String = "",
    val year: Int? = null,
    val producer: String = ""
)
