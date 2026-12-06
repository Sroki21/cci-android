package pl.sroki.cci.android.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import pl.sroki.cci.android.data.datasource.remote.firestore.CapPositionFirestoreService
import pl.sroki.cci.android.data.datasource.remote.auth.isCloudflareChallenge
import pl.sroki.cci.android.data.model.CapExtras
import pl.sroki.cci.android.data.model.CapSnapshot
import pl.sroki.cci.android.model.binder.CachedCap
import pl.sroki.cci.android.model.binder.CatalogStatus
import pl.sroki.cci.android.model.binder.LABEL_EDIT_DATE
import pl.sroki.cci.android.model.binder.sameImage
import pl.sroki.cci.android.model.toExtras
import pl.sroki.cci.android.model.toSnapshot
import retrofit2.HttpException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wynik przebiegu „Zweryfikuj całość".
 *
 * @param done kapsle sprawdzone w tym przebiegu (także w poprzednich podejściach)
 * @param failed kapsle, których nie udało się sprawdzić mimo ponowień; zostają w kolejce
 * @param cancelled przerwane przez użytkownika
 * @param aborted przerwane, bo katalog przestał odpowiadać — dalsze próby tylko by go męczyły
 * @param challengeBlocked wstrzymane, bo Cloudflare zażądał testu, którego w tle nie ma kto przejść
 *   (potrzebna aplikacja na ekranie); postęp zostaje, przebieg wznawia się po przejściu testu
 */
data class SessionOutcome(
    val total: Int,
    val done: Int,
    val failed: Int,
    val cancelled: Boolean = false,
    val aborted: Boolean = false,
    val challengeBlocked: Boolean = false,
) {
    /** Przebieg sprawdził całą kolekcję bez jednego pominięcia. */
    val complete: Boolean
        get() = !cancelled && !aborted && !challengeBlocked && failed == 0 && done >= total
}

/** Dlaczego [CollectionVerifier.verify] nie rozstrzygnął kapsla (zapytanie nie dało odpowiedzi). */
enum class SkipReason { RATE_LIMITED, FAILED, CHALLENGE }

/**
 * Rdzeń weryfikacji kolekcji: porównuje zapisany snapshot z aktualnym stanem katalogu crowncaps
 * przez fingerprint (createdAt + createdById niezmienne; updatedAt/imageUrl/kraj/nazwa = zmiana).
 *
 * Zasada przewodnia: snapshot to źródło prawdy. Przy rozjeździe (swapped/updated) NIE nadpisujemy
 * snapshotu — tylko oznaczamy do decyzji użytkownika. Baseline (brak poprzedniego fingerprintu)
 * zapisuje świeży snapshot bez alarmu.
 */
