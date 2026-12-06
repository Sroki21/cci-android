package pl.sroki.cci.android.model.binder

/** Rok, lista producentów i info — null po jednej ze stron = brak wartości do porównania. */
data class ExtraValues(
    val year: Int?,
    val producers: String,
    val info: String,
)

/** Wartości pól porównywanych przy weryfikacji — po jednej stronie różnicy („było" albo „jest"). */
data class FieldValues(
    val name: String,
    val country: String,
    val producer: String,
    val imageUrl: String,
    val createdAt: String?,
    val updatedAt: String?,
    val extras: ExtraValues? = null,
)

/** Etykieta samej daty edycji; zmiana tylko tego pola nie jest rozjazdem do decyzji. */
const val LABEL_EDIT_DATE = "Data edycji w katalogu"

/**
 * Jedna zmiana pola do pokazania użytkownikowi. Dla zdjęcia [before] i [after] to adresy
 * ([isImage] = true), dla reszty — gotowy do wyświetlenia tekst.
 */
data class FieldChange(
    val label: String,
    val before: String,
    val after: String,
    val isImage: Boolean = false,
)

/**
 * Jedyne miejsce liczące różnice — korzystają z niego i lista weryfikacji (wartości z Room),
 * i szczegóły kapsla (wartości z żywej odpowiedzi), więc oba ekrany nie mogą się rozjechać.
 *
 * Pole puste po stronie „było" znaczy „nie mieliśmy tej wartości" (snapshot sprzed backfillu),
 * a nie „zmieniło się z pustego" — takiej różnicy nie zgłaszamy, tak jak wcześniej.
 *
 * @param producerTracked producent liczy się do rozjazdu tylko przy ręcznym wyborze producenta.
 */
fun diffFields(before: FieldValues, after: FieldValues, producerTracked: Boolean): List<FieldChange> {
    val changes = mutableListOf<FieldChange>()
    fun text(label: String, was: String, now: String) {
        if (was.isNotBlank() && was != now) changes += FieldChange(label, was, now.ifBlank { "—" })
    }
    text("Tekst", before.name, after.name)
    text("Kraj", before.country, after.country)
    if (producerTracked) text("Producent", before.producer, after.producer)
    // Rok, producenci i info porównujemy tylko, gdy znamy obie strony. Po stronie „było" wartość
    // pusta jest tu znacząca (baseline zapisał „brak"), więc w odróżnieniu od pól wyżej
    // zmiana z pustego jest zmianą.
    val was = before.extras
    val now = after.extras
    if (was != null && now != null) {
        if (was.year != now.year) {
            changes += FieldChange("Rok", was.year?.toString() ?: "—", now.year?.toString() ?: "—")
        }
        if (was.producers != now.producers) {
            changes += FieldChange("Producenci", was.producers.ifBlank { "—" }, now.producers.ifBlank { "—" })
        }
        if (was.info != now.info) {
            changes += FieldChange("Info", was.info.ifBlank { "—" }, now.info.ifBlank { "—" })
        }
    }
    if (before.imageUrl.isNotBlank() && !sameImage(before.imageUrl, after.imageUrl)) {
        changes += FieldChange("Zdjęcie", before.imageUrl, after.imageUrl, isImage = true)
    }
    if (before.createdAt != null && before.createdAt != after.createdAt) {
        changes += FieldChange(
            "Data dodania w katalogu",
            formatCatalogDate(before.createdAt), formatCatalogDate(after.createdAt)
        )
    }
    if (before.updatedAt != null && before.updatedAt != after.updatedAt) {
        changes += FieldChange(
            LABEL_EDIT_DATE,
            formatCatalogDate(before.updatedAt), formatCatalogDate(after.updatedAt)
        )
    }
    return changes
}

/**
 * Czy dwa adresy wskazują to samo zdjęcie. Porównuje ścieżkę pliku, bez schematu i hosta:
 * katalog przeniósł zdjęcia z `ddxwnzii69fzh.cloudfront.net` na `static.crowncaps.info` pod
 * identycznymi nazwami plików, a porównanie całych adresów uznało za zmienione ponad tysiąc
 * kapsli, w których nic się nie zmieniło. Prawdziwa wymiana zdjęcia zmienia nazwę pliku.
 */
fun sameImage(a: String, b: String): Boolean = a == b || imagePath(a) == imagePath(b)

// Bez ukośnika po hoście nie ma ścieżki do porównania — wtedy porównujemy całość, żeby dwa różne
// adresy nie zrównały się do pustego napisu.
private fun imagePath(url: String): String {
    val withoutScheme = url.substringAfter("://", url)
    return withoutScheme.substringAfter('/', missingDelimiterValue = withoutScheme)
}

/** ISO-8601 z katalogu ("2026-08-05T10:15:30Z") → "2026-08-05 10:15"; null → "—". */
fun formatCatalogDate(iso: String?): String {
    if (iso.isNullOrBlank()) return "—"
    return iso.take(16).replace('T', ' ')
}
