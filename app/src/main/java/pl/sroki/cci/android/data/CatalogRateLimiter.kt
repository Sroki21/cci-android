package pl.sroki.cci.android.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wspólny limiter zapytań o pojedyncze kapsle (`api/v1/caps/{id}`) do crowncaps.info.
 *
 * Serwer odpowiada 429 po 60 zapytaniach na minutę (nagłówki `x-ratelimit-*`, `retry-after`),
 * także zalogowanemu. Skan weryfikacji, pasywna weryfikacja przy wejściu na Klasery i szczegóły
 * kapsla dzielą ten sam limit, więc muszą się o nim dowiadywać wspólnie:
 *  - [acquire] równomiernie rozkłada zapytania w czasie (jedno na [MIN_INTERVAL_MS], czyli
 *    ok. 54 na minutę — zapas na zapytania z interfejsu),
 *  - [pauseFor] wstrzymuje wszystkich oczekujących na [acquire], gdy ktokolwiek dostał 429.
 */
@Singleton
class CatalogRateLimiter @Inject constructor() {

    /** Źródło czasu — podmieniane w testach, w których `delay` nie przesuwa zegara ściennego. */
    internal var clock: () -> Long = System::currentTimeMillis

    private val mutex = Mutex()
    // „Nigdy": pierwsze zapytanie po starcie nie ma czekać na odstęp od zapytania, którego nie było.
    private var lastGrantAt = Long.MIN_VALUE / 2

    private val _pausedUntil = MutableStateFlow(0L)

    /** Do kiedy (ms od epoki) trwa pauza po 429; wartość z przeszłości = brak pauzy. */
    val pausedUntil: StateFlow<Long> = _pausedUntil.asStateFlow()

    /**
     * Czeka na swoją kolej i na koniec ewentualnej pauzy. Kolejka jest uczciwa (mutex), więc
     * wielu wołających nie przekroczy łącznie jednego zapytania na [MIN_INTERVAL_MS].
     */
    suspend fun acquire() {
        mutex.withLock {
            val now = clock()
            val wait = maxOf(lastGrantAt + MIN_INTERVAL_MS - now, _pausedUntil.value - now)
            if (wait > 0) delay(wait)
            lastGrantAt = clock()
        }
    }

    /** Serwer kazał czekać [retryAfterSeconds] s — wstrzymuje wszystkie kolejne [acquire]. */
    fun pauseFor(retryAfterSeconds: Long) {
        val seconds = retryAfterSeconds.coerceIn(1L, MAX_PAUSE_SECONDS)
        val until = clock() + seconds * 1_000L + PAUSE_MARGIN_MS
        _pausedUntil.value = maxOf(_pausedUntil.value, until)
    }

    companion object {
        /** ~54 zapytań na minutę przy limicie serwera 60/min. */
        const val MIN_INTERVAL_MS = 1_100L

        /** Domyślna pauza, gdy 429 przyszło bez nagłówka `retry-after`. */
        const val DEFAULT_PAUSE_SECONDS = 30L

        private const val MAX_PAUSE_SECONDS = 120L
        private const val PAUSE_MARGIN_MS = 500L
    }
}
