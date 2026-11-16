package com.moa.engine

import java.time.ZoneId
import java.time.ZonedDateTime

val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

/** "2026-11" — pockets count spending per month. */
fun currentMonth(): String = ZonedDateTime.now(SEOUL).toString().substring(0, 7)

/** "2026-10-28T00:00:00.000+09:00" -> "2026-10" */
fun monthOf(approvedAt: String): String = approvedAt.take(7)

data class Pocket(
    val id: String,
    val name: String,
    val category: String,
    val budget: Long,
    val spent: Long,
    val month: String,
    val alert80Sent: Boolean,
    val alert100Sent: Boolean,
)
