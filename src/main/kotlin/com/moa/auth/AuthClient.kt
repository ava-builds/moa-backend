package com.moa.auth

import com.google.firebase.auth.AuthErrorCode
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.UserRecord
import com.moa.routes.ApiException
import com.moa.routes.AuthResponse
import com.moa.routes.TokenResponse
import com.moa.routes.UserDto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

// ---- Shapes of Firebase Auth's REST JSON (https://firebase.google.com/docs/reference/rest/auth) ----

@Serializable
data class FirebaseSignInRequest(val email: String, val password: String, val returnSecureToken: Boolean = true)

@Serializable
data class FirebaseSignInResponse(
    val localId: String,
    val email: String = "",
    val displayName: String = "",
    val idToken: String,
    val refreshToken: String,
    val expiresIn: String, // seconds, as text: "3600"
)

@Serializable
data class FirebaseRefreshResponse(
    @SerialName("id_token") val idToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: String,
)

@Serializable data class FirebaseErrorBody(val error: FirebaseError)
@Serializable data class FirebaseError(val message: String = "")

/** A loose check: something@something.something, no spaces. Firebase does the real check. */
fun isValidEmail(email: String) = Regex("""[^@\s]+@[^@\s]+\.[^@\s]+""").matches(email)

/** Firebase's own minimum. */
const val MIN_PASSWORD_LENGTH = 6

/**
 * Turns a Firebase error ("WEAK_PASSWORD : Password should be at least 6 characters")
 * into a status code + a message the app can show to the user.
 */
fun authError(firebaseMessage: String): ApiException = when (val code = firebaseMessage.substringBefore(" ")) {
    "INVALID_LOGIN_CREDENTIALS", "EMAIL_NOT_FOUND", "INVALID_PASSWORD" ->
        ApiException(HttpStatusCode.Unauthorized, "Wrong email or password")
    "TOKEN_EXPIRED", "INVALID_REFRESH_TOKEN", "USER_NOT_FOUND" ->
        ApiException(HttpStatusCode.Unauthorized, "Session expired. Please log in again")
    "USER_DISABLED" ->
        ApiException(HttpStatusCode.Forbidden, "This account has been disabled")
    "INVALID_EMAIL", "MISSING_EMAIL" ->
        ApiException(HttpStatusCode.BadRequest, "Enter a valid email")
    "MISSING_PASSWORD", "WEAK_PASSWORD" ->
        ApiException(HttpStatusCode.BadRequest, "Password must be at least $MIN_PASSWORD_LENGTH characters")
    "TOO_MANY_ATTEMPTS_TRY_LATER", "QUOTA_EXCEEDED" ->
        ApiException(HttpStatusCode.TooManyRequests, "Too many attempts. Please try again later")
    else -> ApiException(HttpStatusCode.InternalServerError, "Firebase Auth error: $firebaseMessage")
}

/**
 * Sign up, login and forgot password, done through Firebase Auth.
 *
 * The idToken returned is a normal Firebase ID token, so the app sends it as
 * `Authorization: Bearer <idToken>` to every other endpoint, same as before.
 *
 * Login and token refresh use Firebase's REST API, which needs the project's
 * Web API key (from google-services.json in Settings -> General. Take client.api_key.current_key
 * Emails can be mock email (forgot password is mock, see [ResetCodes]).
 */
class AuthClient(private val webApiKey: String?) {

    private val log = LoggerFactory.getLogger(AuthClient::class.java)
    private val resetCodes = ResetCodes()

    private val client = HttpClient(CIO) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; encodeDefaults = true }) }
        install(HttpTimeout) { requestTimeoutMillis = 30_000 }
    }

    private val key: String
        get() = webApiKey?.takeIf { it.isNotBlank() }
            ?: throw ApiException(HttpStatusCode.InternalServerError, "FIREBASE_WEB_API_KEY is not set on the server")

    /** Creates the Firebase user then logs in so the app gets tokens. */
    suspend fun signUp(name: String, email: String, password: String): AuthResponse {
        key // check first, bcs we never create a user we then can't log in
        withContext(Dispatchers.IO) {
            try {
                FirebaseAuth.getInstance().createUser(
                    UserRecord.CreateRequest().setDisplayName(name).setEmail(email).setPassword(password)
                )
            } catch (e: FirebaseAuthException) {
                if (e.authErrorCode == AuthErrorCode.EMAIL_ALREADY_EXISTS) {
                    throw ApiException(HttpStatusCode.Conflict, "This email is already registered")
                }
                throw e
            }
        }
        return logIn(email, password)
    }

    suspend fun logIn(email: String, password: String): AuthResponse {
        val res = identity("accounts:signInWithPassword", FirebaseSignInRequest(email, password))
            .bodyOrThrow<FirebaseSignInResponse>()
        return AuthResponse(
            user = UserDto(uid = res.localId, name = res.displayName, email = res.email),
            idToken = res.idToken,
            refreshToken = res.refreshToken,
            expiresIn = res.expiresIn.toLong(),
        )
    }

    /** Mock "forgot password" step 1: prints a reset code in the server log instead of emailing it. */
    suspend fun requestPasswordReset(email: String) {
        val uid = findUid(email)
        if (uid == null) {
            log.info("Password reset asked for $email, but no account uses this email")
            return
        }
        log.info("Password reset code for $email: ${resetCodes.issue(uid)} (valid ${ResetCodes.VALID_MINUTES} min)")
    }

    /** Step 2: right code -> set the new password and log out the user's other phones. */
    suspend fun resetPassword(email: String, code: String, newPassword: String) {
        val uid = findUid(email)
        if (uid == null || !resetCodes.verify(uid, code)) {
            throw ApiException(HttpStatusCode.BadRequest, "Wrong or expired code")
        }
        withContext(Dispatchers.IO) {
            FirebaseAuth.getInstance().updateUser(UserRecord.UpdateRequest(uid).setPassword(newPassword))
            FirebaseAuth.getInstance().revokeRefreshTokens(uid)
        }
    }

    /** ID tokens last 1 hour. The app trades its refresh token for a new one. */
    suspend fun refresh(refreshToken: String): TokenResponse {
        val res = client.submitForm(
            url = "https://securetoken.googleapis.com/v1/token",
            formParameters = parameters {
                append("grant_type", "refresh_token")
                append("refresh_token", refreshToken)
            }
        ) { parameter("key", key) }.bodyOrThrow<FirebaseRefreshResponse>()
        return TokenResponse(res.idToken, res.refreshToken, res.expiresIn.toLong())
    }

    suspend fun getUser(uid: String): UserDto = withContext(Dispatchers.IO) {
        val user = FirebaseAuth.getInstance().getUser(uid)
        UserDto(uid = user.uid, name = user.displayName ?: "", email = user.email ?: "")
    }

    // ---------- helpers ----------

    /** null if no account uses this email. */
    private suspend fun findUid(email: String): String? = withContext(Dispatchers.IO) {
        try {
            FirebaseAuth.getInstance().getUserByEmail(email).uid
        } catch (e: FirebaseAuthException) {
            if (e.authErrorCode == AuthErrorCode.USER_NOT_FOUND) null else throw e
        }
    }

    private suspend inline fun <reified B> identity(method: String, body: B): HttpResponse =
        client.post("https://identitytoolkit.googleapis.com/v1/$method") {
            parameter("key", key)
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    private suspend inline fun <reified T> HttpResponse.bodyOrThrow(): T {
        if (!status.isSuccess()) {
            val message = runCatching { body<FirebaseErrorBody>().error.message }.getOrNull()
            throw authError(message?.ifBlank { null } ?: status.toString())
        }
        return body()
    }
}
