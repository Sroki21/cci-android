package pl.sroki.cci.android.model.binder

/**
 * Domenowy widok zapamiętanego stanu kapsla: snapshot z chwili przypięcia, wynik weryfikacji
 * oraz ręczny wybór producenta. Odpowiednik encji `CapCache` bez `lastVerifiedAt`, które jest
 * czysto techniczną kolejką weryfikacji i nikogo poza warstwą danych nie obchodzi.
 *
 * Pola `fresh*` to świeże wartości katalogu zapamiętane przy rozjeździe; null = brak rozjazdu
 * albo rozjazd sprzed ich wprowadzenia (patrz [changes]).
 */
data class CachedCap(
    val capId: Long,
    val name: String,
    val country: String,
    val imageUrl: String,
    val createdAt: String?,
    val createdById: Int?,
    val updatedAt: String?,
    val catalogStatus: CatalogStatus,
    val selectedProducerId: Int?,
    val producer: String,
    /** Katalog nie ma zdjęcia tego kapsla — pytanie o nie ponownie nic nie da. */
    val imageUnavailable: Boolean,
    val freshName: String? = null,
    val freshCountry: String? = null,
    val freshImageUrl: String? = null,
    val freshCreatedAt: String? = null,
    val freshUpdatedAt: String? = null,
    val freshProducer: String? = null,
    /** Rok, producenci i info; [extrasBaselined] = false znaczy, że jeszcze ich nie zapisaliśmy. */
    val year: Int? = null,
    val producers: String? = null,
    val info: String? = null,
    val extrasBaselined: Boolean = false,
    val freshYear: Int? = null,
    val freshProducers: String? = null,
    val freshInfo: String? = null,
) {
    /** Czy znamy „jest" z katalogu — bez tego lista nie ma czego porównać ze snapshotem. */
    val hasFresh: Boolean get() = freshName != null

    /** Wartości „przed" dla roku/producentów/info; null, dopóki nie zapisano baseline. */
    val extras: ExtraValues?
        get() = if (extrasBaselined) ExtraValues(year, producers.orEmpty(), info.orEmpty()) else null

    /** Różnice snapshot → katalog do pokazania na liście; pusta, gdy [hasFresh] jest false. */
    fun changes(): List<FieldChange> {
        if (!hasFresh) return emptyList()
        return diffFields(
            before = FieldValues(
                name = name, country = country, producer = producer, imageUrl = imageUrl,
                createdAt = createdAt, updatedAt = updatedAt, extras = extras
            ),
            after = FieldValues(
                name = freshName.orEmpty(), country = freshCountry.orEmpty(),
                producer = freshProducer ?: producer, imageUrl = freshImageUrl.orEmpty(),
                createdAt = freshCreatedAt, updatedAt = freshUpdatedAt,
                // fresh_producers != null = rozjazd zapisany już ze świeżymi dodatkami.
                extras = freshProducers?.let { ExtraValues(freshYear, it, freshInfo.orEmpty()) }
            ),
            producerTracked = selectedProducerId != null
        )
    }
}
