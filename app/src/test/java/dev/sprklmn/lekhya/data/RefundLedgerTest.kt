package dev.sprklmn.lekhya.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

/**
 * Refund groups as payments, months and the group page see them, without a database: one "others owe me" amount, credits
 * that count when added, Active, Settled and Surplus, Settle, the cap that keeps money beyond what counts in Received, and
 * converting version 7's and version 10's splits.
 */
class RefundLedgerTest {
    private val zone = ZoneOffset.UTC
    private val september = MonthRange.of(YearMonth.of(2026, 9), zone)
    private val october = MonthRange.of(YearMonth.of(2026, 10), zone)
    private val asha = PersonEntity(id = 11, name = "Asha", createdAt = 0)
    private val kiran = PersonEntity(id = 12, name = "Kiran", createdAt = 0)

    private fun day(month: Int, day: Int) = LocalDate.of(2026, month, day).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun refundGroup(owed: Long = 0) =
        GroupEntity(id = 1, name = "Dinner", createdAt = 0, kind = GroupKind.REFUND.name, splitMode = RefundSplit.SIMPLE.name, owedPaise = owed)

    /** A version 10 link of [amountPaise] of [credit] to [group], which still counts. */
    private fun repayment(id: Long, credit: TransactionEntity, group: GroupEntity, amountPaise: Long) = MoneyLinkRow(
        MoneyLinkEntity(id = id, smsHash = credit.smsHash, kind = MoneyLinkKind.REPAYMENT.name, groupId = group.id, amountPaise = amountPaise, createdAt = id),
        linked(credit),
        null,
    )

    /**
     * [rows] resolved as the app does: once without ledgers, to work them out, then with them. [members] (debits and
     * credits) are in the group; [settlements] are money added by hand and settled.
     */
    private fun resolve(
        rows: List<TransactionEntity>,
        group: GroupEntity,
        members: List<TransactionEntity>,
        links: List<MoneyLinkRow> = emptyList(),
        settlements: List<SettleEntity> = emptyList(),
    ): Pair<List<Payment>, RefundLedger> {
        val groups = refundBook(listOf(group), members.map { GroupMemberEntity(group.id, it.smsHash, 1) })
        val moneyBack = MoneyBackBook(links, emptyList(), listOf(group))
        val refunds = RefundBook.of(listOf(group), PaymentResolver.resolve(rows, emptyMap(), groups = groups, moneyBack = moneyBack), moneyBack, SettleBook(settlements))
        return PaymentResolver.resolve(rows, emptyMap(), groups = groups, moneyBack = moneyBack, refunds = refunds) to refunds.ledgerOf(group.id)!!
    }

    private val dinner = txn(id = 1, amountPaise = 300_000, date = day(9, 3))
    private val fromAsha = txn(id = 2, type = "CREDIT", amountPaise = 100_000, date = day(9, 4))
    private val fromKiran = txn(id = 3, type = "CREDIT", amountPaise = 150_000, date = day(10, 2))

    @Test
    fun othersOweMeStaysActiveUntilTheCreditsAddedToTheGroupReachIt() {
        val rows = listOf(dinner, fromAsha, fromKiran)
        val group = refundGroup(owed = 200_000)

        // Paid ₹3,000, others owe ₹2,000: September counts only ₹1,000, and ₹2,000 is pending.
        val (none, noneLedger) = resolve(rows, group, listOf(dinner))
        assertEquals(100_000L, MonthTotals.of(none, september).spentPaise)
        assertEquals(listOf(100_000L, 200_000L, 0L, RefundStatus.ACTIVE), listOf(noneLedger.yourCostPaise, noneLedger.pendingPaise, noneLedger.backPaise, noneLedger.status))

        // Asha's ₹1,000 credit is added to the group: no link, it counts by itself and is not income.
        val (ashaPaid, ashaLedger) = resolve(rows, group, listOf(dinner, fromAsha))
        assertEquals(
            MonthTotals(spentPaise = 100_000, receivedPaise = 0, count = 1, paidBackPaise = 100_000, paidBackCount = 1, sharedOutPaise = 200_000, sharedOutCount = 1),
            MonthTotals.of(ashaPaid, september),
        )
        assertEquals(100_000L, ashaLedger.pendingPaise)
        assertEquals(RefundStatus.ACTIVE, ashaLedger.status)
        assertEquals(mapOf(fromAsha.smsHash to 100_000L), ashaLedger.credits)
    }

