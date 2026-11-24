package com.moa.data

import com.google.cloud.firestore.DocumentSnapshot
import com.google.cloud.firestore.FieldValue
import com.google.cloud.firestore.Firestore
import com.google.cloud.firestore.SetOptions
import com.google.cloud.firestore.Transaction
import com.moa.bank.Bank
import com.moa.bank.BankAccount
import com.moa.bank.BankTransaction
import com.moa.engine.AssignedBy
import com.moa.engine.Assignment
import com.moa.engine.BudgetAlert
import com.moa.engine.Categorizer
import com.moa.engine.ConnectedAccount
import com.moa.engine.Pocket
import com.moa.engine.currentMonth
import com.moa.engine.monthOf
import com.moa.routes.ApiException
import com.moa.routes.TransactionDto
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * All Firestore reads/writes for Moa's data.
 *
 * Firestore structure:
 *   users/{uid}
 *       fcmToken, bankConnected
 *   users/{uid}/bankAccounts/{bankAccountId}
 *       bankCode, bankName, bankNameEn, accountType, accountName, accountNumber, holderName,
 *       accessToken, expiresAt, needsReconnect, connectedAt
 *   users/{uid}/pockets/{pocketId}
 *       name, category, budget, spent, month, alert80Sent, alert100Sent
 *   users/{uid}/transactions/{bankTransactionId}
 *       accountId, merchantName, amount, type, approvedAt, month, pocketId, assignedBy, counted
 *   users/{uid}/merchantRules/{merchantKey}
 *       pocketId
 */
class MoaRepository(private val db: Firestore) {

