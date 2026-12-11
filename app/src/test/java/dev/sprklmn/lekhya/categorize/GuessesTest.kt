package dev.sprklmn.lekhya.categorize

import dev.sprklmn.lekhya.parser.TxnHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuessesTest {
    private fun key(payeeKey: String) = MerchantDictionary.guess(payeeKey)?.seedKey

    @Test
    fun wellKnownMerchantsAreGuessedFromTheirUpiId() {
        assertEquals(Guess(BuiltInCategories.FOOD_DELIVERY, "Swiggy"), MerchantDictionary.guess("vpa:swiggy@icici"))
        assertEquals(BuiltInCategories.FOOD_DELIVERY, key("vpa:swiggy.rzp@icici"))
        assertEquals(BuiltInCategories.FOOD_DELIVERY, key("vpa:zomato1@hdfcbank"))
        assertEquals(BuiltInCategories.CABS, key("vpa:ola.money@axisbank"))
        assertEquals(BuiltInCategories.MEDICINES, key("vpa:1mg.payments@icici"))
        assertEquals(BuiltInCategories.FUEL, key("name:BPCL KOCHI"))
    }

    @Test
    fun aLongNameAlsoMatchesTheStartOfAUpiIdAndTheLongestWins() {
        assertEquals(BuiltInCategories.SHOPPING, key("vpa:amazonpayments@apl"))
        assertEquals(BuiltInCategories.GROCERIES, key("vpa:swiggyinstamart@icici"))
        assertEquals(BuiltInCategories.GROCERIES, key("vpa:jiomartgrocery@jio"))
        assertEquals(BuiltInCategories.STREAMING, key("vpa:jiocinemapremium@jio"))
    }

    @Test
    fun aNameIsNeverFoundInsideAnotherWord() {
        assertNull(MerchantDictionary.guess("name:MOTOROLA STORE"))
        assertNull(MerchantDictionary.guess("vpa:motorola@icici"))
        // Short names and people's names only match whole: Uberoi and Olaf are people.
        assertNull(MerchantDictionary.guess("vpa:uberoi.amit@okaxis"))
        assertNull(MerchantDictionary.guess("vpa:olaf12@ybl"))
        assertNull(MerchantDictionary.guess("vpa:apolloraj@okicici"))
        assertNull(MerchantDictionary.guess("vpa:rahul1@ybl"))
        assertNull(MerchantDictionary.guess(null))
    }

    @Test
    fun aCardMerchantIsGuessedFromAWholeWordOfItsName() {
        assertEquals(Guess(BuiltInCategories.SHOPPING, "Amazon"), MerchantDictionary.guess("name:AMAZON PAY INDIA"))
        assertEquals(BuiltInCategories.CABS, key("name:UBER INDIA"))
        assertEquals(BuiltInCategories.TRAINS, key("name:IRCTC"))
        // A merchant name gets no prefix match: only a UPI ID's does.
        assertNull(MerchantDictionary.guess("name:AMAZONIA CAFE"))
    }

    @Test
    fun hintsNameTheirCategory() {
        assertEquals(Guess(BuiltInCategories.CASH, "ATM withdrawal"), HintCategories.guess(TxnHint.ATM))
        assertEquals(BuiltInCategories.SALARY, HintCategories.guess(TxnHint.SALARY)?.seedKey)
        assertEquals(BuiltInCategories.REFUND, HintCategories.guess(TxnHint.REFUND)?.seedKey)
        assertEquals(BuiltInCategories.EMI, HintCategories.guess(TxnHint.LOAN)?.seedKey)
        assertEquals(BuiltInCategories.MUTUAL_FUNDS, HintCategories.guess(TxnHint.SIP)?.seedKey)
        assertEquals(BuiltInCategories.TOLLS_PARKING, HintCategories.guess(TxnHint.FASTAG)?.seedKey)
        assertEquals(BuiltInCategories.INTEREST, HintCategories.guess(TxnHint.INTEREST)?.seedKey)
        assertEquals(BuiltInCategories.INTEREST, HintCategories.guess(TxnHint.CASHBACK)?.seedKey)
        // AutoPay says a payment recurs, not what it is for.
        assertNull(HintCategories.guess(TxnHint.MANDATE))
    }

    @Test
    fun paymentGatewaysAreSharedPayees() {
        assertTrue(SharedPayees.isShared("vpa:razorpay@icici"))
        assertTrue(SharedPayees.isShared("vpa:razorpaypayments@hdfcbank"))
        assertTrue(SharedPayees.isShared("vpa:payu.merchant@hdfcbank"))
        assertTrue(SharedPayees.isShared("vpa:billdesk@hdfcbank"))
        assertTrue(SharedPayees.isShared("vpa:cashfree@yesbank"))
        assertTrue(SharedPayees.isShared("name:RAZORPAY SOFTWARE"))
        // A merchant's own ID at a gateway is that merchant.
        assertFalse(SharedPayees.isShared("vpa:swiggy.rzp@icici"))
        assertFalse(SharedPayees.isShared("vpa:swiggy@icici"))
        assertFalse(SharedPayees.isShared(null))
    }

    @Test
    fun theBuiltInsHaveUniqueKeysAndOnlySelfTransferIsLeftOutOfTheTotals() {
        val all = BuiltInCategories.ALL + BuiltInCategories.SUBCATEGORIES
        assertEquals(all.size, all.map { it.key }.toSet().size)
        assertEquals(listOf(BuiltInCategories.SELF_TRANSFER), all.filter { it.excludes }.map { it.key })
        // Every guess points at a built-in.
        val keys = all.map { it.key }.toSet()
        TxnHint.entries.forEach { hint -> HintCategories.guess(hint)?.let { assertTrue(hint.name, it.seedKey in keys) } }
    }

    @Test
    fun builtInSubcategoriesSitUnderATopLevelBuiltInOfTheSameKind() {
        val tops = BuiltInCategories.ALL.associateBy { it.key }
        BuiltInCategories.ALL.forEach { assertNull(it.key, it.parent) }
        BuiltInCategories.SUBCATEGORIES.forEach { sub ->
            val parent = tops[sub.parent]
            assertTrue(sub.key, parent != null)
            assertEquals(sub.key, parent!!.kind, sub.kind)
            assertEquals(sub.parent, BuiltInCategories.parentOf(sub.key))
        }
        assertNull(BuiltInCategories.parentOf(BuiltInCategories.TRANSPORT))
    }
}
