package com.moa.engine

/** The two alerts the app sends. */
enum class BudgetAlert(val percent: Int) {
    WARNING_80(80),
    OVER_100(100),
}

/**
 * Part 3 of Aye's engine: the 80% / 100% budget alerts.
 * Each alert is sent only ONCE per pocket per month (the "sent" flags stop repeats).
 * No Firebase code here, so it is easy to unit-test.
 */
object BudgetChecker {

    /** Returns the alert to send now, or null if none. */
    fun alertFor(spent: Long, budget: Long, alert80Sent: Boolean, alert100Sent: Boolean): BudgetAlert? {
        if (budget <= 0) return null // no budget set -> no alerts

        // Integer math (no decimals): spent / budget >= 100%  <=>  spent * 100 >= budget * 100
        return when {
            spent * 100 >= budget * 100 && !alert100Sent -> BudgetAlert.OVER_100
            spent * 100 >= budget * 80 && !alert80Sent && !alert100Sent -> BudgetAlert.WARNING_80
            else -> null
        }
    }

    fun percentUsed(spent: Long, budget: Long): Int =
        if (budget <= 0) 0 else ((spent * 100) / budget).toInt()

    fun message(alert: BudgetAlert, pocketName: String, spent: Long, budget: Long): Pair<String, String> =
        when (alert) {
            BudgetAlert.WARNING_80 ->
                "$pocketName: 80% used" to "You've spent ₩${"%,d".format(spent)} of ₩${"%,d".format(budget)} this month."
            BudgetAlert.OVER_100 ->
                "$pocketName: budget reached" to "You've spent ₩${"%,d".format(spent)} — your ₩${"%,d".format(budget)} budget is used up."
        }
}
