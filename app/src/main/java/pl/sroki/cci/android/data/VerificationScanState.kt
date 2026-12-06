package pl.sroki.cci.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stan przebiegu „Zweryfikuj całość".
 *
 * @param done kapsle sprawdzone w tym przebiegu, także w poprzednich podejściach (wznowienie)
 * @param failed kapsle, których nie udało się sprawdzić mimo ponowień — wrócą przy wznowieniu
 * @param finished przebieg się zakończył (także anulowaniem) i jest wynik do pokazania
 * @param aborted przerwany, bo katalog przestał odpowiadać (offline, błędy sieci)
 * @param challengeBlocked wstrzymany, bo Cloudflare zażądał testu, który wymaga aplikacji na ekranie
 */
data class ScanProgress(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val finished: Boolean = false,
    val cancelled: Boolean = false,
    val aborted: Boolean = false,
    val challengeBlocked: Boolean = false,
)

/**
 * Jedno źródło prawdy o skanie, współdzielone przez usługę w tle (zapisuje) i ekran weryfikacji
 * (czyta). Usługa żyje dłużej niż ekran, więc stan nie może mieszkać w ViewModelu.
 */
@Singleton
class VerificationScanState @Inject constructor() {

    private val _progress = MutableStateFlow(ScanProgress())
    val progress: StateFlow<ScanProgress> = _progress.asStateFlow()

    val isRunning: Boolean get() = _progress.value.running

    /** Start przebiegu; [done] > 0 przy wznowieniu. */
    fun begin(done: Int, total: Int) {
        _progress.value = ScanProgress(running = true, done = done, total = total)
    }

    fun update(done: Int, total: Int, failed: Int) {
        _progress.value = _progress.value.copy(running = true, done = done, total = total, failed = failed)
    }

    fun finish(outcome: SessionOutcome) {
        _progress.value = ScanProgress(
            running = false,
            done = outcome.done,
            total = outcome.total,
            failed = outcome.failed,
            finished = true,
            cancelled = outcome.cancelled,
            aborted = outcome.aborted,
            challengeBlocked = outcome.challengeBlocked
        )
    }

    /** Przebieg skończył się wyjątkiem — nie ma wiarygodnego wyniku, ale ekran musi odzyskać przycisk. */
    fun finishWithError() {
        _progress.value = _progress.value.copy(running = false, finished = true, aborted = true)
    }
}
