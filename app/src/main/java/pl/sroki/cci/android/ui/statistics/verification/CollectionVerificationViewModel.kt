package pl.sroki.cci.android.ui.statistics.verification

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.sentry.Sentry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.sroki.cci.android.data.CapCacheRepository
import pl.sroki.cci.android.data.CapPositionRepository
import pl.sroki.cci.android.data.CapsRepository
import pl.sroki.cci.android.data.CatalogRateLimiter
import pl.sroki.cci.android.data.CollectionVerifier
import pl.sroki.cci.android.data.ScanProgress
import pl.sroki.cci.android.data.VerificationPrefs
import pl.sroki.cci.android.data.VerificationScanState
import pl.sroki.cci.android.model.toExtras
import pl.sroki.cci.android.model.toSnapshot
import pl.sroki.cci.android.model.binder.CachedCap
import pl.sroki.cci.android.service.VerificationScanController
import javax.inject.Inject
import pl.sroki.cci.android.model.binder.CatalogStatus

/** Niedokończony przebieg, który można wznowić: [done] z [total] kapsli już sprawdzonych. */
data class ResumeInfo(val done: Int, val total: Int)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CollectionVerificationViewModel @Inject constructor(
    private val capsRepository: CapsRepository,
    private val capCacheRepository: CapCacheRepository,
    private val capPositionRepository: CapPositionRepository,
    private val scanState: VerificationScanState,
    private val scanController: VerificationScanController,
    private val prefs: VerificationPrefs,
    private val rateLimiter: CatalogRateLimiter,
    private val collectionVerifier: CollectionVerifier,
) : ViewModel() {

    val flaggedCaps: StateFlow<List<CachedCap>> = capCacheRepository.flaggedCapsFlow()
        // WhileSubscribed: Flow chodzi po dwóch tabelach i przelicza się po każdej zmianie,
        // więc nie ma powodu trzymać go przy życiu, gdy ekranu nie widać.
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Stan przebiegu prowadzonego przez usługę w tle; ekran tylko go czyta. */
    val scan: StateFlow<ScanProgress> = scanState.progress

    /**
     * Ile sekund jeszcze trwa pauza po 429 (0 = brak). Odświeżane co sekundę tylko wtedy, gdy
     * przebieg trwa, żeby ekran mógł napisać „czekam na limit serwera".
     */
    val waitSeconds: StateFlow<Int> = scanState.progress
        .map { it.running }
        .distinctUntilChanged()
        .flatMapLatest { running ->
            if (!running) flowOf(0) else flow {
                while (true) {
                    val left = rateLimiter.pausedUntil.value - System.currentTimeMillis()
                    emit(((left + 999) / 1000).toInt().coerceAtLeast(0))
                    delay(1_000)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _resume = MutableStateFlow<ResumeInfo?>(null)

    /** Niedokończony przebieg (po Anuluj, błędach albo zabiciu aplikacji); null = nie ma czego wznawiać. */
    val resume: StateFlow<ResumeInfo?> = _resume.asStateFlow()

    init {
        // Rozjazdy sprzed ignorowania hosta zdjęcia (sama zmiana CDN, to samo zdjęcie) znikają
        // od razu po wejściu na ekran, bez zapytań do sieci. Realne różnice zostają na liście.
        viewModelScope.launch {
            if (!scanState.isRunning) {
                runCatching { collectionVerifier.resolveCosmeticFlags() }.onFailure {
                    if (it is CancellationException) throw it
                    Log.w("CCI_VERIFY", "sprzątanie kosmetycznych rozjazdów nie powiodło się", it)
                }
            }
        }
        // Po każdym zakończeniu przebiegu (i na starcie) przeliczamy, czy jest co wznawiać.
        viewModelScope.launch {
            scanState.progress.map { it.running }.distinctUntilChanged().collect { running ->
                if (!running) refreshResume()
            }
        }
    }

    private suspend fun refreshResume() {
        val start = prefs.sessionStartedAt
        if (start <= 0L) {
            _resume.value = null
            return
        }
        val total = capCacheRepository.countPositionedCaps()
        val pending = capCacheRepository.countPendingForSession(start)
        _resume.value = if (pending in 1..total) ResumeInfo(done = total - pending, total = total) else null
    }

    /**
     * [resume] = kontynuuj niedokończony przebieg; false = zacznij od nowa i sprawdź całą kolekcję.
     * Stan „trwa" ustawiamy synchronicznie, zanim ruszy usługa — dwa szybkie kliknięcia nie
     * mogą odpalić dwóch przebiegów (usługa dodatkowo pilnuje tego u siebie).
     */
    fun start(resume: Boolean) {
        if (scanState.isRunning) return
        scanState.begin(done = 0, total = 0)
        runCatching { scanController.start(resume) }.onFailure {
            Log.w("CCI_VERIFY", "nie udało się uruchomić usługi weryfikacji", it)
            Sentry.captureException(it)
            scanState.finishWithError()
        }
    }

    fun cancelScan() = scanController.cancel()

    /** Zachowaj mój snapshot — oznacz rozjazd jako rozstrzygnięty. */
    fun keep(capId: Long) {
        viewModelScope.launch {
            capCacheRepository.markVerified(capId, CatalogStatus.OK, System.currentTimeMillis())
        }
    }

    /**
     * Zaakceptuj świeże dane z katalogu — nadpisz snapshot (Room + Firestore). Najpierw bierzemy
     * wartości zapamiętane przy skanie, czyli dokładnie to, co użytkownik widzi na liście, i nie
     * pytamy serwera (pod limitem 60/min takie zapytanie kończyło się 429). Dopiero rozjazd bez
     * zapamiętanych wartości (sprzed migracji) pobiera aktualny stan katalogu.
     */
    fun acceptNew(capId: Long) {
        viewModelScope.launch {
            try {
                if (capCacheRepository.acceptFresh(capId, System.currentTimeMillis())) {
                    capCacheRepository.getOne(capId)?.let { row ->
                        val s = pl.sroki.cci.android.data.model.CapSnapshot(
                            name = row.name, country = row.country, imageUrl = row.imageUrl,
                            createdAt = row.createdAt, createdById = row.createdById,
                            updatedAt = row.updatedAt
                        )
                        runCatching { capPositionRepository.updateSnapshot(capId, s) }.onFailure {
                            Log.w("CCI_SYNC", "nowy snapshot kapsla $capId nie trafił do Firestore", it)
                            Sentry.captureException(it)
                        }
                    }
                    return@launch
                }
                val cap = capsRepository.getById(capId)
                var s = cap.toSnapshot()
                // Kapsel z ręcznie wybranym producentem: surowy cap.country to placeholder
                // "-Multiple countries", więc snapshot dostaje kraj wybranego producenta
                // (tak samo jak w CapDetailViewModel.getCap).
                val producerId = capCacheRepository.getOne(capId)?.selectedProducerId
                val producer = producerId?.let { id -> cap.producers.firstOrNull { it.id == id } }
                if (producer != null) s = s.copy(country = producer.country.name)
                capCacheRepository.upsertSnapshot(
                    capId, s.name, s.country, s.imageUrl, s.createdAt, s.createdById, s.updatedAt
                )
                // Rok/producenci/info też są „przed" — bez tego ta sama zmiana wracałaby przy skanie.
                capCacheRepository.setExtras(capId, cap.toExtras())
                capCacheRepository.markVerified(capId, CatalogStatus.OK, System.currentTimeMillis())
                runCatching { capPositionRepository.updateSnapshot(capId, s) }.onFailure {
                    Log.w("CCI_SYNC", "nowy snapshot kapsla $capId nie trafił do Firestore", it)
                    Sentry.captureException(it)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Bez sieci wiersz zostaje na liście — jak przy nieudanym odpięciu.
                Log.w("CCI_SYNC", "nie udało się zaakceptować kapsla $capId", e)
                Sentry.captureException(e)
            }
        }
    }

    /** Odepnij kapsel z klasera — zostaje w kolekcji, wraca na listę Zakupione. */
    fun unlink(capId: Long) {
        viewModelScope.launch {
            runCatching {
                capPositionRepository.unassignToPurchased(capId)
                // Rozjazd rozstrzygnięty odpięciem — bez tego status zostaje w Roomie i wraca
                // w szczegółach kapsla jako baner, który nie ma już czego odpiąć.
                capCacheRepository.markVerified(capId, CatalogStatus.OK, System.currentTimeMillis())
            }.onFailure {
                // Bez tego nieudane odpięcie (np. brak sieci) wyglądało jak brak reakcji:
                // wiersz zostawał na liście, a użytkownik nie wiedział dlaczego.
                Log.w("CCI_SYNC", "nie udało się odpiąć kapsla $capId", it)
                Sentry.captureException(it)
            }
        }
    }
}
