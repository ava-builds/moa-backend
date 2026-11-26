package com.moa.routes

import com.moa.auth.AuthClient
import com.moa.auth.MIN_PASSWORD_LENGTH
import com.moa.auth.isValidEmail
import com.moa.bank.BankClient
import com.moa.data.MoaRepository
import com.moa.engine.BudgetChecker
import com.moa.engine.Categorizer
import com.moa.engine.ConnectedAccount
import com.moa.engine.MonthlySummary
import com.moa.engine.SummaryCalculator
import com.moa.engine.currentMonth
import com.moa.engine.PocketEngine
import com.moa.engine.SyncService
import com.moa.rates.BASE_CURRENCY
import com.moa.rates.CurrencyRate
import com.moa.rates.RateClient
import com.moa.rates.RateTable
import io.ktor.client.plugins.ClientRequestException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.UserIdPrincipal
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable

// ---------- errors ----------

class ApiException(val status: HttpStatusCode, message: String) : RuntimeException(message)

@Serializable
data class ErrorResponse(val error: String)

// ---------- request / response bodies (the API contract for the frontend) ----------

// Defaults so a missing field gets a clear 400 message from our checks below.
@Serializable data class SignUpRequest(val name: String = "", val email: String = "", val password: String = "")
@Serializable data class LoginRequest(val email: String = "", val password: String = "")
@Serializable data class ForgotPasswordRequest(val email: String = "")
@Serializable data class ResetPasswordRequest(val email: String = "", val code: String = "", val newPassword: String = "")
@Serializable data class RefreshRequest(val refreshToken: String = "")
@Serializable data class LogoutRequest(val fcmToken: String = "")

@Serializable data class UserDto(val uid: String, val name: String, val email: String)

@Serializable
data class AuthResponse(
    val user: UserDto,
    val idToken: String, // send as "Authorization: Bearer <idToken>"
    val refreshToken: String, // keep it; trade it at /auth/refresh when the idToken expires
    val expiresIn: Long, // seconds until the idToken expires (3600)
)

@Serializable data class TokenResponse(val idToken: String, val refreshToken: String, val expiresIn: Long)

@Serializable data class ProfileSummary(val pockets: Int, val transactions: Int, val bankAccounts: Int)

@Serializable
data class ProfileResponse(
    val user: UserDto,
    val summary: ProfileSummary,
    val bankAccounts: List<BankAccountDto>, // same as GET /bank/accounts
)

@Serializable data class FcmTokenRequest(val token: String)
@Serializable data class BankConnectRequest(val bankCode: String = "", val username: String = "", val password: String = "")
@Serializable data class BankConnectResponse(val connected: Boolean, val account: BankAccountDto, val newTransactions: Int)

@Serializable data class BankDto(val code: String, val name: String, val nameEn: String)

@Serializable
data class BankAccountDto(
    val id: String, // same as Transaction.accountId
    val bankCode: String,
    val bankName: String, // "신한은행"
    val bankNameEn: String, // "Shinhan Bank"
    val type: String, // "bank_account" or "card"
    val name: String, // bank's product name: "Shinhan Savings"
    val accountNumber: String, // "110-123-456789" (card numbers are masked)
    val last4: String, // "6789" -> show "신한은행 6789"
    val needsReconnect: Boolean, // true -> ask the user to connect this account again
)
@Serializable data class SyncResponse(val newTransactions: Int)
@Serializable data class CreatePocketRequest(val name: String, val budget: Long = 0, val category: String = Categorizer.OTHERS)
@Serializable data class UpdatePocketRequest(val name: String? = null, val budget: Long? = null)
@Serializable data class MoveTransactionRequest(val pocketId: String)

@Serializable
data class PocketDto(
    val id: String,
    val name: String,
    val category: String,
    val budget: Long,
    val spent: Long,
    val percentUsed: Int,
    val month: String,
)

@Serializable
data class TransactionDto(
    val id: String,
    val accountId: String,
    val merchantName: String,
    val amount: Long,
    val type: String,
    val approvedAt: String,
    val pocketId: String?,
    val assignedBy: String, // USER_RULE | KEYWORD | FALLBACK | USER
)

