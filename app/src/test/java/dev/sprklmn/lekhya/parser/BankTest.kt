package dev.sprklmn.lekhya.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BankTest {
    private val parser = SmsParser()

    private fun payingBank(sender: String, body: String = "Rs 450.00 debited from A/c XX1234 to VPA swiggy@icici. Ref 427512345678") =
        (parser.parse(RawSms(id = 1, sender = sender, body = body, date = 0)) as ParseResult.Txn).payingBank

    @Test
    fun eachListedBankIsReadFromItsSender() {
        assertEquals(Bank.HDFC, payingBank("AX-HDFCBK-S"))
        assertEquals(Bank.SBI, payingBank("VM-SBIUPI"))
        assertEquals(Bank.SBI, payingBank("JD-SBIINB-T"))
        assertEquals(Bank.KOTAK, payingBank("AD-KOTAKB-S"))
        assertEquals(Bank.AXIS, payingBank("BZ-AXISBK"))
        assertEquals(Bank.ICICI, payingBank("JD-ICICIT-S", "INR 2,499.00 spent on Credit Card XX5678 at AMAZON on 01-10-26"))
        assertEquals(Bank.ICICI, payingBank("VM-ICICIB"))
        assertEquals(Bank.PLUXEE, payingBank("VM-PLUXEE-S", "Rs 250.00 spent on your Pluxee card XX4321 at ZOMATO"))
    }

    @Test
    fun aUpiAppOrUnlistedSenderHasNoBank() {
        assertNull(payingBank("VM-PHONPE-S"))
        assertNull(payingBank("AX-YESBNK-S"))
    }

    @Test
    fun theBodyNamesTheOwnersAccountButNeverThePayees() {
        assertEquals(Bank.AXIS, payingBank("VM-PHONPE-S", "Paid Rs 450.00 to Swiggy from your Axis Bank A/c XX1234"))
        assertNull(payingBank("VM-PHONPE-S", "Paid Rs 450.00 to Ravi's HDFC Bank A/c XX9876"))
    }
}