    /** Firestore calls block the thread, so run them on the IO thread pool. */
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: Exception) {
            // Firestore wraps our errors (e.g. "Pocket not found") — unwrap so the app gets the right status code.
            var cause: Throwable? = e
            while (cause != null && cause !is ApiException) cause = cause.cause
            throw (cause as? ApiException) ?: e
        }
    }

    private fun user(uid: String) = db.collection("users").document(uid)
    private fun pockets(uid: String) = user(uid).collection("pockets")
    private fun transactions(uid: String) = user(uid).collection("transactions")
    private fun rules(uid: String) = user(uid).collection("merchantRules")
    private fun bankAccounts(uid: String) = user(uid).collection("bankAccounts")

    // ---------- user ----------

    suspend fun saveFcmToken(uid: String, token: String) = io {
        user(uid).set(mapOf("fcmToken" to token), SetOptions.merge()).get()
    }

    /** Sign out: stop budget pushes to this phone. Only if it's still the saved one (another phone may have logged in since). */
    suspend fun removeFcmToken(uid: String, token: String) = io {
        if (user(uid).get().get().getString("fcmToken") == token) {
            user(uid).update("fcmToken", FieldValue.delete()).get()
        }
    }

    suspend fun getFcmToken(uid: String): String? = io {
        user(uid).get().get().getString("fcmToken")
    }

    // ---------- connected bank accounts (one bank token each) ----------

    /** Connecting the same account again just replaces its token. */
    suspend fun saveBankAccount(
        uid: String,
        account: BankAccount,
        bank: Bank?,
        accessToken: String,
        expiresInSeconds: Long,
    ): ConnectedAccount = io {
        bankAccounts(uid).document(account.accountId).set(
            mapOf(
                "bankCode" to account.bankCode,
                "bankName" to (bank?.name ?: account.bankCode),
                "bankNameEn" to (bank?.nameEn ?: account.bankCode),
                "accountType" to account.accountType,
                "accountName" to account.accountName,
                "accountNumber" to account.accountNumber,
                "holderName" to account.holderName,
                "accessToken" to accessToken,
                "expiresAt" to System.currentTimeMillis() + expiresInSeconds * 1000,
                "needsReconnect" to false,
                "connectedAt" to FieldValue.serverTimestamp(),
            )
        ).get()
        // "bank" = the old one-token-per-user field from before the bank server change.
        user(uid).set(mapOf("bankConnected" to true, "bank" to FieldValue.delete()), SetOptions.merge()).get()
        bankAccounts(uid).document(account.accountId).get().get().toConnectedAccount()
    }

    suspend fun getBankAccounts(uid: String): List<ConnectedAccount> = io {
        bankAccounts(uid).get().get().documents.map { it.toConnectedAccount() }
    }

    /** Disconnect: forget the account and its bank token. Its payments stay. */
    suspend fun deleteBankAccount(uid: String, accountId: String) = io {
        val ref = bankAccounts(uid).document(accountId)
        if (!ref.get().get().exists()) throw ApiException(HttpStatusCode.NotFound, "Account not found")
        ref.delete().get()
        // No accounts left -> the background sync can skip this user.
        if (bankAccounts(uid).limit(1).get().get().isEmpty) {
            user(uid).update("bankConnected", false).get()
        }
    }

    suspend fun markNeedsReconnect(uid: String, accountId: String) = io {
        bankAccounts(uid).document(accountId).update("needsReconnect", true).get()
    }

    suspend fun usersWithBank(): List<String> = io {
        db.collection("users").whereEqualTo("bankConnected", true).get().get().documents.map { it.id }
    }

    // ---------- pockets ----------

    suspend fun getPockets(uid: String): List<Pocket> = io {
        pockets(uid).get().get().documents.map { it.toPocket() }
    }

    suspend fun getPocket(uid: String, pocketId: String): Pocket? = io {
        val doc = pockets(uid).document(pocketId).get().get()
        if (doc.exists()) doc.toPocket() else null
    }

    /** Creates Food / Transport / Shopping / Fun / Others the first time. Budget 0 = not set yet. */
    suspend fun ensureDefaultPockets(uid: String): List<Pocket> {
        val existing = getPockets(uid)
        if (existing.isNotEmpty()) return existing
        io {
            val batch = db.batch()
            Categorizer.DEFAULT_POCKETS.forEach { (category, name) ->
                batch.set(pockets(uid).document(category), newPocketMap(name, category, 0))
            }
            batch.commit().get()
        }
        return getPockets(uid)
    }

    suspend fun createPocket(uid: String, name: String, category: String, budget: Long): Pocket = io {
        val ref = pockets(uid).document()
        ref.set(newPocketMap(name, category, budget)).get()
        ref.get().get().toPocket()
    }

    suspend fun updatePocket(uid: String, pocketId: String, name: String?, budget: Long?): Pocket = io {
        val ref = pockets(uid).document(pocketId)
        if (!ref.get().get().exists()) throw ApiException(HttpStatusCode.NotFound, "Pocket not found")
        val changes = mutableMapOf<String, Any>()
        name?.let { changes["name"] = it }
        budget?.let {
            changes["budget"] = it
            // New budget -> allow alerts again.
            changes["alert80Sent"] = false
            changes["alert100Sent"] = false
        }
        if (changes.isNotEmpty()) ref.update(changes).get()
        ref.get().get().toPocket()
    }

    suspend fun markAlertSent(uid: String, pocketId: String, alert: BudgetAlert) = io {
        val changes = when (alert) {
            BudgetAlert.WARNING_80 -> mapOf<String, Any>("alert80Sent" to true)
            BudgetAlert.OVER_100 -> mapOf<String, Any>("alert80Sent" to true, "alert100Sent" to true)
        }
        pockets(uid).document(pocketId).update(changes).get()
    }

    // ---------- merchant rules (from user corrections) ----------

    suspend fun getRules(uid: String): Map<String, String> = io {
        rules(uid).get().get().documents.associate { it.id to (it.getString("pocketId") ?: "") }
    }

    suspend fun saveRule(uid: String, merchantKey: String, pocketId: String) = io {
        // Firestore document IDs cannot contain "/".
        rules(uid).document(merchantKey.replace("/", "_")).set(mapOf("pocketId" to pocketId)).get()
    }

    // ---------- transactions ----------

    /** Firestore count query: doesn't read every transaction. */
    suspend fun countTransactions(uid: String): Int = io {
        transactions(uid).count().get().get().count.toInt()
    }

    suspend fun transactionExists(uid: String, transactionId: String): Boolean = io {
        transactions(uid).document(transactionId).get().get().exists()
    }

    suspend fun listTransactions(uid: String, pocketId: String?): List<TransactionDto> = io {
        var query: com.google.cloud.firestore.Query = transactions(uid)
        if (pocketId != null) query = query.whereEqualTo("pocketId", pocketId)
        query.get().get().documents
            .map {
                TransactionDto(
                    id = it.id,
                    accountId = it.getString("accountId") ?: "",
                    merchantName = it.getString("merchantName") ?: "",
                    amount = it.getLong("amount") ?: 0,
                    type = it.getString("type") ?: "",
                    approvedAt = it.getString("approvedAt") ?: "",
                    pocketId = it.getString("pocketId"),
                    assignedBy = it.getString("assignedBy") ?: "",
                )
            }
            .sortedByDescending { it.approvedAt }
    }

    /**
     * Saves a new transaction AND adds its amount to the pocket, together
     * (a Firestore transaction, so the total never gets out of sync).
     * @return the updated pocket, or null if nothing was added to a pocket.
     */
    suspend fun saveTransactionAndAddToPocket(
        uid: String,
        txn: BankTransaction,
        assignment: Assignment,
        countsThisMonth: Boolean,
    ): Pocket? = io {
        db.runTransaction(Transaction.Function<Pocket?> { t ->
            val pocketRef = assignment.pocketId?.let { pockets(uid).document(it) }
            val pocketDoc = pocketRef?.let { t.get(it).get() } // reads must come before writes

            t.set(
                transactions(uid).document(txn.transactionId),
                mapOf(
                    "accountId" to txn.accountId,
                    "merchantName" to txn.merchantName,
                    "amount" to txn.amount,
                    "type" to txn.type,
                    "status" to txn.status,
                    "approvedAt" to txn.approvedAt,
                    "month" to monthOf(txn.approvedAt),
                    "pocketId" to assignment.pocketId,
                    "assignedBy" to assignment.assignedBy.name,
                    "counted" to (countsThisMonth && pocketDoc?.exists() == true),
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            )

            if (!countsThisMonth || pocketRef == null || pocketDoc == null || !pocketDoc.exists()) {
                return@Function null
            }
            val updated = pocketDoc.toPocket().resetIfNewMonth().let { it.copy(spent = it.spent + txn.amount) }
            t.set(pocketRef, updated.toMap())
            updated
        }).get()
    }

    data class MoveResult(val merchantName: String, val newPocket: Pocket?)

    /** User correction: move a payment to another pocket and fix both totals. */
    suspend fun moveTransaction(uid: String, transactionId: String, newPocketId: String): MoveResult = io {
        db.runTransaction(Transaction.Function<MoveResult> { t ->
            val txnRef = transactions(uid).document(transactionId)
            val txnDoc = t.get(txnRef).get()
            if (!txnDoc.exists()) throw ApiException(HttpStatusCode.NotFound, "Transaction not found")

            val newRef = pockets(uid).document(newPocketId)
            val newDoc = t.get(newRef).get()
            if (!newDoc.exists()) throw ApiException(HttpStatusCode.NotFound, "Pocket not found")

            val oldPocketId = txnDoc.getString("pocketId")
            val oldRef = oldPocketId?.let { pockets(uid).document(it) }
            val oldDoc = oldRef?.let { t.get(it).get() }

            val merchantName = txnDoc.getString("merchantName") ?: ""
            val amount = txnDoc.getLong("amount") ?: 0
            val wasCounted = txnDoc.getBoolean("counted") == true
            val isThisMonth = txnDoc.getString("month") == currentMonth()
            val isSpending = txnDoc.getString("type") == "debit"

            if (oldPocketId == newPocketId) return@Function MoveResult(merchantName, null)

            var newPocket: Pocket? = null
            if (wasCounted && oldRef != null && oldDoc != null && oldDoc.exists()) {
                val old = oldDoc.toPocket()
                t.set(oldRef, old.copy(spent = maxOf(0, old.spent - amount)).toMap())
            }
            val nowCounted = isSpending && isThisMonth
            if (nowCounted) {
                val target = newDoc.toPocket().resetIfNewMonth()
                newPocket = target.copy(spent = target.spent + amount)
                t.set(newRef, newPocket.toMap())
            }
            t.update(
                txnRef,
                mapOf("pocketId" to newPocketId, "assignedBy" to AssignedBy.USER.name, "counted" to nowCounted)
            )
            MoveResult(merchantName, newPocket)
        }).get()
    }

    // ---------- monthly summary (row 30) ----------

    /** All approved spending payments of one month ("2026-11"). */
    suspend fun spendItems(uid: String, month: String): List<com.moa.engine.SpendItem> = io {
        transactions(uid).whereEqualTo("month", month).get().get().documents
            .filter { it.getString("type") == "debit" && it.getString("status") == "approved" }
            .map {
                com.moa.engine.SpendItem(
                    pocketId = it.getString("pocketId"),
                    merchantName = it.getString("merchantName") ?: "",
                    amount = it.getLong("amount") ?: 0,
                )
            }
    }

    /** users/{uid}.settings.transactionAlerts — default ON. (Hani's settings API can turn it off.) */
    suspend fun transactionAlertsEnabled(uid: String): Boolean = io {
        user(uid).get().get().getBoolean("settings.transactionAlerts") != false
    }

    // ---------- helpers ----------

    private fun newPocketMap(name: String, category: String, budget: Long) = mapOf(
        "name" to name, "category" to category, "budget" to budget, "spent" to 0L,
        "month" to currentMonth(), "alert80Sent" to false, "alert100Sent" to false,
    )

    private fun DocumentSnapshot.toPocket() = Pocket(
        id = id,
        name = getString("name") ?: id,
        category = getString("category") ?: Categorizer.OTHERS,
        budget = getLong("budget") ?: 0,
        spent = getLong("spent") ?: 0,
        month = getString("month") ?: currentMonth(),
        alert80Sent = getBoolean("alert80Sent") == true,
        alert100Sent = getBoolean("alert100Sent") == true,
    )

    private fun DocumentSnapshot.toConnectedAccount() = ConnectedAccount(
        id = id,
        bankCode = getString("bankCode") ?: "",
        bankName = getString("bankName") ?: "",
        bankNameEn = getString("bankNameEn") ?: "",
        accountType = getString("accountType") ?: "",
        accountName = getString("accountName") ?: "",
        accountNumber = getString("accountNumber") ?: "",
        accessToken = getString("accessToken") ?: "",
        expiresAt = getLong("expiresAt") ?: 0,
        needsReconnect = getBoolean("needsReconnect") == true,
    )

    private fun Pocket.toMap() = mapOf(
        "name" to name, "category" to category, "budget" to budget, "spent" to spent,
        "month" to month, "alert80Sent" to alert80Sent, "alert100Sent" to alert100Sent,
    )

    /** New month -> spending starts from 0 and alerts can be sent again. */
    private fun Pocket.resetIfNewMonth(): Pocket {
        val now = currentMonth()
        return if (month == now) this else copy(spent = 0, month = now, alert80Sent = false, alert100Sent = false)
    }
}
