package com.moa.engine

import com.moa.bank.BankClient
import com.moa.data.MoaRepository
import com.moa.routes.ApiException
import io.ktor.http.HttpStatusCode
import org.slf4j.LoggerFactory
import java.time.LocalDate

/** Gets transactions from the bank and sends each new one through the engine. */
class SyncService(
    private val repo: MoaRepository,
    private val bank: BankClient,
    private val engine: PocketEngine,
) {
    private val log = LoggerFactory.getLogger(SyncService::class.java)

    /** @return how many new transactions were added. */
    suspend fun syncUser(uid: String, notify: Boolean = true): Int {
        val token = repo.getBankToken(uid)
            ?: throw ApiException(HttpStatusCode.BadRequest, "Bank is not connected yet")

        val today = LocalDate.now(SEOUL)
        val start = today.withDayOfMonth(1) // this month only
        val end = today.plusDays(1)         // +1 so today's payments are included

        var added = 0
        for (account in bank.accounts(token)) {
            for (txn in bank.transactions(token, account.accountId, start, end)) {
                if (engine.processNewTransaction(uid, txn, notify)) added++
            }
        }
        return added
    }

    /** Called by the background job for every connected user. */
    suspend fun syncAll() {
        for (uid in repo.usersWithBank()) {
            try {
                val added = syncUser(uid)
                if (added > 0) log.info("Synced $added new transactions for $uid")
            } catch (e: Exception) {
                log.warn("Sync failed for $uid: ${e.message}")
            }
        }
    }
}
