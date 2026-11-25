package com.moa

import java.io.File

/** Settings from environment variables or from a `.env` file in the project folder */
object Env {
    private val file: Map<String, String> by lazy {
        val f = File(".env")
        if (f.exists()) parseEnv(f.readLines()) else emptyMap()
    }

    operator fun get(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() } ?: file[name]
}

/** `NAME=value` lines -> map. */
fun parseEnv(lines: List<String>): Map<String, String> =
    lines.map { it.removePrefix("﻿").trim() } // ﻿: Notepad sometimes adds it at the start of the file
        .filter { it.isNotEmpty() && !it.startsWith("#") && "=" in it }
        .associate { line ->
            val name = line.substringBefore("=").trim().removePrefix("export ").trim()
            val value = line.substringAfter("=").trim().removeSurrounding("\"").removeSurrounding("'")
            name to value
        }
