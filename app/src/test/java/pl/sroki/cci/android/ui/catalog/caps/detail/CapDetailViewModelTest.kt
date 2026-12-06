package pl.sroki.cci.android.ui.catalog.caps.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.sroki.cci.android.data.BinderPageRepository
import pl.sroki.cci.android.data.BinderRepository
import pl.sroki.cci.android.data.CapCacheRepository
import pl.sroki.cci.android.data.CapPositionRepository
import pl.sroki.cci.android.data.CapsRepository
import pl.sroki.cci.android.data.PurchasedCapsLocalStore
import pl.sroki.cci.android.data.SessionRepository
import pl.sroki.cci.android.data.model.CapBinderInfo
import pl.sroki.cci.android.data.model.Country
import pl.sroki.cci.android.model.BinderSuggestion
import pl.sroki.cci.android.model.CapExtended
import pl.sroki.cci.android.model.Liner
import pl.sroki.cci.android.model.Product
import pl.sroki.cci.android.model.Purpose
import pl.sroki.cci.android.model.binder.BinderPageView
import pl.sroki.cci.android.model.binder.BinderView
import pl.sroki.cci.android.model.binder.CachedCap
import pl.sroki.cci.android.model.binder.CatalogStatus
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class CapDetailViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    // Odpowiednik @ApplicationScope z produkcji: przeżywa zniszczenie ViewModelu, więc zapis
    // rozpoczęty na ekranie dobiega końca także wtedy, gdy użytkownik z niego wyjdzie.
    private val externalScope = CoroutineScope(SupervisorJob() + testDispatcher)
    private lateinit var capsRepository: CapsRepository
    private lateinit var capPositionRepository: CapPositionRepository
    private lateinit var capCacheRepository: CapCacheRepository
    private lateinit var sessionRepository: SessionRepository
    private lateinit var binderRepository: BinderRepository
    private lateinit var binderPageRepository: BinderPageRepository
    private lateinit var purchasedCapsLocalStore: PurchasedCapsLocalStore

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        capsRepository = mockk(relaxed = true)
        capPositionRepository = mockk(relaxed = true)
        capCacheRepository = mockk(relaxed = true)
        sessionRepository = mockk()
        binderRepository = mockk()
        binderPageRepository = mockk()
        purchasedCapsLocalStore = mockk(relaxed = true)

        every { sessionRepository.isLoggedIn } returns MutableStateFlow(false)
        every { binderRepository.getAll() } returns flowOf(emptyList())
        every { binderPageRepository.getByBinder(any()) } returns flowOf(emptyList())
        every { capPositionRepository.getByPage(any()) } returns flowOf(emptyList())
        coEvery { capPositionRepository.getAllCapIds() } returns emptyList()
        every { purchasedCapsLocalStore.getIds() } returns emptySet()
    }

    @After
    fun tearDown() {
        externalScope.cancel()
        Dispatchers.resetMain()
    }

    private fun viewModel() = CapDetailViewModel(
        capsRepository,
        capPositionRepository,
        capCacheRepository,
        sessionRepository,
        binderRepository,
        binderPageRepository,
        purchasedCapsLocalStore,
        externalScope,
    )

    /**
     * Odpowiednik opuszczenia ekranu: `ViewModelStore.clear()` woła `onCleared()` i anuluje
     * `viewModelScope`. Samo `ViewModel.clear()` jest w androidx `internal`, więc idziemy przez
     * store — to ta sama ścieżka, którą wykonuje nawigacja przy zdjęciu ekranu ze stosu.
     */
    private fun zniszczEkran(viewModel: CapDetailViewModel) {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = viewModel as T
        }
        ViewModelProvider(store, factory)[CapDetailViewModel::class.java]
        store.clear()
    }

    // --- ładowanie szczegółów -------------------------------------------------------------

    @Test
    fun `kapsel usuniety z katalogu konczy sie ekranem bledu, nie wyjatkiem`() = runTest {
        coEvery { capsRepository.getById(1) } throws httpException(404)
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertTrue(viewModel.capDetailUiState is CapDetailUiState.Error)
    }

    @Test
    fun `blad sieci konczy sie ekranem bledu`() = runTest {
        coEvery { capsRepository.getById(1) } throws IOException("brak sieci")
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertTrue(viewModel.capDetailUiState is CapDetailUiState.Error)
    }

    @Test
    fun `rozjazd zapisany w Roomie nie wraca jako baner, gdy kapsel nie jest w klaserze`() = runTest {
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns cachedCap(catalogStatus = CatalogStatus.SWAPPED)
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertNull(viewModel.catalogStatus)
        assertTrue(viewModel.catalogChanges.isEmpty())
    }

    @Test
    fun `rozjazd kapsla w klaserze pokazuje baner`() = runTest {
        val viewModel = loadedInCollection()

        assertEquals(CatalogStatus.SWAPPED, viewModel.catalogStatus)
    }

    // --- odpięcie z rozjazdu --------------------------------------------------------------

    @Test
    fun `odpiecie z rozjazdu oddaje kapsel na liste zakupionych i gasi baner`() = runTest {
        val viewModel = loadedInCollection()

        viewModel.unlinkFlagged()

        coVerify(exactly = 1) { capPositionRepository.unassignToPurchased(1L) }
        coVerify(exactly = 1) { capCacheRepository.markVerified(1L, CatalogStatus.OK, any()) }
        assertEquals(CapStatus.PURCHASED, (viewModel.capDetailUiState as CapDetailUiState.Success).status)
        assertNull(viewModel.catalogStatus)
    }

    @Test
    fun `nieudane odpiecie zostawia kapsel w klaserze i pokazuje blad`() = runTest {
        val viewModel = loadedInCollection()
        coEvery { capPositionRepository.unassignToPurchased(1L) } throws IllegalStateException("baza padła")

        viewModel.unlinkFlagged()

        assertNotNull(viewModel.assignmentError)
        assertEquals(CapStatus.IN_COLLECTION, (viewModel.capDetailUiState as CapDetailUiState.Success).status)
        coVerify(exactly = 0) { capCacheRepository.markVerified(any(), CatalogStatus.OK, any()) }
    }

    // --- zmiana statusu -------------------------------------------------------------------

    @Test
    fun `nieudane wyjscie z kolekcji nie kasuje pozycji w klaserze ani wpisu zakupionych`() = runTest {
        val viewModel = loadedInCollection()
        coEvery { capsRepository.removeFromCollection(1) } throws IOException("HTTP 500")

        viewModel.setStatus(CapStatus.MISSING)

        coVerify(exactly = 0) { capPositionRepository.unassign(any()) }
        coVerify(exactly = 0) { capsRepository.markPurchasedLocally(any()) }
        assertEquals(CapStatus.IN_COLLECTION, (viewModel.capDetailUiState as CapDetailUiState.Success).status)
        assertNotNull(viewModel.assignmentError)
    }

    @Test
    fun `przejscie z klasera na zakupione odpina pozycje i dopisuje do zakupionych`() = runTest {
        val viewModel = loadedInCollection()

        viewModel.setStatus(CapStatus.PURCHASED)

        coVerify(exactly = 1) { capsRepository.markPurchasedLocally(1) }
        coVerify(exactly = 1) { capPositionRepository.unassign(1L) }
        coVerify(exactly = 0) { capsRepository.addToCollection(any()) }
        assertEquals(CapStatus.PURCHASED, (viewModel.capDetailUiState as CapDetailUiState.Success).status)
    }

    @Test
    fun `nieudane dodanie do kolekcji nie dopisuje kapsla do zakupionych`() = runTest {
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = false)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        coEvery { capsRepository.addToCollection(1) } throws IOException("HTTP 500")
        val viewModel = viewModel()
        viewModel.getCap(1)

        viewModel.setStatus(CapStatus.PURCHASED)

        coVerify(exactly = 0) { capsRepository.markPurchasedLocally(any()) }
        assertEquals(CapStatus.MISSING, (viewModel.capDetailUiState as CapDetailUiState.Success).status)
    }

    @Test
    fun `zapis dobiega konca, gdy uzytkownik wyjdzie z ekranu w jego trakcie`() = runTest {
        // Odtworzone na urządzeniu 2026-08-29: przy wygasłej sesji webowej ReauthInterceptor
        // przechodzi 401 → CSRF → 401 → ciche logowanie → ponowienie, co zajmuje ~2 s. Cofnięcie
        // się w tym oknie niszczyło ViewModel, a Retrofit anulował Call — logowanie kończyło się
        // sukcesem, POST-a już nie było i serwer nie zapisywał zmiany statusu.
        val zapisWToku = CompletableDeferred<Unit>()
        coEvery { capsRepository.markPurchasedLocally(1) } coAnswers { zapisWToku.await() }
        val viewModel = loadedInCollection()

        viewModel.setStatus(CapStatus.PURCHASED)
        zniszczEkran(viewModel) // użytkownik cofa się do wyników, zanim zapis dobiegł końca
        zapisWToku.complete(Unit)
        advanceUntilIdle()

        // Sekwencja idzie dalej mimo zniszczenia ekranu — inaczej urwałaby się w połowie.
        coVerify(exactly = 1) { capPositionRepository.unassign(1L) }
    }

    @Test
    fun `przypisanie do klasera dobiega konca, gdy uzytkownik wyjdzie z ekranu`() = runTest {
        // Ta sama klasa błędu co przy zmianie statusu: przypisanie zaczyna się od dopisania
        // kapsla do kolekcji, więc przy wygasłej sesji czeka na całą ścieżkę odzyskiwania.
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = false)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        val zapisWToku = CompletableDeferred<Unit>()
        coEvery { capsRepository.addToCollection(1) } coAnswers { zapisWToku.await() }
        val viewModel = viewModel()
        viewModel.getCap(1)
        viewModel.onBinderSelected(7L)
        viewModel.onPageSelected(70L)

        viewModel.onPositionSelected(3)
        zniszczEkran(viewModel)
        zapisWToku.complete(Unit)
        advanceUntilIdle()

        // Bez tego kapsel trafiłby do kolekcji, ale bez pozycji w klaserze.
        coVerify(exactly = 1) { capPositionRepository.assign(70L, 3, 1L, any()) }
    }

    @Test
    fun `dodanie do kolekcji samo dopisuje do zakupionych, bez drugiego zapisu`() = runTest {
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = false)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        val viewModel = viewModel()
        viewModel.getCap(1)

        viewModel.setStatus(CapStatus.PURCHASED)

        coVerify(exactly = 1) { capsRepository.addToCollection(1) }
        coVerify(exactly = 0) { capsRepository.markPurchasedLocally(any()) }
        assertEquals(CapStatus.PURCHASED, (viewModel.capDetailUiState as CapDetailUiState.Success).status)
    }

    // --- sugestia klasera -----------------------------------------------------------------

    @Test
    fun `swiezo zalozony pusty klaser dostaje sugestie pierwszej pozycji`() = runTest {
        every { binderRepository.getAll() } returns flowOf(
            listOf(BinderView(1L, "Polska 1"), BinderView(2L, "Polska 2"))
        )
        every { binderPageRepository.getByBinder(2L) } returns flowOf(
            listOf(BinderPageView(id = 20L, binderId = 2L, pageNumber = 1))
        )
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertEquals(BinderSuggestion("Polska 2", 1, 1), viewModel.binderSuggestion)
    }

    @Test
    fun `zapelniona strona przesuwa sugestie na kolejna pozycje`() = runTest {
        every { binderRepository.getAll() } returns flowOf(listOf(BinderView(1L, "Polska 1")))
        every { binderPageRepository.getByBinder(1L) } returns flowOf(
            listOf(BinderPageView(id = 10L, binderId = 1L, pageNumber = 3))
        )
        every { capPositionRepository.getByPage(10L) } returns flowOf(
            listOf(slot(id = 100L, binderPageId = 10L, position = 7, capId = 55L))
        )
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertEquals(BinderSuggestion("Polska 1", 3, 8), viewModel.binderSuggestion)
    }

    @Test
    fun `sugestia liczy poprzednikow wg kolejnosci zakladki Zakupione, nie wg id`() = runTest {
        every { binderRepository.getAll() } returns flowOf(listOf(BinderView(1L, "Polska 1")))
        every { binderPageRepository.getByBinder(1L) } returns flowOf(
            listOf(BinderPageView(id = 10L, binderId = 1L, pageNumber = 1))
        )
        every { capPositionRepository.getByPage(10L) } returns flowOf(
            listOf(slot(id = 100L, binderPageId = 10L, position = 3, capId = 55L))
        )
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        every { purchasedCapsLocalStore.getIds() } returns setOf(1L, 5L, 6L, 7L, 8L)
        coEvery { capCacheRepository.getByIds(any()) } returns listOf(
            otherCached(5, "zzz", producer = "Amber"),       // znany producent -> przed kapslem
            otherCached(6, "aaa"),                           // brak producenta, tekst „aaa" < „test cap"
            otherCached(7, "zzz"),                           // tekst „zzz" > „test cap" -> za kapslem
            otherCached(8, "aaa", country = "Czechy")        // inny kraj -> nie liczy się
        )
        val viewModel = viewModel()

        viewModel.getCap(1)

        // Dwóch poprzedników: baza to pozycja 4, z przesunięciem 6. Stara logika (wyższe id)
        // zliczyłaby pięć kapsli z id > 1 i dała pozycję 7.
        assertEquals(BinderSuggestion("Polska 1", 1, 6), viewModel.binderSuggestion)
    }

    @Test
    fun `producent wybrany recznie wygrywa z lista z katalogu przy porzadku sugestii`() = runTest {
        every { binderRepository.getAll() } returns flowOf(listOf(BinderView(1L, "Polska 1")))
        every { binderPageRepository.getByBinder(1L) } returns flowOf(
            listOf(BinderPageView(id = 10L, binderId = 1L, pageNumber = 1))
        )
        every { capPositionRepository.getByPage(10L) } returns flowOf(
            listOf(slot(id = 100L, binderPageId = 10L, position = 3, capId = 55L))
        )
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        every { purchasedCapsLocalStore.getIds() } returns setOf(1L, 5L)
        // Lista z katalogu jest pusta, ale producent wybrany ręcznie jest znany -> kapsel 5 stoi przed „1".
        coEvery { capCacheRepository.getByIds(any()) } returns listOf(
            otherCached(5, "zzz", producer = "Wybrany", producers = "")
        )
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertEquals(BinderSuggestion("Polska 1", 1, 5), viewModel.binderSuggestion)
    }

    @Test
    fun `kapsel obcego kraju daleko na stronie nie przesuwa sugestii w klaserze z mieszanymi krajami`() = runTest {
        every { binderRepository.getAll() } returns flowOf(listOf(BinderView(7L, "Europa 7")))
        every { binderPageRepository.getByBinder(7L) } returns flowOf(
            listOf(BinderPageView(id = 50L, binderId = 7L, pageNumber = 5))
        )
        // Szwecja na pozycjach 1-6 (ostatnio wstawiona = największe id), Estonia sama na 34.
        val slots = (1..6).map { slot(id = 10L + it, binderPageId = 50L, position = it, capId = 100L + it) } +
            slot(id = 5L, binderPageId = 50L, position = 34, capId = 200L)
        every { capPositionRepository.getByPage(50L) } returns flowOf(slots)
        coEvery { capCacheRepository.getCountry(any()) } answers {
            if (firstArg<Long>() == 200L) "Estonia" else "Szwecja"
        }
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true, countryName = "Szwecja")
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertEquals(BinderSuggestion("Europa 7", 5, 7), viewModel.binderSuggestion)
    }

    @Test
    fun `strona z mieszanymi krajami, ktorej ostatni kapsel jest obcy, nadal daje sugestie`() = runTest {
        every { binderRepository.getAll() } returns flowOf(listOf(BinderView(3L, "Azja 1")))
        every { binderPageRepository.getByBinder(3L) } returns flowOf(
            listOf(BinderPageView(id = 40L, binderId = 3L, pageNumber = 4))
        )
        // Filipiny na 15 i 27, ale ostatnio wstawiony (największe id) jest Azerbejdżan na 34.
        every { capPositionRepository.getByPage(40L) } returns flowOf(
            listOf(
                slot(id = 1L, binderPageId = 40L, position = 15, capId = 501L),
                slot(id = 2L, binderPageId = 40L, position = 27, capId = 502L),
                slot(id = 3L, binderPageId = 40L, position = 34, capId = 503L)
            )
        )
        coEvery { capCacheRepository.getCountry(any()) } answers {
            if (firstArg<Long>() == 503L) "Azerbejdżan" else "Filipiny"
        }
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true, countryName = "Filipiny")
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertEquals(BinderSuggestion("Azja 1", 4, 28), viewModel.binderSuggestion)
    }

    @Test
    fun `obcy kapsel na dalszej stronie klasera z nazwa kraju nie przesuwa sugestii`() = runTest {
        every { binderRepository.getAll() } returns flowOf(listOf(BinderView(1L, "Australia 1")))
        every { binderPageRepository.getByBinder(1L) } returns flowOf(
            listOf(
                BinderPageView(id = 10L, binderId = 1L, pageNumber = 2),
                BinderPageView(id = 11L, binderId = 1L, pageNumber = 3)
            )
        )
        every { capPositionRepository.getByPage(10L) } returns flowOf(
            listOf(slot(id = 100L, binderPageId = 10L, position = 27, capId = 55L))
        )
        every { capPositionRepository.getByPage(11L) } returns flowOf(
            listOf(slot(id = 101L, binderPageId = 11L, position = 9, capId = 66L))
        )
        coEvery { capCacheRepository.getCountry(any()) } answers {
            if (firstArg<Long>() == 66L) "Austria" else "Australia"
        }
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true, countryName = "Australia")
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        coEvery { capCacheRepository.getOne(1L) } returns null
        val viewModel = viewModel()

        viewModel.getCap(1)

        assertEquals(BinderSuggestion("Australia 1", 2, 28), viewModel.binderSuggestion)
    }

    @Test
    fun `wlasny klucz sugestii pochodzi z cache, wiec zywy opis nie wyprzedza kapsli bez tekstu`() = runTest {
        every { binderRepository.getAll() } returns flowOf(listOf(BinderView(1L, "Polska 1")))
        every { binderPageRepository.getByBinder(1L) } returns flowOf(
            listOf(BinderPageView(id = 10L, binderId = 1L, pageNumber = 1))
        )
        every { capPositionRepository.getByPage(10L) } returns flowOf(
            listOf(slot(id = 100L, binderPageId = 10L, position = 3, capId = 55L))
        )
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true) // opis „Test Cap"
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns null
        // W cache oba kapsle mają ten sam (pusty) tekst i producenta — o kolejności decyduje id.
        coEvery { capCacheRepository.getOne(1L) } returns cachedCap(CatalogStatus.UNKNOWN).copy(name = "")
        every { purchasedCapsLocalStore.getIds() } returns setOf(1L, 5L)
        coEvery { capCacheRepository.getByIds(any()) } returns listOf(otherCached(5, ""))
        val viewModel = viewModel()

        viewModel.getCap(1)

        // Kapsel 1 stoi przed 5 (id), więc zero poprzedników: pozycja bazowa 4.
        assertEquals(BinderSuggestion("Polska 1", 1, 4), viewModel.binderSuggestion)
    }

    private fun otherCached(
        id: Long,
        name: String,
        country: String = "Polska",
        producer: String = "",
        producers: String? = null,
    ) = CachedCap(
        capId = id, name = name, country = country, imageUrl = "u", createdAt = null,
        createdById = null, updatedAt = null, catalogStatus = CatalogStatus.UNKNOWN,
        selectedProducerId = null, producer = producer, imageUnavailable = false,
        producers = producers, extrasBaselined = true,
    )

    // --- pomocnicze -----------------------------------------------------------------------

    /** Kapsel wstawiony w klaser, z rozjazdem „podmieniona tożsamość" zapisanym w Roomie. */
    private fun loadedInCollection(): CapDetailViewModel {
        coEvery { capsRepository.getById(1) } returns cap(id = 1, isInCollection = true)
        coEvery { capPositionRepository.getBinderInfoByCapId(1L) } returns
            CapBinderInfo(binderName = "Polska 1", pageNumber = 2, position = 5)
        coEvery { capCacheRepository.getOne(1L) } returns cachedCap(catalogStatus = CatalogStatus.SWAPPED)
        val viewModel = viewModel()
        viewModel.getCap(1)
        return viewModel
    }

    private fun httpException(code: Int) = HttpException(
        Response.error<Any>(code, "".toResponseBody("application/json".toMediaType()))
    )

    private fun slot(id: Long, binderPageId: Long, position: Int, capId: Long) =
        pl.sroki.cci.android.model.binder.CapSlot(id, binderPageId, position, capId)

    private fun cap(
        id: Int,
        isInCollection: Boolean,
        countryName: String = "Polska",
    ) = CapExtended(
        id = id,
        description = "Test Cap",
        country = Country(1L, countryName, ""),
        product = Product(1, "Żywiec"),
        purpose = Purpose(1, "Beer"),
        liner = Liner(1, "PVC"),
        seriesSortOrder = null,
        series = null,
        periodUsed = null,
        year = null,
        imageUrl = "https://example.com/cap.jpg",
        usersCount = 0,
        isInCollection = isInCollection,
        createdAt = Instant.parse("2024-01-01T00:00:00Z"),
        updatedAt = Instant.parse("2024-02-01T00:00:00Z"),
    )

    private fun cachedCap(catalogStatus: CatalogStatus) = CachedCap(
        capId = 1L,
        name = "Test Cap",
        country = "Polska",
        imageUrl = "https://example.com/cap.jpg",
        createdAt = "2024-01-01T00:00:00Z",
        createdById = 42,
        updatedAt = "2024-02-01T00:00:00Z",
        catalogStatus = catalogStatus,
        selectedProducerId = null,
        producer = "",
        imageUnavailable = false,
    )
}
