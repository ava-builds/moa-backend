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
}