@Singleton
class CollectionVerifier @Inject constructor(
    private val capsRepository: CapsRepository,
    private val capCacheRepository: CapCacheRepository,
    private val capPositionRepository: CapPositionRepository,
    private val capPositionFirestoreService: CapPositionFirestoreService,
    private val authManager: FirebaseAuthManager,
    private val rateLimiter: CatalogRateLimiter,
    private val scanState: VerificationScanState,
) {
    /**
     * @param onCatalogReached wołane, gdy katalog odpowiedział — zarówno przy udanym pobraniu, jak
     *   i przy 404 (kapsla nie ma, ale serwer był osiągalny).
     * @param onSkipped wołane, gdy zapytanie nie dało odpowiedzi i kapsel zostaje bez weryfikacji
     *   (429, inny błąd HTTP, brak sieci). Zwracany status to wtedy po prostu stary, więc tylko
     *   to wywołanie odróżnia „sprawdzony i zgodny" od „nie sprawdzony" — wcześniej tej różnicy
     *   nie było i skan po cichu pomijał większość kolekcji.
     */
    suspend fun verify(
        capId: Long,
        onCatalogReached: () -> Unit = {},
        onSkipped: (SkipReason) -> Unit = {},
    ): CatalogStatus {
        val stored = capCacheRepository.getOne(capId)
        val cap = try {
            capsRepository.getById(capId)
        } catch (e: HttpException) {
            if (e.code() == 404) {
                // 404 to też odpowiedź katalogu: serwer był osiągalny, kapsel z niego zniknął.
                onCatalogReached()
                capCacheRepository.markVerified(capId, CatalogStatus.MISSING, now())
                return CatalogStatus.MISSING
            }
            if (e.response()?.raw()?.isCloudflareChallenge() == true) {
                // Bramka Cloudflare („Just a moment…"): ChallengeInterceptor już czekał na
                // przejście testu i się poddał. Ponawianie kapsla niczego nie zmieni — test wymaga
                // aplikacji na ekranie — więc przebieg ma się wstrzymać, a nie kręcić w kółko.
                Log.w(TAG, "kapsel $capId: bramka Cloudflare — wymagany test w aplikacji")
                onSkipped(SkipReason.CHALLENGE)
            } else if (e.code() == 429) {
                // Limit 60/min. Wspólny limiter wstrzymuje też wszystkich pozostałych.
                val retryAfter = e.response()?.headers()?.get("Retry-After")?.toLongOrNull()
                    ?: CatalogRateLimiter.DEFAULT_PAUSE_SECONDS
                rateLimiter.pauseFor(retryAfter)
                Log.w(TAG, "kapsel $capId: HTTP 429 — pauza ${retryAfter}s")
                onSkipped(SkipReason.RATE_LIMITED)
            } else {
                Log.w(TAG, "kapsel $capId: HTTP ${e.code()} — pominięty")
                onSkipped(SkipReason.FAILED)
            }
            return stored?.catalogStatus ?: CatalogStatus.UNKNOWN // nie zmieniaj
        } catch (e: IOException) {
            Log.w(TAG, "kapsel $capId: ${e.javaClass.simpleName}: ${e.message} — pominięty")
            onSkipped(SkipReason.FAILED)
            return stored?.catalogStatus ?: CatalogStatus.UNKNOWN // sieć — spróbuj później
        }
        onCatalogReached()

        val fresh = cap.toSnapshot()
        val extras = cap.toExtras()

        // Baseline: brak poprzedniego fingerprintu (np. backfill istniejących 4126) — zapis bez alarmu.
        if (stored?.createdAt == null) {
            writeSnapshot(capId, fresh)
            capCacheRepository.setExtras(capId, extras)
            capCacheRepository.markVerified(capId, CatalogStatus.OK, now())
            pushSnapshot(capId, fresh)
            return CatalogStatus.OK
        }

        // Podmiana tożsamości — pod tym ID jest inny kapsel. Snapshotu NIE ruszamy.
        // Decyduje data dodania (co do sekundy). Autor liczy się tylko wtedy, gdy znamy go po obu
        // stronach i się różni: katalog potrafi przestać zwracać autora (createdBy = null) przy tym
        // samym kapslu, a brak autora brany za dowód podmiany robił fałszywy alarm
        // „pod tym ID jest inny kapsel" dla kapsli o identycznej nazwie, kraju, dacie i zdjęciu.
        val creatorChanged = stored.createdById != null && fresh.createdById != null &&
            stored.createdById != fresh.createdById
        if (stored.createdAt != fresh.createdAt || creatorChanged) {
            capCacheRepository.markDiverged(capId, CatalogStatus.SWAPPED, now(), fresh, null, extras)
            return CatalogStatus.SWAPPED
        }

        // O rozjeździe decydują pola, które użytkownik widzi i może ocenić: tekst, kraj, zdjęcie,
        // producent oraz rok/producenci/info. Sama data edycji NIE jest rozjazdem — oznacza edycję
        // czegoś, czego nie śledzimy, a po zaakceptowaniu zmieniałaby się tylko ona; takie kapsle
        // przepisują ją po cichu w [settleUnchanged].
        //
        // Ręcznie wybrany producent (kapsel "-Multiple countries"): surowy cap.country to stały
        // placeholder, więc porównujemy z aktualnym wpisem wybranego producenta, nie z fresh.country.
        val producerId = stored.selectedProducerId
        if (producerId != null) {
            val matchedProducer = cap.producers.firstOrNull { it.id == producerId }
            if (matchedProducer == null) {
                capCacheRepository.markVerified(capId, CatalogStatus.PRODUCER_REMOVED, now())
                return CatalogStatus.PRODUCER_REMOVED
            }
            if (!sameImage(stored.imageUrl, fresh.imageUrl) ||
                stored.name != fresh.name || stored.country != matchedProducer.country.name ||
                stored.producer != matchedProducer.name || extrasChanged(stored, extras)
            ) {
                // Kraj świeżego snapshotu to placeholder "-Multiple countries" — do pokazania
                // i do akceptacji idzie kraj wybranego producenta, tak jak w porównaniu wyżej.
                capCacheRepository.markDiverged(
                    capId, CatalogStatus.UPDATED, now(),
                    fresh.copy(country = matchedProducer.country.name), matchedProducer.name, extras
                )
                return CatalogStatus.UPDATED
            }
            settleUnchanged(capId, stored, fresh, extras)
            capCacheRepository.markVerified(capId, CatalogStatus.OK, now())
            return CatalogStatus.OK
        }

        // Zwykła edycja w katalogu. Snapshotu NIE ruszamy — decyzja należy do użytkownika.
        if (!sameImage(stored.imageUrl, fresh.imageUrl) ||
            stored.country != fresh.country || stored.name != fresh.name ||
            extrasChanged(stored, extras)
        ) {
            capCacheRepository.markDiverged(capId, CatalogStatus.UPDATED, now(), fresh, null, extras)
            return CatalogStatus.UPDATED
        }

        settleUnchanged(capId, stored, fresh, extras)
        capCacheRepository.markVerified(capId, CatalogStatus.OK, now())
        return CatalogStatus.OK
    }

    /**
     * Rok, producenci i info zmieniły się względem zapisanych — ale tylko gdy mamy wartości „przed".
     * Dla kapsla sprzed ich wprowadzenia pierwsza weryfikacja je zapisuje, bez alarmu.
     */
    private fun extrasChanged(stored: CachedCap, extras: CapExtras): Boolean =
        stored.extrasBaselined &&
            (stored.year != extras.year ||
                stored.producers.orEmpty() != extras.producers ||
                stored.info.orEmpty() != extras.info)

    /**
     * Kapsel bez widocznej różnicy: porządkujemy to, co zmieniło się „pod spodem", po cichu.
     *  - host zdjęcia (ta sama ścieżka pliku): przepisujemy adres, bo stary host może przestać
     *    działać i kapsel straciłby miniaturę,
     *  - sama data edycji: przepisujemy ją, żeby nie wracała przy każdym skanie,
     *  - rok/producenci/info: zapisujemy jako „przed", jeśli jeszcze ich nie mamy (baseline).
     * Pozostałe pola snapshotu zostają nietknięte (także kraj kapsla z wyborem producenta).
     */
    private suspend fun settleUnchanged(capId: Long, stored: CachedCap, fresh: CapSnapshot, extras: CapExtras) {
        val newImage = fresh.imageUrl.takeIf { it.isNotBlank() && it != stored.imageUrl }
        val newUpdatedAt = fresh.updatedAt.takeIf { it != stored.updatedAt }
        val updatedAtChanged = fresh.updatedAt != stored.updatedAt
        if (newImage != null) capCacheRepository.updateImageUrl(capId, newImage)
        if (updatedAtChanged) capCacheRepository.updateUpdatedAt(capId, newUpdatedAt)
        if (!stored.extrasBaselined) capCacheRepository.setExtras(capId, extras)
        if (newImage != null || updatedAtChanged) {
            pushSnapshot(
                capId,
                CapSnapshot(
                    name = stored.name, country = stored.country,
                    imageUrl = newImage ?: stored.imageUrl,
                    createdAt = stored.createdAt, createdById = stored.createdById,
                    updatedAt = if (updatedAtChanged) newUpdatedAt else stored.updatedAt
                )
            )
        }
    }

    /**
     * Jednorazowe sprzątanie rozjazdów, które po pominięciu hosta zdjęcia nie różnią się niczym:
     * powstały, zanim porównanie ignorowało host (patrz [sameImage]). Takie kapsle przyjmują
     * zapamiętane świeże wartości bez udziału użytkownika, a bez zapytań do sieci.
     * Zwraca liczbę rozwiązanych. Rozjazdy z realną różnicą zostają nietknięte.
     */
    suspend fun resolveCosmeticFlags(): Int {
        var resolved = 0
        for (cap in capCacheRepository.getFlaggedUpdatedWithFresh()) {
            // Sama data edycji nie wymaga decyzji — patrz komentarz przy porównaniu w verify().
            if (cap.changes().any { it.label != LABEL_EDIT_DATE }) continue
            // „Podmieniony" bez różnicy w dacie dodania to fałszywy alarm z brakiem autora
            // w katalogu; prawdziwa podmiana ma inną datę dodania i zostaje do decyzji.
            if (cap.catalogStatus == CatalogStatus.SWAPPED && cap.createdAt != cap.freshCreatedAt) continue
            if (!capCacheRepository.acceptFresh(cap.capId, now())) continue
            resolved++
            capCacheRepository.getOne(cap.capId)?.let { row ->
                pushSnapshot(
                    cap.capId,
                    CapSnapshot(
                        name = row.name, country = row.country, imageUrl = row.imageUrl,
                        createdAt = row.createdAt, createdById = row.createdById,
                        updatedAt = row.updatedAt
                    )
                )
            }
        }
        return resolved
    }

    /**
     * Pasywny przebieg przy wejściu na Klasery: ~limit najdawniej weryfikowanych pozycji, po
     * jednej, w tempie wspólnego limitera. Gdy trwa przebieg „Zweryfikuj całość", nic nie robi —
     * ten i tak obejmuje całą kolekcję, a dwa przebiegi dzieliłyby jeden limit zapytań.
     */
    suspend fun runIncremental(limit: Int = 50) {
        for (id in capCacheRepository.getCapIdsToVerify(limit)) {
            if (scanState.isRunning) return
            rateLimiter.acquire()
            var blocked = false
            runCatchingCancellable {
                verify(id, onSkipped = { if (it == SkipReason.CHALLENGE) blocked = true })
            }
            // Test Cloudflare blokuje każde kolejne zapytanie na 2 minuty — nie ciągniemy dalej.
            if (blocked) return
        }
    }

    /**
     * Przebieg „Zweryfikuj całość": sprawdza po kolei każdy kapsel z klaserów, który nie został
     * jeszcze sprawdzony od [sessionStart]. Nic nie pomija po cichu:
     *  - tempo wyznacza [CatalogRateLimiter], a 429 (z dowolnego ekranu) wstrzymuje przebieg,
     *    po czym ten sam kapsel idzie ponownie,
     *  - inny błąd ponawia się [MAX_FAILURE_ATTEMPTS] razy; kapsel, któremu się nie udało,
     *    jest liczony w [SessionOutcome.failed] i zostaje w kolejce na wznowienie,
     *  - gdy [MAX_CONSECUTIVE_FAILED_CAPS] kolejnych kapsli padło, katalog jest nieosiągalny
     *    i przebieg się przerywa ([SessionOutcome.aborted]) zamiast męczyć go tysiącem prób,
     *  - gdy Cloudflare zażąda testu, którego nikt nie przeszedł, przebieg się wstrzymuje od razu
     *    ([SessionOutcome.challengeBlocked]); sprawdzony kapsel nie liczy się jako pominięty,
     *    a po przejściu testu w aplikacji wznowienie idzie dalej.
     *
     * Wznowienie to to samo wywołanie z tym samym [sessionStart]: kolejka z bazy zawiera już
     * tylko kapsle bez weryfikacji nowszej niż start.
     */
    suspend fun runSession(
        sessionStart: Long,
        onProgress: (done: Int, total: Int, failed: Int) -> Unit = { _, _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): SessionOutcome {
        val total = capCacheRepository.countPositionedCaps()
        val queue = capCacheRepository.getCapIdsForSession(sessionStart)
        var done = (total - queue.size).coerceAtLeast(0)
        var failed = 0
        var consecutiveFailed = 0
        onProgress(done, total, failed)
        for (id in queue) {
            if (isCancelled()) return SessionOutcome(total, done, failed, cancelled = true)
            when (verifyWithRetries(id)) {
                CapResult.CHECKED -> {
                    done++
                    consecutiveFailed = 0
                }
                CapResult.CHALLENGE -> {
                    Log.w(TAG, "Cloudflare żąda testu — wstrzymuję przebieg na kapslu $id")
                    return SessionOutcome(total, done, failed, challengeBlocked = true)
                }
                CapResult.FAILED -> {
                    failed++
                    if (++consecutiveFailed >= MAX_CONSECUTIVE_FAILED_CAPS) {
                        Log.w(TAG, "$consecutiveFailed kapsli z rzędu bez odpowiedzi — przerywam przebieg")
                        return SessionOutcome(total, done, failed, aborted = true)
                    }
                }
            }
            onProgress(done, total, failed)
        }
        return SessionOutcome(total, done, failed)
    }

    private enum class CapResult { CHECKED, FAILED, CHALLENGE }

    /** CHECKED = katalog rozstrzygnął kapsel; FAILED = wyczerpane próby, kapsel zostaje w kolejce. */
    private suspend fun verifyWithRetries(id: Long): CapResult {
        var failures = 0
        var rateLimited = 0
        while (true) {
            rateLimiter.acquire()
            var skip: SkipReason? = null
            try {
                verify(id, onSkipped = { skip = it })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "kapsel $id: ${e.javaClass.simpleName}: ${e.message}")
                skip = SkipReason.FAILED
            }
            when (skip) {
                null -> return CapResult.CHECKED
                SkipReason.RATE_LIMITED ->
                    // Limiter już wstrzymał kolejne zapytania; ten sam kapsel idzie od nowa.
                    if (++rateLimited > MAX_RATE_LIMIT_RETRIES) return CapResult.FAILED
                // Ponowienie nic nie da: test Cloudflare wymaga człowieka z aplikacją na ekranie.
                SkipReason.CHALLENGE -> return CapResult.CHALLENGE
                SkipReason.FAILED -> {
                    if (++failures >= MAX_FAILURE_ATTEMPTS) return CapResult.FAILED
                    delay(RETRY_BACKOFF_MS * failures)
                }
            }
        }
    }

    private suspend fun writeSnapshot(capId: Long, s: CapSnapshot) =
        capCacheRepository.upsertSnapshot(
            capId, s.name, s.country, s.imageUrl, s.createdAt, s.createdById, s.updatedAt
        )

    private suspend fun pushSnapshot(capId: Long, s: CapSnapshot) {
        val uid = authManager.uid.value ?: return
        val fsId = runCatchingCancellable {
            capPositionRepository.getByCapId(capId)?.firestoreId
        } ?: return
        capPositionFirestoreService.scheduleUpdateSnapshot(uid, fsId, s)
    }

    /**
     * `runCatching`, które **nie** połyka anulowania.
     *
     * Zwykłe `runCatching` łapie `Throwable`, więc zjada też `CancellationException` rzucone przez
     * anulowaną korutynę — a to psuje kooperatywne anulowanie skanu. Tutaj działało wyłącznie
     * przypadkiem, bo tuż za nim stoi `delay`, które rzuca je ponownie; przesunięcie throttle'a
     * cicho zepsułoby przycisk Anuluj przy pełnym skanie.
     */
    private inline fun <T> runCatchingCancellable(block: () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "wyjątek przy weryfikacji: ${e.javaClass.simpleName}: ${e.message}")
            null
        }

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val TAG = "CCI_VERIFY"
        const val MAX_FAILURE_ATTEMPTS = 3
        const val MAX_RATE_LIMIT_RETRIES = 20
        const val MAX_CONSECUTIVE_FAILED_CAPS = 15
        const val RETRY_BACKOFF_MS = 2_000L
    }
}