private val ApplicationCall.uid: String
    get() = principal<UserIdPrincipal>()?.name
        ?: throw ApiException(HttpStatusCode.Unauthorized, "Not logged in")

@Serializable
data class PocketSummaryDto(
    val pocketId: String,
    val name: String,
    val spent: Long,
    val budget: Long,
    val percentOfBudget: Int,
    val percentOfTotal: Int,
)

@Serializable
data class MonthlySummaryDto(
    val month: String,
    val totalSpent: Long,
    val totalBudget: Long,
    val percentOfBudget: Int,
    val transactionCount: Int,
    val previousMonthTotal: Long,
    val changeFromPreviousMonth: Long,
    val topMerchant: String?,
    val pockets: List<PocketSummaryDto>,
)

@Serializable data class CurrencyDto(val code: String, val name: String) // "IDR", "Indonesian Rupiah"
@Serializable data class RateProviderDto(val code: String, val name: String) // "BI", "Bank Indonesia"
@Serializable data class ProviderRateDto(val providerCode: String, val rate: Double, val date: String)

@Serializable
data class ExchangeRateDto(
    val from: String, // always "KRW"
    val to: String, // "IDR"
    val rate: Double, // 1 KRW = xxx Currency
    val date: String, // "2026-11-24": the day of the rate
    val providers: List<ProviderRateDto>, // each official source's own rate for 1 KRW. Names: GET /rates/providers
)

private fun RateTable.rateFor(currency: String): CurrencyRate =
    currencies[currency] ?: throw ApiException(HttpStatusCode.NotFound, "No exchange rate for $currency")

private fun MonthlySummary.toDto() = MonthlySummaryDto(
    month, totalSpent, totalBudget, percentOfBudget, transactionCount,
    previousMonthTotal, changeFromPreviousMonth, topMerchant,
    pockets.map { PocketSummaryDto(it.pocketId, it.name, it.spent, it.budget, it.percentOfBudget, it.percentOfTotal) },
)

private fun com.moa.engine.Pocket.toDto() =
    PocketDto(id, name, category, budget, spent, BudgetChecker.percentUsed(spent, budget), month)

private fun ConnectedAccount.toDto() = BankAccountDto(
    id, bankCode, bankName, bankNameEn, accountType, accountName, accountNumber,
    last4 = accountNumber.filter { it.isDigit() }.takeLast(4),
    needsReconnect = needsReconnect,
)

