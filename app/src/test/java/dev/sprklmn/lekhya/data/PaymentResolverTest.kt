package dev.sprklmn.lekhya.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentResolverTest {
    private fun choice(t: TransactionEntity, mode: ExclusionMode, at: Long) = ExclusionEntity(t.smsHash, mode.name, at)

    private fun resolveOne(t: TransactionEntity, vararg choices: ExclusionEntity): Payment =
        PaymentResolver.resolve(listOf(t), choices.associateBy { it.smsHash }).single()

    @Test
    fun aCountedPaymentWithNoChoiceCounts() {
        val p = resolveOne(txn(id = 1))
        assertTrue(p.counted)
        assertNull(p.exclusion)
        assertNull(p.userMode)
    }

    @Test
    fun aCardBillPaymentIsLeftOutUnlessTheUserCountsIt() {
        val bill = txn(id = 1, status = TxnStatus.EXCLUDED)
        assertEquals(ExclusionSource.CARD_BILL, resolveOne(bill).exclusion)
        assertFalse(resolveOne(bill).counted)

        val included = resolveOne(bill, choice(bill, ExclusionMode.INCLUDE, 5))
        assertTrue(included.counted)
        assertNull(included.exclusion)
        assertTrue(included.cardBill)
        assertEquals(ExclusionMode.INCLUDE, included.userMode)
        // Excluding it by hand says so, rather than card bill.
        assertEquals(ExclusionSource.USER, resolveOne(bill, choice(bill, ExclusionMode.EXCLUDE, 5)).exclusion)
    }

    @Test
    fun theUserCanExcludeDebitsAndCredits() {
        for (type in listOf("DEBIT", "CREDIT")) {
            val t = txn(id = 1, type = type)
            val p = resolveOne(t, choice(t, ExclusionMode.EXCLUDE, 5))
            assertFalse(type, p.counted)
            assertEquals(type, ExclusionSource.USER, p.exclusion)
            assertTrue(type, resolveOne(t, choice(t, ExclusionMode.INCLUDE, 5)).counted)
        }
    }

    @Test
    fun aPaymentIsItsKeptRowPlusItsDuplicates() {
        val kept = txn(id = 1, date = 10)
        val dup = txn(id = 2, date = 20, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1)
        val orphan = txn(id = 3, date = 30, status = TxnStatus.DUPLICATE).copy(duplicateOf = 99)
        val payments = PaymentResolver.resolve(listOf(dup, kept, orphan), emptyMap())
        assertEquals(listOf(kept), payments.map { it.txn })
        assertEquals(listOf(kept.smsHash, dup.smsHash), payments.single().hashes)
    }

    @Test
    fun aChoiceOnAnyMessageOfThePaymentApplies() {
        // The user excluded the payment while the duplicate was its kept row; a better message then took over.
        val kept = txn(id = 1, date = 10)
        val dup = txn(id = 2, date = 20, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1)
        val p = PaymentResolver.resolve(listOf(kept, dup), mapOf(dup.smsHash to choice(dup, ExclusionMode.EXCLUDE, 5))).single()
        assertEquals(ExclusionSource.USER, p.exclusion)
    }

    @Test
    fun theNewestChoiceWinsWhenMergedMessagesDisagree() {
        val kept = txn(id = 1, date = 10)
        val dup = txn(id = 2, date = 20, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1)
        fun resolve(vararg c: ExclusionEntity) = PaymentResolver.resolve(listOf(kept, dup), c.associateBy { it.smsHash }).single()

        assertTrue(resolve(choice(kept, ExclusionMode.EXCLUDE, 5), choice(dup, ExclusionMode.INCLUDE, 6)).counted)
        assertFalse(resolve(choice(kept, ExclusionMode.INCLUDE, 5), choice(dup, ExclusionMode.EXCLUDE, 6)).counted)
        // A tie goes to the kept message's own choice.
        assertTrue(resolve(choice(kept, ExclusionMode.INCLUDE, 5), choice(dup, ExclusionMode.EXCLUDE, 5)).counted)
        assertFalse(resolve(choice(kept, ExclusionMode.EXCLUDE, 5), choice(dup, ExclusionMode.INCLUDE, 5)).counted)
    }

    @Test
    fun anUnknownModeIsIgnored() {
        val t = txn(id = 1)
        assertTrue(resolveOne(t, ExclusionEntity(t.smsHash, "SOMETHING_NEW", 5)).counted)
    }

    @Test
    fun aPaymentsPayeeKeyIsTheKeptMessagesElseTheEarliestDuplicates() {
        val kept = txn(id = 1, date = 2_000).copy(payeeKey = "vpa:swiggy@icici", hint = "REFUND")
        val late = txn(id = 2, date = 3_000, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1, payeeKey = "vpa:late@ybl")
        val early = txn(id = 3, date = 1_000, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1, payeeKey = "vpa:early@ybl", hint = "ATM")
        val withKey = PaymentResolver.resolve(listOf(late, kept, early), emptyMap()).single()
        assertEquals("vpa:swiggy@icici", withKey.payeeKey)
        assertEquals("REFUND", withKey.hint)

        val bare = kept.copy(payeeKey = null, hint = null)
        for (rows in listOf(listOf(bare, late, early), listOf(early, late, bare))) {
            val p = PaymentResolver.resolve(rows, emptyMap()).single()
            assertEquals("vpa:early@ybl", p.payeeKey)
            assertEquals("ATM", p.hint)
        }
        assertNull(resolveOne(txn(id = 4)).payeeKey)
    }

    private val trip = GroupEntity(id = 1, name = "Goa trip", createdAt = 0)
    private val wedding = GroupEntity(id = 2, name = "Wedding", createdAt = 0)

    private fun member(t: TransactionEntity, group: GroupEntity, at: Long) = GroupMemberEntity(group.id, t.smsHash, at)

    private fun groupOf(rows: List<TransactionEntity>, vararg members: GroupMemberEntity, groups: List<GroupEntity> = listOf(trip, wedding)) =
        PaymentResolver.resolve(rows, emptyMap(), groups = GroupBook(groups, members.toList())).single().group

    @Test
    fun aPaymentIsInTheGroupAnyOfItsMessagesIsIn() {
        val kept = txn(id = 1)
        val dup = txn(id = 2, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1)
        assertNull(groupOf(listOf(kept, dup)))
        assertEquals(trip, groupOf(listOf(kept, dup), member(kept, trip, 5)))
        // A message that joined after the payment was grouped carries no membership; the kept one's still counts.
        assertEquals(trip, groupOf(listOf(kept, dup), member(dup, trip, 5)))
    }

    @Test
    fun whenMergedMessagesAreInDifferentGroupsTheNewestAddedWins() {
        val kept = txn(id = 1)
        val dup = txn(id = 2, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1)
        assertEquals(wedding, groupOf(listOf(kept, dup), member(kept, trip, 5), member(dup, wedding, 6)))
        assertEquals(trip, groupOf(listOf(dup, kept), member(kept, trip, 7), member(dup, wedding, 6)))
        // A tie goes to the kept message's own group.
        assertEquals(trip, groupOf(listOf(kept, dup), member(kept, trip, 5), member(dup, wedding, 5)))
        assertEquals(wedding, groupOf(listOf(kept, dup), member(kept, wedding, 5), member(dup, trip, 5)))
    }

    @Test
    fun aMembershipOfAGroupThatIsGoneIsIgnored() {
        val kept = txn(id = 1)
        val dup = txn(id = 2, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1)
        assertNull(groupOf(listOf(kept), member(kept, wedding, 5), groups = listOf(trip)))
        assertEquals(trip, groupOf(listOf(kept, dup), member(kept, wedding, 9), member(dup, trip, 5), groups = listOf(trip)))
    }

    @Test
    fun aGroupNeverChangesWhetherAPaymentCounts() {
        val counted = txn(id = 1)
        val bill = txn(id = 2, status = TxnStatus.EXCLUDED)
        val book = GroupBook(listOf(trip), listOf(member(counted, trip, 5), member(bill, trip, 5)))
        val payments = PaymentResolver.resolve(listOf(counted, bill), emptyMap(), groups = book)
        assertEquals(listOf(true, false), payments.map { it.counted })
        assertEquals(listOf(trip, trip), payments.map { it.group })
        assertEquals(PaymentResolver.resolve(listOf(counted, bill), emptyMap()).map { it.copy(group = trip) }, payments)
    }

    private val purchase = txn(id = 10, amountPaise = 350_000, merchant = "FLIPKART")
    private val refund = txn(id = 11, type = "CREDIT", amountPaise = 120_000, date = 2_000_000)

    private fun resolveWith(rows: List<TransactionEntity>, moneyBack: MoneyBackBook, vararg choices: ExclusionEntity) =
        PaymentResolver.resolve(rows, choices.associateBy { it.smsHash }, moneyBack = moneyBack).associateBy { it.txn.id }

    @Test
    fun withNoMoneyBackAPaymentCountsItsWholeAmount() {
        val p = resolveOne(txn(id = 1))
        assertEquals(45_000L, p.countedPaise)
        assertEquals(0L, p.moneyBackPaise)
        assertEquals(0L, p.leftOutPaise)
        val excluded = resolveOne(txn(id = 1), choice(txn(id = 1), ExclusionMode.EXCLUDE, 5))
        assertEquals(0L, excluded.countedPaise)
        assertEquals(45_000L, excluded.leftOutPaise)
    }

    @Test
    fun aRefundLowersItsPurchaseAndLeavesReceived() {
        val p = resolveWith(listOf(purchase, refund), book(refund(1, refund, purchase, 120_000)))
        assertEquals(230_000L, p.getValue(10).countedPaise)
        assertEquals(120_000L, p.getValue(10).moneyBackPaise)
        assertEquals(0L, p.getValue(11).countedPaise)
        assertEquals(120_000L, p.getValue(11).moneyBackPaise)
        // Both still count: the link changes how much, never whether.
        assertTrue(p.values.all { it.counted })
    }

    @Test
    fun aFullRefundMakesThePurchaseCostNothing() {
        val full = refund.copy(amountPaise = 350_000)
        val p = resolveWith(listOf(purchase, full), book(refund(1, full, purchase, 350_000)))
        assertEquals(listOf(0L, 0L), p.values.map { it.countedPaise })
        assertEquals(listOf(0L, 0L), p.values.map { it.leftOutPaise })
    }

    @Test
    fun theUnlinkedRestOfACreditFollowsItsSwitch() {
        val big = refund.copy(amountPaise = 550_000)
        val links = book(refund(1, big, purchase, 350_000))
        assertEquals(200_000L, resolveWith(listOf(purchase, big), links).getValue(11).countedPaise)
        val excluded = resolveWith(listOf(purchase, big), links, choice(big, ExclusionMode.EXCLUDE, 5)).getValue(11)
        assertEquals(0L, excluded.countedPaise)
        assertEquals(200_000L, excluded.leftOutPaise)
        // The link applies whatever the switch says: the purchase is still refunded.
        assertEquals(0L, resolveWith(listOf(purchase, big), links, choice(big, ExclusionMode.EXCLUDE, 5)).getValue(10).countedPaise)
    }

    @Test
    fun aPurchaseLeftOutCountsNothingAndOnlyItsUnrefundedPartIsLeftOut() {
        for (left in listOf(choice(purchase, ExclusionMode.EXCLUDE, 5), null)) {
            val rows = listOf(if (left == null) purchase.copy(status = TxnStatus.EXCLUDED.name) else purchase, refund)
            val p = resolveWith(rows, book(refund(1, refund, purchase, 120_000)), *listOfNotNull(left).toTypedArray()).getValue(10)
            assertEquals(0L, p.countedPaise)
            assertEquals(230_000L, p.leftOutPaise)
        }
    }

    @Test
    fun linksOnAnyMessageOfEitherPaymentApplyOnce() {
        // The link was made while the duplicates were the kept messages; better messages took over since.
        val purchaseDup = txn(id = 12, amountPaise = 350_000, status = TxnStatus.DUPLICATE).copy(duplicateOf = 10)
        val refundDup = txn(id = 13, type = "CREDIT", amountPaise = 120_000, date = 2_000_100, status = TxnStatus.DUPLICATE).copy(duplicateOf = 11)
        val p = resolveWith(listOf(purchase, purchaseDup, refund, refundDup), book(refund(1, refundDup, purchaseDup, 120_000)))
        assertEquals(230_000L, p.getValue(10).countedPaise)
        assertEquals(0L, p.getValue(11).countedPaise)
        assertEquals(listOf(1L), p.getValue(10).moneyBack.map { it.link.id })
    }

    @Test
    fun aLinkToAMessageNoLongerReadCountsNothing() {
        val p = resolveWith(listOf(purchase), book(refund(1, refund, purchase, 120_000, creditRead = false)))
        assertEquals(350_000L, p.getValue(10).countedPaise)
        assertNull(p.getValue(10).moneyBack.single().other)
    }
}
