package pl.sroki.cci.android.data.datasource.remote

import okhttp3.Interceptor
import okhttp3.Response
import pl.sroki.cci.android.data.CatalogRateLimiter

/**
 * Podsłuchuje 429 na zapytaniach o kapsle i wstrzymuje wspólny [CatalogRateLimiter].
 *
 * Limit 60/min jest wspólny dla całej aplikacji. Gdy 429 dostanie ekran szczegółów, a nie skan,
 * skan musi o tym wiedzieć — inaczej dalej wysyłałby zapytania w pauzę i przedłużał blokadę.
 * Odpowiedzi nie zmienia; ponawianie to sprawa wołającego.
 */
class RateLimitInterceptor(private val limiter: CatalogRateLimiter) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (response.code == 429 && chain.request().url.encodedPath.startsWith(CAPS_PATH)) {
            val retryAfter = response.header("Retry-After")?.toLongOrNull()
                ?: CatalogRateLimiter.DEFAULT_PAUSE_SECONDS
            limiter.pauseFor(retryAfter)
        }
        return response
    }

    private companion object {
        const val CAPS_PATH = "/api/v1/caps"
    }
}
