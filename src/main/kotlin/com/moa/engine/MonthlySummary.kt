package com.moa.engine

import java.time.YearMonth

/** One spending payment, reduced to what the summary needs. */
data class SpendItem(val pocketId: String?, val merchantName: String, val amount: Long)

data class PocketSummary(
    val pocketId: String,
    val name: String,
    val spent: Long,
    val budget: Long,
    val percentOfBudget: Int, // spent / budget
    val percentOfTotal: Int,  // share of this month's total spending (for a pie chart)
)

data class MonthlySummary(
    val month: String,
    val totalSpent: Long,
    val totalBudget: Long,
    val percentOfBudget: Int,
    val transactionCount: Int,
    val previousMonthTotal: Long,
    val changeFromPreviousMonth: Long, // + spent more, - spent less
    val topMerchant: String?,
    val pockets: List<PocketSummary>,
)

/**
 * Row 30: Monthly expense summary (per pocket), for the Homepage recap.
 * Pure logic, no Firebase, so it is unit-tested.
 */
object SummaryCalculator {

    fun previousMonth(month: String): String = YearMonth.parse(month).minusMonths(1).toString()

    fun calculate(
        month: String,
        items: List<SpendItem>,
        previousMonthItems: List<SpendItem>,
        pockets: List<Pocket>,
    ): MonthlySummary {
        val total = items.sumOf { it.amount }
        val byPocket = items.groupBy { it.pocketId }.mapValues { (_, list) -> list.sumOf { it.amount } }

        val pocketSummaries = pockets.map { p ->
            val spent = byPocket[p.id] ?: 0
            PocketSummary(
                pocketId = p.id,
                name = p.name,
                spent = spent,
                budget = p.budget,
                percentOfBudget = BudgetChecker.percentUsed(spent, p.budget),
                percentOfTotal = if (total == 0L) 0 else ((spent * 100) / total).toInt(),
            )
        }.sortedByDescending { it.spent }

        val totalBudget = pockets.sumOf { it.budget }
        val previousTotal = previousMonthItems.sumOf { it.amount }

        // The shop where the user spent the most money this month (branches combined).
        val topMerchant = items
            .groupBy { Categorizer.merchantKey(it.merchantName) }
            .maxByOrNull { (_, list) -> list.sumOf { it.amount } }
            ?.value?.first()?.merchantName

        return MonthlySummary(
            month = month,
            totalSpent = total,
            totalBudget = totalBudget,
            percentOfBudget = BudgetChecker.percentUsed(total, totalBudget),
            transactionCount = items.size,
            previousMonthTotal = previousTotal,
            changeFromPreviousMonth = total - previousTotal,
            topMerchant = topMerchant,
            pockets = pocketSummaries,
        )
    }
}
