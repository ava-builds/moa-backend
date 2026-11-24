package com.moa.engine

import java.time.ZoneId
import java.time.ZonedDateTime

val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

/** "2026-11" — pockets count spending per month. */
fun currentMonth(): String = ZonedDateTime.now(SEOUL).toString().substring(0, 7)

/** "2026-10-28T00:00:00.000+09:00" -> "2026-10" */
fun monthOf(approvedAt: String): String = approvedAt.take(7)

/** One bank account or card the user connected. Each has its own bank token. */
data class ConnectedAccount(
    val id: String,            // bank's account_id, e.g. "acc_002"
    val bankCode: String,
    val bankName: String,
    val bankNameEn: String,
    val accountType: String,   // "bank_account" or "card"
    val accountName: String,
    val accountNumber: String,
    val accessToken: String,
    val expiresAt: Long,
    val needsReconnect: Boolean, // token stopped working: the user must connect this account again
)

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
