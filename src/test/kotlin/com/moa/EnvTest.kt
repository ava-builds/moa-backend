package com.moa

import kotlin.test.Test
import kotlin.test.assertEquals

/** Run with:  ./gradlew test   (no Firebase needed) */
class EnvTest {

    @Test fun `reads name=value lines`() =
        assertEquals(mapOf("PORT" to "8080", "KEY" to "AIza123"), parseEnv(listOf("PORT=8080", "KEY = AIza123")))

    @Test fun `skips comments and blank lines`() =
        assertEquals(mapOf("PORT" to "8080"), parseEnv(listOf("# my settings", "", "PORT=8080")))

    @Test fun `removes quotes and export`() =
        assertEquals(mapOf("A" to "x y", "B" to "z"), parseEnv(listOf("A=\"x y\"", "export B='z'")))

    @Test fun `value can contain equals signs`() =
        assertEquals(mapOf("A" to "b=c"), parseEnv(listOf("A=b=c")))

    @Test fun `ignores the invisible mark Notepad adds at the start`() =
        assertEquals(mapOf("PORT" to "8080"), parseEnv(listOf("﻿PORT=8080")))
}
