package pl.sroki.cci.android.ui.catalog.purchased

import pl.sroki.cci.android.model.Cap

/**
 * Układ zakładki Zakupione: grupy po kraju (alfabetycznie), a w grupie kolejno producent,
 * tekst kapsla (opis) i id. Nieznany producent ląduje na końcu swojego kraju, żeby kapsle
 * bez danych nie rozpychały początku listy. Wielkość liter nie ma znaczenia.
 *
 * [producers] to mapa id kapsla → producent; brak wpisu znaczy „nie wiadomo".
 */

/**
 * Klucz porządku kapsli w obrębie jednego kraju: producent, tekst, id. Używają go zarówno
 * lista Zakupione, jak i sugestia klasera (liczy, ilu poprzedników ma kapsel na liście),
 * więc muszą się zgadzać co do kolejności.
 *
 * Nieznany producent (pusty) ląduje na końcu; wielkość liter nie ma znaczenia.
 */
internal data class PurchasedSortKey(
    val producer: String,
    val text: String,
    val id: Long
) : Comparable<PurchasedSortKey> {
    private val producerKey = producer.trim().lowercase()
    private val textKey = text.trim().lowercase()

    override fun compareTo(other: PurchasedSortKey): Int {
        val unknown = producerKey.isEmpty().compareTo(other.producerKey.isEmpty())
        if (unknown != 0) return unknown
        val byProducer = producerKey.compareTo(other.producerKey)
        if (byProducer != 0) return byProducer
        val byText = textKey.compareTo(other.textKey)
        return if (byText != 0) byText else id.compareTo(other.id)
    }
}

internal fun Cap.sortKey(producers: Map<Long, String>) =
    PurchasedSortKey(producers[id].orEmpty(), description.orEmpty(), id)

/**
 * Układ zakładki Zakupione: grupy po kraju (alfabetycznie), a w grupie kolejność wg
 * [PurchasedSortKey]. [producers] to mapa id kapsla → producent; brak wpisu = „nie wiadomo".
 */
internal fun groupPurchased(
    caps: List<Cap>,
    producers: Map<Long, String>
): List<Pair<String, List<Cap>>> =
    caps.groupBy { it.country }
        .toSortedMap(String.CASE_INSENSITIVE_ORDER)
        .map { (country, group) -> country to group.sortedBy { it.sortKey(producers) } }
