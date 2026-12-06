package pl.sroki.cci.android.data.model

/**
 * Pola śledzone obok [CapSnapshot], ale tylko lokalnie (w Room, nie w Firestore): rok, lista
 * producentów i info. Po przywróceniu na nowym urządzeniu odtwarza je pierwsza weryfikacja.
 *
 * Wartości są znormalizowane (przycięty tekst, posortowane nazwy producentów), żeby zmiana
 * kolejności producentów albo spacja na końcu opisu nie była rozjazdem.
 */
data class CapExtras(
    val year: Int?,
    val producers: String,
    val info: String,
)
