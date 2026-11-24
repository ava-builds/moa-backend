package com.moa.engine

/**
 * Row 39: Per-transaction notification.
 * "₩5,600 at 스타벅스 강남점" / "Added to Food · ₩8,200 of ₩10,000 used this month"
 * Pure logic, so it is unit-tested.
 */
object TransactionNotice {

    fun won(amount: Long): String = "₩" + "%,d".format(amount)

    fun message(merchantName: String, amount: Long, pocket: Pocket?): Pair<String, String> {
        val title = "${won(amount)} at $merchantName"
        val body = when {
            pocket == null -> "New card payment"
            pocket.budget > 0 -> "Added to ${pocket.name} · ${won(pocket.spent)} of ${won(pocket.budget)} used this month"
            else -> "Added to ${pocket.name} · tap to move it to another pocket"
        }
        return title to body
    }
}
