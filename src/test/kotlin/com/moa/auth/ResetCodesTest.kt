package com.moa.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Run with:  ./gradlew test  (no Firebase needed) */
class ResetCodesTest {

    private var time = 0L
    private val codes = ResetCodes { time }

    @Test fun `code is 6 digits`() {
        val code = codes.issue("u1")
        assertEquals(6, code.length)
        assertTrue(code.all { it.isDigit() })
    }

    @Test fun `right code works once`() {
        val code = codes.issue("u1")
        assertTrue(codes.verify("u1", code))
        assertFalse(codes.verify("u1", code))
    }

    @Test fun `code is only for its own user`() {
        val code = codes.issue("u1")
        assertFalse(codes.verify("u2", code))
    }

    @Test fun `a few wrong tries are ok`() {
        val code = codes.issue("u1")
        repeat(ResetCodes.MAX_WRONG_TRIES - 1) { assertFalse(codes.verify("u1", "wrong")) }
        assertTrue(codes.verify("u1", code))
    }

    @Test fun `too many wrong tries blocks the code`() {
        val code = codes.issue("u1")
        repeat(ResetCodes.MAX_WRONG_TRIES) { codes.verify("u1", "wrong") }
        assertFalse(codes.verify("u1", code))
    }

    @Test fun `code expires after 10 minutes`() {
        val code = codes.issue("u1")
        time += ResetCodes.VALID_MINUTES * 60_000 + 1
        assertFalse(codes.verify("u1", code))
    }

    @Test fun `new code replaces the old one`() {
        val old = codes.issue("u1")
        val new = codes.issue("u1")
        if (old != new) assertFalse(codes.verify("u1", old))
        assertTrue(codes.verify("u1", new))
    }
}
