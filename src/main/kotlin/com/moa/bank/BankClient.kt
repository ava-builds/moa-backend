package com.moa.bank

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

// ---- Shapes of the bank server's JSON (from Hani's API docs) ----

@Serializable
data class BankToken(
    @SerialName("access_token") val accessToken: String,
    @SerialName("token_type") val tokenType: String = "Bearer",
    @SerialName("expires_in") val expiresIn: Long = 0,
)

@Serializable
data class Bank(
    @SerialName("bank_code") val code: String,      // "088" - keep it a string (for leading zeros)
    @SerialName("bank_name") val name: String,      // "신한은행"
    @SerialName("bank_name_en") val nameEn: String, // "Shinhan Bank"
)

@Serializable
data class BankAccount(
    @SerialName("account_id") val accountId: String,
    @SerialName("bank_code") val bankCode: String,
    @SerialName("account_type") val accountType: String, // "bank_account" or "card"
    @SerialName("account_name") val accountName: String,
    @SerialName("account_number") val accountNumber: String = "", // always ends in 4 digits; cards are masked
    @SerialName("holder_name") val holderName: String = "",
    val balance: Long? = null, // cards have null balance
)

@Serializable
data class BankTransaction(
    @SerialName("transaction_id") val transactionId: String,
    @SerialName("account_id") val accountId: String,
    @SerialName("merchant_name") val merchantName: String,
    val amount: Long,
    val type: String,        // "debit" = money going out
    val status: String,      // "approved"
    @SerialName("approved_at") val approvedAt: String, // "2026-10-28T00:00:00.000+09:00"
)

@Serializable
data class DataList<T>(val data: List<T>)

/** Talks to the MOA Bank mock server that Hani built. */
class BankClient(private val baseUrl: String) {

    private val client = HttpClient(CIO) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        // Render free servers sleep; the first request can take ~1 minute.
        install(HttpTimeout) { requestTimeoutMillis = 90_000 }
        expectSuccess = true // throw an error on 4xx / 5xx
    }

    private var banksCache: List<Bank>? = null

    /** GET /banks - the list rarely changes, so we ask once and keep it. */
    suspend fun banks(): List<Bank> =
        banksCache ?: client.get("$baseUrl/banks").body<DataList<Bank>>().data.also { banksCache = it }

    /** POST /oauth/token - one login = one account at one bank = one token. */
    suspend fun login(bankCode: String, username: String, password: String): BankToken =
        client.submitForm(
            url = "$baseUrl/oauth/token",
            formParameters = parameters {
                append("grant_type", "password")
                append("bank_code", bankCode)
                append("username", username)
                append("password", password)
                append("client_id", "budget-app")
            }
        ).body()

    /** GET /accounts - the token's one account (as a list with one item). */
    suspend fun accounts(token: String): List<BankAccount> =
        client.get("$baseUrl/accounts") { bearerAuth(token) }
            .body<DataList<BankAccount>>().data

    /** GET /accounts/{id}/transactions?startDate=...&endDate=... (both days included) */
    suspend fun transactions(token: String, accountId: String, start: LocalDate, end: LocalDate): List<BankTransaction> =
        client.get("$baseUrl/accounts/$accountId/transactions") {
            bearerAuth(token)
            parameter("startDate", start.toString())
            parameter("endDate", end.toString())
        }.body<DataList<BankTransaction>>().data
}
