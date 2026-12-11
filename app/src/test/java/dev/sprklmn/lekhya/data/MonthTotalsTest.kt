package dev.sprklmn.lekhya.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class MonthTotalsTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private fun payments(txns: List<TransactionEntity>, vararg excluded: TransactionEntity) =
        PaymentResolver.resolve(txns, excluded.associate { it.smsHash to ExclusionEntity(it.smsHash, ExclusionMode.EXCLUDE.name, 1) })

    private fun at(text: String, zone: ZoneId = india) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun monthBoundariesFollowThePhoneTimeZone() {
        val october = MonthRange.of(YearMonth.of(2026, 10), india)
        assertEquals(at("2026-10-01T00:00"), october.start)
        assertEquals(at("2026-11-01T00:00"), october.end)

        // 00:15 on 1 October in India is still 30 September in UTC.
        val justAfterMidnight = txn(id = 1, amountPaise = 100, date = at("2026-10-01T00:15"))
        val justBeforeMidnight = txn(id = 2, amountPaise = 200, date = at("2026-09-30T23:59"))
        val lastMoment = txn(id = 3, amountPaise = 400, date = october.end - 1)
        val all = payments(listOf(justAfterMidnight, justBeforeMidnight, lastMoment, txn(id = 4, amountPaise = 800, date = october.end)))

        assertEquals(500L, MonthTotals.of(all, october).spentPaise)
        assertEquals(200L, MonthTotals.of(all, MonthRange.of(YearMonth.of(2026, 9), india)).spentPaise)
        val utcOctober = MonthRange.of(YearMonth.of(2026, 10), ZoneId.of("UTC"))
        assertEquals(400L + 800L, MonthTotals.of(all, utcOctober).spentPaise)
    }

    @Test
    fun spentAndReceivedCountOnlyCountedPayments() {
        val range = MonthRange.of(YearMonth.of(2026, 10), india)
        val day = at("2026-10-15T12:00")
        val txns = listOf(
            txn(id = 1, type = "DEBIT", amountPaise = 45_000, date = day),
            txn(id = 2, type = "DEBIT", amountPaise = 45_000, date = day, status = TxnStatus.DUPLICATE),
            txn(id = 3, type = "DEBIT", amountPaise = 1_000_000, date = day, status = TxnStatus.EXCLUDED),
            txn(id = 4, type = "CREDIT", amountPaise = 29_900, date = day), // refund
            // A transfer between the owner's own accounts counts on both sides.
            txn(id = 5, type = "DEBIT", amountPaise = 500_000, ref = "123456789", date = day),
            txn(id = 6, type = "CREDIT", amountPaise = 500_000, ref = "123456789", account = "9876", date = day),
        )
        assertEquals(
            MonthTotals(spentPaise = 545_000, receivedPaise = 529_900, count = 4, excludedPaise = 1_000_000, excludedCount = 1),
            MonthTotals.of(payments(txns), range),
        )
    }

    @Test
    fun excludedDebitsAndCreditsLeaveTheTotalsAndAreSummedApart() {
        val range = MonthRange.of(YearMonth.of(2026, 10), india)
        val day = at("2026-10-15T12:00")
        val coffee = txn(id = 1, type = "DEBIT", amountPaise = 25_000, date = day)
        val transferOut = txn(id = 2, type = "DEBIT", amountPaise = 500_000, ref = "123456789", date = day)
        val transferIn = txn(id = 3, type = "CREDIT", amountPaise = 500_000, ref = "123456789", account = "9876", date = day)
        val salary = txn(id = 4, type = "CREDIT", amountPaise = 8_000_000, date = day)
        val bill = txn(id = 5, type = "DEBIT", amountPaise = 1_000_000, date = day, status = TxnStatus.EXCLUDED)
        // Excluded in another month: not this month's.
        val september = txn(id = 6, type = "DEBIT", amountPaise = 70_000, date = at("2026-09-15T12:00"))
        val all = payments(listOf(coffee, transferOut, transferIn, salary, bill, september), transferOut, transferIn, september)

        assertEquals(
            MonthTotals(spentPaise = 25_000, receivedPaise = 8_000_000, count = 2, excludedPaise = 2_000_000, excludedCount = 3),
            MonthTotals.of(all, range),
        )
    }

    @Test
    fun aRefundLowersItsPurchasesMonthAndLeavesReceivedInItsOwn() {
        val september = MonthRange.of(YearMonth.of(2026, 9), india)
        val october = MonthRange.of(YearMonth.of(2026, 10), india)
        val shoes = txn(id = 1, amountPaise = 200_000, account = "5678", merchant = "AMAZON", date = at("2026-09-26T19:00"))
        val coffee = txn(id = 2, amountPaise = 25_000, date = at("2026-09-27T09:00"))
        val refund = txn(id = 3, type = "CREDIT", amountPaise = 200_000, account = "5678", date = at("2026-10-03T11:00"))
        val salary = txn(id = 4, type = "CREDIT", amountPaise = 6_000_000, date = at("2026-10-01T09:00"))
        val rows = listOf(shoes, coffee, refund, salary)

        val before = PaymentResolver.resolve(rows, emptyMap())
        assertEquals(MonthTotals(spentPaise = 225_000, receivedPaise = 0, count = 2), MonthTotals.of(before, september))
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 6_200_000, count = 2), MonthTotals.of(before, october))

        val after = PaymentResolver.resolve(rows, emptyMap(), moneyBack = book(refund(1, refund, shoes, 200_000)))
        // The shoes now cost nothing and are not a transaction, like an excluded payment.
        assertEquals(MonthTotals(spentPaise = 25_000, receivedPaise = 0, count = 1), MonthTotals.of(after, september))
        assertEquals(
            MonthTotals(spentPaise = 0, receivedPaise = 6_000_000, count = 1, paidBackPaise = 200_000, paidBackCount = 1),
            MonthTotals.of(after, october),
        )
    }

    @Test
    fun aLinkedCreditIsPaidBackNotExcludedAndOnlyItsRestIsExcluded() {
        val october = MonthRange.of(YearMonth.of(2026, 10), india)
        val day = at("2026-10-15T12:00")
        val purchase = txn(id = 1, amountPaise = 500_000, date = at("2026-09-15T12:00"))
        val refund = txn(id = 2, type = "CREDIT", amountPaise = 550_000, date = day)
        val links = book(refund(1, refund, purchase, 500_000))
        // The user had excluded the credit before linking it, the workaround before refunds could be linked.
        val p = PaymentResolver.resolve(listOf(purchase, refund), mapOf(refund.smsHash to ExclusionEntity(refund.smsHash, ExclusionMode.EXCLUDE.name, 1)), moneyBack = links)
        assertEquals(
            MonthTotals(spentPaise = 0, receivedPaise = 0, count = 0, excludedPaise = 50_000, excludedCount = 1, paidBackPaise = 500_000, paidBackCount = 1),
            MonthTotals.of(p, october),
        )
    }
}
