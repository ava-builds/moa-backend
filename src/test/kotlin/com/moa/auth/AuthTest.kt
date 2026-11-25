package com.moa.auth

import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Run with:  ./gradlew test   (no Firebase needed) */
class AuthTest {

    // ---- Firebase error -> what the app sees ----

    @Test fun `wrong password and unknown email look the same`() {
        for (code in listOf("INVALID_LOGIN_CREDENTIALS", "EMAIL_NOT_FOUND", "INVALID_PASSWORD")) {
            val e = authError(code)
            assertEquals(HttpStatusCode.Unauthorized, e.status)
            assertEquals("Wrong email or password", e.message)
        }
    }

    @Test fun `firebase details after the code are ignored`() {
        val e = authError("TOO_MANY_ATTEMPTS_TRY_LATER : Access to this account has been temporarily disabled")
        assertEquals(HttpStatusCode.TooManyRequests, e.status)
    }

    @Test fun `weak password is a 400`() {
        val e = authError("WEAK_PASSWORD : Password should be at least 6 characters")
        assertEquals(HttpStatusCode.BadRequest, e.status)
        assertEquals("Password must be at least 6 characters", e.message)
    }

    @Test fun `expired refresh token means log in again`() =
        assertEquals(HttpStatusCode.Unauthorized, authError("TOKEN_EXPIRED").status)

    @Test fun `disabled account is a 403`() =
        assertEquals(HttpStatusCode.Forbidden, authError("USER_DISABLED").status)

    @Test fun `unknown firebase error is a 500 with the whole message`() {
        val e = authError("API key not valid. Please pass a valid API key.")
        assertEquals(HttpStatusCode.InternalServerError, e.status)
        assertEquals("Firebase Auth error: API key not valid. Please pass a valid API key.", e.message)
    }

    // ---- email check ----

    @Test fun `normal emails are valid`() {
        assertTrue(isValidEmail("minji@example.com"))
        assertTrue(isValidEmail("minji.kim+moa@mail.co.kr"))
    }

    @Test fun `broken emails are invalid`() {
        for (email in listOf("", "minji", "minji@", "@example.com", "minji@example", "min ji@example.com")) {
            assertFalse(isValidEmail(email), email)
        }
    }
}
