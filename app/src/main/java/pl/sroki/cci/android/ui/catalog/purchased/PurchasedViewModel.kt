package pl.sroki.cci.android.ui.catalog.purchased

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.sroki.cci.android.data.CapCacheRepository
import pl.sroki.cci.android.data.CapPositionRepository
import pl.sroki.cci.android.data.CapsRepository
import pl.sroki.cci.android.data.CatalogRateLimiter
import pl.sroki.cci.android.data.PurchasedCapsLocalStore
import pl.sroki.cci.android.model.Cap
import pl.sroki.cci.android.model.binder.CachedCap
import pl.sroki.cci.android.model.toCap
import pl.sroki.cci.android.model.toExtras
import pl.sroki.cci.android.data.model.CapExtras
import javax.inject.Inject

sealed interface PurchasedUiState {
    data object Loading : PurchasedUiState
    /** [unavailable] — zakupione, których nie dało się pobrać ani odtworzyć z lokalnego cache. */
    data class Success(
        val caps: List<Cap>,
        val total: Int = caps.size,
        val unavailable: Int = 0,
        /** id kapsla → producent, do sortowania; brak wpisu = nieznany. */
        val producers: Map<Long, String> = emptyMap()
    ) : PurchasedUiState
    data class Error(val message: String) : PurchasedUiState
}

