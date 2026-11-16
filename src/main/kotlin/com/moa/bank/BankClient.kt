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
data class BankAccount(
    @SerialName("account_id") val accountId: String,
    @SerialName("account_type") val accountType: String,
    @SerialName("account_name") val accountName: String,
    @SerialName("account_number") val accountNumber: String? = null,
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

    /** POST /oauth/token — must be FORM data, not JSON. */
    suspend fun login(username: String, password: String): BankToken =
        client.submitForm(
            url = "$baseUrl/oauth/token",
            formParameters = parameters {
                append("grant_type", "password")
                append("username", username)
                append("password", password)
                append("client_id", "budget-app")
            }
        ).body()

    /** GET /accounts */
    suspend fun accounts(token: String): List<BankAccount> =
        client.get("$baseUrl/accounts") { bearerAuth(token) }
            .body<DataList<BankAccount>>().data

    /** GET /accounts/{id}/transactions?startDate=...&endDate=... */
    suspend fun transactions(token: String, accountId: String, start: LocalDate, end: LocalDate): List<BankTransaction> =
        client.get("$baseUrl/accounts/$accountId/transactions") {
            bearerAuth(token)
            parameter("startDate", start.toString())
            parameter("endDate", end.toString())
        }.body<DataList<BankTransaction>>().data
}
