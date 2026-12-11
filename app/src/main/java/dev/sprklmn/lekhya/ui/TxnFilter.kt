package dev.sprklmn.lekhya.ui

import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.parser.Bank
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Money out, money in, or both. */
enum class Direction(val label: String) {
    ALL("All"),
    OUT("Money out"),
    IN("Money in"),
}

/** The "only show" filters; a payment shows when it matches any of those picked. */
enum class OnlyShow(val label: String) {
    LEFT_OUT("Left out"),
    SHARED_OUT("Shared out"),
    PAID_BACK("Paid back"),
    HAS_DESCRIPTION("Has description"),
    UNCATEGORIZED("Uncategorized"),
    ;

    fun shows(payment: Payment): Boolean = when (this) {
        LEFT_OUT -> payment.leftOutPaise > 0
        // Payments a refund group takes something off: what the "shared out" total adds up.
        SHARED_OUT -> payment.sharedOutPaise > 0
        // Credits linked as refunds or repayments, and the purchases they refund.
        PAID_BACK -> payment.moneyBackPaise > 0
        HAS_DESCRIPTION -> !payment.description.isNullOrBlank()
        UNCATEGORIZED -> payment.category == null
    }
}

/** A week of [month]: [index] 0 for days 1–7, 1 for 8–14, up to 4 for the 29th on. */
data class MonthWeek(val month: YearMonth, val index: Int) {
    /** "8–14 Oct". */
    val label: String get() = "${TxnFilter.weekLabel(month, index)} ${month.chipLabel()}"
}

/**
 * What the Transactions list shows: a direction, categories ([CategoryFilter.UNCATEGORIZED] for none; a category shows
 * its subcategories' payments too), accounts (by [dev.sprklmn.lekhya.data.AccountKey.text], [UNKNOWN_ACCOUNT] for none),
 * banks (null for a payment whose bank is unknown), "only show" kinds, one week of one month (Home's cash flow picks it)
 * and an amount range in rupees. Empty sets and nulls mean no filter.
 */
data class TxnFilter(
    val direction: Direction = Direction.ALL,
    val categories: Set<Long> = emptySet(),
    val accounts: Set<String> = emptySet(),
    val banks: Set<Bank?> = emptySet(),
    val only: Set<OnlyShow> = emptySet(),
    val week: MonthWeek? = null,
    val minRupees: Long? = null,
    val maxRupees: Long? = null,
) {
    /** How many kinds of filter are on, for the Filters button. */
    val count: Int
        get() = listOf(
            direction != Direction.ALL,
            categories.isNotEmpty(),
            accounts.isNotEmpty(),
            banks.isNotEmpty(),
            only.isNotEmpty(),
            week != null,
            minRupees != null || maxRupees != null,
        ).count { it }

    fun shows(payment: Payment, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val credit = payment.txn.type == "CREDIT"
        if (direction == Direction.OUT && credit) return false
        if (direction == Direction.IN && !credit) return false
        if (categories.isNotEmpty() && !CategoryFilter.matches(categories, payment)) return false
        if (accounts.isNotEmpty() && accountOf(payment) !in accounts) return false
        if (banks.isNotEmpty() && payment.payingBank !in banks) return false
        if (only.isNotEmpty() && only.none { it.shows(payment) }) return false
        if (week != null && !week.holds(payment.txn.date, zone)) return false
        if (minRupees != null && payment.txn.amountPaise < minRupees * 100) return false
        if (maxRupees != null && payment.txn.amountPaise > maxRupees * 100) return false
        return true
    }

    companion object {
        private fun MonthWeek.holds(epochMillis: Long, zone: ZoneId): Boolean {
            val at = Instant.ofEpochMilli(epochMillis).atZone(zone)
            return YearMonth.from(at) == month && (at.dayOfMonth - 1) / 7 == index
        }

        /** The week of the month [epochMillis] falls in: 0 for days 1–7, 1 for 8–14, up to 4 for the 29th on. */
        fun weekOf(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Int =
            (Instant.ofEpochMilli(epochMillis).atZone(zone).dayOfMonth - 1) / 7

        /** The days of [week] in [month]: "1–7", "29–31". */
        fun weekLabel(month: YearMonth, week: Int): String {
            val first = week * 7 + 1
            val last = minOf(month.lengthOfMonth(), first + 6)
            return if (first == last) "$first" else "$first–$last"
        }

        /** Stands for the payments whose account is unknown; a key's text is never empty. */
        const val UNKNOWN_ACCOUNT = ""

        /** The account a payment was paid from or into, as the filter keeps it: its key's text, else [UNKNOWN_ACCOUNT]. */
        fun accountOf(payment: Payment): String = payment.account?.text ?: UNKNOWN_ACCOUNT
    }
}
