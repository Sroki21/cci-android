package pl.sroki.cci.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationScanStateTest {

    @Test
    fun `wstrzymanie przez Cloudflare jest widoczne w stanie i nie jest anulowaniem`() {
        val state = VerificationScanState()
        state.begin(done = 0, total = 100)

        state.finish(SessionOutcome(total = 100, done = 40, failed = 0, challengeBlocked = true))

        val p = state.progress.value
        assertFalse(p.running)
        assertTrue(p.finished)
        assertTrue(p.challengeBlocked)
        assertFalse(p.cancelled)
        assertFalse(p.aborted)
    }

    @Test
    fun `nowy przebieg czysci informacje o wstrzymaniu`() {
        val state = VerificationScanState()
        state.finish(SessionOutcome(total = 100, done = 40, failed = 0, challengeBlocked = true))

        state.begin(done = 40, total = 100)

        assertFalse(state.progress.value.challengeBlocked)
        assertTrue(state.progress.value.running)
    }
}
