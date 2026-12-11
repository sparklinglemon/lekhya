package dev.sprklmn.lekhya.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class MonthGroupsTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(india).toInstant().toEpochMilli()

    @Test
    fun monthsListNewestFirstWithTheirCountAndSpent() {
        val october = txn(id = 1, amountPaise = 45_000, date = at("2026-10-02T13:00"))
        val salary = txn(id = 2, type = "CREDIT", amountPaise = 500_000, date = at("2026-10-01T09:00"))
        // Just after midnight in India on 1 Sep, still 31 Aug in UTC: it belongs to September.
        val september = txn(id = 3, amountPaise = 20_000, date = at("2026-09-01T00:30"))
        val july = txn(id = 4, amountPaise = 80_000, date = at("2026-07-20T10:00"))
        val all = PaymentResolver.resolve(listOf(october, salary, september, july), emptyMap())

        val months = MonthGroups.of(all, india)

        assertEquals(listOf(YearMonth.of(2026, 10), YearMonth.of(2026, 9), YearMonth.of(2026, 7)), months.map { it.month })
        assertEquals(listOf(2, 1, 1), months.map { it.count })
        assertEquals(listOf(45_000L, 20_000L, 80_000L), months.map { it.spentPaise })
        assertEquals(MonthTotals.of(all, MonthRange.of(YearMonth.of(2026, 10), india)).spentPaise, months.first().spentPaise)
    }
}
