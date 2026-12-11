package dev.sprklmn.lekhya.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsParserTest {
    private val parser = SmsParser()

    private fun parse(body: String, sender: String = "AX-HDFCBK-S") = parser.parse(RawSms(id = 1, sender = sender, body = body, date = 1_000L))

    private fun txn(body: String, sender: String = "AX-HDFCBK-S"): ParseResult.Txn {
        val result = parse(body, sender)
        assertTrue("expected a transaction, got $result", result is ParseResult.Txn)
        return result as ParseResult.Txn
    }

    private fun rejected(body: String, sender: String = "AX-HDFCBK-S"): RejectReason {
        val result = parse(body, sender)
        assertTrue("expected a rejection, got $result", result is ParseResult.Rejected)
        return (result as ParseResult.Rejected).reason
    }

    // The six expected results from the plan.

    @Test
    fun upiDebitWithBalance() {
        val t = txn("Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA swiggy@icici (UPI Ref 427512345678). Avl Bal Rs 12,340.50")
        assertEquals(TxnType.DEBIT, t.type)
        assertEquals(45_000L, t.amountPaise)
        assertEquals("1234", t.accountLast4)
        assertEquals("Swiggy", t.merchant)
        assertEquals("427512345678", t.refNo)
        assertEquals("HDFCBK", t.bank)
        assertEquals(1_000L, t.date)
        assertFalse(t.cardBillPayment)
    }

    @Test
    fun creditCardSpendWithLimit() {
        val t = txn("INR 2,499.00 spent on Credit Card XX5678 at AMAZON on 01-10-26. Avl Lmt INR 45,000", sender = "JD-ICICIT-S")
        assertEquals(TxnType.DEBIT, t.type)
        assertEquals(249_900L, t.amountPaise)
        assertEquals("5678", t.accountLast4)
        assertEquals("Amazon", t.merchant)
        assertNull(t.refNo)
        assertEquals("ICICIT", t.bank)
    }

    @Test
    fun neftCredit() {
        val t = txn("Your A/c XX1234 is credited with Rs 50,000.00 on 30-09-26 by NEFT. Ref UTR123456789")
        assertEquals(TxnType.CREDIT, t.type)
        assertEquals(5_000_000L, t.amountPaise)
        assertEquals("1234", t.accountLast4)
        assertNull(t.merchant)
        assertEquals("123456789", t.refNo)
    }

    @Test
    fun otpIsRejected() = assertEquals(RejectReason.OTP, rejected("482913 is your OTP for txn of Rs 1,200 at Myntra"))

    @Test
    fun futureDebitIsRejected() =
        assertEquals(RejectReason.FUTURE, rejected("Rs 3,000 will be debited from your a/c on 05-10-26 for SIP"))

    @Test
    fun failedPaymentIsRejected() = assertEquals(RejectReason.FAILED, rejected("Payment of Rs 899 failed at Netflix"))

    // Balances and limits are never the amount.

    @Test
    fun balanceBeforeTheAmountIsSkipped() {
        val t = txn("Avl Bal Rs 12,340.50 in A/c XX1234 after Rs 300.00 debited for UPI Ref 427512345679")
        assertEquals(30_000L, t.amountPaise)
    }

    @Test
    fun bareBalanceIsSkipped() {
        val t = txn("A/c XX1234 credited with INR 1,500.00. Bal: INR 9,999.00")
        assertEquals(150_000L, t.amountPaise)
        assertEquals(TxnType.CREDIT, t.type)
    }

    @Test
    fun availableLimitBeforeTheAmountIsSkipped() {
        val t = txn("Available limit Rs 45,000 on card XX5678. Rs 1,250.75 spent at Zomato on 02-10-26", sender = "JD-ICICIT-S")
        assertEquals(125_075L, t.amountPaise)
        assertEquals("Zomato", t.merchant)
    }

    @Test
    fun balanceOnlyIsNoAmount() {
        assertEquals(RejectReason.NO_AMOUNT, rejected("Your A/c XX1234 has been credited. Avl Bal Rs 5,000.00"))
    }

    @Test
    fun balanceDoesNotSwallowReferenceNumber() {
        val t = txn("Rs 99 debited from A/c XX1234 to wallet balance. Ref 123456789012")
        assertEquals(9_900L, t.amountPaise)
        assertEquals("123456789012", t.refNo)
    }

    // Senders.

    @Test
    fun phoneNumberSenderIsRejected() =
        assertEquals(RejectReason.NOT_BANK_SENDER, rejected("Rs 500 debited from A/c XX1234", sender = "+919876543210"))

    @Test
    fun promotionalSenderIsRejected() =
        assertEquals(RejectReason.PROMO_SENDER, rejected("Rs 500 debited from A/c XX1234", sender = "AX-HDFCBK-P"))

    @Test
    fun senderHeaderVariants() {
        assertEquals("SBIUPI", txn("Rs 10 debited from A/c XX1234", sender = "JM-SBIUPI-T").bank)
        assertEquals("ICICIB", txn("Rs 10 debited from A/c XX1234", sender = "VM-ICICIB").bank)
        assertEquals("HDFCBK", txn("Rs 10 debited from A/c XX1234", sender = "HDFCBK").bank)
        assertEquals(RejectReason.NOT_BANK_SENDER, rejected("Rs 10 debited", sender = "AX-123456-S"))
    }

    // Other rejections and direction.

    @Test
    fun billReminderAndOffersAreRejected() {
        assertEquals(RejectReason.BILL_REMINDER, rejected("Your card XX5678 bill of Rs 5,000 is due on 10-10-26"))
        assertEquals(RejectReason.BILL_REMINDER, rejected("Minimum amount due Rs 500 for card XX5678"))
        assertEquals(RejectReason.PROMO, rejected("Get cashback up to Rs 500 on your next spend. Apply now"))
        assertEquals(RejectReason.PROMO, rejected("You have a pre-approved loan of Rs 5,00,000"))
        assertEquals(RejectReason.FAILED, rejected("Txn of Rs 250 on card XX5678 declined"))
    }

    @Test
    fun noDirectionWordsIsRejected() =
        assertEquals(RejectReason.NO_DIRECTION, rejected("Rs 500 noted on A/c XX1234"))

    @Test
    fun refundIsCredit() {
        val t = txn("Refund of Rs 299.00 for your order has been processed to card XX5678")
        assertEquals(TxnType.CREDIT, t.type)
        assertEquals(29_900L, t.amountPaise)
    }

    @Test
    fun nearestDirectionWordToTheAmountWins() {
        // "credited" is closer to the amount than "debited".
        val credit = txn("Rs 1,000.00 credited to A/c XX1234 from A/c XX9999 which was debited earlier")
        assertEquals(TxnType.CREDIT, credit.type)
        val debit = txn("Rs 1,000.00 debited from A/c XX1234 and credited to beneficiary A/c XX9999")
        assertEquals(TxnType.DEBIT, debit.type)
    }

    @Test
    fun sentToMerchantBeforeOn() {
        val t = txn("Sent Rs.450.00 From HDFC Bank A/C *1234 To SWIGGY LTD On 02/10/26 Ref 427512345678")
        assertEquals("Swiggy Ltd", t.merchant)
        assertEquals("1234", t.accountLast4)
        assertEquals("427512345678", t.refNo)
    }

    // The payee is only a UPI ID; the helpline footer "SMS BLOCK UPI to 7308080808" must not become the merchant.
    @Test
    fun sentToUpiIdIgnoresHelplineFooter() {
        val t = txn(
            "Sent Rs.5000.00\nFrom HDFC Bank A/C *5530\nTo arjunv731-1@okaxis\nOn 05/10/26\nRef 615208379069\n" +
                "Not You?\nCall 18002586161/SMS BLOCK UPI to 7308080808",
        )
        assertEquals("Arjunv", t.merchant)
        assertEquals(TxnType.DEBIT, t.type)
        assertEquals(500_000L, t.amountPaise)
        assertEquals("5530", t.accountLast4)
        assertEquals("615208379069", t.refNo)
    }

    @Test
    fun bareNumberIsNeverMerchant() {
        assertNull(txn("Rs 10 debited from A/c XX1234. SMS BLOCK UPI to 7308080808").merchant)
    }

    @Test
    fun cardBillPaymentIsFlagged() {
        assertTrue(txn("Rs 10,000.00 debited from A/c XX1234 towards Credit Card XX5678. Ref 998877665544").cardBillPayment)
        assertTrue(txn("Payment of Rs 10,000.00 received towards your credit card XX5678", sender = "JD-ICICIT-S").cardBillPayment)
    }

    @Test
    fun bankTemplateOverridesGenericResult() {
        val template = BankTemplate { _, _, generic ->
            if (generic is ParseResult.Txn) generic.copy(merchant = "Fixed") else generic
        }
        val result = SmsParser(mapOf("HDFCBK" to template)).parse(RawSms(1, "AX-HDFCBK-S", "Rs 10 debited from A/c XX1234 at SHOP on 01-10-26", 0))
        assertEquals("Fixed", (result as ParseResult.Txn).merchant)
        val other = SmsParser(mapOf("HDFCBK" to template)).parse(RawSms(1, "AX-ICICIB-S", "Rs 10 debited from A/c XX1234 at SHOP on 01-10-26", 0))
        assertEquals("Shop", (other as ParseResult.Txn).merchant)
    }

    // Helpers.

    @Test
    fun parsePaiseNeverUsesFloatingPoint() {
        assertEquals(249_900L, SmsParser.parsePaise("2,499.00"))
        assertEquals(120_000L, SmsParser.parsePaise("1,200"))
        assertEquals(45_050L, SmsParser.parsePaise("450.5"))
        assertEquals(1_999_999_999L, SmsParser.parsePaise("1,99,99,999.99"))
        assertNull(SmsParser.parsePaise("1.2.3"))
    }

    @Test
    fun normalizeUnifiesCurrency() {
        assertEquals("Rs 1 Rs 2 Rs 3 Rs 4", SmsParser.normalize("Rs.1  INR 2\n₹3 rs4"))
        assertEquals("5 hours 2 left", SmsParser.normalize("5 hours 2 left"))
    }

    @Test
    fun merchantCleanup() {
        assertEquals("Swiggy", SmsParser.cleanMerchant("swiggy@icici"))
        assertEquals("Amazon Pay", SmsParser.cleanMerchant("VPA AMAZON PAY on"))
        assertEquals("Big Bazaar", SmsParser.cleanMerchant("BIG BAZAAR 02-10-26"))
        assertEquals("Ramesh Kumar", SmsParser.cleanMerchant("ramesh.kumar123@okaxis"))
    }

    @Test
    fun looksFinancial() {
        assertTrue(SmsParser.looksFinancial("Rs 500 debited from your account"))
        assertFalse(SmsParser.looksFinancial("See you at 5"))
    }

    // One Rs 600 UPI payment reported by SBI and HDFC, each in its own reference shape.

    @Test
    fun sbiTransferCreditReadsRefNo() {
        val t = txn(UpiRefSamples.SBI, sender = "JD-SBIUPI-S")
        assertEquals(TxnType.CREDIT, t.type)
        assertEquals(60_000L, t.amountPaise)
        assertEquals("615203940498", t.refNo)
    }

    @Test
    fun hdfcCreditReadsBareUpiRef() {
        val t = txn(UpiRefSamples.HDFC)
        assertEquals(TxnType.CREDIT, t.type)
        assertEquals(60_000L, t.amountPaise)
        assertEquals("615203940498", t.refNo)
    }

    @Test
    fun refShapesFromOtherBanks() {
        val shapes = mapOf(
            "Rs 500.00 credited to A/c XX1234 on 02-10-26. UPI RRN: 427512345678" to "427512345678",
            "Rs 500.00 credited to A/c XX1234 on 02-10-26 by IMPS. IMPS Ref No. 427512345678" to "427512345678",
            "Rs 500.00 credited to A/c XX1234 on 02-10-26 via NEFT. UTR No: 427512345678" to "427512345678",
            "Rs 500.00 debited from A/c XX1234 on 02-10-26. UPI txn id 427512345678" to "427512345678",
            "Rs 500.00 debited from A/c XX1234 on 02-10-26. Reference number-427512345678" to "427512345678",
            "Rs 500.00 debited from A/c XX1234 on 02-10-26 (UPI Ref No 0427512345678)" to "427512345678",
        )
        shapes.forEach { (body, ref) -> assertEquals(body, ref, txn(body).refNo) }
    }

    @Test
    fun upiRefIsPreferredOverOtherNumbers() {
        val t = txn("Rs 500.00 credited to A/c XX1234 on 02-10-26. Txn ID 99887766 UPI Ref 427512345678")
        assertEquals("427512345678", t.refNo)
    }

    @Test
    fun accountsPhonesAmountsAndDatesAreNotRefs() {
        assertNull(txn("Rs 500.00 credited to A/c XX123456789012 on 02-10-26 via UPI").refNo)
        assertNull(txn("Rs 100000.00 credited to A/c XX1234 on 02-10-26 via UPI. Call 9876543210 if not you").refNo)
        assertNull(txn("Rs 500.00 debited from A/c XX1234 on 02-10-2026 for UPI 20261002 txn of Rs 123456").refNo)
    }

    // Payee keys: who the money went to or came from, exactly enough to tell payees apart.

    private val hdfcSentToUpiId =
        "Sent Rs.5000.00\nFrom HDFC Bank A/C *5530\nTo arjunv731-1@okaxis\nOn 05/10/26\nRef 615208379069\n" +
            "Not You?\nCall 18002586161/SMS BLOCK UPI to 7308080808"

    @Test
    fun payeeKeyIsTheUpiIdVerbatimInLowerCase() {
        assertEquals("vpa:swiggy@icici", txn("Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA swiggy@icici (UPI Ref 427512345678)").payeeKey)
        assertEquals("vpa:swiggy@icici", txn("Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA SWIGGY@ICICI (UPI Ref 427512345678)").payeeKey)
        assertEquals("vpa:arjunv731-1@okaxis", txn(hdfcSentToUpiId).payeeKey)
    }

    @Test
    fun twoPayeesWithOneMerchantNameKeepTwoKeys() {
        val first = txn("Sent Rs.500.00 from Kotak Bank AC X1234 to rahul1@ybl on 02-10-26. UPI Ref 427512345678.")
        val second = txn("Sent Rs.500.00 from Kotak Bank AC X1234 to rahul.2@okaxis on 02-10-26. UPI Ref 427512345679.")
        assertEquals(first.merchant, second.merchant)
        assertEquals("vpa:rahul1@ybl", first.payeeKey)
        assertEquals("vpa:rahul.2@okaxis", second.payeeKey)
    }

    @Test
    fun aPhoneNumberUpiIdHasAKeyButNoMerchant() {
        val t = txn("Sent Rs.250.00 from Kotak Bank AC X1234 to 9876543210@ybl on 02-10-26. UPI Ref 427512345678.")
        assertNull(t.merchant)
        assertEquals("vpa:9876543210@ybl", t.payeeKey)
    }

    @Test
    fun withoutAUpiIdTheMerchantNameIsTheKey() {
        val card = txn("INR 2,499.00 spent on Credit Card XX5678 at AMAZON PAY INDIA on 01-10-26. Avl Lmt INR 45,000", sender = "JD-ICICIT-S")
        assertEquals("name:AMAZON PAY INDIA", card.payeeKey)
        assertEquals("name:SWIGGY LTD", txn("Sent Rs.450.00 From HDFC Bank A/C *1234 To SWIGGY  LTD On 02/10/26 Ref 427512345678").payeeKey)
        assertNull(txn("Your A/c XX1234 is credited with Rs 50,000.00 on 30-09-26 by NEFT. Ref UTR123456789").payeeKey)
    }

    @Test
    fun aHelplineIsNeverAKey() {
        assertNull(txn("Rs 10 debited from A/c XX1234. SMS BLOCK UPI to 7308080808").payeeKey)
        assertNull(txn("Rs 10 debited from A/c XX1234. Call 18002586161 or write to care@hdfcbank.com").payeeKey)
    }

    @Test
    fun aCreditIsKeyedByItsPayer() {
        assertEquals("vpa:meerakps@okaxis", txn(UpiRefSamples.HDFC).payeeKey)
        assertEquals("vpa:ramesh@okaxis", txn("Rs 500 credited to your VPA me@ybl from ramesh@okaxis. UPI Ref 427512345678").payeeKey)
    }

    @Test
    fun aMandateNumberIsNotThePayee() {
        val t = txn("Rs.999.00 debited from A/c XX1234 on 05-10-26 towards APPLE MEDIA SERVICES. UMN 8a1b2c3d@hdfcbank")
        assertEquals("name:APPLE MEDIA SERVICES", t.payeeKey)
    }

    // Hints: the kind of payment the keywords name.

    @Test
    fun debitHints() {
        val hints = mapOf(
            "Rs 2,000.00 withdrawn from A/c XX1234 at ATM S1AW000123 on 02-10-26" to TxnHint.ATM,
            "Rs 5,000 debited from A/c XX1234 for cash withdrawal on 02-10-26" to TxnHint.ATM,
            "Rs 4,500.00 debited from A/c XX1234 towards NACH ACH-DR HDFC LOAN on 05-10-26" to TxnHint.LOAN,
            "Rs 4,500.00 debited from A/c XX1234 on 05-10-26 for EMI of loan A/c 99887766" to TxnHint.LOAN,
            "Rs 3,000.00 debited from A/c XX1234 via NACH for SIP in ABC Mutual Fund on 05-10-26" to TxnHint.SIP,
            "Rs 5,000.00 debited from A/c XX1234 towards mutual fund purchase on 05-10-26" to TxnHint.SIP,
            "Rs 500.00 debited from A/c XX1234 for FASTag recharge on 02-10-26" to TxnHint.FASTAG,
            "Rs 65.00 deducted from your FASTag wallet at ABC Toll Plaza on 02-10-26" to TxnHint.FASTAG,
            "Rs.999.00 debited from A/c XX1234 on 05-10-26 towards UPI Mandate (AutoPay) to APPLE MEDIA SERVICES. UPI Ref 527812345678" to TxnHint.MANDATE,
            "Rs 649.00 debited from A/c XX1234 on 05-10-26 for e-mandate payment to NETFLIX" to TxnHint.MANDATE,
            // A SIP collected by mandate keeps its own hint.
            "Rs 3,000.00 debited from A/c XX1234 on 05-10-26 towards SIP via UPI AutoPay" to TxnHint.SIP,
        )
        hints.forEach { (body, hint) -> assertEquals(body, hint, txn(body).hint) }
    }

    @Test
    fun creditHints() {
        val hints = mapOf(
            "Rs 85,000.00 credited to A/c XX1234 on 01-10-26 by NEFT. Info: SALARY FOR SEP 2026" to TxnHint.SALARY,
            "Refund of Rs 299.00 for your order has been processed to A/c XX1234" to TxnHint.REFUND,
            "Rs 450.00 credited to A/c XX1234 on 02-10-26, reversal of UPI txn 427512345678" to TxnHint.REFUND,
            "Rs 1,234.00 credited to A/c XX1234 on 30-09-26 as interest" to TxnHint.INTEREST,
            "Rs 50.00 credited to A/c XX1234 on 02-10-26 as cashback for your UPI payment" to TxnHint.CASHBACK,
        )
        hints.forEach { (body, hint) -> assertEquals(body, hint, txn(body).hint) }
    }

    @Test
    fun keywordsThatAreNotHints() {
        val none = listOf(
            // An insurance premium collected by NACH is not a loan.
            "Rs 12,000.00 debited from A/c XX1234 via NACH towards LIC premium on 05-10-26",
            "Rs 450.00 spent on ATM cum debit card XX1234 at SWIGGY on 02-10-26",
            "Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA swiggy@icici (UPI Ref 427512345678)",
            "Rs 500.00 credited to your salary account XX1234 from ramesh@okaxis on 02-10-26",
            // A credit keyword on a debit, and a debit keyword on a credit, are not this payment's kind.
            "Rs 450.00 debited from A/c XX1234 on 02-10-26, refund will be processed if the order fails",
            "Rs 500.00 credited to A/c XX1234 from ramesh@okaxis for loan repayment on 02-10-26",
        )
        none.forEach { body -> assertNull(body, txn(body).hint) }
    }
}

object UpiRefSamples {
    const val SBI = "Dear SBI User, your A/c X5530-credited by Rs.600 on 01Oct26 transfer from K P S MEERA Ref No 615203940498 -SBI"
    const val HDFC = "Credit Alert!\nRs.600.00 credited to HDFC Bank A/c XX5530 on 01-10-26 from VPA meerakps@okaxis (UPI 615203940498)"
}
