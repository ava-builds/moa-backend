package com.moa.rates

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Money is always sent from KRW. */
const val BASE_CURRENCY = "KRW"

// ---- Shapes of Frankfurter's JSON (https://frankfurter.dev) ----

/** GET /v2/rates?base=KRW&expand=providers: one currency. */
@Serializable
data class FrankfurterRate(
    val date: String, // "2026-11-24"
    val quote: String, // "IDR"
    val rate: Double, // 1 KRW = xxx IDR (example)
    val providers: List<FrankfurterSourceRate> = emptyList(),
)

@Serializable
data class FrankfurterSourceRate(
    val key: String, // "BI"
    val date: String,
    val rate: Double,
    val excluded: Boolean = false, // Frankfurter left it out of the blend: an outlier
)

/** GET /v2/currencies */
@Serializable
data class FrankfurterCurrency(
    @SerialName("iso_code") val code: String,
    val name: String, // "Indonesian Rupiah"
    val type: String, // "currency", "crypto" or "metal"
)

/** GET /v2/providers: the official sources (central banks, the ECB, ...). */
@Serializable
data class FrankfurterProvider(val key: String, val name: String) // "BI", "Bank Indonesia"

// ---- Our rate table ----

/** One currency rate for 1 KRW. */
data class SourceRate(val providerCode: String, val rate: Double, val date: String)

/** 1 KRW = [rate] of one currency. */
data class CurrencyRate(
    val code: String, // "IDR"
    val name: String, // "Indonesian Rupiah"
    val rate: Double, // Frankfurter's blend of the sources' rates
    val date: String, // "2026-11-24"
    val providers: List<SourceRate>,
)

data class RateTable(
    val currencies: Map<String, CurrencyRate>, // "IDR" -> its rate
    val providers: Map<String, String>, // provider code -> name: "BI" -> "Bank Indonesia"
)

/**
 * Frankfurter's answers -> the table of the currency rates
 */
fun buildRateTable(
    rates: List<FrankfurterRate>,
    currencies: List<FrankfurterCurrency>,
    providers: List<FrankfurterProvider>,
): RateTable {
    val names = currencies.filter { it.type == "currency" }.associate { it.code to it.name }
    val table = rates
        .filter { it.quote != BASE_CURRENCY && it.quote in names && it.rate > 0 }
        .associate { r ->
            val sources = r.providers.filter { !it.excluded && it.rate > 0 }.map { SourceRate(it.key, it.rate, it.date) }
            r.quote to CurrencyRate(r.quote, names.getValue(r.quote), r.rate, r.date, sources)
        }
    val used = table.values.flatMap { c -> c.providers.map { it.providerCode } }.toSet()
    return RateTable(table, providers.filter { it.key in used }.associate { it.key to it.name })
}
