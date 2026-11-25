package com.moa

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.cloud.FirestoreClient
import com.moa.auth.AuthClient
import com.moa.bank.BankClient
import com.moa.data.MoaRepository
import com.moa.engine.Notifier
import com.moa.engine.PocketEngine
import com.moa.engine.SyncService
import com.moa.firebase.FirebaseSetup
import com.moa.rates.RateClient
import com.moa.routes.ApiException
import com.moa.routes.ErrorResponse
import com.moa.routes.configureRoutes
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.UserIdPrincipal
import io.ktor.server.auth.bearer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

fun main() {
    // Render (and most free hosts) tell us which port to use with the PORT variable.
    val port = Env["PORT"]?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0", module = Application::module).start(wait = true)
}

fun Application.module() {
    FirebaseSetup.init()

    val repo = MoaRepository(FirestoreClient.getFirestore())
    val bank = BankClient(Env["BANK_BASE_URL"] ?: "https://moa-bank-server.onrender.com")
    val engine = PocketEngine(repo, Notifier())
    val sync = SyncService(repo, bank, engine)
    val webApiKey = Env["FIREBASE_WEB_API_KEY"]
    if (webApiKey.isNullOrBlank()) environment.log.warn("FIREBASE_WEB_API_KEY is not set: sign up / login will not work")
    val auth = AuthClient(webApiKey)

    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    install(CallLogging)
    install(StatusPages) {
        exception<ApiException> { call, e ->
            call.respond(e.status, ErrorResponse(e.message ?: "error"))
        }
        exception<Throwable> { call, e ->
            this@module.environment.log.error("Unhandled error", e)
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse(e.message ?: "server error"))
        }
    }

    // The Android app logs in with Firebase Auth and sends its ID token:
    //   Authorization: Bearer <firebase id token>
    // We check the token here and get the user's uid.
    install(Authentication) {
        bearer("firebase") {
            authenticate { credential ->
                try {
                    val decoded = withContext(Dispatchers.IO) {
                        FirebaseAuth.getInstance().verifyIdToken(credential.token)
                    }
                    UserIdPrincipal(decoded.uid)
                } catch (e: Exception) {
                    null // -> 401 Unauthorized
                }
            }
        }
    }

    configureRoutes(repo, bank, engine, sync, auth, RateClient())

    // Background job: check the bank for new transactions every N seconds
    // for every user who connected a bank. This is the "polling" option.
    val intervalSeconds = Env["SYNC_INTERVAL_SECONDS"]?.toLongOrNull() ?: 60L
    launch(Dispatchers.IO) {
        while (isActive) {
            delay(intervalSeconds * 1000)
            try {
                sync.syncAll()
            } catch (e: Exception) {
                environment.log.warn("Background sync failed: ${e.message}")
            }
        }
    }
}