fun Application.configureRoutes(
    repo: MoaRepository,
    bank: BankClient,
    engine: PocketEngine,
    sync: SyncService,
    auth: AuthClient,
    rates: RateClient,
) {
    routing {
        // No login needed — use this to check the server is awake.
        get("/health") { call.respond(mapOf("status" to "ok")) }

        // ---------- sign up / login (no token needed) ----------

        post("/auth/signup") {
            val body = call.receive<SignUpRequest>()
            val name = body.name.trim()
            val email = body.email.trim()
            if (name.isBlank()) throw ApiException(HttpStatusCode.BadRequest, "Name is required")
            if (!isValidEmail(email)) throw ApiException(HttpStatusCode.BadRequest, "Enter a valid email")
            if (body.password.length < MIN_PASSWORD_LENGTH) {
                throw ApiException(HttpStatusCode.BadRequest, "Password must be at least $MIN_PASSWORD_LENGTH characters")
            }
            call.respond(HttpStatusCode.Created, auth.signUp(name, email, body.password))
        }

        post("/auth/login") {
            val body = call.receive<LoginRequest>()
            if (body.email.isBlank() || body.password.isEmpty()) {
                throw ApiException(HttpStatusCode.BadRequest, "Email and password are required")
            }
            call.respond(auth.logIn(body.email.trim(), body.password))
        }

        // "Forgot password?" (mock): no email is sent, the 6-digit code is printed in the server log.
        // Always 204, even if the email has no account.
        post("/auth/forgot-password") {
            val email = call.receive<ForgotPasswordRequest>().email.trim()
            if (!isValidEmail(email)) throw ApiException(HttpStatusCode.BadRequest, "Enter a valid email")
            auth.requestPasswordReset(email)
            call.respond(HttpStatusCode.NoContent)
        }

        // Second step: the code from the server log + a new password. Then the user logs in again.
        post("/auth/reset-password") {
            val body = call.receive<ResetPasswordRequest>()
            val email = body.email.trim()
            if (!isValidEmail(email)) throw ApiException(HttpStatusCode.BadRequest, "Enter a valid email")
            if (body.code.isBlank()) throw ApiException(HttpStatusCode.BadRequest, "Code is required")
            if (body.newPassword.length < MIN_PASSWORD_LENGTH) {
                throw ApiException(HttpStatusCode.BadRequest, "Password must be at least $MIN_PASSWORD_LENGTH characters")
            }
            auth.resetPassword(email, body.code.trim(), body.newPassword)
            call.respond(HttpStatusCode.NoContent)
        }

        // The idToken lasts 1 hour. On a 401, the app calls this, then retries with the new idToken.
        post("/auth/refresh") {
            val body = call.receive<RefreshRequest>()
            if (body.refreshToken.isBlank()) throw ApiException(HttpStatusCode.BadRequest, "refreshToken is required")
            call.respond(auth.refresh(body.refreshToken))
        }

        authenticate("firebase") {

            // The logged-in user's name and email.
            get("/me") {
                call.respond(auth.getUser(call.uid))
            }

            // Profile page in one call: user, counts, connected banks. The parts are fetched at the same time.
            get("/me/profile") {
                val uid = call.uid
                val profile = coroutineScope {
                    val user = async { auth.getUser(uid) }
                    val pockets = async { repo.ensureDefaultPockets(uid).size } // same pockets as GET /pockets
                    val transactions = async { repo.countTransactions(uid) }
                    val accounts = async { repo.getBankAccounts(uid).map { it.toDto() } }
                    ProfileResponse(
                        user = user.await(),
                        summary = ProfileSummary(pockets.await(), transactions.await(), accounts.await().size),
                        bankAccounts = accounts.await(),
                    )
                }
                call.respond(profile)
            }

            // Sign out: stop budget pushes to this phone. The app then deletes its saved tokens.
            post("/auth/logout") {
                val body = call.receive<LogoutRequest>()
                if (body.fcmToken.isNotBlank()) repo.removeFcmToken(call.uid, body.fcmToken)
                call.respond(HttpStatusCode.NoContent)
            }

            // Save the phone's FCM token so we can send budget alerts.
            post("/me/fcm-token") {
                val body = call.receive<FcmTokenRequest>()
                repo.saveFcmToken(call.uid, body.token)
                call.respond(HttpStatusCode.NoContent)
            }

            // Bank picker on the Connect Bank screen, and bank code -> bank name.
            get("/banks") {
                call.respond(bank.banks().map { BankDto(it.code, it.name, it.nameEn) })
            }

            // "Connect Bank" screen: one login = one account (or card) at one bank.
            // Call it again to connect another account. Imports this month's payments of that account.
            post("/bank/connect") {
                val body = call.receive<BankConnectRequest>()
                if (body.bankCode.isBlank()) throw ApiException(HttpStatusCode.BadRequest, "Choose a bank")
                if (body.username.isBlank() || body.password.isEmpty()) {
                    throw ApiException(HttpStatusCode.BadRequest, "Username and password are required")
                }
                val token = try {
                    bank.login(body.bankCode, body.username.trim(), body.password)
                } catch (e: ClientRequestException) {
                    throw ApiException(HttpStatusCode.BadRequest, "Bank login failed: wrong ID or password")
                }
                val account = bank.accounts(token.accessToken).first()
                val bankInfo = bank.banks().find { it.code == account.bankCode }
                val connected = repo.saveBankAccount(call.uid, account, bankInfo, token.accessToken, token.expiresIn)
                repo.ensureDefaultPockets(call.uid)
                // notify = false: no push for every old payment of this month on the first import
                val added = sync.syncAccount(call.uid, connected, notify = false)
                call.respond(BankConnectResponse(connected = true, account = connected.toDto(), newTransactions = added))
            }

            // The user's connected accounts and cards.
            get("/bank/accounts") {
                call.respond(repo.getBankAccounts(call.uid).map { it.toDto() })
            }

            // Disconnect: we forget the account's bank token and stop syncing it.
            // Its payments stay in the transactions and pockets.
            delete("/bank/accounts/{id}") {
                repo.deleteBankAccount(call.uid, call.parameters["id"]!!)
                call.respond(HttpStatusCode.NoContent)
            }

            // Pull-to-refresh: get new payments from the bank right now.
            post("/sync") {
                call.respond(SyncResponse(sync.syncUser(call.uid)))
            }

            get("/pockets") {
                call.respond(repo.ensureDefaultPockets(call.uid).map { it.toDto() })
            }

            post("/pockets") {
                val body = call.receive<CreatePocketRequest>()
                if (body.name.isBlank()) throw ApiException(HttpStatusCode.BadRequest, "Name is required")
                if (body.budget < 0) throw ApiException(HttpStatusCode.BadRequest, "Budget must be 0 or more")
                val pocket = repo.createPocket(call.uid, body.name.trim(), body.category, body.budget)
                call.respond(HttpStatusCode.Created, pocket.toDto())
            }

            // Rename a pocket or set its monthly budget.
            patch("/pockets/{id}") {
                val id = call.parameters["id"]!!
                val body = call.receive<UpdatePocketRequest>()
                if (body.budget != null && body.budget < 0) throw ApiException(HttpStatusCode.BadRequest, "Budget must be 0 or more")
                val pocket = repo.updatePocket(call.uid, id, body.name, body.budget)
                engine.checkBudget(call.uid, pocket) // lowering the budget may trigger an alert
                call.respond(pocket.toDto())
            }

            // All transactions, or only one pocket's: /transactions?pocketId=food
            get("/transactions") {
                call.respond(repo.listTransactions(call.uid, call.request.queryParameters["pocketId"]))
            }

            // Row 30: Homepage monthly recap. /summary (this month) or /summary?month=2026-10
            get("/summary") {
                val month = call.request.queryParameters["month"] ?: currentMonth()
                if (!Regex("""\d{4}-\d{2}""").matches(month)) {
                    throw ApiException(HttpStatusCode.BadRequest, "month must look like 2026-11")
                }
                val pockets = repo.ensureDefaultPockets(call.uid)
                val summary = SummaryCalculator.calculate(
                    month = month,
                    items = repo.spendItems(call.uid, month),
                    previousMonthItems = repo.spendItems(call.uid, SummaryCalculator.previousMonth(month)),
                    pockets = pockets,
                )
                call.respond(summary.toDto())
            }

            // User correction: move a payment to another pocket (engine learns the shop for next time).
            patch("/transactions/{id}") {
                val id = call.parameters["id"]!!
                val body = call.receive<MoveTransactionRequest>()
                engine.correct(call.uid, id, body.pocketId)
                call.respond(HttpStatusCode.NoContent)
            }

            // ---------- exchange rates (money is always sent from KRW) ----------

            // Currency picker: every currency we have a rate for (not KRW itself).
            get("/currencies") {
                val currencies = rates.latest().currencies.values.sortedBy { it.code }
                call.respond(currencies.map { CurrencyDto(it.code, it.name) })
            }

            // Rate sources (central banks, the ECB, ...): code -> name, to show next to each source's rate. Rarely changes so fetch once and keep it.
            get("/rates/providers") {
                call.respond(rates.latest().providers.map { (code, name) -> RateProviderDto(code, name) }.sortedBy { it.code })
            }

            // 1 KRW in another currency, plus each source's own rate: /rates/IDR. The app converts the KRW amount the user types by itself (amount x rate).
            get("/rates/{currency}") {
                val c = rates.latest().rateFor(call.parameters["currency"]!!.uppercase())
                val providers = c.providers.map { ProviderRateDto(it.providerCode, it.rate, it.date) }
                call.respond(ExchangeRateDto(BASE_CURRENCY, c.code, c.rate, c.date, providers))
            }
        }
    }
}
