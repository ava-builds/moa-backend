package com.moa.routes

import com.moa.bank.BankClient
import com.moa.data.MoaRepository
import com.moa.engine.BudgetChecker
import com.moa.engine.Categorizer
import com.moa.engine.PocketEngine
import com.moa.engine.SyncService
import io.ktor.client.plugins.ClientRequestException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.UserIdPrincipal
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable

// ---------- errors ----------

class ApiException(val status: HttpStatusCode, message: String) : RuntimeException(message)

@Serializable
data class ErrorResponse(val error: String)

// ---------- request / response bodies (this is the API contract for the frontend) ----------

@Serializable data class FcmTokenRequest(val token: String)
@Serializable data class BankConnectRequest(val username: String, val password: String)
@Serializable data class BankConnectResponse(val connected: Boolean, val newTransactions: Int)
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

private fun com.moa.engine.Pocket.toDto() =
    PocketDto(id, name, category, budget, spent, BudgetChecker.percentUsed(spent, budget), month)

fun Application.configureRoutes(
    repo: MoaRepository,
    bank: BankClient,
    engine: PocketEngine,
    sync: SyncService,
) {
    routing {
        // No login needed — use this to check the server is awake.
        get("/health") { call.respond(mapOf("status" to "ok")) }

        authenticate("firebase") {

            // Save the phone's FCM token so we can send budget alerts.
            post("/me/fcm-token") {
                val body = call.receive<FcmTokenRequest>()
                repo.saveFcmToken(call.uid, body.token)
                call.respond(HttpStatusCode.NoContent)
            }

            // "Connect Bank" screen: log in to the MOA bank, save the token, import this month's payments.
            post("/bank/connect") {
                val body = call.receive<BankConnectRequest>()
                val token = try {
                    bank.login(body.username, body.password)
                } catch (e: ClientRequestException) {
                    throw ApiException(HttpStatusCode.BadRequest, "Bank login failed: wrong ID or password")
                }
                repo.saveBankConnection(call.uid, token.accessToken, token.expiresIn)
                repo.ensureDefaultPockets(call.uid)
                val added = sync.syncUser(call.uid)
                call.respond(BankConnectResponse(connected = true, newTransactions = added))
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

            // User correction: move a payment to another pocket (engine learns the shop for next time).
            patch("/transactions/{id}") {
                val id = call.parameters["id"]!!
                val body = call.receive<MoveTransactionRequest>()
                engine.correct(call.uid, id, body.pocketId)
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}
