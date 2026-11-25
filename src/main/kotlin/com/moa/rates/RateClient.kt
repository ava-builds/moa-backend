package com.moa.rates

import com.moa.routes.ApiException
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

/**
 * Real exchange rates from Frankfurter (https://frankfurter.dev): free, no API key, open source.
 * Rates come from official sources (central banks, the ECB, ...) - publish once or a few times a day.
 * Download them at most once an hour and keep them in memory. If a download fails, we keep using the last rates we got.
 */
class RateClient(
    private val now: () -> Long = System::currentTimeMillis,
    private val download: suspend () -> RateTable = ::downloadRates,
) {
    private val log = LoggerFactory.getLogger(RateClient::class.java)
    private val lock = Mutex() // many requests at once -> still one download
    private var last: RateTable? = null
    private var nextDownloadAt = 0L

    suspend fun latest(): RateTable = lock.withLock {
        val cached = last
        if (cached != null && now() < nextDownloadAt) return@withLock cached
        try {
            download().also {
                last = it
                nextDownloadAt = now() + REFRESH_MINUTES * 60_000
            }
        } catch (e: Exception) {
            if (cached == null) {
                log.warn("Exchange rate download failed: ${e.message}")
                throw ApiException(HttpStatusCode.ServiceUnavailable, "Exchange rates are not available right now. Try again later")
            }
            log.warn("Exchange rate download failed, still using the last rates: ${e.message}")
            nextDownloadAt = now() + RETRY_MINUTES * 60_000 // don't make every request wait for a broken server
            cached
        }
    }

    companion object {
        const val REFRESH_MINUTES = 60L
        const val RETRY_MINUTES = 5L
    }
}

private const val FRANKFURTER = "https://api.frankfurter.dev/v2"

private val http by lazy {
    HttpClient(CIO) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        install(HttpTimeout) { requestTimeoutMillis = 30_000 }
        expectSuccess = true // throw an error on 4xx / 5xx
    }
}

/** Every rate for 1 KRW with each source's own rate, plus currency and source names. Fetched at the same time. */
private suspend fun downloadRates(): RateTable = coroutineScope {
    val rates = async {
        http.get("$FRANKFURTER/rates") {
            parameter("base", BASE_CURRENCY)
            parameter("expand", "providers")
        }.body<List<FrankfurterRate>>()
    }
    val currencies = async { http.get("$FRANKFURTER/currencies").body<List<FrankfurterCurrency>>() }
    val providers = async { http.get("$FRANKFURTER/providers").body<List<FrankfurterProvider>>() }
    buildRateTable(rates.await(), currencies.await(), providers.await())
}
