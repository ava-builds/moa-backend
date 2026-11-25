package com.moa.auth

import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Mock "forgot password" codes. No email is sent, the code is printed in the server log.
 * Kept in memory only, so restarting the server clears them.
 * A code works once, for 10 minutes, and stops working after 5 wrong tries.
 */
class ResetCodes(private val now: () -> Long = System::currentTimeMillis) {

    private data class Entry(val code: String, val expiresAt: Long, val wrongTries: Int = 0)

    private val codes = ConcurrentHashMap<String, Entry>()
    private val random = SecureRandom()

    /** New 6-digit code for this user. Replaces any older one. */
    fun issue(uid: String): String {
        val code = random.nextInt(1_000_000).toString().padStart(6, '0')
        codes[uid] = Entry(code, now() + VALID_MINUTES * 60_000)
        return code
    }

    /** true = right code. It's used up after that. */
    fun verify(uid: String, code: String): Boolean {
        var ok = false
        codes.computeIfPresent(uid) { _, entry ->
            when {
                entry.expiresAt < now() -> null
                entry.code == code -> { ok = true; null }
                entry.wrongTries + 1 >= MAX_WRONG_TRIES -> null
                else -> entry.copy(wrongTries = entry.wrongTries + 1)
            }
        }
        return ok
    }

    companion object {
        const val VALID_MINUTES = 10L
        const val MAX_WRONG_TRIES = 5
    }
}
