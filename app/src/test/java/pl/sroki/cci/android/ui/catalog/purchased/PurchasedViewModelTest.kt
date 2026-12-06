package pl.sroki.cci.android.ui.catalog.purchased

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.sroki.cci.android.data.CapCacheRepository
import pl.sroki.cci.android.data.CapPositionRepository
import pl.sroki.cci.android.data.CapsRepository
import pl.sroki.cci.android.data.CatalogRateLimiter
import pl.sroki.cci.android.data.PurchasedCapsLocalStore
import pl.sroki.cci.android.model.binder.CachedCap
import pl.sroki.cci.android.model.binder.CatalogStatus
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PurchasedViewModelTest {

    private val capsRepository = mockk<CapsRepository>()
    private val capPositionRepository = mockk<CapPositionRepository>()
    private val capCacheRepository = mockk<CapCacheRepository>()
    private val store = mockk<PurchasedCapsLocalStore>()
    private val rateLimiter = mockk<CatalogRateLimiter>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { capsRepository.collectionChanged } returns MutableSharedFlow()
        coEvery { capPositionRepository.getAllCapIds() } returns emptyList()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun cached(id: Long) = CachedCap(
        capId = id, name = "kapsel $id", country = "Australia", imageUrl = "http://x/$id.jpg",
        createdAt = null, createdById = null, updatedAt = null,
        catalogStatus = CatalogStatus.UNKNOWN, selectedProducerId = null, producer = "",
        imageUnavailable = false, extrasBaselined = true
    )

    @Test
    fun `kapsle, ktorych pobranie padlo, zostaja na liscie dzieki cache`() = runTest {
        every { store.getIds() } returns setOf(1L, 2L, 3L)
        coEvery { capsRepository.getById(any()) } throws IOException("timeout")
        coEvery { capCacheRepository.getByIds(any()) } returns listOf(cached(1), cached(2), cached(3))

        val state = PurchasedViewModel(capsRepository, capPositionRepository, capCacheRepository, rateLimiter, store)
            .uiState.value

        state as PurchasedUiState.Success
        assertEquals(setOf(1L, 2L, 3L), state.caps.map { it.id }.toSet())
        assertEquals(3, state.total)
        assertEquals(0, state.unavailable)
    }

    @Test
    fun `kapsel bez sieci i bez cache jest liczony jako niedostepny`() = runTest {
        every { store.getIds() } returns setOf(1L, 2L)
        coEvery { capsRepository.getById(any()) } throws IOException("timeout")
        coEvery { capCacheRepository.getByIds(any()) } returns listOf(cached(1))

        val state = PurchasedViewModel(capsRepository, capPositionRepository, capCacheRepository, rateLimiter, store)
            .uiState.value

        state as PurchasedUiState.Success
        assertEquals(2, state.total)
        assertEquals(1, state.caps.size)
        assertEquals(1, state.unavailable)
        assertTrue(state.caps.single().isInCollection)
    }

    @Test
    fun `kapsle ze zdjeciem w cache nie odpytuja sieci`() = runTest {
        every { store.getIds() } returns setOf(1L, 2L)
        coEvery { capCacheRepository.getByIds(any()) } returns listOf(cached(1), cached(2))

        val state = PurchasedViewModel(capsRepository, capPositionRepository, capCacheRepository, rateLimiter, store)
            .uiState.value

        state as PurchasedUiState.Success
        assertEquals(2, state.caps.size)
        coVerify(exactly = 0) { capsRepository.getById(any()) }
    }

    @Test
    fun `kapsel bez zapisanych producentow jest dociagany raz i zapisuje baseline`() = runTest {
        every { store.getIds() } returns setOf(1L)
        coEvery { capCacheRepository.getByIds(any()) } returns listOf(cached(1).copy(extrasBaselined = false))
        coEvery { capsRepository.getById(1) } throws IOException("brak sieci")

        val state = PurchasedViewModel(capsRepository, capPositionRepository, capCacheRepository, rateLimiter, store)
            .uiState.value

        // Sieć padła, więc lista zostaje z cache, a producent jest po prostu nieznany.
        state as PurchasedUiState.Success
        assertEquals(1, state.caps.size)
        assertTrue(state.producers.isEmpty())
        coVerify(exactly = 2) { capsRepository.getById(1) } // pierwsza próba + jedna powtórka
    }

    @Test
    fun `producent z cache trafia do mapy, a wybor reczny wygrywa z lista`() = runTest {
        every { store.getIds() } returns setOf(1L, 2L)
        coEvery { capCacheRepository.getByIds(any()) } returns listOf(
            cached(1).copy(producers = "Browar A, Browar B"),
            cached(2).copy(producers = "Browar A", producer = "Wybrany")
        )

        val state = PurchasedViewModel(capsRepository, capPositionRepository, capCacheRepository, rateLimiter, store)
            .uiState.value

        state as PurchasedUiState.Success
        assertEquals(mapOf(1L to "Browar A, Browar B", 2L to "Wybrany"), state.producers)
    }
}