@HiltViewModel
class PurchasedViewModel @Inject constructor(
    private val capsRepository: CapsRepository,
    private val capPositionRepository: CapPositionRepository,
    private val capCacheRepository: CapCacheRepository,
    private val rateLimiter: CatalogRateLimiter,
    private val purchasedCapsLocalStore: PurchasedCapsLocalStore
) : ViewModel() {

    private val _uiState = MutableStateFlow<PurchasedUiState>(PurchasedUiState.Loading)
    val uiState: StateFlow<PurchasedUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    // Producenci pobrani z sieci w tej sesji — mają pierwszeństwo przed cache, tak samo jak
    // pobrane kapsle. Przeżywają kolejne load(), żeby odświeżenie nie gubiło już znanych.
    private val fetchedProducers = HashMap<Long, String>()

    init {
        load()
        viewModelScope.launch {
            capsRepository.collectionChanged.collect { load() }
        }
    }

    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val assignedIds = capPositionRepository.getAllCapIds().toSet()
                val purchasedIds = purchasedCapsLocalStore.getIds() - assignedIds
                if (purchasedIds.isEmpty()) {
                    _uiState.value = PurchasedUiState.Success(emptyList())
                    return@launch
                }
                // Cache-first: lista pokazuje się od razu z lokalnej bazy, sieć dociąga tylko
                // to, czego w cache brakuje (zdjęcia), i zapisuje to z powrotem. Wcześniej każde
                // wejście w zakładkę odpytywało API o wszystkie kapsle — a przy wygasłym
                // cf_clearance potrafiło paść prawie wszystko.
                var cached = capCacheRepository.getByIds(purchasedIds.toList()).associateBy { it.capId }
                val fetched = LinkedHashMap<Long, Cap>()
                publish(purchasedIds, cached, fetched, showLoading = cached.isEmpty())

                // Kapsel bez zapisanych producentów też trzeba dociągnąć (jednorazowo), bo po nich
                // sortujemy; po zapisie extrasBaselined = true i kolejne wejścia nie pytają sieci.
                val toFetch = purchasedIds.filterTo(HashSet()) { id ->
                    val c = cached[id]
                    c == null || (c.imageUrl.isBlank() && !c.imageUnavailable) || !c.extrasBaselined
                }
                repeat(1 + RETRY_ROUNDS) {
                    val missing = toFetch - fetched.keys
                    if (missing.isEmpty()) return@repeat
                    fetchSequentially(missing) { cap, extras ->
                        fetched[cap.id] = cap
                        fetchedProducers[cap.id] = extras.producers
                        persist(cap, extras, alreadyBaselined = cached[cap.id]?.extrasBaselined == true)
                        cached = capCacheRepository.getByIds(purchasedIds.toList()).associateBy { it.capId }
                        publish(purchasedIds, cached, fetched, showLoading = false)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = PurchasedUiState.Error(e.message ?: "Błąd ładowania")
            }
        }
    }

    private suspend fun persist(cap: Cap, extras: CapExtras, alreadyBaselined: Boolean) {
        runCatching {
            if (cap.imageUrl.isBlank()) capCacheRepository.markImageUnavailable(cap.id)
            else capCacheRepository.upsertFull(cap.id, cap.country, cap.imageUrl)
        }
        // Tylko pierwszy zapis (baseline). Nadpisanie już zapisanych wartości zagłuszyłoby
        // rozjazd, który weryfikacja miałaby jeszcze pokazać użytkownikowi.
        if (!alreadyBaselined) runCatching { capCacheRepository.setExtras(cap.id, extras) }
    }

    private fun publish(
        ids: Set<Long>,
        cached: Map<Long, CachedCap>,
        fetched: Map<Long, Cap>,
        showLoading: Boolean
    ) {
        // Pobrane z sieci mają pierwszeństwo; reszta idzie z cache.
        val caps = ids.mapNotNull { id -> fetched[id] ?: cached[id]?.toFallbackCap() }
        _uiState.value = when {
            caps.isEmpty() && showLoading -> PurchasedUiState.Loading
            caps.isEmpty() -> PurchasedUiState.Error("Nie udało się pobrać zakupionych kapsli")
            else -> PurchasedUiState.Success(
                caps = caps,
                total = ids.size,
                unavailable = ids.size - caps.size,
                producers = producersFor(caps, cached)
            )
        }
    }

    /** Wybrany ręcznie producent (kapsle „Multiple countries") wygrywa z listą z katalogu. */
    private fun producersFor(caps: List<Cap>, cached: Map<Long, CachedCap>): Map<Long, String> =
        caps.mapNotNull { cap ->
            val c = cached[cap.id]
            val producer = c?.producer?.takeIf { it.isNotBlank() }
                ?: fetchedProducers[cap.id]?.takeIf { it.isNotBlank() }
                ?: c?.producers?.takeIf { it.isNotBlank() }
            producer?.let { cap.id to it }
        }.toMap()

    private fun CachedCap.toFallbackCap() = Cap(
        id = capId,
        description = name,
        country = country.ifBlank { "Nieznany kraj" },
        product = name,
        liner = "",
        purpose = "",
        imageUrl = imageUrl,
        isInCollection = true
    )

    /**
     * Serwer crowncaps ucina 429 po 60 zapytaniach na minutę, a limit jest wspólny z weryfikacją
     * kolekcji i szczegółami kapsla — dlatego pobieramy po kolei, przez [CatalogRateLimiter].
     * Równoległa wersja (15 naraz) zjadała limit i większość żądań kończyła się 429.
     * Każdy pobrany kapsel trafia od razu do [onFetched], więc lista uzupełnia się na bieżąco.
     */
    private suspend fun fetchSequentially(ids: Set<Long>, onFetched: suspend (Cap, CapExtras) -> Unit) {
        for (id in ids) {
            rateLimiter.acquire()
            val fetched = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                runCatching { capsRepository.getById(id).let { it.toCap() to it.toExtras() } }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            }
            if (fetched != null) onFetched(fetched.first, fetched.second)
        }
    }

    private companion object {
        const val RETRY_ROUNDS = 1

        /**
         * Budżet na jedno żądanie. Musi zmieścić bramkę Cloudflare: `ChallengeInterceptor`
         * blokuje wątek na czas rozwiązywania challengu, a te przychodzą seriami po ~3-4 s
         * (do trzech prób). Poprzednie 6 s odmierzało czas razem z tym oczekiwaniem, więc
         * dłuższa seria ubijała wszystkie żądania naraz i zakładka wychodziła pusta.
         * Realna awaria sieci wraca wcześniej — na własnych timeoutach OkHttpa.
         */
        const val REQUEST_TIMEOUT_MS = 30_000L
    }
}
