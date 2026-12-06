package pl.sroki.cci.android.data

import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.sroki.cci.android.model.binder.CachedCap
import pl.sroki.cci.android.model.binder.CatalogStatus
import pl.sroki.cci.android.data.datasource.remote.firestore.CapPositionFirestoreService
import pl.sroki.cci.android.data.model.CapExtras
import pl.sroki.cci.android.data.model.Country
import pl.sroki.cci.android.model.CapExtended
import pl.sroki.cci.android.model.Liner
import pl.sroki.cci.android.model.Producer
import pl.sroki.cci.android.model.Product
import pl.sroki.cci.android.model.Purpose
import pl.sroki.cci.android.model.UserPublic
import retrofit2.HttpException
import retrofit2.Response
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Instant

class CollectionVerifierTest {

    private lateinit var capsRepository: CapsRepository
    private lateinit var capCacheRepository: CapCacheRepository
    private lateinit var capPositionRepository: CapPositionRepository
    private lateinit var capPositionFirestoreService: CapPositionFirestoreService
    private lateinit var authManager: FirebaseAuthManager
    private lateinit var verifier: CollectionVerifier
    private lateinit var rateLimiter: CatalogRateLimiter
    private lateinit var scanState: VerificationScanState

    private val t1 = Instant.parse("2021-01-01T00:00:00Z")
    private val t2 = Instant.parse("2022-06-15T10:00:00Z")
    private val t3 = Instant.parse("2023-03-20T12:00:00Z")

    @Before
    fun setUp() {
        capsRepository = mockk()
        capCacheRepository = mockk()
        capPositionRepository = mockk()
        capPositionFirestoreService = mockk(relaxed = true)
        authManager = mockk()
        every { authManager.uid } returns MutableStateFlow(null)
        coEvery { capCacheRepository.markVerified(any(), any(), any()) } just Runs
        coEvery { capCacheRepository.markDiverged(any(), any(), any(), any(), any(), any()) } just Runs
        coEvery { capCacheRepository.setExtras(any(), any()) } just Runs
        coEvery { capCacheRepository.updateUpdatedAt(any(), any()) } just Runs
        coEvery { capCacheRepository.updateImageUrl(any(), any()) } just Runs
        coEvery { capCacheRepository.acceptFresh(any(), any()) } returns true
        coEvery {
            capCacheRepository.upsertSnapshot(any(), any(), any(), any(), any(), any(), any())
        } just Runs
        rateLimiter = CatalogRateLimiter()
        scanState = VerificationScanState()
        verifier = CollectionVerifier(
            capsRepository, capCacheRepository, capPositionRepository,
            capPositionFirestoreService, authManager, rateLimiter, scanState
        )
    }

