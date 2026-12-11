package dev.sprklmn.lekhya.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One calendar day's payments, newest first as given, and the Spent they add up to. */
data class DayGroup(val day: LocalDate, val payments: List<Payment>, val spentPaise: Long)

object DayTotals {
    /**
     * [payments] grouped by their day in [zone], newest day first. A day's [DayGroup.spentPaise] is what its debits
     * add to Spent: their [Payment.countedPaise], so refunds and left-out payments count as they do in [MonthTotals].
     * Over a whole month, the days add up to that month's Spent.
     */
    fun of(payments: List<Payment>, zone: ZoneId): List<DayGroup> =
        payments.groupBy { Instant.ofEpochMilli(it.txn.date).atZone(zone).toLocalDate() }
            .map { (day, dayPayments) ->
                DayGroup(day, dayPayments, dayPayments.filter { it.txn.type == "DEBIT" }.sumOf { it.countedPaise })
            }
            .sortedByDescending { it.day }
}
