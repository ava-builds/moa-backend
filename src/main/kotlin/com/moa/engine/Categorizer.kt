package com.moa.engine

/**
 * Part 1 of Aye's engine: decide which pocket a payment goes into.
 *
 * Order of checks:
 *   1. User rule  — the user moved this shop before ("스타벅스" -> Fun)  => always wins
 *   2. Keyword    — the shop name contains a known word ("카카오T" -> transport)
 *   3. Fallback   — the "others" pocket
 *
 * This file has NO Firebase code, so it is easy to unit-test.
 */
object Categorizer {

    const val OTHERS = "others"

    /** Default pockets created for every new user (category -> display name). */
    val DEFAULT_POCKETS: Map<String, String> = linkedMapOf(
        "food" to "Food",
        "transport" to "Transport",
        "shopping" to "Shopping",
        "fun" to "Fun",
        OTHERS to "Others",
    )

    /** Keyword lists. Lowercase. Add more as you test with real merchant names. */
    val KEYWORDS: Map<String, List<String>> = linkedMapOf(
        "food" to listOf(
            "스타벅스", "starbucks", "커피", "카페", "cafe", "coffee", "이디야", "메가커피", "투썸",
            "맥도날드", "버거", "롯데리아", "치킨", "배달의민족", "요기요", "쿠팡이츠", "김밥", "식당",
            "gs25", "씨유", "cu편의점", "세븐일레븐", "이마트24", "편의점",
        ),
        "transport" to listOf(
            "카카오t", "택시", "지하철", "버스", "티머니", "코레일", "ktx", "srt", "따릉이",
        ),
        "shopping" to listOf(
            "쿠팡", "무신사", "올리브영", "다이소", "이마트", "홈플러스", "롯데마트", "11번가", "지마켓", "29cm",
        ),
        "fun" to listOf(
            "cgv", "메가박스", "롯데시네마", "넷플릭스", "netflix", "유튜브", "youtube", "노래방", "pc방", "멜론", "spotify",
        ),
    )

    /**
     * Turns a merchant name into a key for user rules, so different branches match:
     *   "스타벅스 강남점" -> "스타벅스"
     *   "쿠팡(주)"       -> "쿠팡"
     */
    fun merchantKey(merchantName: String): String {
        val cleaned = merchantName.replace("(주)", "").replace("㈜", "").trim().lowercase()
        val withoutBranch = cleaned.split(Regex("\\s+"))
            .filterNot { it.length > 1 && it.endsWith("점") }
            .joinToString(" ")
        return withoutBranch.ifBlank { cleaned }
    }

    /** Which category the keyword lists say. Returns OTHERS if nothing matches. */
    fun categoryFor(merchantName: String): String {
        val name = merchantName.lowercase().replace(" ", "")
        // Check "쿠팡이츠" (food) before "쿠팡" (shopping): longer keywords first.
        val all = KEYWORDS.flatMap { (cat, words) -> words.map { it.replace(" ", "") to cat } }
            .sortedByDescending { it.first.length }
        return all.firstOrNull { (word, _) -> name.contains(word) }?.second ?: OTHERS
    }

    /**
     * Picks the pocket for a payment.
     * @param userRules merchantKey -> pocketId (saved when the user corrected a payment before)
     */
    fun choosePocket(merchantName: String, pockets: List<Pocket>, userRules: Map<String, String>): Assignment {
        val ruleTarget = userRules[merchantKey(merchantName)]
        if (ruleTarget != null && pockets.any { it.id == ruleTarget }) {
            return Assignment(ruleTarget, AssignedBy.USER_RULE)
        }

        val category = categoryFor(merchantName)
        pockets.firstOrNull { it.category == category && category != OTHERS }?.let {
            return Assignment(it.id, AssignedBy.KEYWORD)
        }

        val others = pockets.firstOrNull { it.category == OTHERS } ?: pockets.firstOrNull()
        return Assignment(others?.id, AssignedBy.FALLBACK)
    }
}

enum class AssignedBy { USER_RULE, KEYWORD, FALLBACK, USER }

data class Assignment(val pocketId: String?, val assignedBy: AssignedBy)
