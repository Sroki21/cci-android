package pl.sroki.cci.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogRateLimiterTest {

    /** Zegar sterowany czasem wirtualnym testu — `delay` w runTest nie rusza zegara ściennego. */
    private fun kotlinx.coroutines.test.TestScope.limiter() = CatalogRateLimiter().apply {
        clock = { currentTime }
    }

    @Test
    fun `pierwsze zapytanie przechodzi bez czekania`() = runTest {
        val limiter = limiter()

        limiter.acquire()

        assertEquals(0L, currentTime)
    }

    @Test
    fun `kolejne zapytania sa rozlozone co minimalny odstep`() = runTest {
        val limiter = limiter()

        repeat(5) { limiter.acquire() }

        // 5 zapytań = 4 odstępy po 1,1 s; limit serwera to 60/min, tu ok. 54/min.
        assertEquals(4 * CatalogRateLimiter.MIN_INTERVAL_MS, currentTime)
    }

    @Test
    fun `pauza po 429 wstrzymuje kolejne zapytania o retry-after`() = runTest {
        val limiter = limiter()
        limiter.acquire()

        limiter.pauseFor(26)
        limiter.acquire()

        assertTrue(
            "czekano ${currentTime} ms, a serwer kazał 26 s",
            currentTime >= 26_000L
        )
    }

    @Test
    fun `krotsza pauza nie skraca dluzszej`() = runTest {
        val limiter = limiter()
        limiter.pauseFor(60)
        val po60 = limiter.pausedUntil.value

        limiter.pauseFor(5)

        assertEquals(po60, limiter.pausedUntil.value)
    }

    @Test
    fun `absurdalnie dluga pauza z serwera jest ucinana`() = runTest {
        val limiter = limiter()

        limiter.pauseFor(100_000)

        assertTrue(limiter.pausedUntil.value <= 121_000L)
    }
}
