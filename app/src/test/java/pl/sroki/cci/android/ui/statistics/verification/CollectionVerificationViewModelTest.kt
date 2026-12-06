package pl.sroki.cci.android.ui.statistics.verification

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.sroki.cci.android.data.CapCacheRepository
import pl.sroki.cci.android.data.CapPositionRepository
import pl.sroki.cci.android.data.CatalogRateLimiter
import pl.sroki.cci.android.data.SessionOutcome
import pl.sroki.cci.android.data.VerificationPrefs
import pl.sroki.cci.android.data.VerificationScanState
import pl.sroki.cci.android.service.VerificationScanController

/**
 * Przebieg weryfikacji prowadzi usługa w tle, a ViewModel tylko ją uruchamia i czyta stan z
 * [VerificationScanState]. Wcześniej skan żył w ViewModelu i ginął razem z ekranem, a jego
 * wynik był wyrzucany — skan przy leżącej sieci kończył się tak samo jak udany.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CollectionVerificationViewModelTest {

    private lateinit var capCacheRepository: CapCacheRepository
    private lateinit var controller: VerificationScanController
    private lateinit var prefs: VerificationPrefs
    private lateinit var scanState: VerificationScanState

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        capCacheRepository = mockk(relaxed = true)
        controller = mockk(relaxed = true)
        prefs = mockk(relaxed = true)
        scanState = VerificationScanState()
        every { capCacheRepository.flaggedCapsFlow() } returns flowOf(emptyList())
        every { prefs.sessionStartedAt } returns 0L
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = CollectionVerificationViewModel(
        capsRepository = mockk(relaxed = true),
        capCacheRepository = capCacheRepository,
        capPositionRepository = mockk<CapPositionRepository>(relaxed = true),
        scanState = scanState,
        scanController = controller,
        prefs = prefs,
        rateLimiter = CatalogRateLimiter(),
        collectionVerifier = mockk(relaxed = true)
    )

    @Test
    fun `start uruchamia usluge i od razu oznacza przebieg jako trwajacy`() = runTest {
        val vm = viewModel()

        vm.start(resume = false)

        verify(exactly = 1) { controller.start(false) }
        assertTrue(vm.scan.value.running)
    }

    @Test
    fun `start z wznowieniem przekazuje to do uslugi`() = runTest {
        val vm = viewModel()

        vm.start(resume = true)

        verify(exactly = 1) { controller.start(true) }
    }

    /**
     * Dwa szybkie kliknięcia nie mogą odpalić dwóch przebiegów: drugi widzi stan „trwa",
     * ustawiony synchronicznie przez pierwszy, jeszcze zanim usługa zdąży wstać.
     */
    @Test
    fun `podwojne klikniecie nie uruchamia drugiego przebiegu`() = runTest {
        val vm = viewModel()

        vm.start(resume = false)
        vm.start(resume = false)

        verify(exactly = 1) { controller.start(any()) }
    }

    @Test
    fun `awaria uruchomienia uslugi oddaje przycisk i zglasza blad`() = runTest {
        every { controller.start(any()) } throws IllegalStateException("tło niedozwolone")
        val vm = viewModel()

        vm.start(resume = false)

        assertFalse(vm.scan.value.running)
        assertTrue(vm.scan.value.aborted)
    }

    @Test
    fun `anulowanie jest przekazywane do uslugi`() = runTest {
        val vm = viewModel()

        vm.cancelScan()

        verify(exactly = 1) { controller.cancel() }
    }

    @Test
    fun `niedokonczony przebieg daje informacje do wznowienia`() = runTest {
        every { prefs.sessionStartedAt } returns 1_000L
        coEvery { capCacheRepository.countPositionedCaps() } returns 4277
        coEvery { capCacheRepository.countPendingForSession(1_000L) } returns 2000

        val vm = viewModel()

        assertEquals(ResumeInfo(done = 2277, total = 4277), vm.resume.value)
    }

    @Test
    fun `brak niedokonczonej pracy nie proponuje wznowienia`() = runTest {
        every { prefs.sessionStartedAt } returns 1_000L
        coEvery { capCacheRepository.countPositionedCaps() } returns 4277
        coEvery { capCacheRepository.countPendingForSession(1_000L) } returns 0

        val vm = viewModel()

        assertNull(vm.resume.value)
    }

    @Test
    fun `bez zapamietanego przebiegu nie ma wznowienia`() = runTest {
        val vm = viewModel()

        assertNull(vm.resume.value)
        coVerify(exactly = 0) { capCacheRepository.countPendingForSession(any()) }
    }

    @Test
    fun `po anulowaniu przebiegu pojawia sie wznowienie`() = runTest {
        coEvery { capCacheRepository.countPositionedCaps() } returns 100
        val vm = viewModel()
        every { prefs.sessionStartedAt } returns 5_000L
        coEvery { capCacheRepository.countPendingForSession(5_000L) } returns 60

        scanState.begin(done = 0, total = 100)
        scanState.finish(SessionOutcome(total = 100, done = 40, failed = 0, cancelled = true))

        assertEquals(ResumeInfo(done = 40, total = 100), vm.resume.value)
    }
}
