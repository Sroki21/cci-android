package pl.sroki.cci.android.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Trwały stan przebiegu „Zweryfikuj całość". Pozwala wznowić przerwany przebieg (Anuluj,
 * zabicie aplikacji, restart telefonu) zamiast zaczynać od zera.
 */
@Singleton
class VerificationPrefs @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("collection_verification", Context.MODE_PRIVATE)

    /**
     * Moment rozpoczęcia ostatniego przebiegu (ms od epoki), 0 = brak. Kapsel jest „zrobiony"
     * w tym przebiegu, gdy ma datę weryfikacji nowszą niż ta wartość — nie trzeba więc osobno
     * pamiętać, które kapsle już przeszły.
     */
    var sessionStartedAt: Long
        get() = prefs.getLong(KEY_SESSION_STARTED_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_SESSION_STARTED_AT, value) }

    private companion object {
        const val KEY_SESSION_STARTED_AT = "session_started_at"
    }
}
