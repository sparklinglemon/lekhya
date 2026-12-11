package dev.sprklmn.lekhya.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How money links reach payments: through any message of each side, capped, oldest first, and only while both are read. */
class MoneyBackBookTest {
    private val purchase = txn(id = 1, amountPaise = 200_000, merchant = "AMAZON")
    private val refund = txn(id = 2, type = "CREDIT", amountPaise = 200_000, date = 2_000_000)

    private fun paise(links: List<MoneyBack>) = links.map { it.paise }

    @Test
    fun aLinkIsSeenFromBothSides() {
        val b = book(refund(1, refund, purchase, 150_000))
        assertEquals(listOf(150_000L), paise(b.linksOf(listOf(refund.smsHash), "CREDIT")))
        assertEquals(listOf(150_000L), paise(b.linksOf(listOf(purchase.smsHash), "DEBIT")))
        assertEquals(linked(purchase), b.linksOf(listOf(refund.smsHash), "CREDIT").single().other)
        assertEquals(linked(refund), b.linksOf(listOf(purchase.smsHash), "DEBIT").single().other)
        // Each side only from its own direction.
        assertEquals(emptyList<MoneyBack>(), b.linksOf(listOf(refund.smsHash), "DEBIT"))
    }

    @Test
    fun refundsNeverAddUpToMoreThanThePurchaseAndTheOldestKeepTheirs() {
        val second = txn(id = 3, type = "CREDIT", amountPaise = 150_000, date = 3_000_000)
        // Linked in this order, then (say) a parser change made the purchase smaller.
        val small = purchase.copy(amountPaise = 250_000)
        val b = book(refund(2, second, small, 150_000, at = 20), refund(1, refund, small, 150_000, at = 10))
        val links = b.linksOf(listOf(small.smsHash), "DEBIT")
        assertEquals(listOf(1L, 2L), links.map { it.link.id })
        assertEquals(listOf(150_000L, 100_000L), paise(links))
        assertEquals(listOf(false, true), links.map { it.capped })
        // The part that no longer fits stays on the credit, so it counts in Received again.
        assertEquals(listOf(100_000L), paise(b.linksOf(listOf(second.smsHash), "CREDIT")))
    }

    @Test
    fun aCreditsLinksNeverAddUpToMoreThanTheCredit() {
        val shoes = txn(id = 4, amountPaise = 300_000, date = 500_000)
        val b = book(refund(1, refund, purchase, 150_000, at = 1), refund(2, refund, shoes, 150_000, at = 2))
        assertEquals(listOf(150_000L, 50_000L), paise(b.linksOf(listOf(refund.smsHash), "CREDIT")))
        assertEquals(listOf(50_000L), paise(b.linksOf(listOf(shoes.smsHash), "DEBIT")))
    }

    @Test
    fun aLinkWhoseOtherSideIsNotReadTakesNothingOff() {
        val gone = book(refund(1, refund, purchase, 200_000, creditRead = false))
        val onPurchase = gone.linksOf(listOf(purchase.smsHash), "DEBIT").single()
        assertEquals(0L, onPurchase.paise)
        assertNull(onPurchase.other)
        assertFalse(onPurchase.capped)
        val purchaseGone = book(refund(1, refund, purchase, 200_000, purchaseRead = false))
        assertEquals(0L, purchaseGone.linksOf(listOf(refund.smsHash), "CREDIT").single().paise)
    }

    @Test
    fun linksOnSeveralMessagesOfAPaymentAreGatheredAndShareItsCap() {
        // Two credits linked on their own, then merged into one payment: 2,000 + 2,000 linked on a 2,000 credit.
        val dup = txn(id = 5, type = "CREDIT", amountPaise = 200_000, date = 2_000_100, status = TxnStatus.DUPLICATE).copy(duplicateOf = 2)
        val other = txn(id = 6, amountPaise = 200_000, date = 900_000)
        val b = book(refund(1, refund, purchase, 200_000, at = 1), refund(2, dup, other, 200_000, at = 2))
        assertEquals(listOf(200_000L, 0L), paise(b.linksOf(listOf(refund.smsHash, dup.smsHash), "CREDIT")))
        assertTrue(b.linksOf(listOf(other.smsHash), "DEBIT").single().capped)
    }

    @Test
    fun aKindFromANewerVersionIsLeftAlone() {
        val row = refund(1, refund, purchase, 200_000).let { it.copy(link = it.link.copy(kind = "SOMETHING_NEW")) }
        val b = MoneyBackBook(listOf(row), emptyList())
        assertEquals(emptyList<MoneyBack>(), b.linksOf(listOf(refund.smsHash), "CREDIT"))
        assertEquals(emptyList<MoneyBack>(), b.linksOf(listOf(purchase.smsHash), "DEBIT"))
    }

    @Test
    fun aDismissalOnAnyMessageOfTheCreditApplies() {
        val dup = refund.copy(id = 9, smsHash = "dup-hash")
        val notThis = book(dismissals = listOf(LinkDismissalEntity(dup.smsHash, LinkDismissalEntity.refund("other-hash"), 1)))
        assertTrue(notThis.dismissed(listOf(refund.smsHash, dup.smsHash), listOf(purchase.smsHash, "other-hash")))
        assertFalse(notThis.dismissed(listOf(refund.smsHash, dup.smsHash), listOf(purchase.smsHash)))
        assertFalse(notThis.notARefund(listOf(refund.smsHash, dup.smsHash)))
        val notARefund = book(dismissals = listOf(LinkDismissalEntity(refund.smsHash, LinkDismissalEntity.ANY, 1)))
        assertTrue(notARefund.dismissed(listOf(refund.smsHash), listOf(purchase.smsHash)))
        assertTrue(notARefund.notARefund(listOf(refund.smsHash)))
    }
}
