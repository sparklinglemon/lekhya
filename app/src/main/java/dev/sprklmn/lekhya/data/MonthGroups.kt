package dev.sprklmn.lekhya.data

import java.time.YearMonth
import java.time.ZoneId

/** One calendar month of the Transactions list: its days, newest first, and the payments and Spent they add up to. */
data class MonthGroup(val month: YearMonth, val days: List<DayGroup>) {
    val count: Int = days.sumOf { it.payments.size }
    val spentPaise: Long = days.sumOf { it.spentPaise }
}

object MonthGroups {
    /**
     * [payments] grouped by month and then by day in [zone], newest first. Only months with payments are listed. A
     * month's [MonthGroup.spentPaise] adds up its days, so over all of a month's payments it is that month's Spent.
     */
    fun of(payments: List<Payment>, zone: ZoneId): List<MonthGroup> =
        DayTotals.of(payments, zone)
            .groupBy { YearMonth.from(it.day) }
            .map { (month, days) -> MonthGroup(month, days) }
}
