package dev.sprklmn.lekhya.data

import java.time.YearMonth
import java.time.ZoneId

/** A calendar month as epoch millis [start, end) in a time zone (the phone's, in the app). */
data class MonthRange(val start: Long, val end: Long) {
    companion object {
        fun of(month: YearMonth, zone: ZoneId): MonthRange = MonthRange(
            start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        )
    }
}

/**
 * Spent is the headline: what counted debits cost, after the refunds linked to them. Received is what counted credits
 * bring in, less any part linked as money back (a refund not linked to its purchase is still income). [count] is the
 * payments that add something to either. [excludedPaise] and [excludedCount] are the payments left out, debits and
 * credits together; [paidBackPaise] and [paidBackCount] are the credits linked as money back or counted as it in a refund group, which Received leaves out;
 * [sharedOutPaise] and [sharedOutCount] are what refund groups take off debits (what the others owe, or money back
 * when none is typed), which Spent leaves out.
 */
data class MonthTotals(
    val spentPaise: Long,
    val receivedPaise: Long,
    val count: Int,
    val excludedPaise: Long = 0,
    val excludedCount: Int = 0,
    val paidBackPaise: Long = 0,
    val paidBackCount: Int = 0,
    val sharedOutPaise: Long = 0,
    val sharedOutCount: Int = 0,
) {
    companion object {
        /**
         * Totals for [range] over [payments]. Only counted payments dated inside the range count; card bill
         * payments and payments the user excluded do not. A transfer between the owner's own accounts is a debit
         * on one and a credit on the other, and both count unless the user excludes them. A refund lowers its
         * purchase's month, whichever month it arrives in. A fully refunded purchase or fully linked credit adds
         * nothing and is not a transaction, like an excluded one. A debit in a refund group counts what is left after
         * [Payment.sharedOutPaise] in Spent, in the month it was paid, whenever the money comes back.
         */
        fun of(payments: List<Payment>, range: MonthRange): MonthTotals {
            val inRange = payments.filter { it.txn.date >= range.start && it.txn.date < range.end }
            val excluded = inRange.filter { it.leftOutPaise > 0 }
            val paidBack = inRange.filter { it.txn.type == "CREDIT" && it.moneyBackPaise + it.sharedOutPaise > 0 }
            val shared = inRange.filter { it.txn.type == "DEBIT" && it.sharedOutPaise > 0 }
            return MonthTotals(
                spentPaise = inRange.filter { it.txn.type == "DEBIT" }.sumOf { it.countedPaise },
                receivedPaise = inRange.filter { it.txn.type == "CREDIT" }.sumOf { it.countedPaise },
                count = inRange.count { it.countedPaise > 0 },
                excludedPaise = excluded.sumOf { it.leftOutPaise },
                excludedCount = excluded.size,
                paidBackPaise = paidBack.sumOf { it.moneyBackPaise + it.sharedOutPaise },
                paidBackCount = paidBack.size,
                sharedOutPaise = shared.sumOf { it.sharedOutPaise },
                sharedOutCount = shared.size,
            )
        }
    }
}
