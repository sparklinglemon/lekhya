package dev.sprklmn.lekhya.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Step 4's evidence rule: a message counts only when a completed debit or credit verb is attached to an
 * amount. Covers every diagnosis sample ([EvidenceSamples]) and the falsification property behind the rule.
 */
class EvidenceRuleTest {
    private val parser = SmsParser()

    private fun describe(result: ParseResult) = when (result) {
        is ParseResult.Txn -> "${result.type} ${result.amountPaise}"
        is ParseResult.Rejected -> result.reason.name
    }

    @Test
    fun everySampleGivesItsExpectedResult() {
        val wrong = EvidenceSamples.ALL.mapNotNull { s ->
            val result = parser.parse(s.raw())
            val want = if (s.shouldCount) "${s.expected} ${SmsParser.parsePaise(s.amount!!)}" else s.expected
            val got = describe(result)
            if (got == want) null else "${s.id}: expected $want, got $got"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun mandateCollectRequestAndAirtelBillAreNotCounted() {
        val m1 = EvidenceSamples.SHOULD_REJECT.single { it.id == "M1" }
        val a1 = EvidenceSamples.SHOULD_REJECT.single { it.id == "A1" }
        assertEquals(ParseResult.Rejected(RejectReason.REQUEST), parser.parse(m1.raw()))
        assertEquals(ParseResult.Rejected(RejectReason.BILL_NOTICE), parser.parse(a1.raw()))
    }

    @Test
    fun executedMandateStillCounts() {
        for (id in listOf("G2", "G3", "G7")) {
            val t = parser.parse(EvidenceSamples.SHOULD_COUNT.single { it.id == id }.raw()) as ParseResult.Txn
            assertEquals(TxnType.DEBIT, t.type)
            assertEquals(99_900L, t.amountPaise)
            assertEquals("1234", t.accountLast4)
        }
    }

    @Test
    fun sbiAmountWithoutCurrencyIsRead() {
        val t = parser.parse(EvidenceSamples.SHOULD_COUNT.single { it.id == "G1" }.raw()) as ParseResult.Txn
        assertEquals(15_000L, t.amountPaise)
        assertEquals("1234", t.accountLast4)
        assertEquals("406512345678", t.refNo)
        assertTrue(SmsParser.looksFinancial("Dear UPI user A/C X1234 debited by 150.0 on date 05Mar24"))
    }

    @Test
    fun boundAmountIsUsedNotTheFirstAmount() {
        val t = parser.parse(RawSms(1, "AX-HDFCBK-S", "Loan EMI Rs 2,000.00. Rs 500.00 debited from A/c XX1234 towards part payment.", 0)) as ParseResult.Txn
        assertEquals(50_000L, t.amountPaise)
    }

    @Test
    fun verbThatHasNotHappenedIsNotEvidence() {
        for (body in listOf(
            "Rs 500.00 to be debited from A/c XX1234 on 05-10-26",
            "Rs 500.00 shall be debited from A/c XX1234 on approval",
            "Amount would be debited by Rs 500.00 from A/c XX1234",
            "Rs 500.00 for A/c XX1234. Ignore if already paid.",
            "Rs 500.00 for A/c XX1234 is not paid",
        )) {
            val result = parser.parse(RawSms(1, "AX-HDFCBK-S", body, 0))
            assertTrue("$body -> $result", result is ParseResult.Rejected)
        }
    }

    @Test
    fun pendingCreditIsNotEvidence() {
        for (body in listOf(
            "Rs 500.00 will be credited to your A/c XX1234 on 05-10-26",
            "Rs 500.00 to be credited to your A/c XX1234",
            "Rs 500.00 shall be credited to your A/c XX1234 on approval",
            "Refund of Rs 500.00 for your order has been initiated",
            "Refund of Rs 500.00 will be processed to your A/c XX1234",
            "Rs 500.00 will be credited back. Credited in 5-7 working days to A/c XX1234",
            "Your refund of Rs 500.00 for order 123 is being processed and will reflect in your account within 2-4 business days",
            "Refund of Rs 500.00 for your order is under process",
            "Refund of Rs 500.00 has been initiated and will get credited to your A/c XX1234 within 5-7 working days",
            "Refund of Rs 500.00 has been initiated; it will be credited after it is processed",
            "Refund of Rs 500.00 would be credited to your A/c XX1234",
            "Rs 500.00 will get credited to your A/c XX1234",
            "Your A/c XX1234 will get debited with Rs 999.00 on 05-10-26",
            "Your A/c XX1234 will be auto-debited for Rs 999.00 on 05-10-26",
            "Your A/c XX1234 will shortly be debited with Rs 999.00",
            "Your A/c XX1234 will be automatically debited with Rs 999.00",
            "Your A/c XX1234 shall be duly credited with Rs 500.00",
            "Your A/c XX1234 will also get credited with Rs 500.00",
        )) {
            val result = parser.parse(RawSms(1, "AX-HDFCBK-S", body, 0))
            assertTrue("$body -> $result", result is ParseResult.Rejected)
        }
    }

    @Test
    fun receivedCountsOnlyWithOwnerAccount() {
        for (id in listOf("A7", "A8", "N1")) {
            val s = EvidenceSamples.SHOULD_REJECT.single { it.id == id }
            assertEquals(ParseResult.Rejected(RejectReason.NOT_COMPLETED), parser.parse(s.raw()))
        }
        val x8 = parser.parse(EvidenceSamples.SHOULD_COUNT.single { it.id == "X8" }.raw()) as ParseResult.Txn
        assertEquals(TxnType.CREDIT, x8.type)
        val owned = parser.parse(RawSms(1, "AX-HDFCBK-S", "Rs 500.00 received in your account from RAMESH", 0))
        assertEquals(TxnType.CREDIT, (owned as ParseResult.Txn).type)
        val subject = parser.parse(RawSms(1, "AX-HDFCBK-S", "Your A/c XX1234 has received Rs 500.00 from RAMESH", 0))
        assertEquals(TxnType.CREDIT, (subject as ParseResult.Txn).type)
    }

    @Test
    fun pendingWordingOutsideTheBoundClauseDoesNotReject() {
        for (id in listOf("X10", "X11")) {
            val s = EvidenceSamples.SHOULD_COUNT.single { it.id == id }
            assertTrue(s.id, parser.parse(s.raw()) is ParseResult.Txn)
        }
        for (id in listOf("R1", "R4")) {
            val s = EvidenceSamples.SHOULD_REJECT.single { it.id == id }
            assertEquals(ParseResult.Rejected(RejectReason.FUTURE), parser.parse(s.raw()))
        }
    }

    @Test
    fun abbreviationDoesNotSplitTheOwnerSentence() {
        for (id in listOf("R6", "R7", "R8")) {
            val t = parser.parse(EvidenceSamples.SHOULD_COUNT.single { it.id == id }.raw()) as ParseResult.Txn
            assertEquals(TxnType.CREDIT, t.type)
            assertEquals(50_000L, t.amountPaise)
        }
    }

    @Test
    fun completedRefundCountsInEitherOrder() {
        for (id in listOf("R2", "R3", "R5", "R9")) {
            val t = parser.parse(EvidenceSamples.SHOULD_COUNT.single { it.id == id }.raw()) as ParseResult.Txn
            assertEquals(TxnType.CREDIT, t.type)
            assertEquals(50_000L, t.amountPaise)
        }
    }

    @Test
    fun cardIssuerPaymentConfirmationStaysExcluded() {
        val t = parser.parse(RawSms(1, "JD-ICICIT-S", "Payment of Rs 10,000.00 received towards your credit card XX5678", 0)) as ParseResult.Txn
        assertTrue(t.cardBillPayment)
    }

    @Test
    fun newReasonsShowUnderUnparsedOnlyWhenNotRecognised() {
        assertTrue(RejectReason.NOT_COMPLETED.isParseFailure)
        assertTrue(!RejectReason.REQUEST.isParseFailure)
        assertTrue(!RejectReason.MANDATE.isParseFailure)
        assertTrue(!RejectReason.BILL_NOTICE.isParseFailure)
    }

    @Test
    fun drAndCrAbbreviationsCountOnlyNextToTheirAmount() {
        val debit = parser.parse(RawSms(1, "AX-HDFCBK-S", "A/c XX1234 Dr Rs 500.00 on 02-10-26. Ref 427512345678", 0))
        assertTrue("$debit", debit is ParseResult.Txn && debit.type == TxnType.DEBIT && debit.amountPaise == 50_000L)
        for (body in listOf(
            "Current Bal is INR 50,000.00CR. - Saraswat Bank",
            "Your A/c XX1234 balance is Rs 50,000.00 CR as on 02-10-26",
            "Dr. Ramesh, your appointment fee is Rs 500",
        )) {
            val result = parser.parse(RawSms(1, "AX-HDFCBK-S", body, 0))
            assertTrue("$body -> $result", result is ParseResult.Rejected)
        }
    }

    @Test
    fun completedPaymentNeedsTheOwnersInstrument() {
        val biller = EvidenceSamples.SHOULD_REJECT.single { it.id == "Q5" }
        assertTrue(parser.parse(biller.raw()) is ParseResult.Rejected)
        for (body in listOf(
            "Your payment of Rs 500.00 using your card XX5678 will be successful once approved",
            "Payment of Rs 500.00 received successfully in your A/c XX1234",
            "Payment of Rs 500.00 on your card XX5678 failed. It was not successful",
        )) {
            val result = parser.parse(RawSms(1, "AX-HDFCBK-S", body, 0))
            assertTrue("$body -> $result", result !is ParseResult.Txn || result.type != TxnType.DEBIT)
        }
    }

    @Test
    fun labelsAndCompletionWordsCannotPostPendingOrNegatedAmounts() {
        for (body in listOf(
            "Your next UPI debit: Rs 599.00 on 25-12-26 for Netflix mandate from A/c XX7477",
            "Your available card credit: Rs 50000.00 on card XX1234",
            "Your payment of Rs 500.00 from A/c XX1234 has not been processed successfully",
            "Your payment of Rs 500.00 from A/c XX1234 may be processed successfully later",
        )) {
            val result = parser.parse(RawSms(1, "AX-HDFCBK-S", body, 0))
            assertTrue("$body -> $result", result is ParseResult.Rejected)
        }
    }

    /**
     * Falsification property. For every should-reject sample: it is rejected from a real bank header too
     * (the sender is not what rejects it), and it stays rejected once its evidence words are scrubbed. For
     * every should-count sample: scrubbing its evidence words rejects it, so the bound word is the evidence.
     * The body is normalized first, so a word written in other Unicode letters is scrubbed too.
     */
    @Test
    fun falsification_boundVerbIsTheOnlyEvidence() {
        val scrub = { body: String -> SmsParser.normalize(body).replace(Patterns.EVIDENCE_WORDS, "XXXX") }
        val wrong = mutableListOf<String>()
        for (s in EvidenceSamples.SHOULD_REJECT) {
            val fromBank = parser.parse(s.raw(sender = "AX-HDFCBK-S"))
            if (fromBank is ParseResult.Txn) wrong += "${s.id} counted from AX-HDFCBK-S: ${describe(fromBank)}"
            val scrubbed = parser.parse(s.raw().copy(body = scrub(s.body)))
            if (scrubbed is ParseResult.Txn) wrong += "${s.id} scrubbed counted: ${describe(scrubbed)}"
        }
        for (s in EvidenceSamples.SHOULD_COUNT) {
            val scrubbed = parser.parse(s.raw().copy(body = scrub(s.body)))
            if (scrubbed is ParseResult.Txn) wrong += "${s.id} still counted without its verb: ${describe(scrubbed)}"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun receivedIntoANamedBankAccountCounts() {
        for (body in listOf(
            "Received Rs 500.00 in your Kotak Bank A/c X1234 from abc@ybl on 01-10-26",
            "Received Rs 500.00 in your HDFC Bank A/c XX1234 from abc@ybl on 01-10-26",
        )) {
            val t = parser.parse(RawSms(1, "AX-KOTAKB-S", body, 0))
            assertTrue("$body -> $t", t is ParseResult.Txn && t.type == TxnType.CREDIT && t.amountPaise == 50_000L)
        }
        val airtel = parser.parse(RawSms(1, "AD-AIRBIL-S", "Received Rs 649.56 to your Airtel account 98XXXXXX10. Thank you.", 0))
        assertTrue("$airtel", airtel is ParseResult.Rejected)
    }
}
