package dev.sprklmn.lekhya.ui

import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.txn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentSearchTest {
    private fun payment(id: Long, merchant: String?, amountPaise: Long = 45_000, date: Long = 0, payeeKey: String? = null) = Payment(
        txn(id = id, merchant = merchant, amountPaise = amountPaise, date = date),
        listOf("hash-$id"),
        counted = true,
        exclusion = null,
        userMode = null,
        payeeKey = payeeKey,
    )

    @Test
    fun findsByPayeeNameOrUpiIdIgnoringCase() {
        val swiggy = payment(1, "Swiggy", payeeKey = "vpa:swiggy.rzp@icici")
        val person = payment(2, null, payeeKey = "vpa:9876543210@ybl")
        assertTrue(PaymentSearch.matches(swiggy, "swig"))
        assertTrue(PaymentSearch.matches(swiggy, "RZP@"))
        assertTrue(PaymentSearch.matches(person, "98765"))
        assertFalse(PaymentSearch.matches(swiggy, "zomato"))
        assertTrue(PaymentSearch.matches(swiggy, "  "))
        assertTrue(PaymentSearch.matches(swiggy.copy(description = "Dinner with Asha"), "asha"))
    }

    @Test
    fun findsByAmountInRupees() {
        val rent = payment(1, "Ramesh", amountPaise = 2_500_000)
        val coffee = payment(2, "Cafe", amountPaise = 45_050)
        assertTrue(PaymentSearch.matches(rent, "25000"))
        assertTrue(PaymentSearch.matches(rent, "₹25,000"))
        assertTrue(PaymentSearch.matches(rent, "Rs 25,000.00"))
        assertTrue(PaymentSearch.matches(coffee, "450.5"))
        assertFalse(PaymentSearch.matches(coffee, "451"))
        assertFalse(PaymentSearch.matches(rent, "₹"))
    }

    @Test
    fun paymentsNearestTheGroupsDatesComeFirst() {
        val inside = payment(1, "a", date = 100)
        val justBefore = payment(2, "b", date = 90)
        val wellAfter = payment(3, "c", date = 400)
        val justAfter = payment(4, "d", date = 220)
        val all = listOf(wellAfter, justBefore, inside, justAfter)
        assertEquals(listOf(1L, 2L, 4L, 3L), PaymentSearch.nearest(all, first = 100, last = 200).map { it.txn.id })
        // An empty group: newest first.
        assertEquals(listOf(3L, 4L, 1L, 2L), PaymentSearch.nearest(all, first = null, last = null).map { it.txn.id })
    }
}
