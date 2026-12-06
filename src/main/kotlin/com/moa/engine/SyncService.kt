package com.moa.engine

import com.moa.bank.BankClient
import com.moa.data.MoaRepository
import com.moa.routes.ApiException
import io.ktor.client.plugins.ClientRequestException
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

    /** All the user's connected accounts. @return how many new transactions were added. */
    suspend fun syncUser(uid: String): Int {
        val accounts = repo.getBankAccounts(uid)
        if (accounts.isEmpty()) throw ApiException(HttpStatusCode.BadRequest, "Bank is not connected yet")
        return accounts.sumOf { syncAccount(uid, it) }
    }

    /**
     * One account with its own bank token each. @return how many new transactions were added (0 if the account must be connected again).
     */
    suspend fun syncAccount(uid: String, account: ConnectedAccount, notify: Boolean = true): Int {
        if (account.needsReconnect) return 0
        if (account.expiresAt < System.currentTimeMillis()) {
            repo.markNeedsReconnect(uid, account.id)
            return 0
        }

        val today = LocalDate.now(SEOUL)
        // This month AND last month: last month's payments feed the summary's "vs last month"
        // (they never count toward this month's pocket budgets or send pushes, see PocketEngine).
        val start = today.withDayOfMonth(1).minusMonths(1)
        val transactions = try {
            bank.transactions(account.accessToken, account.id, start, today)
        } catch (e: ClientRequestException) {
            if (e.response.status != HttpStatusCode.Unauthorized) throw e
            // Token revoked or the bank's demo data was reset. The user must connect this account again.
            log.info("Bank token for ${account.id} of $uid stopped working, needs reconnect")
            repo.markNeedsReconnect(uid, account.id)
            return 0
        }

        var added = 0
        for (txn in transactions) {
            if (engine.processNewTransaction(uid, txn, notify)) added++
        }
        return added
    }

    /** Called by the background job for every user with a connected bank. */
    suspend fun syncAll() {
        for (uid in repo.usersWithBank()) {
            try {
                val added = repo.getBankAccounts(uid).sumOf { syncAccount(uid, it) }
                if (added > 0) log.info("Synced $added new transactions for $uid")
            } catch (e: Exception) {
                log.warn("Sync failed for $uid: ${e.message}")
            }
        }
    }
}