    @Test
    fun settledWhenTheCreditsMatchWhatIsOwed() {
        val group = refundGroup(owed = 200_000)
        val second = txn(id = 4, type = "CREDIT", amountPaise = 100_000, date = day(10, 2))
        val (payments, ledger) = resolve(listOf(dinner, fromAsha, second), group, listOf(dinner, fromAsha, second))
        assertEquals(RefundStatus.SETTLED, ledger.status)
        assertEquals(0L, ledger.pendingPaise)
        assertEquals(0L, ledger.surplusPaise)
        assertEquals(100_000L, ledger.yourCostPaise)
        // Both credits are money back, so neither is income.
        assertEquals(0L, MonthTotals.of(payments, september).receivedPaise + MonthTotals.of(payments, october).receivedPaise)
    }

    @Test
    fun surplusWhenMoreComesInThanOthersOweAndItsPartOfTheCreditStaysInReceived() {
        val group = refundGroup(owed = 200_000)
        val (payments, ledger) = resolve(listOf(dinner, fromAsha, fromKiran), group, listOf(dinner, fromAsha, fromKiran))
        // Asha's ₹1,000 pays half of it, Kiran's ₹1,500 pays the other half and ₹500 stays in October's Received.
        assertEquals(RefundStatus.SURPLUS, ledger.status)
        assertEquals(50_000L, ledger.surplusPaise)
        assertEquals(100_000L, MonthTotals.of(payments, september).spentPaise)
        assertEquals(50_000L, MonthTotals.of(payments, october).receivedPaise)
        assertEquals(listOf(100_000L, 100_000L), listOf(ledger.credits.getValue(fromAsha.smsHash), ledger.credits.getValue(fromKiran.smsHash)))
        assertEquals(listOf(100_000L, 200_000L, 0L), listOf(ledger.yourCostPaise, ledger.backPaise, ledger.pendingPaise))
    }

    @Test
    fun withNoOwedAmountCreditsLowerWhatItCostsDownToZeroAndTheRestIsPending() {
        val fuel = txn(id = 1, amountPaise = 200_000, date = day(9, 10))
        val toll = txn(id = 2, amountPaise = 60_000, date = day(9, 11))
        val fromDev = txn(id = 3, type = "CREDIT", amountPaise = 130_000, date = day(10, 5))
        val group = refundGroup()
        val all = listOf(fuel, toll, fromDev)
        val (payments, ledger) = resolve(all, group, all)
        assertEquals(listOf(100_000L, 30_000L, 0L), payments.map { it.countedPaise })
        assertEquals(130_000L, MonthTotals.of(payments, september).spentPaise)
        assertEquals(0L, MonthTotals.of(payments, october).receivedPaise)
        assertEquals(130_000L, ledger.yourCostPaise)
        // Nothing owed is typed, so the group waits for the payments' whole cost: ₹1,300 is still to come.
        assertEquals(130_000L, ledger.pendingPaise)
        assertEquals(RefundStatus.ACTIVE, ledger.status)

        // A credit beyond what the payments cost is the surplus, and its part stays in Received.
        val cab = txn(id = 5, amountPaise = 50_000, date = day(9, 1))
        val back = txn(id = 6, type = "CREDIT", amountPaise = 80_000, date = day(9, 2))
        val (cabPayments, cabLedger) = resolve(listOf(cab, back), group, listOf(cab, back))
        assertEquals(listOf(0L, 30_000L), cabPayments.map { it.countedPaise })
        assertEquals(30_000L, cabLedger.surplusPaise)
        assertEquals(RefundStatus.SURPLUS, cabLedger.status)
    }

    @Test
    fun settledWithinTenRupeesEitherWayAndActiveOrSurplusBeyondIt() {
        val group = refundGroup(owed = 200_000)
        fun statusWithBack(paise: Long): RefundStatus {
            val back = txn(id = 4, type = "CREDIT", amountPaise = paise, date = day(9, 5))
            return resolve(listOf(dinner, back), group, listOf(dinner, back)).second.status
        }
        // Short by exactly ₹10, then by ₹10.01.
        assertEquals(RefundStatus.SETTLED, statusWithBack(199_000))
        assertEquals(RefundStatus.ACTIVE, statusWithBack(198_999))
        // ₹10 too much is still Settled, not Surplus; ₹10.01 too much is Surplus.
        assertEquals(RefundStatus.SETTLED, statusWithBack(201_000))
        assertEquals(RefundStatus.SURPLUS, statusWithBack(201_001))
    }

    @Test
    fun aGroupNothingHasComeBackForIsActiveUntilSettled() {
        val group = refundGroup()
        val (_, waiting) = resolve(listOf(dinner), group, listOf(dinner))
        assertEquals(listOf(300_000L, 300_000L, RefundStatus.ACTIVE), listOf(waiting.yourCostPaise, waiting.pendingPaise, waiting.status))

        // Settling stops the wait without changing what it costs.
        val settle = SettleEntity(id = 1, groupId = group.id, kind = SettleKind.FORGET.name, amountPaise = 300_000, date = 0, createdAt = 0)
        val (_, settled) = resolve(listOf(dinner), group, listOf(dinner), settlements = listOf(settle))
        assertEquals(listOf(300_000L, 0L, RefundStatus.SETTLED), listOf(settled.yourCostPaise, settled.pendingPaise, settled.status))
    }