    private fun capExtended(
        id: Int = 1,
        createdAt: Instant = t1,
        createdById: Int? = 42,
        updatedAt: Instant? = t2,
        description: String = "Test Cap",
        countryName: String = "Poland",
        imageUrl: String = "https://example.com/cap.jpg",
        producers: List<Producer> = emptyList(),
        year: Int? = null,
        info: String? = ""
    ) = CapExtended(
        id = id,
        description = description,
        country = Country(1L, countryName, ""),
        product = Product(1, "Żywiec"),
        purpose = Purpose(1, "Beer"),
        liner = Liner(1, "PVC"),
        producers = producers,
        seriesSortOrder = null,
        series = null,
        periodUsed = null,
        year = year,
        info = info,
        imageUrl = imageUrl,
        usersCount = 0,
        createdBy = createdById?.let {
            UserPublic(it, "Jan", "Kowalski", "", true, Country(1L, "Poland", ""))
        },
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun capCache(
        capId: Long = 1L,
        createdAt: String? = t1.toString(),
        createdById: Int? = 42,
        updatedAt: String? = t2.toString(),
        name: String = "Test Cap",
        country: String = "Poland",
        imageUrl: String = "https://example.com/cap.jpg",
        selectedProducerId: Int? = null,
        producer: String = "",
        extrasBaselined: Boolean = false,
        year: Int? = null,
        producers: String? = null,
        info: String? = null
    ) = CachedCap(
        capId = capId,
        catalogStatus = CatalogStatus.UNKNOWN,
        createdAt = createdAt,
        createdById = createdById,
        updatedAt = updatedAt,
        name = name,
        country = country,
        imageUrl = imageUrl,
        selectedProducerId = selectedProducerId,
        producer = producer,
        imageUnavailable = false,
        extrasBaselined = extrasBaselined,
        year = year,
        producers = producers,
        info = info
    )

    @Test
    fun `verify — brak snapshotu (baseline) — zwraca OK i zapisuje snapshot`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns null
        coEvery { capsRepository.getById(1) } returns capExtended()

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.OK, result)
        coVerify(exactly = 1) {
            capCacheRepository.upsertSnapshot(1L, any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `verify — fingerprint zgodny — zwraca OK`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache()
        coEvery { capsRepository.getById(1) } returns capExtended()

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.OK, result)
        coVerify(exactly = 0) {
            capCacheRepository.upsertSnapshot(any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `verify — sama zmiana daty edycji — zwraca OK i przepisuje date po cichu`() = runTest {
        // Sama data oznacza edycję czegoś, czego nie śledzimy; nie ma czego oceniać, więc nie jest
        // rozjazdem — wcześniej 40% flag na liście to były takie kapsle.
        coEvery { capCacheRepository.getOne(1L) } returns capCache()
        coEvery { capsRepository.getById(1) } returns capExtended(updatedAt = t3)

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.OK, result)
        coVerify(exactly = 1) { capCacheRepository.updateUpdatedAt(1L, t3.toString()) }
        coVerify(exactly = 0) {
            capCacheRepository.markDiverged(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `verify — zmiana nazwy — zwraca UPDATED i nie nadpisuje snapshotu`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache()
        coEvery { capsRepository.getById(1) } returns capExtended(description = "Inna nazwa")

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.UPDATED, result)
        coVerify(exactly = 0) {
            capCacheRepository.upsertSnapshot(any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `verify — zmiana createdAt — zwraca SWAPPED`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache()
        coEvery { capsRepository.getById(1) } returns capExtended(createdAt = t3)

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.SWAPPED, result)
        coVerify(exactly = 0) {
            capCacheRepository.upsertSnapshot(any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `verify — override producenta, producent nadal istnieje — zwraca OK mimo rozjazdu surowego cap country`() = runTest {
        val producer = Producer(id = 7, name = "Browar X", country = Country(2L, "Czechy", ""))
        coEvery { capCacheRepository.getOne(1L) } returns capCache(
            country = "Czechy", selectedProducerId = 7, producer = "Browar X"
        )
        coEvery { capsRepository.getById(1) } returns capExtended(
            countryName = "-Multiple countries", producers = listOf(producer)
        )

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.OK, result)
        coVerify(exactly = 1) { capCacheRepository.markVerified(1L, CatalogStatus.OK, any()) }
    }

    @Test
    fun `verify — override producenta, producent zniknal z listy — zwraca PRODUCER_REMOVED`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache(
            country = "Czechy", selectedProducerId = 7, producer = "Browar X"
        )
        coEvery { capsRepository.getById(1) } returns capExtended(
            countryName = "-Multiple countries",
            producers = listOf(Producer(id = 9, name = "Inny browar", country = Country(3L, "Niemcy", "")))
        )

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.PRODUCER_REMOVED, result)
        coVerify(exactly = 1) { capCacheRepository.markVerified(1L, CatalogStatus.PRODUCER_REMOVED, any()) }
    }

    @Test
    fun `verify — override producenta, kraj wybranego producenta sie zmienil — zwraca UPDATED`() = runTest {
        val producer = Producer(id = 7, name = "Browar X", country = Country(2L, "Niemcy", ""))
        coEvery { capCacheRepository.getOne(1L) } returns capCache(
            country = "Czechy", selectedProducerId = 7, producer = "Browar X"
        )
        coEvery { capsRepository.getById(1) } returns capExtended(
            countryName = "-Multiple countries", producers = listOf(producer)
        )

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.UPDATED, result)
        coVerify(exactly = 0) {
            capCacheRepository.upsertSnapshot(any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `verify — 404 HTTP — zwraca MISSING`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache()
        val notFound = Response.error<Any>(
            404, "{}".toResponseBody("application/json".toMediaType())
        )
        coEvery { capsRepository.getById(1) } throws HttpException(notFound)

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.MISSING, result)
        coVerify(exactly = 1) { capCacheRepository.markVerified(1L, CatalogStatus.MISSING, any()) }
    }


    // ----- Przebieg „Zweryfikuj całość" (runSession) -----

    private fun httpError(code: Int, retryAfter: String? = null, challenge: Boolean = false): HttpException {
        val raw = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://crowncaps.info/api/v1/caps/1").build())
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(code).message("x")
            .apply { retryAfter?.let { header("Retry-After", it) } }
            .apply { if (challenge) header("cf-mitigated", "challenge") }
            .body("{}".toResponseBody("application/json".toMediaType()))
            .build()
        return HttpException(Response.error<Any>("{}".toResponseBody("application/json".toMediaType()), raw))
    }

    private fun session(queue: List<Long>, total: Int = queue.size) {
        coEvery { capCacheRepository.countPositionedCaps() } returns total
        coEvery { capCacheRepository.getCapIdsForSession(any()) } returns queue
        coEvery { capCacheRepository.getOne(any()) } returns capCache()
    }

    @Test
    fun `runSession — sprawdza wszystkie kapsle z kolejki i liczy je jako sprawdzone`() = runTest {
        session((1L..5L).toList())
        coEvery { capsRepository.getById(any()) } returns capExtended()

        val outcome = verifier.runSession(sessionStart = 1000L)

        assertEquals(SessionOutcome(total = 5, done = 5, failed = 0), outcome)
        assertTrue(outcome.complete)
        coVerify(exactly = 5) { capsRepository.getById(any()) }
    }

    @Test
    fun `runSession — 429 wstrzymuje i ponawia TEN SAM kapsel zamiast go pominac`() = runTest {
        // Dokładnie ta awaria, przez którą skan sprawdzał ok. 240 z 4277 kapsli: 429 było
        // traktowane jak „inny błąd HTTP" i kapsel po cichu zostawał niesprawdzony.
        session(listOf(1L))
        var wywolania = 0
        coEvery { capsRepository.getById(1) } coAnswers {
            if (++wywolania == 1) throw httpError(429, retryAfter = "26") else capExtended()
        }

        val outcome = verifier.runSession(sessionStart = 1000L)

        assertEquals(2, wywolania)
        assertTrue("429 nie moze konczyc sie pominieciem kapsla", outcome.complete)
        assertEquals(1, outcome.done)
        assertTrue(
            "limiter ma byc wstrzymany po 429",
            rateLimiter.pausedUntil.value > System.currentTimeMillis()
        )
    }

    @Test
    fun `runSession — kapsel z bledem zostaje niesprawdzony po wyczerpaniu prob`() = runTest {
        session(listOf(1L, 2L))
        coEvery { capsRepository.getById(1) } throws httpError(500)
        coEvery { capsRepository.getById(2) } returns capExtended()

        val outcome = verifier.runSession(sessionStart = 1000L)

        assertEquals(1, outcome.failed)
        assertEquals(1, outcome.done)
        assertFalse("pominiety kapsel to nie jest pelny przebieg", outcome.complete)
        coVerify(exactly = 3) { capsRepository.getById(1) } // 3 próby, potem rezygnacja
    }

    @Test
    fun `runSession — wiele kolejnych kapsli bez odpowiedzi przerywa przebieg`() = runTest {
        session((1L..40L).toList())
        coEvery { capsRepository.getById(any()) } throws java.io.IOException("brak sieci")

        val outcome = verifier.runSession(sessionStart = 1000L)

        assertTrue(outcome.aborted)
        assertTrue("przerwano po ${outcome.failed} nieudanych", outcome.failed < 40)
        assertFalse(outcome.complete)
    }

    @Test
    fun `runSession — sukces zeruje licznik kolejnych porazek`() = runTest {
        // 14 błędów, sukces, 14 błędów: bez zerowania licznika przebieg by się przerwał.
        val ids = (1L..29L).toList()
        session(ids)
        coEvery { capsRepository.getById(any()) } coAnswers {
            val id = firstArg<Long>()
            if (id == 15L) capExtended() else throw httpError(500)
        }

        val outcome = verifier.runSession(sessionStart = 1000L)

        assertFalse("przebieg nie powinien sie przerwac", outcome.aborted)
        assertEquals(28, outcome.failed)
        assertEquals(1, outcome.done)
    }

    @Test
    fun `runSession — anulowanie zatrzymuje przebieg i zachowuje postep`() = runTest {
        session((1L..40L).toList())
        val przetworzone = AtomicInteger(0)
        coEvery { capsRepository.getById(any()) } coAnswers {
            przetworzone.incrementAndGet()
            capExtended()
        }

        val outcome = verifier.runSession(
            sessionStart = 1000L,
            isCancelled = { przetworzone.get() >= 5 }
        )

        assertTrue(outcome.cancelled)
        assertEquals(5, outcome.done)
        assertFalse(outcome.complete)
    }

    @Test
    fun `runSession — wznowienie liczy kapsle sprawdzone wczesniej`() = runTest {
        // W kolejce zostało 3 z 10 — pozostałe 7 ma już weryfikację nowszą niż start przebiegu.
        session(listOf(8L, 9L, 10L), total = 10)
        coEvery { capsRepository.getById(any()) } returns capExtended()
        val postep = mutableListOf<Int>()

        val outcome = verifier.runSession(
            sessionStart = 1000L,
            onProgress = { done, _, _ -> postep += done }
        )

        assertEquals(listOf(7, 8, 9, 10), postep)
        assertEquals(10, outcome.done)
        assertTrue(outcome.complete)
    }

    @Test
    fun `runSession — kapsel usuniety z katalogu (404) liczy sie jako sprawdzony`() = runTest {
        session(listOf(1L, 2L))
        coEvery { capsRepository.getById(any()) } throws httpError(404)

        val outcome = verifier.runSession(sessionStart = 1000L)

        assertEquals(2, outcome.done)
        assertTrue(outcome.complete)
    }

    @Test
    fun `runSession — anulowanie korutyny przechodzi przez obsluge bledow`() = runTest {
        // Zwykłe runCatching łapie Throwable i zjadałoby CancellationException, psując „Anuluj".
        session(listOf(1L, 2L, 3L))
        coEvery { capsRepository.getById(any()) } throws CancellationException("anulowane")

        assertThrows(CancellationException::class.java) {
            runBlocking { verifier.runSession(sessionStart = 1000L) }
        }
    }

    @Test
    fun `runIncremental — nie rusza katalogu, gdy trwa przebior calej kolekcji`() = runTest {
        coEvery { capCacheRepository.getCapIdsToVerify(any()) } returns listOf(1L, 2L)
        coEvery { capCacheRepository.getOne(any()) } returns capCache()
        coEvery { capsRepository.getById(any()) } returns capExtended()
        scanState.begin(done = 0, total = 100)

        verifier.runIncremental(50)

        coVerify(exactly = 0) { capsRepository.getById(any()) }
    }

    @Test
    fun `runIncremental — poza przebiegiem sprawdza kapsle z kolejki`() = runTest {
        coEvery { capCacheRepository.getCapIdsToVerify(any()) } returns listOf(1L, 2L)
        coEvery { capCacheRepository.getOne(any()) } returns capCache()
        coEvery { capsRepository.getById(any()) } returns capExtended()

        verifier.runIncremental(50)

        coVerify(exactly = 2) { capsRepository.getById(any()) }
    }

    // ----- Zmiana hosta zdjęć (cloudfront → static.crowncaps.info) -----

    private val staryHost = "https://ddxwnzii69fzh.cloudfront.net/caps/71046.9047210d.jpeg"
    private val nowyHost = "https://static.crowncaps.info/caps/71046.9047210d.jpeg"

    @Test
    fun `verify — sama zmiana hosta zdjecia to nie rozjazd i adres w snapshocie jest przepisany`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache(imageUrl = staryHost)
        coEvery { capsRepository.getById(1) } returns capExtended(imageUrl = nowyHost)

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.OK, result)
        coVerify(exactly = 1) { capCacheRepository.updateImageUrl(1L, nowyHost) }
        coVerify(exactly = 0) { capCacheRepository.markDiverged(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `verify — inny plik zdjecia pod nowym hostem to prawdziwy rozjazd`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache(imageUrl = staryHost)
        coEvery { capsRepository.getById(1) } returns
            capExtended(imageUrl = "https://static.crowncaps.info/caps/INNE-ZDJECIE.jpeg")

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.UPDATED, result)
        coVerify(exactly = 0) { capCacheRepository.updateImageUrl(any(), any()) }
    }

    @Test
    fun `verify — host zdjecia i realna zmiana kraju to nadal rozjazd`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache(imageUrl = staryHost)
        coEvery { capsRepository.getById(1) } returns
            capExtended(imageUrl = nowyHost, countryName = "Niemcy")

        assertEquals(CatalogStatus.UPDATED, verifier.verify(1L))
    }

    @Test
    fun `resolveCosmeticFlags — rozwiazuje tylko rozjazdy bez realnej roznicy`() = runTest {
        val kosmetyczny = capCache(capId = 1L, imageUrl = staryHost).copy(
            catalogStatus = CatalogStatus.UPDATED,
            freshName = "Test Cap", freshCountry = "Poland", freshImageUrl = nowyHost,
            freshCreatedAt = t1.toString(), freshUpdatedAt = t2.toString()
        )
        val realny = capCache(capId = 2L, imageUrl = staryHost).copy(
            catalogStatus = CatalogStatus.UPDATED,
            freshName = "Test Cap", freshCountry = "Niemcy", freshImageUrl = nowyHost,
            freshCreatedAt = t1.toString(), freshUpdatedAt = t2.toString()
        )
        coEvery { capCacheRepository.getFlaggedUpdatedWithFresh() } returns listOf(kosmetyczny, realny)
        coEvery { capCacheRepository.getOne(1L) } returns capCache(capId = 1L, imageUrl = nowyHost)

        val resolved = verifier.resolveCosmeticFlags()

        assertEquals(1, resolved)
        coVerify(exactly = 1) { capCacheRepository.acceptFresh(1L, any()) }
        coVerify(exactly = 0) { capCacheRepository.acceptFresh(2L, any()) }
    }

    // ----- Rok, producenci i info dla wszystkich kapsli -----

    private fun baselined(year: Int? = 1998, producers: String = "Browar A", info: String = "") =
        capCache(extrasBaselined = true, year = year, producers = producers, info = info)

    private fun producer(id: Int, name: String) =
        Producer(id = id, name = name, country = Country(1L, "Polska", ""))

    @Test
    fun `verify — brak zapisanych dodatkow — zapisuje je jako baseline bez flagowania`() = runTest {
        // Kapsle sprzed wprowadzenia roku/producentów/info nie mają wartości „przed" — pierwsze
        // sprawdzenie tylko je zapisuje, nawet gdy katalog ma już jakiś rok.
        coEvery { capCacheRepository.getOne(1L) } returns capCache()
        coEvery { capsRepository.getById(1) } returns
            capExtended(year = 2001, info = "Edycja limitowana", producers = listOf(producer(1, "Browar A")))

        val result = verifier.verify(1L)

        assertEquals(CatalogStatus.OK, result)
        coVerify(exactly = 1) {
            capCacheRepository.setExtras(1L, CapExtras(2001, "Browar A", "Edycja limitowana"))
        }
        coVerify(exactly = 0) {
            capCacheRepository.markDiverged(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `verify — zmiana roku przy zapisanym baseline — zwraca UPDATED`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns baselined(year = 1998)
        coEvery { capsRepository.getById(1) } returns
            capExtended(year = 2001, producers = listOf(producer(1, "Browar A")))

        assertEquals(CatalogStatus.UPDATED, verifier.verify(1L))
        coVerify(exactly = 1) {
            capCacheRepository.markDiverged(
                1L, CatalogStatus.UPDATED, any(), any(), null, CapExtras(2001, "Browar A", "")
            )
        }
    }

    @Test
    fun `verify — zmiana producenta przy zapisanym baseline — zwraca UPDATED`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns baselined(producers = "Browar A")
        coEvery { capsRepository.getById(1) } returns
            capExtended(year = 1998, producers = listOf(producer(2, "Browar B")))

        assertEquals(CatalogStatus.UPDATED, verifier.verify(1L))
    }

    @Test
    fun `verify — zmiana info przy zapisanym baseline — zwraca UPDATED`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns baselined(info = "stary opis")
        coEvery { capsRepository.getById(1) } returns
            capExtended(year = 1998, info = "nowy opis", producers = listOf(producer(1, "Browar A")))

        assertEquals(CatalogStatus.UPDATED, verifier.verify(1L))
    }

    @Test
    fun `verify — inna kolejnosc producentow i spacje w info nie sa rozjazdem`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns
            baselined(producers = "Browar A, Browar B", info = "opis")
        coEvery { capsRepository.getById(1) } returns capExtended(
            year = 1998, info = "  opis \n",
            producers = listOf(producer(2, "Browar B"), producer(1, "Browar A"))
        )

        assertEquals(CatalogStatus.OK, verifier.verify(1L))
    }

    @Test
    fun `verify — zgodne dodatki przy zapisanym baseline — nie zapisuje ich ponownie`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns baselined()
        coEvery { capsRepository.getById(1) } returns
            capExtended(year = 1998, producers = listOf(producer(1, "Browar A")))

        assertEquals(CatalogStatus.OK, verifier.verify(1L))
        coVerify(exactly = 0) { capCacheRepository.setExtras(any(), any()) }
    }

