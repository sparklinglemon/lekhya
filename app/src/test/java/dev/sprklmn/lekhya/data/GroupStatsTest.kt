package dev.sprklmn.lekhya.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

class GroupStatsTest {
    private val day = 86_400_000L
    private val trip = GroupEntity(id = 1, name = "Goa trip", createdAt = 50 * day)
    private val repair = GroupEntity(id = 2, name = "Laptop repair", createdAt = 60 * day)
    private val empty = GroupEntity(id = 3, name = "Wedding", createdAt = 70 * day)

    private fun payment(
        id: Long,
        group: GroupEntity?,
        date: Long,
        type: String = "DEBIT",
        amountPaise: Long = 10_000,
        counted: Boolean = true,
        merchant: String? = null,
    ) = Payment(
        txn(id = id, type = type, amountPaise = amountPaise, date = date, merchant = merchant),
        listOf("hash-$id"),
        counted = counted,
        exclusion = if (counted) null else ExclusionSource.USER,
        userMode = null,
        group = group,
    )

    @Test
    fun aGroupsTotalsCountOnlyCountedPaymentsAcrossMonths() {
        val payments = listOf(
            payment(1, trip, date = 10 * day, amountPaise = 300_000),
            // A month later.
            payment(2, trip, date = 40 * day, amountPaise = 200_000),
            payment(3, trip, date = 41 * day, type = "CREDIT", amountPaise = 100_000),
            payment(4, trip, date = 42 * day, amountPaise = 50_000, counted = false),
            payment(5, repair, date = 20 * day, amountPaise = 70_000),
            payment(6, null, date = 21 * day),
        )
        val detail = GroupStats.detail(trip, payments, unread = 1)
        assertEquals(listOf(1L, 2L, 3L, 4L), detail.payments.map { it.txn.id })
        assertEquals(MonthTotals(spentPaise = 500_000, receivedPaise = 100_000, count = 3, excludedPaise = 50_000, excludedCount = 1), detail.totals)
        assertEquals(-400_000L, detail.totals.netPaise)
        assertEquals(4, detail.summary.payments)
        assertEquals(10 * day, detail.summary.first)
        assertEquals(42 * day, detail.summary.last)
        assertEquals(1, detail.summary.unread)
        // Spending per category adds up to the group's Spent.
        assertEquals(listOf(500_000L), detail.breakdown.map { it.paise })
    }

    @Test
    fun theGroupWithTheLatestPaymentComesFirstAndAnEmptyOneByWhenItWasMade() {
        val payments = listOf(
            payment(1, trip, date = 10 * day),
            payment(2, repair, date = 65 * day),
        )
        val summaries = GroupStats.summaries(listOf(trip, repair, empty), payments, mapOf(trip.id to 2))
        assertEquals(listOf(empty, repair, trip), summaries.map { it.group })
        val none = summaries.first()
        assertEquals(0, none.payments)
        assertNull(none.first)
        assertEquals(2, summaries.last().unread)
        assertEquals(0, summaries[1].unread)
    }

    @Test
    fun aSuggestedNameIsTheBiggestPayeePlusHowManyOthersAndTheFirstDay() {
        val zone = ZoneOffset.UTC
        // 2 Oct 2026 and 4 Oct 2026, UTC.
        val oct2 = 1_790_899_200_000L
        val flight = payment(1, null, date = oct2 + 2 * day, amountPaise = 900_000, merchant = "IndiGo")
        val cab = payment(2, null, date = oct2, amountPaise = 60_000, merchant = "Uber")
        assertEquals("IndiGo + 1, 2 Oct", GroupNames.suggest(listOf(cab, flight), zone))
        assertEquals("Uber, 2 Oct", GroupNames.suggest(listOf(cab), zone))
        assertEquals("", GroupNames.suggest(emptyList(), zone))
    }

    @Test
    fun aNameIsTrimmed() {
        assertEquals("Goa trip", GroupNames.clean("  Goa \n  trip "))
        assertEquals("", GroupNames.clean("   "))
    }
}