    @Test
    fun settlingMakesWhatIsPendingYourCostAndLaterMoneyTakesItBackFirst() {
        val group = refundGroup(owed = 200_000)
        val settle = SettleEntity(id = 1, groupId = group.id, kind = SettleKind.FORGET.name, amountPaise = 200_000, date = 0, createdAt = 0)
        val (_, settled) = resolve(listOf(dinner), group, listOf(dinner), settlements = listOf(settle))
        assertEquals(listOf(300_000L, 0L, 200_000L, RefundStatus.SETTLED), listOf(settled.yourCostPaise, settled.pendingPaise, settled.forgottenPaise, settled.status))

        // Asha's ₹1,000 arrives afterwards: it takes back ₹1,000 of what was given up, and ₹1,000 is still given up.
        val (_, later) = resolve(listOf(dinner, fromAsha), group, listOf(dinner, fromAsha), settlements = listOf(settle))
        assertEquals(listOf(200_000L, 0L, 100_000L, RefundStatus.SETTLED), listOf(later.yourCostPaise, later.pendingPaise, later.forgottenPaise, later.status))
    }

    @Test
    fun moneyAddedByHandCountsLikeACreditWithoutTouchingReceived() {
        val group = refundGroup(owed = 200_000)
        val cash = SettleEntity(id = 1, groupId = group.id, kind = SettleKind.CASH.name, amountPaise = 50_000, date = day(9, 5), createdAt = 0)
        val (_, ledger) = resolve(listOf(dinner, fromAsha), group, listOf(dinner, fromAsha), settlements = listOf(cash))
        assertEquals(listOf(150_000L, 50_000L, RefundStatus.ACTIVE), listOf(ledger.backPaise, ledger.pendingPaise, ledger.status))
    }

    @Test
    fun anOlderPartialLinkStaysCountedAndACreditInTheGroupIsNeverCountedTwice() {
        val group = refundGroup(owed = 200_000)
        // Version 10 linked ₹600 of Kiran's ₹1,500; it still counts as before, with the rest in Received.
        val (payments, ledger) = resolve(listOf(dinner, fromKiran), group, listOf(dinner), listOf(repayment(1, fromKiran, group, 60_000)))
        assertEquals(60_000L, ledger.backPaise)
        assertEquals(listOf(60_000L), ledger.links.map { it.paise })
        assertEquals(140_000L, ledger.pendingPaise)
        assertEquals(90_000L, payments.last().countedPaise)

        // The same credit also in the group: only the credit counts, never the link as well.
        val (_, both) = resolve(listOf(dinner, fromKiran), group, listOf(dinner, fromKiran), listOf(repayment(1, fromKiran, group, 60_000)))
        assertEquals(150_000L, both.backPaise)
        assertEquals(50_000L, both.pendingPaise)
    }

    @Test
    fun anOwedAmountAbovePaidCountsAsPaidAndIsFlagged() {
        val (_, ledger) = resolve(listOf(dinner), refundGroup(owed = 400_000), listOf(dinner))
        assertTrue(ledger.owedTooHigh)
        assertEquals(listOf(300_000L, 0L), listOf(ledger.owedPaise, ledger.yourCostPaise))
    }

