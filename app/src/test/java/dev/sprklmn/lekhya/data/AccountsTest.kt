package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.parser.Bank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Accounts worked out from a payment's bank and digits, and the By account card. */
class AccountsTest {
    private val range = MonthRange(1_000, 2_000)

    private fun payment(id: Long, amount: Long, last4: String?, bank: Bank? = Bank.HDFC, header: String? = "HDFCBK", type: String = "DEBIT", date: Long = 1_500) =
        txn(id = id, type = type, amountPaise = amount, account = last4, bank = header, date = date).copy(payingBank = bank?.name)

    @Test
    fun anAccountIsItsBankAndDigitsOrTheSenderHeaderForABankLekhyaDoesNotList() {
        assertEquals("HDFC/4821", AccountKey.of(Bank.HDFC, "HDFCBK", "4821")?.text)
        assertEquals("HDFC ••4821", AccountKey.of(Bank.HDFC, "HDFCBK", "4821")?.label)
        assertEquals("HDFC/", AccountKey.of(Bank.HDFC, null, null)?.text)
        assertEquals("HDFC", AccountKey.of(Bank.HDFC, null, null)?.label)
        assertEquals("IDFCFB ••1111", AccountKey.of(null, "idfcfb", "1111")?.label)
        // A UPI app's message names neither.
        assertNull(AccountKey.of(null, "PAYTMB", null))
        assertNull(AccountKey.of(null, null, "1111"))
        listOf(AccountKey("HDFC", "4821"), AccountKey("HDFC", null), AccountKey("IDFCFB", "1111")).forEach {
            assertEquals(it, AccountKey.parse(it.text))
        }
        assertNull(AccountKey.parse("/1234"))
    }

    @Test
    fun aPaymentTakesItsDigitsFromADuplicateWhenTheKeptMessageHasNone() {
        val kept = payment(1, 45_000, null)
        val duplicate = payment(2, 45_000, "4821").copy(status = TxnStatus.DUPLICATE.name, duplicateOf = 1)
        val p = PaymentResolver.resolve(listOf(kept, duplicate), emptyMap()).single()
        assertEquals("HDFC/4821", p.account?.text)
    }

    @Test
    fun theBreakdownAddsUpToSpentAndReceivedWithTheUnknownAccountLast() {
        val rows = listOf(
            payment(1, 10_000, "4821"),
            payment(2, 30_000, "4821"),
            payment(3, 50_000, "9900", bank = Bank.AXIS, header = "AXISBK"),
            payment(4, 20_000, null, bank = null, header = "PAYTMB"),
            payment(5, 70_000, "4821", type = "CREDIT"),
            payment(6, 99_000, "4821", date = 5_000),
        )
        val excluded = payment(7, 40_000, "9900", bank = Bank.AXIS, header = "AXISBK")
        val payments = PaymentResolver.resolve(rows + excluded, mapOf(excluded.smsHash to ExclusionEntity(excluded.smsHash, ExclusionMode.EXCLUDE.name, 1)))
        val breakdown = AccountBreakdown.of(payments, range, mapOf("HDFC/4821" to "Salary"))

        assertEquals(listOf("AXIS/9900", "HDFC/4821", null), breakdown.map { it.account?.text })
        assertEquals(listOf("Axis ••9900", "Salary", AccountSpend.UNKNOWN), breakdown.map { it.label })
        assertEquals(listOf(50_000L, 40_000L, 20_000L), breakdown.map { it.spentPaise })
        assertEquals(listOf(0L, 70_000L, 0L), breakdown.map { it.receivedPaise })
        val totals = MonthTotals.of(payments, range)
        assertEquals(totals.spentPaise, breakdown.sumOf { it.spentPaise })
        assertEquals(totals.receivedPaise, breakdown.sumOf { it.receivedPaise })
    }

    @Test
    fun everyKnownAccountIsListedTheMostRecentlyUsedFirst() {
        val payments = PaymentResolver.resolve(
            listOf(payment(1, 100, "4821", date = 10), payment(2, 100, "9900", bank = Bank.AXIS, date = 30), payment(3, 100, "4821", date = 20), payment(4, 100, null, bank = null, header = null)),
            emptyMap(),
        )
        val uses = AccountUses.of(payments, mapOf("HDFC/4821" to "Salary"))
        assertEquals(listOf("Axis ••9900" to 1, "Salary" to 2), uses.map { it.label to it.payments })
    }
}
