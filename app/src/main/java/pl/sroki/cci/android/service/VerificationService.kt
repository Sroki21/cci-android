package pl.sroki.cci.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import pl.sroki.cci.android.MainActivity
import pl.sroki.cci.android.data.CollectionVerifier
import pl.sroki.cci.android.data.SessionOutcome
import pl.sroki.cci.android.data.VerificationPrefs
import pl.sroki.cci.android.data.VerificationScanState
import javax.inject.Inject

/**
 * Przebieg „Zweryfikuj całość" w tle, jako usługa pierwszoplanowa z powiadomieniem.
 *
 * Pełny przebieg przy limicie crowncaps (60 zapytań/min) trwa ponad godzinę, więc nie może
 * zależeć od otwartego ekranu ani od ViewModelu. Stan trafia do [VerificationScanState], który
 * czyta ekran weryfikacji; tu żyje tylko pętla skanu i powiadomienie.
 *
 * Przebieg wznawia się z bazy (patrz [VerificationPrefs.sessionStartedAt]), więc zabicie procesu
 * nie kasuje postępu — dlatego [START_NOT_STICKY]: system nie ma wskrzeszać usługi sam.
 */
@AndroidEntryPoint
class VerificationService : Service() {

    @Inject lateinit var verifier: CollectionVerifier
    @Inject lateinit var scanState: VerificationScanState
    @Inject lateinit var prefs: VerificationPrefs

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> if (job?.isActive == true) job?.cancel() else stopSelf()
            else -> startScan(resume = intent?.getBooleanExtra(EXTRA_RESUME, false) == true)
        }
        return START_NOT_STICKY
    }

    private fun startScan(resume: Boolean) {
        if (job?.isActive == true) return
        createChannel()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, progressNotification(0, 0),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        acquireWakeLock()
        scanState.begin(done = 0, total = 0)
        job = scope.launch {
            val sessionStart = if (resume && prefs.sessionStartedAt > 0L) {
                prefs.sessionStartedAt
            } else {
                System.currentTimeMillis().also { prefs.sessionStartedAt = it }
            }
            var lastNotifiedAt = 0L
            val outcome: SessionOutcome? = try {
                verifier.runSession(
                    sessionStart,
                    onProgress = { done, total, failed ->
                        scanState.update(done, total, failed)
                        // Powiadomienie odświeżane rzadziej niż postęp — system i tak
                        // ogranicza częstotliwość, a zapytania idą co ~1,1 s.
                        val now = System.currentTimeMillis()
                        if (now - lastNotifiedAt >= NOTIFICATION_INTERVAL_MS) {
                            lastNotifiedAt = now
                            notificationManager().notify(NOTIFICATION_ID, progressNotification(done, total))
                        }
                    }
                )
            } catch (e: CancellationException) {
                // Anulowanie przerywa nawet oczekiwanie na limit (delay), więc „Anuluj" działa
                // od razu, a nie dopiero po pauzie z `retry-after`.
                val p = scanState.progress.value
                scanState.finish(SessionOutcome(p.total, p.done, p.failed, cancelled = true))
                null
            } catch (e: Exception) {
                Log.w(TAG, "przebieg weryfikacji zakończył się wyjątkiem", e)
                scanState.finishWithError()
                null
            }
            outcome?.let {
                // Rozjazdy bez realnej różnicy (np. sama zmiana hosta zdjęcia) nie mają trafić do
                // decyzji użytkownika — porządkujemy je przed pokazaniem wyniku.
                runCatching { verifier.resolveCosmeticFlags() }
                scanState.finish(it)
                // Cała kolekcja sprawdzona — nie ma czego wznawiać. Bez tego kapsel dodany do
                // klasera po przebiegu wyglądałby jak niedokończona praca.
                if (it.complete) prefs.sessionStartedAt = 0L
            }
            finishService(scanState.progress.value)
        }
    }

    private fun finishService(result: pl.sroki.cci.android.data.ScanProgress) {
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notificationManager().notify(RESULT_NOTIFICATION_ID, resultNotification(result))
        stopSelf()
    }

    private fun progressNotification(done: Int, total: Int): Notification =
        baseNotification()
            .setContentText(if (total > 0) "Sprawdzono $done z $total" else "Przygotowanie…")
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .addAction(0, "Anuluj", cancelPendingIntent())
            .build()

    private fun resultNotification(p: pl.sroki.cci.android.data.ScanProgress): Notification {
        val needsAction = p.challengeBlocked || p.aborted
        val text = when {
            p.challengeBlocked ->
                "Cloudflare wymaga potwierdzenia — otwórz aplikację i kliknij Wznów. " +
                    "Sprawdzono ${p.done} z ${p.total}"
            p.cancelled -> "Anulowano: sprawdzono ${p.done} z ${p.total}"
            p.aborted -> "Przerwano — katalog nie odpowiada. Sprawdzono ${p.done} z ${p.total}"
            p.failed > 0 -> "Sprawdzono ${p.done} z ${p.total}, niesprawdzone: ${p.failed}"
            else -> "Sprawdzono całą kolekcję (${p.total})"
        }
        // Wynik wymagający reakcji idzie kanałem o wysokim priorytecie (wyskakuje na ekranie) —
        // wcześniej postój z powodu Cloudflare był cichy i trwał, aż ktoś zajrzał do telefonu.
        return baseNotification(if (needsAction) ATTENTION_CHANNEL_ID else CHANNEL_ID)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (needsAction) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
    }

    private fun baseNotification(channelId: String = CHANNEL_ID): NotificationCompat.Builder =
        NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Weryfikacja kolekcji")
            .setOnlyAlertOnce(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )

    private fun cancelPendingIntent(): PendingIntent =
        PendingIntent.getService(
            this, 1, cancelIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun createChannel() {
        notificationManager().createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Weryfikacja kolekcji", NotificationManager.IMPORTANCE_LOW)
        )
        notificationManager().createNotificationChannel(
            NotificationChannel(
                ATTENTION_CHANNEL_ID, "Weryfikacja wymaga uwagi", NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    private fun notificationManager() = getSystemService(NotificationManager::class.java)

    // Bez blokady procesor zasypia przy zgaszonym ekranie i przebieg staje w pół drogi.
    // Limit czasu na wypadek błędu, który zostawiłby ją zajętą.
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cci:verification")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CCI_VERIFY"
        private const val CHANNEL_ID = "verification"
        private const val ATTENTION_CHANNEL_ID = "verification_attention"
        private const val NOTIFICATION_ID = 1001
        private const val RESULT_NOTIFICATION_ID = 1002
        private const val NOTIFICATION_INTERVAL_MS = 2_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1_000L
        private const val ACTION_CANCEL = "pl.sroki.cci.android.action.CANCEL_VERIFICATION"
        private const val EXTRA_RESUME = "resume"

        fun startIntent(context: Context, resume: Boolean): Intent =
            Intent(context, VerificationService::class.java).putExtra(EXTRA_RESUME, resume)

        fun cancelIntent(context: Context): Intent =
            Intent(context, VerificationService::class.java).setAction(ACTION_CANCEL)
    }
}
