package dev.sprklmn.lekhya.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class DayTotalsTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(india).toInstant().toEpochMilli()

    @Test
    fun dayTotalsAddUpToTheMonthsSpentAndLeaveOutExcludedPayments() {
        val month = YearMonth.of(2026, 10)
        val range = MonthRange.of(month, india)
        val lunch = txn(id = 1, amountPaise = 45_000, date = at("2026-10-12T13:00"))
        val bill = txn(id = 2, amountPaise = 79_000, date = at("2026-10-12T21:00"))
        val shoes = txn(id = 3, amountPaise = 100_000, date = at("2026-10-13T10:00"))
        val salary = txn(id = 4, type = "CREDIT", amountPaise = 500_000, date = at("2026-10-14T09:00"))
        val taxi = txn(id = 5, amountPaise = 20_000, date = at("2026-10-11T08:00"))
        val all = PaymentResolver.resolve(
            listOf(lunch, bill, shoes, salary, taxi),
            mapOf(bill.smsHash to ExclusionEntity(bill.smsHash, ExclusionMode.EXCLUDE.name, 1)),
        )

        val days = DayTotals.of(all, india)
        assertEquals(listOf(LocalDate.of(2026, 10, 14), LocalDate.of(2026, 10, 13), LocalDate.of(2026, 10, 12), LocalDate.of(2026, 10, 11)), days.map { it.day })
        assertEquals(listOf(0L, 100_000L, 45_000L, 20_000L), days.map { it.spentPaise })
        assertEquals(MonthTotals.of(all, range).spentPaise, days.sumOf { it.spentPaise })
    }
}
