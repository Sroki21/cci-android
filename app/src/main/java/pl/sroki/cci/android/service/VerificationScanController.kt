package pl.sroki.cci.android.service

import android.content.Context
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Uruchamia i zatrzymuje [VerificationService]. Cienka warstwa, żeby ViewModel nie operował na
 * `Intent`ach i dał się testować z atrapą.
 */
@Singleton
class VerificationScanController @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /** [resume] = kontynuuj przerwany przebieg; false = zacznij od nowa (cała kolekcja). */
    fun start(resume: Boolean) {
        ContextCompat.startForegroundService(context, VerificationService.startIntent(context, resume))
    }

    fun cancel() {
        context.startService(VerificationService.cancelIntent(context))
    }
}
