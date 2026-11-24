package com.moa.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Run with:  ./gradlew test   (no Firebase needed) */
class EngineTest {

    private fun pocket(id: String, category: String, budget: Long = 0, spent: Long = 0) =
        Pocket(id, id, category, budget, spent, "2026-11", alert80Sent = false, alert100Sent = false)

    private val pockets = listOf(
        pocket("food", "food"), pocket("transport", "transport"), pocket("shopping", "shopping"),
        pocket("fun", "fun"), pocket("others", "others"),
    )

    // ---- Categorizer: sample merchants from the bank API docs ----

    @Test fun `starbucks goes to food`() =
        assertEquals("food", Categorizer.choosePocket("스타벅스 강남점", pockets, emptyMap()).pocketId)

    @Test fun `kakao T goes to transport`() =
        assertEquals("transport", Categorizer.choosePocket("카카오T", pockets, emptyMap()).pocketId)

    @Test fun `coupang goes to shopping`() =
        assertEquals("shopping", Categorizer.choosePocket("쿠팡(주)", pockets, emptyMap()).pocketId)

    @Test fun `coupang eats goes to food not shopping`() =
        assertEquals("food", Categorizer.choosePocket("쿠팡이츠", pockets, emptyMap()).pocketId)

    @Test fun `GS25 goes to food`() =
        assertEquals("food", Categorizer.choosePocket("GS25 역삼점", pockets, emptyMap()).pocketId)

    @Test fun `unknown shop goes to others`() {
        val result = Categorizer.choosePocket("어떤가게", pockets, emptyMap())
        assertEquals("others", result.pocketId)
        assertEquals(AssignedBy.FALLBACK, result.assignedBy)
    }

    @Test fun `user rule beats keyword`() {
        val rules = mapOf(Categorizer.merchantKey("스타벅스 강남점") to "fun")
        val result = Categorizer.choosePocket("스타벅스 역삼점", pockets, rules) // different branch, same shop
        assertEquals("fun", result.pocketId)
        assertEquals(AssignedBy.USER_RULE, result.assignedBy)
    }

    @Test fun `merchant key removes branch and company mark`() {
        assertEquals("스타벅스", Categorizer.merchantKey("스타벅스 강남점"))
        assertEquals("쿠팡", Categorizer.merchantKey("쿠팡(주)"))
    }

    // ---- BudgetChecker ----

    @Test fun `no alert under 80 percent`() =
        assertNull(BudgetChecker.alertFor(spent = 79_000, budget = 100_000, alert80Sent = false, alert100Sent = false))

    @Test fun `alert at 80 percent`() =
        assertEquals(BudgetAlert.WARNING_80, BudgetChecker.alertFor(80_000, 100_000, false, false))

    @Test fun `80 percent alert only once`() =
        assertNull(BudgetChecker.alertFor(90_000, 100_000, alert80Sent = true, alert100Sent = false))

    @Test fun `alert at 100 percent`() =
        assertEquals(BudgetAlert.OVER_100, BudgetChecker.alertFor(100_000, 100_000, true, false))

    @Test fun `jump straight past 100 sends only the 100 alert`() =
        assertEquals(BudgetAlert.OVER_100, BudgetChecker.alertFor(150_000, 100_000, false, false))

    @Test fun `no budget means no alerts`() =
        assertNull(BudgetChecker.alertFor(999_999, 0, false, false))

    // ---- Row 30: monthly summary ----

    @Test fun `summary adds up per pocket and compares with last month`() {
        val ps = listOf(pocket("food", "food", budget = 100_000), pocket("transport", "transport", budget = 50_000))
        val items = listOf(
            SpendItem("food", "스타벅스 강남점", 5_600),
            SpendItem("food", "스타벅스 역삼점", 4_400),
            SpendItem("transport", "카카오T", 10_000),
        )
        val last = listOf(SpendItem("food", "GS25", 15_000))
        val s = SummaryCalculator.calculate("2026-11", items, last, ps)

        assertEquals(20_000, s.totalSpent)
        assertEquals(150_000, s.totalBudget)
        assertEquals(3, s.transactionCount)
        assertEquals(5_000, s.changeFromPreviousMonth)       // 20,000 - 15,000
        assertEquals("food", s.pockets.first().pocketId)       // biggest first (10,000 vs 10,000 -> stable order)
        assertEquals(50, s.pockets.first { it.pocketId == "food" }.percentOfTotal)
        assertEquals(10, s.pockets.first { it.pocketId == "food" }.percentOfBudget)
        assertEquals("스타벅스 강남점", s.topMerchant)          // two Starbucks branches = 10,000 total
    }

    @Test fun `summary of empty month is all zero`() {
        val s = SummaryCalculator.calculate("2026-12", emptyList(), emptyList(), pockets)
        assertEquals(0, s.totalSpent)
        assertNull(s.topMerchant)
        assertEquals(0, s.pockets.first().percentOfTotal)
    }

    @Test fun `previous month handles January`() =
        assertEquals("2025-12", SummaryCalculator.previousMonth("2026-01"))

    // ---- Row 39: per-transaction notification ----

    @Test fun `notification text with budget`() {
        val food = pocket("food", "food", budget = 10_000, spent = 8_200).copy(name = "Food")
        val (title, body) = TransactionNotice.message("스타벅스 강남점", 5_600, food)
        assertEquals("₩5,600 at 스타벅스 강남점", title)
        assertEquals("Added to Food · ₩8,200 of ₩10,000 used this month", body)
    }

    @Test fun `notification text without budget`() {
        val fun_ = pocket("fun", "fun").copy(name = "Fun")
        assertEquals("Added to Fun · tap to move it to another pocket", TransactionNotice.message("CGV", 14_000, fun_).second)
    }
}