    @Test
    fun convertedEqualOwedAndUnsplitGroupsKeepYourCostPendingAndSpent() {
        val coffee = txn(id = 7, amountPaise = 100_001, date = day(9, 6))
        fun converted(old: GroupEntity, paid: Long, named: Long = 0) = refundGroup(owed = LegacySplits.othersOwed(old, paid, named))
        fun old(split: RefundSplit, ways: Int = 0, owed: Long = 0) = refundGroup(owed = owed).copy(splitMode = split.name, splitWays = ways)

        // Equal, 3 ways, ₹3,000 paid: version 10 showed your share ₹1,000, ₹2,000 pending, ₹1,000 in September's Spent.
        val equal = converted(old(RefundSplit.EQUAL, 3), 300_000)
        val (equalPayments, equalLedger) = resolve(listOf(dinner), equal, listOf(dinner))
        assertEquals(listOf(100_000L, 200_000L, 100_000L), listOf(equalLedger.yourCostPaise, equalLedger.pendingPaise, MonthTotals.of(equalPayments, september).spentPaise))

        // Equal, 3 ways, ₹1,000.01 paid: the leftover paisa is the user's (₹333.35 yours, ₹666.66 pending).
        val odd = converted(old(RefundSplit.EQUAL, 3), 100_001)
        val (oddPayments, oddLedger) = resolve(listOf(coffee), odd, listOf(coffee))
        assertEquals(listOf(33_335L, 66_666L, 33_335L), listOf(oddLedger.yourCostPaise, oddLedger.pendingPaise, MonthTotals.of(oddPayments, september).spentPaise))

        // Others pay ₹1,800 (Asha ₹1,200 and Kiran ₹600 named): your share ₹1,200, ₹1,800 pending.
        val owed = converted(old(RefundSplit.OWED, owed = 180_000), 300_000, named = 180_000)
        val (owedPayments, owedLedger) = resolve(listOf(dinner), owed, listOf(dinner))
        assertEquals(listOf(120_000L, 180_000L, 120_000L), listOf(owedLedger.yourCostPaise, owedLedger.pendingPaise, MonthTotals.of(owedPayments, september).spentPaise))

        // Not split, with Asha's whole credit linked (now a member): it cost ₹2,000, the rest of the cost pending, ₹2,000 in Spent.
        val none = converted(old(RefundSplit.NONE), 300_000)
        val (nonePayments, noneLedger) = resolve(listOf(dinner, fromAsha), none, listOf(dinner, fromAsha))
        assertEquals(listOf(200_000L, 200_000L, 200_000L, 0L), listOf(noneLedger.yourCostPaise, noneLedger.pendingPaise, MonthTotals.of(nonePayments, september).spentPaise, MonthTotals.of(nonePayments, september).receivedPaise))

        // Equal, 3 ways, with Asha's ₹1,000 linked whole (now a member): ₹1,000 pending, your share unchanged.
        val (_, withAsha) = resolve(listOf(dinner, fromAsha), equal, listOf(dinner, fromAsha))
        assertEquals(listOf(100_000L, 100_000L), listOf(withAsha.yourCostPaise, withAsha.pendingPaise))
    }

    @Test
    fun version7SplitsConvertKeepingEveryShareAndWhatIsStillOwed() {
        val group = GroupEntity(id = 1, name = "Trip", createdAt = 0, kind = GroupKind.REFUND.name)
        val hotel = txn(id = 1, amountPaise = 300_000)
        val cab = txn(id = 2, amountPaise = 90_000)
        val members = PaymentResolver.resolve(listOf(hotel, cab), emptyMap(), groups = refundBook(listOf(group), listOf(hotel, cab).map { GroupMemberEntity(group.id, it.smsHash, 1) }))
        val people = listOf(GroupPersonEntity(group.id, asha.id, addedAt = 1), GroupPersonEntity(group.id, kiran.id, addedAt = 2))
        fun split(t: TransactionEntity, mode: SplitMode, my: Long) = SplitEntity(t.smsHash, group.id, mode.name, my, 1)
        fun parts(t: TransactionEntity, vararg ids: Long) = t.smsHash to ids.map { SplitPartEntity(t.smsHash, it, 1) }

        // Both split equally 3 ways with the user in: equally 3 ways, and every part stays the same.
        val equal = LegacySplits.convert(
            group, members,
            listOf(split(hotel, SplitMode.EQUAL, 1), split(cab, SplitMode.EQUAL, 1)).associateBy { it.smsHash },
            mapOf(parts(hotel, asha.id, kiran.id), parts(cab, asha.id, kiran.id)), people, emptyList(),
        )
        assertEquals(LegacySplits.Converted(RefundSplit.EQUAL, ways = 3), equal)

        // The cab is only the user's, and "others" won't pay back ₹100 of the hotel's "just my share": what each owes stays.
        val mixed = LegacySplits.convert(
            group, members,
            listOf(split(hotel, SplitMode.MINE, 100_000), split(cab, SplitMode.ONLY_ME, 0)).associateBy { it.smsHash },
            emptyMap(), people,
            listOf(SettleEntity(groupId = group.id, kind = SettleKind.WONT_PAY.name, amountPaise = 10_000, date = 0, createdAt = 0)),
        )
        assertEquals(LegacySplits.Converted(RefundSplit.OWED, owedPaise = 190_000), mixed)
        val converted = group.copy(splitMode = mixed.split.name, owedPaise = mixed.owedPaise)
        // Version 7: your share ₹1,000 + ₹90 + ₹100 written off; ₹1,900 still owed by others, which is what "others owe me" becomes.
        val simple = group.copy(splitMode = RefundSplit.SIMPLE.name, owedPaise = LegacySplits.othersOwed(converted, 390_000, 130_000))
        val ledger = RefundLedger.of(simple, members, emptyList(), emptyList())
        assertEquals(200_000L, ledger.yourCostPaise)
        assertEquals(190_000L, ledger.pendingPaise)
    }
}
