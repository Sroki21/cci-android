package pl.sroki.cci.android.ui.catalog.purchased

import pl.sroki.cci.android.model.Cap

/**
 * Układ zakładki Zakupione: grupy po kraju (alfabetycznie), a w grupie kolejno producent,
 * tekst kapsla (opis) i id. Nieznany producent ląduje na końcu swojego kraju, żeby kapsle
 * bez danych nie rozpychały początku listy. Wielkość liter nie ma znaczenia.
 *
 * [producers] to mapa id kapsla → producent; brak wpisu znaczy „nie wiadomo".
 */
internal fun groupPurchased(
    caps: List<Cap>,
    producers: Map<Long, String>
): List<Pair<String, List<Cap>>> {
    val inCountry = compareBy<Cap>(
        { producers[it.id].orEmpty().isBlank() },
        { producers[it.id].orEmpty().trim().lowercase() },
        { it.description.orEmpty().trim().lowercase() },
        { it.id }
    )
    return caps.groupBy { it.country }
        .toSortedMap(String.CASE_INSENSITIVE_ORDER)
        .map { (country, group) -> country to group.sortedWith(inCountry) }
}
