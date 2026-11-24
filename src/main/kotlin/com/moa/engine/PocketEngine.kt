package com.moa.engine

import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.Notification
import com.moa.bank.BankTransaction
import com.moa.data.MoaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

/**
 * Aye's categorization + budget engine. Runs for every NEW bank transaction:
 *   1. find pocket  2. add to pocket total  3. check budget  4. send alert
 * and for user corrections (moving a payment to another pocket).
 */
class PocketEngine(
    private val repo: MoaRepository,
    private val notifier: Notifier,
) {
    /**
     * @param notify send a push for this payment. False during the first bank import,
     *               so the user doesn't get 30 pushes at once for old payments.
     * @return true if this transaction was new and got processed.
     */
    suspend fun processNewTransaction(uid: String, txn: BankTransaction, notify: Boolean = true): Boolean {
        if (repo.transactionExists(uid, txn.transactionId)) return false // already saved -> skip

        // Only approved money-out payments go into pockets.
        val isSpending = txn.type == "debit" && txn.status == "approved"
        val pockets = repo.ensureDefaultPockets(uid)
        val assignment = if (isSpending) {
            Categorizer.choosePocket(txn.merchantName, pockets, repo.getRules(uid))
        } else {
            Assignment(null, AssignedBy.FALLBACK)
        }

        // Only this month's payments count toward the budget.
        val countsThisMonth = isSpending && monthOf(txn.approvedAt) == currentMonth()

        val updatedPocket = repo.saveTransactionAndAddToPocket(uid, txn, assignment, countsThisMonth)

        // Row 39: per-transaction notification (only for new spending this month)
        if (notify && countsThisMonth && repo.transactionAlertsEnabled(uid)) {
            val (title, body) = TransactionNotice.message(txn.merchantName, txn.amount, updatedPocket)
            notifier.send(repo.getFcmToken(uid), title, body)
        }

        if (updatedPocket != null) checkBudget(uid, updatedPocket)
        return true
    }

    /** Part 2: the user moves a payment to another pocket. Also learns a rule for next time. */
    suspend fun correct(uid: String, transactionId: String, newPocketId: String) {
        val result = repo.moveTransaction(uid, transactionId, newPocketId)
        repo.saveRule(uid, Categorizer.merchantKey(result.merchantName), newPocketId)
        result.newPocket?.let { checkBudget(uid, it) }
    }

    /** Part 3: send the 80% / 100% alert if needed. */
    suspend fun checkBudget(uid: String, pocket: Pocket) {
        val alert = BudgetChecker.alertFor(pocket.spent, pocket.budget, pocket.alert80Sent, pocket.alert100Sent) ?: return
        repo.markAlertSent(uid, pocket.id, alert)
        val (title, body) = BudgetChecker.message(alert, pocket.name, pocket.spent, pocket.budget)
        notifier.send(repo.getFcmToken(uid), title, body)
    }
}

/** Sends push notifications through Firebase Cloud Messaging (FCM). */
class Notifier {
    private val log = LoggerFactory.getLogger(Notifier::class.java)

    suspend fun send(fcmToken: String?, title: String, body: String): Unit = withContext(Dispatchers.IO) {
        if (fcmToken.isNullOrBlank()) {
            log.info("No FCM token, skipping push: $title")
            return@withContext
        }
        val message = Message.builder()
            .setToken(fcmToken)
            .setNotification(Notification.builder().setTitle(title).setBody(body).build())
            .build()
        try {
            FirebaseMessaging.getInstance().send(message)
            Unit
        } catch (e: Exception) {
            log.warn("Push failed: ${e.message}")
        }
    }
}