    // ----- Podmiana tożsamości: decyduje data dodania, a nie brak autora -----

    @Test
    fun `verify — katalog przestal zwracac autora, reszta identyczna — to nie podmiana`() = runTest {
        // Dokładnie przypadek kapsli 184359, 140068, 147596: autor 475 → null, a nazwa, kraj, data
        // dodania i zdjęcie bez zmian. Wcześniej to dawało „pod tym ID jest inny kapsel".
        coEvery { capCacheRepository.getOne(1L) } returns capCache(createdById = 475)
        coEvery { capsRepository.getById(1) } returns capExtended(createdById = null)

        assertEquals(CatalogStatus.OK, verifier.verify(1L))
    }

    @Test
    fun `verify — inny autor po obu stronach — to podmiana`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache(createdById = 475)
        coEvery { capsRepository.getById(1) } returns capExtended(createdById = 7)

        assertEquals(CatalogStatus.SWAPPED, verifier.verify(1L))
    }

    @Test
    fun `verify — inna data dodania to podmiana nawet bez autora`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache(createdById = 475)
        coEvery { capsRepository.getById(1) } returns capExtended(createdAt = t3, createdById = null)

        assertEquals(CatalogStatus.SWAPPED, verifier.verify(1L))
    }

    @Test
    fun `resolveCosmeticFlags — falszywa podmiana z brakiem autora jest rozwiazywana, prawdziwa zostaje`() = runTest {
        val falszywa = capCache(capId = 1L, createdById = 475).copy(
            catalogStatus = CatalogStatus.SWAPPED,
            freshName = "Test Cap", freshCountry = "Poland", freshImageUrl = "https://example.com/cap.jpg",
            freshCreatedAt = t1.toString(), freshUpdatedAt = t2.toString()
        )
        val prawdziwa = capCache(capId = 2L).copy(
            catalogStatus = CatalogStatus.SWAPPED,
            freshName = "Test Cap", freshCountry = "Poland", freshImageUrl = "https://example.com/cap.jpg",
            freshCreatedAt = t3.toString(), freshUpdatedAt = t2.toString()
        )
        coEvery { capCacheRepository.getFlaggedUpdatedWithFresh() } returns listOf(falszywa, prawdziwa)
        coEvery { capCacheRepository.getOne(1L) } returns capCache(capId = 1L)

        val resolved = verifier.resolveCosmeticFlags()

        assertEquals(1, resolved)
        coVerify(exactly = 1) { capCacheRepository.acceptFresh(1L, any()) }
        coVerify(exactly = 0) { capCacheRepository.acceptFresh(2L, any()) }
    }

    // ----- Bramka Cloudflare: przebieg wstrzymuje się, zamiast kręcić się w kółko -----

    @Test
    fun `verify — 403 z cf-mitigated to wymagany test, a nie zwykla odmowa`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache()
        coEvery { capsRepository.getById(1) } throws httpError(403, challenge = true)
        var powod: SkipReason? = null

        verifier.verify(1L, onSkipped = { powod = it })

        assertEquals(SkipReason.CHALLENGE, powod)
        coVerify(exactly = 0) { capCacheRepository.markVerified(any(), any(), any()) }
    }

    @Test
    fun `verify — zwykle 403 bez cf-mitigated to nadal blad`() = runTest {
        coEvery { capCacheRepository.getOne(1L) } returns capCache()
        coEvery { capsRepository.getById(1) } throws httpError(403)
        var powod: SkipReason? = null

        verifier.verify(1L, onSkipped = { powod = it })

        assertEquals(SkipReason.FAILED, powod)
    }

    @Test
    fun `runSession — test Cloudflare wstrzymuje przebieg od razu i nie liczy kapsla jako pominietego`() = runTest {
        session((1L..5L).toList())
        coEvery { capsRepository.getById(1) } returns capExtended()
        coEvery { capsRepository.getById(2) } throws httpError(403, challenge = true)

        val outcome = verifier.runSession(sessionStart = 1000L)

        assertTrue(outcome.challengeBlocked)
        assertEquals(1, outcome.done)
        assertEquals(0, outcome.failed)
        assertFalse("wstrzymany przebieg nie jest pelny", outcome.complete)
        // Kolejne kapsle nie są odpytywane — każde czekałoby 2 minuty na ten sam test.
        coVerify(exactly = 0) { capsRepository.getById(3) }
        // Ten sam kapsel nie jest ponawiany: ponowienie nic nie zmieni bez aplikacji na ekranie.
        coVerify(exactly = 1) { capsRepository.getById(2) }
    }

    @Test
    fun `runIncremental — test Cloudflare przerywa pasywna weryfikacje`() = runTest {
        coEvery { capCacheRepository.getCapIdsToVerify(any()) } returns listOf(1L, 2L, 3L)
        coEvery { capCacheRepository.getOne(any()) } returns capCache()
        coEvery { capsRepository.getById(1) } throws httpError(403, challenge = true)
        coEvery { capsRepository.getById(2) } returns capExtended()
        coEvery { capsRepository.getById(3) } returns capExtended()

        verifier.runIncremental(50)

        coVerify(exactly = 1) { capsRepository.getById(any()) }
    }
}
