package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.data.Dedup.Resolution
import dev.sprklmn.lekhya.data.Dedup.Rule
import dev.sprklmn.lekhya.parser.RawSms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DedupTest {
    private val minute = 60_000L

    @Test
    fun sameRefAndAmountIsOnePayment() {
        val existing = txn(id = 1, ref = "427512345678", merchant = "Swiggy")
        val new = txn(ref = "427512345678", account = null, merchant = null, date = existing.date + 3 * 60 * minute)
        assertEquals(Resolution.NewIsDuplicate(1, Rule.SAME_REF, TxnStatus.COUNTED), Dedup.resolve(new, listOf(existing)))
    }

    @Test
    fun sameRefKeepsTheOneWithMoreFields() {
        val existing = txn(id = 1, ref = "427512345678", account = null)
        val new = txn(ref = "427512345678", merchant = "Swiggy")
        assertEquals(Resolution.ReplacesExisting(1, Rule.SAME_REF, TxnStatus.COUNTED), Dedup.resolve(new, listOf(existing)))
    }

    @Test
    fun sameRefDifferentAmountIsNotADuplicate() {
        val existing = txn(id = 1, ref = "427512345678", amountPaise = 100)
        assertEquals(Resolution.Unique, Dedup.resolve(txn(ref = "427512345678"), listOf(existing)))
    }

    @Test
    fun selfTransferDebitAndCreditWithOneUtrBothCount() {
        val debit = txn(id = 1, type = "DEBIT", ref = "123456789", account = "1234")
        val credit = txn(type = "CREDIT", ref = "123456789", account = "9876")
        assertEquals(Resolution.Unique, Dedup.resolve(credit, listOf(debit)))
    }

    @Test
    fun sameAmountAccountWithinFiveMinutesMerges() {
        val existing = txn(id = 1, ref = null, date = 0)
        val new = txn(ref = null, date = 4 * minute)
        assertEquals(
            Resolution.NewIsDuplicate(1, Rule.SAME_AMOUNT_ACCOUNT_TIME, TxnStatus.COUNTED),
            Dedup.resolve(new, listOf(existing)),
        )
    }

    @Test
    fun sameAmountAccountWhenOnlyOneHasARefMerges() {
        val existing = txn(id = 1, ref = null, date = 0)
        val new = txn(ref = "427512345678", date = minute)
        // The new one has one more field (the ref), so it is kept.
        assertEquals(
            Resolution.ReplacesExisting(1, Rule.SAME_AMOUNT_ACCOUNT_TIME, TxnStatus.COUNTED),
            Dedup.resolve(new, listOf(existing)),
        )
    }

    @Test
    fun differentRefsWithinFiveMinutesStaySeparate() {
        val existing = txn(id = 1, ref = "111111111", date = 0)
        val new = txn(ref = "222222222", date = minute)
        assertEquals(Resolution.Unique, Dedup.resolve(new, listOf(existing)))
    }

    @Test
    fun outsideFiveMinutesOrOtherAccountStaysSeparate() {
        val existing = txn(id = 1, date = 0)
        assertEquals(Resolution.Unique, Dedup.resolve(txn(date = 5 * minute + 1), listOf(existing)))
        assertEquals(Resolution.Unique, Dedup.resolve(txn(account = "9999", date = minute), listOf(existing)))
        assertEquals(Resolution.Unique, Dedup.resolve(txn(account = null, date = minute), listOf(txn(id = 1, account = null, date = 0))))
    }

    @Test
    fun ruleThreeAppliesToDebitsOnly() {
        val existing = txn(id = 1, type = "CREDIT", date = 0)
        assertEquals(Resolution.Unique, Dedup.resolve(txn(type = "CREDIT", date = minute), listOf(existing)))
    }

    @Test
    fun duplicatesAreNeverMatchedAgain() {
        val existing = txn(id = 1, ref = "427512345678", status = TxnStatus.DUPLICATE)
        assertEquals(Resolution.Unique, Dedup.resolve(txn(ref = "427512345678"), listOf(existing)))
    }

    @Test
    fun cardBillPaymentExclusionSurvivesTheMerge() {
        val existing = txn(id = 1, ref = "998877665544", status = TxnStatus.EXCLUDED, account = null)
        val new = txn(ref = "998877665544", merchant = "Card")
        assertEquals(Resolution.ReplacesExisting(1, Rule.SAME_REF, TxnStatus.EXCLUDED), Dedup.resolve(new, listOf(existing)))
        val excludedNew = txn(ref = "998877665544", account = null, status = TxnStatus.EXCLUDED)
        assertEquals(
            Resolution.NewIsDuplicate(1, Rule.SAME_REF, TxnStatus.EXCLUDED),
            Dedup.resolve(excludedNew, listOf(txn(id = 1, ref = "998877665544"))),
        )
    }

    @Test
    fun upiAppMessageBeforeTheBanksIsOnePaymentInEitherOrder() {
        val app = txn(id = 1, account = null, merchant = "Swiggy", bank = "PHONPE", date = 0)
        val bank = txn(id = 2, ref = "427512345678", bank = "HDFCBK", date = 2 * minute).copy(payingBank = "HDFC")
        // The bank's message has more fields filled, so it is kept either way.
        assertEquals(Resolution.ReplacesExisting(1, Rule.BANK_AND_APP, TxnStatus.COUNTED), Dedup.resolve(bank, listOf(app)))
        assertEquals(Resolution.NewIsDuplicate(2, Rule.BANK_AND_APP, TxnStatus.COUNTED), Dedup.resolve(app, listOf(bank)))
    }

    @Test
    fun upiAppAndBankMessagesThatDisagreeStayApart() {
        val app = txn(id = 1, account = "9999", bank = "PHONPE", date = 0)
        val bank = txn(bank = "HDFCBK", date = minute).copy(payingBank = "HDFC")
        assertEquals(Resolution.Unique, Dedup.resolve(bank, listOf(app)))
        // Two banks' messages are two payments, not a bank's and an app's.
        assertEquals(Resolution.Unique, Dedup.resolve(bank, listOf(txn(id = 1, account = null, bank = "AXISBK"))))
    }

    @Test
    fun smsHashMatchesSameSenderBodyAndMinute() {
        val sms = RawSms(id = null, sender = "AX-HDFCBK-S", body = "Rs 10 debited", date = 0, dateSent = 10 * minute + 5_000)
        assertEquals(SmsHash.of(sms), SmsHash.of(sms.copy(id = 42, date = 99, dateSent = 10 * minute + 59_000)))
        assertNotEquals(SmsHash.of(sms), SmsHash.of(sms.copy(dateSent = 11 * minute)))
        assertNotEquals(SmsHash.of(sms), SmsHash.of(sms.copy(body = "Rs 11 debited")))
    }
}
