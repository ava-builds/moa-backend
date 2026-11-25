package com.moa.rates

import com.moa.routes.ApiException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Run with:  ./gradlew test */
class RatesTest {

    // ---- Frankfurter's answers -> our table ----

    private val currencies = listOf(
        FrankfurterCurrency("IDR", "Indonesian Rupiah", "currency"),
        FrankfurterCurrency("KRW", "South Korean Won", "currency"),
        FrankfurterCurrency("BTC", "Bitcoin", "crypto"),
        FrankfurterCurrency("XAU", "Gold", "metal"),
    )
    private val providers = listOf(
        FrankfurterProvider("BI", "Bank Indonesia"),
        FrankfurterProvider("ECB", "European Central Bank"),
        FrankfurterProvider("CBM", "Central Bank of Myanmar"),
        FrankfurterProvider("BBK", "Deutsche Bundesbank"), // has no KRW rate
    )
    private val rates = listOf(
        FrankfurterRate(
            "2026-11-24", "IDR", 13.5721,
            listOf(
                FrankfurterSourceRate("BI", "2026-11-24", 13.5634),
                FrankfurterSourceRate("ECB", "2026-11-23", 13.5626),
                FrankfurterSourceRate("CBM", "2026-11-20", 0.13592, excluded = true), // per 100 IDR
            ),
        ),
        FrankfurterRate("2026-11-24", "KRW", 1.0),
        FrankfurterRate("2026-11-23", "BTC", 0.0000000075),
        FrankfurterRate("2026-11-23", "XAU", 0.00000017),
    )
    private val table = buildRateTable(rates, currencies, providers)

    @Test fun `keeps the rate, name, date and each source's own rate`() {
        val idr = table.currencies.getValue("IDR")
        assertEquals(13.5721, idr.rate)
        assertEquals("Indonesian Rupiah", idr.name)
        assertEquals("2026-11-24", idr.date)
        assertEquals(listOf(SourceRate("BI", 13.5634, "2026-11-24"), SourceRate("ECB", 13.5626, "2026-11-23")), idr.providers)
    }

    @Test fun `only real currencies, not KRW itself, crypto or metals`() =
        assertEquals(setOf("IDR"), table.currencies.keys)

    @Test fun `sources Frankfurter marked as outliers are left out`() =
        assertTrue(table.currencies.getValue("IDR").providers.none { it.providerCode == "CBM" })

    @Test fun `provider names only for sources that have a KRW rate`() =
        assertEquals(mapOf("BI" to "Bank Indonesia", "ECB" to "European Central Bank"), table.providers)

    @Test fun `reads Frankfurter's JSON`() {
        val json = Json { ignoreUnknownKeys = true }
        val rate = json.decodeFromString<List<FrankfurterRate>>(
            """[{"date":"2026-11-24","base":"KRW","quote":"IDR","rate":13.5721,"providers":[
                {"key":"BI","date":"2026-11-24","rate":13.5634},
                {"key":"CBM","date":"2026-11-20","rate":0.13592,"excluded":true}]}]"""
        ).single()
        assertEquals(listOf(false, true), rate.providers.map { it.excluded })
        assertEquals(
            FrankfurterCurrency("IDR", "Indonesian Rupiah", "currency"),
            json.decodeFromString<List<FrankfurterCurrency>>(
                """[{"iso_code":"IDR","iso_numeric":"360","name":"Indonesian Rupiah","symbol":"Rp","type":"currency"}]"""
            ).single(),
        )
        assertEquals(
            FrankfurterProvider("BI", "Bank Indonesia"),
            json.decodeFromString<List<FrankfurterProvider>>(
                """[{"key":"BI","name":"Bank Indonesia","country_code":"ID","rate_type":"reference rate","currencies":["IDR"]}]"""
            ).single(),
        )
    }

    // ---- RateClient: keeps the rates, survives a broken rate server ----

    private var time = 0L
    private var downloads = 0
    private var failing = false
    private val client = RateClient({ time }) {
        downloads++
        if (failing) error("rate server is down")
        val idr = CurrencyRate("IDR", "Indonesian Rupiah", 13.5, date = "download $downloads", providers = emptyList())
        RateTable(mapOf("IDR" to idr), emptyMap())
    }

    private suspend fun latestDownload() = client.latest().currencies.getValue("IDR").date

    @Test fun `downloads at most once an hour`() = runBlocking {
        client.latest()
        client.latest()
        assertEquals(1, downloads)
        time += RateClient.REFRESH_MINUTES * 60_000
        client.latest()
        assertEquals(2, downloads)
    }

    @Test fun `keeps the old rates when a download fails, and retries a bit later`() = runBlocking {
        client.latest()
        time += RateClient.REFRESH_MINUTES * 60_000
        failing = true
        assertEquals("download 1", latestDownload())
        assertEquals("download 1", latestDownload()) // no new try right away
        assertEquals(2, downloads)
        time += RateClient.RETRY_MINUTES * 60_000
        failing = false
        assertEquals("download 3", latestDownload())
    }

    @Test fun `no rates yet and the download fails is a 503`() = runBlocking {
        failing = true
        val e = assertFailsWith<ApiException> { client.latest() }
        assertEquals(HttpStatusCode.ServiceUnavailable, e.status)
    }
}
