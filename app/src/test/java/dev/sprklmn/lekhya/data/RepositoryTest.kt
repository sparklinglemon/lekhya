package dev.sprklmn.lekhya.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.sprklmn.lekhya.data.Repository.Outcome
import dev.sprklmn.lekhya.parser.Bank
import dev.sprklmn.lekhya.parser.EvidenceSamples
import dev.sprklmn.lekhya.parser.RawSms
import dev.sprklmn.lekhya.parser.UpiRefSamples
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** End-to-end ingest against an in-memory Room database. */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class RepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val minute = 60_000L
    private val everything = MonthRange(Long.MIN_VALUE, Long.MAX_VALUE)

    /** The time a user choice is made, so tests can order them. */
    private var now = 1_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = Repository(db, clock = { now })
    }

    private suspend fun totals() = MonthTotals.of(repo.paymentsIn(everything).first(), everything)

    private suspend fun payments() = repo.paymentsIn(everything).first()

    @After
    fun tearDown() = db.close()

    private val swiggy = "Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA swiggy@icici (UPI Ref 427512345678). Avl Bal Rs 12,340.50"

    @Test
    fun rescanSkipsStoredMessages() = runTest {
        val sms = RawSms(id = 10, sender = "AX-HDFCBK-S", body = swiggy, date = 0)
        assertEquals(Outcome.STORED, repo.ingest(sms))
        assertEquals(Outcome.ALREADY_STORED, repo.ingest(sms))
        assertEquals(1, db.transactions().all().size)
    }

    @Test
    fun fullRescanOverStoredMessagesAddsNothing() = runTest {
        val inbox = sequenceOf(
            RawSms(id = 1, sender = "AX-HDFCBK-S", body = swiggy, date = minute),
            RawSms(id = 2, sender = "JM-HDFCBK-S", body = "Rs 450.00 sent via UPI Ref 427512345678", date = 2 * minute),
            RawSms(id = 3, sender = "VM-SBIINB-S", body = "Rs 2,000.00 credited to A/c XX9876 on 01-10-26. Ref 998877665544", date = 3 * minute),
            RawSms(id = 4, sender = "AX-HDFCBK-S", body = "123456 is your OTP for a payment of Rs 500. Do not share.", date = 4 * minute),
        )
        val first = repo.ingestAll(inbox)
        assertEquals(0, first.alreadyStored)
        val txns = db.transactions().all()
        // A rescan re-writes a rejection in place (a new row id), never a second row.
        val rejected = db.rejections().list().map { it.copy(id = 0) }
        val before = totals()

        val again = repo.ingestAll(inbox)

        assertEquals(0, again.stored)
        assertEquals(0, again.duplicates)
        assertEquals(txns, db.transactions().all())
        assertEquals(rejected, db.rejections().list().map { it.copy(id = 0) })
        assertEquals(before, totals())
    }

    @Test
    fun liveMessageIsMatchedByTheLaterInboxScan() = runTest {
        val live = RawSms(id = null, sender = "AX-HDFCBK-S", body = swiggy, date = 5 * minute + 900, dateSent = 5 * minute + 100)
        assertEquals(Outcome.STORED, repo.ingest(live))
        val inbox = live.copy(id = 77, date = 5 * minute + 950)
        assertEquals(Outcome.ALREADY_STORED, repo.ingest(inbox))
        val stored = db.transactions().all().single()
        assertEquals(77L, stored.smsId)
    }

    @Test
    fun secondMessageWithSameRefIsLinkedNotDeleted() = runTest {
        repo.ingest(RawSms(id = 1, sender = "JM-HDFCBK-S", body = "Rs 450.00 sent via UPI Ref 427512345678", date = 0))
        // The bank's own SMS has more fields, so it becomes the kept one.
        assertEquals(Outcome.DUPLICATE, repo.ingest(RawSms(id = 2, sender = "AX-HDFCBK-S", body = swiggy, date = minute)))
        val all = db.transactions().all()
        assertEquals(2, all.size)
        val kept = all.single { it.status == TxnStatus.COUNTED.name }
        val dup = all.single { it.status == TxnStatus.DUPLICATE.name }
        assertEquals("Swiggy", kept.merchant)
        assertEquals(kept.id, dup.duplicateOf)
        assertEquals(Dedup.Rule.SAME_REF.name, dup.duplicateRule)

        // A third message about the same payment links to the kept one.
        repo.ingest(RawSms(id = 3, sender = "VM-HDFCBK-S", body = "Paid Rs 450 to swiggy. Ref 427512345678", date = 2 * minute))
        assertEquals(MonthTotals(spentPaise = 45_000, receivedPaise = 0, count = 1), totals())
        assertEquals(listOf(kept.id, kept.id), repo.duplicates().first().map { it.duplicateOf })
    }

    @Test
    fun upiAppMessageBeforeTheBanksIsAttributedToTheBankOnceItArrives() = runTest {
        assertEquals(Outcome.STORED, repo.ingest(RawSms(1, "VM-PHONPE-S", "Paid Rs 450.00 to swiggy@icici", 0)))
        assertNull(payments().single().payingBank)

        assertEquals(Outcome.DUPLICATE, repo.ingest(RawSms(2, "AX-HDFCBK-S", swiggy, minute)))
        assertEquals(Bank.HDFC, payments().single().payingBank)
        assertEquals(MonthTotals(spentPaise = 45_000, receivedPaise = 0, count = 1), totals())
    }

    @Test
    fun selfTransferCountsBothWaysAndCardBillIsExcluded() = runTest {
        repo.ingest(RawSms(1, "AX-HDFCBK-S", "Rs 5,000.00 debited from A/c XX1234 by NEFT. Ref UTR123456789", 0))
        repo.ingest(RawSms(2, "AX-SBIINB-S", "Your A/c XX9876 is credited with Rs 5,000.00 by NEFT. Ref UTR123456789", minute))
        repo.ingest(RawSms(3, "AX-HDFCBK-S", "Rs 10,000.00 debited from A/c XX1234 towards Credit Card XX5678. Ref 998877665544", 2 * minute))
        assertEquals(MonthTotals(spentPaise = 500_000, receivedPaise = 500_000, count = 2, excludedPaise = 1_000_000, excludedCount = 1), totals())
        assertEquals(TxnStatus.EXCLUDED.name, db.transactions().all().single { it.amountPaise == 1_000_000L }.status)
    }

    @Test
    fun rejectionsAreKeptAndReplacedWhenAMessageLaterParses() = runTest {
        assertEquals(Outcome.REJECTED, repo.ingest(RawSms(1, "AX-HDFCBK-S", "482913 is your OTP for txn of Rs 1,200 at Myntra", 0)))
        assertEquals(Outcome.IGNORED, repo.ingest(RawSms(2, "+919876543210", "See you at 5", 0)))
        assertEquals(Outcome.REJECTED, repo.ingest(RawSms(3, "+919876543210", "Rs 500 debited from your account XX1234", 0)))
        val rejections = repo.rejections().first()
        assertEquals(listOf("NOT_BANK_SENDER", "OTP"), rejections.map { it.reason }.sorted())

        // A rescan re-parses a rejected message; a rejection that now parses becomes a transaction.
        db.rejections().upsert(
            RejectionEntity(smsId = 4, smsHash = SmsHash.of(RawSms(4, "AX-HDFCBK-S", swiggy, 0)), sender = "AX-HDFCBK-S", body = swiggy, reason = "NO_AMOUNT", date = 0, looksFinancial = true),
        )
        assertEquals(Outcome.STORED, repo.ingest(RawSms(4, "AX-HDFCBK-S", swiggy, 0)))
        assertNull(repo.rejections().first().firstOrNull { it.smsId == 4L })
    }

    @Test
    fun anOtpIsStoredWithItsDigitsMasked() = runTest {
        val otp = RawSms(1, "AX-HDFCBK-S", "482913 is your OTP for txn of Rs 1,200 at Myntra", 0)
        assertEquals(Outcome.REJECTED, repo.ingest(otp))
        val stored = db.rejections().list().single()
        assertEquals("•••••• is your OTP for txn of Rs •,••• at Myntra", stored.body)
        assertEquals("OTP", stored.reason)
        // The hash is still that of the full text, so a rescan re-writes the same row.
        assertEquals(SmsHash.of(otp), stored.smsHash)
        repo.ingest(otp)
        assertEquals(listOf(stored.body), db.rejections().list().map { it.body })
        // A re-parse reads the masked text and still sees an OTP.
        repo.reparseStored()
        assertEquals(listOf("OTP" to stored.body), db.rejections().list().map { it.reason to it.body })
    }

    @Test
    fun otpsStoredBeforeMaskingAreMaskedAndTransactionsAreLeftAlone() = runTest {
        val oldOtp = "551298 is your one-time password for Rs 2,000"
        db.rejections().upsert(RejectionEntity(smsId = 1, smsHash = "h1", sender = "AX-HDFCBK-S", body = oldOtp, reason = "OTP", date = 0, looksFinancial = true))
        val failed = "Txn of Rs 300 failed at Swiggy"
        db.rejections().upsert(RejectionEntity(smsId = 2, smsHash = "h2", sender = "AX-HDFCBK-S", body = failed, reason = "FAILED", date = 0, looksFinancial = true))
        val payment = txn(id = 0).copy(rawBody = "Rs 500 debited from A/c XX1234. Never share your OTP 123456 with anyone")
        db.transactions().insert(payment)
        val txnsBefore = db.transactions().all()

        assertEquals(1, repo.maskStoredOtps())
        assertEquals(
            mapOf("h1" to "•••••• is your one-time password for Rs •,•••", "h2" to failed),
            db.rejections().list().associate { it.smsHash to it.body },
        )
        assertEquals(txnsBefore, db.transactions().all())
        // Nothing is left to mask the next time.
        assertEquals(0, repo.maskStoredOtps())
    }

    private fun sample(id: String) = EvidenceSamples.ALL.single { it.id == id }

    @Test
    fun mandateRequestAndBillAreRejectedAndExecutedMandateIsStored() = runTest {
        val m1 = sample("M1")
        val a1 = sample("A1")
        val g2 = sample("G2")
        assertEquals(Outcome.REJECTED, repo.ingest(RawSms(101, m1.sender, m1.body, 0)))
        assertEquals(Outcome.REJECTED, repo.ingest(RawSms(102, a1.sender, a1.body, minute)))
        assertEquals(Outcome.STORED, repo.ingest(RawSms(103, g2.sender, g2.body, 2 * minute)))

        assertEquals(mapOf(101L to "REQUEST", 102L to "BILL_NOTICE"), repo.rejections().first().associate { it.smsId to it.reason })
        val stored = db.transactions().all().single()
        assertEquals("DEBIT", stored.type)
        assertEquals(99_900L, stored.amountPaise)
        assertEquals(MonthTotals(spentPaise = 99_900, receivedPaise = 0, count = 1), totals())
    }

    /** What the earlier parser stored: a counted debit for any message, whatever its amount binding. */
    private suspend fun storeAsOldParserDid(smsId: Long, sender: String, body: String, amountPaise: Long, date: Long) {
        db.transactions().insert(
            TransactionEntity(
                smsId = smsId, smsHash = "old-$smsId", type = "DEBIT", amountPaise = amountPaise, accountLast4 = null,
                merchant = null, refNo = null, bank = null, date = date, sender = sender, rawBody = body,
                status = TxnStatus.COUNTED.name,
            ),
        )
    }

    @Test
    fun reparseMovesOldFalsePositivesToRejectionsAndTotalsFollow() = runTest {
        val m1 = sample("M1")
        val a1 = sample("A1")
        val g1 = sample("G1")
        storeAsOldParserDid(101, m1.sender, m1.body, 99_900, 0)
        storeAsOldParserDid(102, a1.sender, a1.body, 64_956, minute)
        // The first amount, not the debited one.
        storeAsOldParserDid(103, "AX-HDFCBK-S", "Loan EMI Rs 2,000.00. Rs 500.00 debited from A/c XX1234 towards part payment.", 200_000, 2 * minute)
        repo.ingest(RawSms(104, "AX-HDFCBK-S", swiggy, 3 * minute))
        // The SBI format the earlier parser could not read.
        db.rejections().upsert(
            RejectionEntity(smsId = 105, smsHash = "old-105", sender = g1.sender, body = g1.body, reason = "NO_AMOUNT", date = 4 * minute, looksFinancial = false),
        )
        assertEquals(99_900L + 64_956 + 200_000 + 45_000, totals().spentPaise)

        val summary = repo.reparseStored()

        assertEquals(Repository.ReparseSummary(messages = 5, removed = 2, added = 1, changed = 1), summary)
        val rows = db.transactions().all().associateBy { it.smsId }
        assertEquals(setOf(103L, 104L, 105L), rows.keys)
        assertEquals(50_000L, rows.getValue(103).amountPaise)
        assertEquals(15_000L, rows.getValue(105).amountPaise)
        assertEquals("old-105", rows.getValue(105).smsHash)
        assertEquals(mapOf(101L to "REQUEST", 102L to "BILL_NOTICE"), repo.rejections().first().associate { it.smsId to it.reason })
        assertEquals(MonthTotals(spentPaise = 50_000 + 45_000 + 15_000, receivedPaise = 0, count = 3), totals())

        // A second re-parse changes nothing, and a rescan of a moved message stays a rejection.
        assertEquals(Repository.ReparseSummary(messages = 5, removed = 0, added = 0, changed = 0), repo.reparseStored())
        assertEquals(Outcome.REJECTED, repo.ingest(RawSms(101, m1.sender, m1.body, 0)))
    }

    @Test
    fun reparseKeepsDuplicateLinks() = runTest {
        repo.ingest(RawSms(id = 1, sender = "JM-HDFCBK-S", body = "Rs 450.00 sent via UPI Ref 427512345678", date = 0))
        repo.ingest(RawSms(id = 2, sender = "AX-HDFCBK-S", body = swiggy, date = minute))

        assertEquals(Repository.ReparseSummary(messages = 2, removed = 0, added = 0, changed = 0), repo.reparseStored())
        val all = db.transactions().all()
        val kept = all.single { it.status == TxnStatus.COUNTED.name }
        val dup = all.single { it.status == TxnStatus.DUPLICATE.name }
        assertEquals("Swiggy", kept.merchant)
        assertEquals(kept.id, dup.duplicateOf)
        assertTrue(repo.rejections().first().isEmpty())
    }

    private fun upiPair(sbiFirst: Boolean): List<RawSms> {
        val sbi = RawSms(id = 30, sender = "JD-SBIUPI-S", body = UpiRefSamples.SBI, date = 0)
        // HDFC's alert can arrive long after SBI's, outside any time window.
        val hdfc = RawSms(id = 31, sender = "AX-HDFCBK-S", body = UpiRefSamples.HDFC, date = 3 * 60 * minute)
        return if (sbiFirst) listOf(sbi, hdfc) else listOf(hdfc, sbi)
    }

    private suspend fun assertOneCountedCredit() {
        val all = db.transactions().all()
        assertEquals(2, all.size)
        val counted = all.single { it.status == TxnStatus.COUNTED.name }
        val dup = all.single { it.status == TxnStatus.DUPLICATE.name }
        assertEquals("CREDIT", counted.type)
        assertEquals(60_000L, counted.amountPaise)
        assertEquals(counted.id, dup.duplicateOf)
        assertEquals(Dedup.Rule.SAME_REF.name, dup.duplicateRule)
    }

    @Test
    fun oneUpiCreditReportedByTwoBanksCountsOnce() = runTest {
        for (sbiFirst in listOf(true, false)) {
            db.transactions().deleteAll()
            val outcomes = upiPair(sbiFirst).map { repo.ingest(it) }
            assertEquals("sbiFirst=$sbiFirst", listOf(Outcome.STORED, Outcome.DUPLICATE), outcomes)
            assertOneCountedCredit()
        }
    }

    @Test
    fun reparseMergesAnAlreadyStoredDoubleCount() = runTest {
        // What an upgraded install holds: both credits stored as counted, without a reference on HDFC's.
        upiPair(sbiFirst = true).forEachIndexed { i, sms ->
            db.transactions().insert(
                txn(type = "CREDIT", amountPaise = 60_000, ref = null, date = sms.date)
                    .copy(smsId = sms.id, smsHash = "stored-$i", sender = sms.sender, rawBody = sms.body),
            )
        }
        repo.reparseStored()
        assertOneCountedCredit()
    }

    @Test
    fun aReparseGivesRowsStoredByTheOldParserTheirPayeeKeyAndHint() = runTest {
        // What an upgraded install holds: rows from before payee keys and hints, which the migration leaves empty.
        storeAsOldParserDid(201, "AX-HDFCBK-S", swiggy, 45_000, 0)
        storeAsOldParserDid(202, "AX-HDFCBK-S", "Rs 2,000.00 withdrawn from A/c XX1234 at ATM S1AW000123 on 02-10-26", 200_000, minute)
        assertTrue(db.transactions().all().all { it.payeeKey == null && it.hint == null })

        repo.reparseStored()

        val rows = db.transactions().all().associateBy { it.smsId }
        assertEquals("vpa:swiggy@icici", rows.getValue(201).payeeKey)
        assertNull(rows.getValue(201).hint)
        assertEquals("ATM", rows.getValue(202).hint)
        // The name shown stays the cleaned merchant.
        assertEquals("Swiggy", rows.getValue(201).merchant)
    }

    @Test
    fun aPaymentTakesItsPayeeKeyFromWhicheverMessageHasOne() = runTest {
        // SBI's message names no payee; HDFC's names the payer's UPI ID. Whichever is kept, the payment has it.
        for (sbiFirst in listOf(true, false)) {
            db.transactions().deleteAll()
            val messages = upiPair(sbiFirst)
            messages.forEach { repo.ingest(it) }
            assertEquals(
                "sbiFirst=$sbiFirst",
                setOf("vpa:meerakps@okaxis"),
                messages.map { paymentOf(it).payeeKey }.toSet(),
            )
        }
    }

    @Test
    fun liveIngestSaysWhatItStoredForNotifications() = runTest {
        val first = repo.ingestMessage(RawSms(null, "JM-HDFCBK-S", "Rs 450.00 sent via UPI Ref 427512345678", 0))
        assertEquals(Outcome.STORED, first.outcome)
        assertEquals(TxnStatus.COUNTED, first.paymentStatus)
        val stored = first.transaction!!
        assertEquals(db.transactions().all().single().id, stored.id)

        // The bank's richer SMS about the same payment replaces the first as the kept row.
        val second = repo.ingestMessage(RawSms(null, "AX-HDFCBK-S", swiggy, minute))
        assertEquals(Outcome.DUPLICATE, second.outcome)
        assertEquals(stored.id, second.mergedWith)
        assertEquals(TxnStatus.COUNTED, second.paymentStatus)

        // A third is merged into the kept row.
        val third = repo.ingestMessage(RawSms(null, "VM-HDFCBK-S", "Paid Rs 450 to swiggy. Ref 427512345678", 2 * minute))
        assertEquals(Outcome.DUPLICATE, third.outcome)
        assertEquals(second.transaction!!.id, third.mergedWith)

        val again = repo.ingestMessage(RawSms(null, "AX-HDFCBK-S", swiggy, minute))
        assertEquals(Repository.Ingested(Outcome.ALREADY_STORED), again)

        val bill = repo.ingestMessage(
            RawSms(null, "AX-HDFCBK-S", "Rs 10,000.00 debited from A/c XX1234 towards Credit Card XX5678. Ref 998877665544", 3 * minute),
        )
        assertEquals(TxnStatus.EXCLUDED, bill.paymentStatus)
        assertEquals(Outcome.REJECTED, repo.ingestMessage(RawSms(null, "AX-HDFCBK-S", "482913 is your OTP for txn of Rs 1,200 at Myntra", 0)).outcome)
    }

    @Test
    fun notificationOpensTheKeptTransactionEvenAfterAReparse() = runTest {
        val first = repo.ingestMessage(RawSms(null, "JM-HDFCBK-S", "Rs 450.00 sent via UPI Ref 427512345678", 0)).transaction!!
        repo.ingestMessage(RawSms(null, "AX-HDFCBK-S", swiggy, minute))
        assertEquals("Swiggy", repo.forNotification(first.smsHash)?.merchant)

        repo.reparseStored()
        val opened = repo.forNotification(first.smsHash)
        assertEquals("Swiggy", opened?.merchant)
        assertEquals(TxnStatus.COUNTED.name, opened?.status)
        assertNull(repo.forNotification("unknown"))
    }

    // Exclusions: the user's choice is keyed by message hash and must survive everything that rebuilds rows.

    private val sentViaUpi = "Rs 450.00 sent via UPI Ref 427512345678"
    private val transferOut = "Rs 5,000.00 debited from A/c XX1234 by NEFT. Ref UTR123456789"
    private val transferIn = "Your A/c XX9876 is credited with Rs 5,000.00 by NEFT. Ref UTR123456789"
    private val cardBill = "Rs 10,000.00 debited from A/c XX1234 towards Credit Card XX5678. Ref 998877665544"

    private suspend fun paymentOf(sms: RawSms): Payment = repo.payment(SmsHash.of(sms))!!

    @Test
    fun excludingAPaymentLeavesItInTheListButOutOfTheTotals() = runTest {
        val swiggySms = RawSms(1, "AX-HDFCBK-S", swiggy, 0)
        val salary = RawSms(2, "AX-SBIINB-S", "Rs 80,000.00 credited to A/c XX9876 on 01-10-26. Ref 998877665544", minute)
        repo.ingestAll(sequenceOf(swiggySms, salary))

        repo.setCounted(SmsHash.of(swiggySms), counted = false)
        repo.setCounted(SmsHash.of(salary), counted = false)

        assertEquals(2, payments().size)
        assertEquals(listOf(ExclusionSource.USER, ExclusionSource.USER), payments().map { it.exclusion })
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 0, count = 0, excludedPaise = 8_045_000, excludedCount = 2), totals())
    }

    @Test
    fun aChoiceIsWrittenToEveryMessageOfThePayment() = runTest {
        repo.ingest(RawSms(1, "JM-HDFCBK-S", sentViaUpi, 0))
        repo.ingest(RawSms(2, "AX-HDFCBK-S", swiggy, minute))
        val payment = payments().single()
        assertEquals(2, payment.hashes.size)

        // Picked from either message.
        repo.setCounted(payment.hashes.last(), counted = false)

        assertEquals(payment.hashes.sorted(), db.exclusions().list().map { it.smsHash })
        assertEquals(setOf(ExclusionMode.EXCLUDE.name), db.exclusions().list().map { it.mode }.toSet())
    }

    @Test
    fun undoPutsBackThePreviousChoice() = runTest {
        val bill = RawSms(1, "AX-HDFCBK-S", cardBill, 0)
        repo.ingest(bill)
        val hash = SmsHash.of(bill)
        assertEquals(ExclusionSource.CARD_BILL, paymentOf(bill).exclusion)

        // The user counts a card bill payment, then excludes it again, then undoes each step.
        val counted = repo.setCounted(hash, counted = true)!!
        assertTrue(paymentOf(bill).counted)
        assertEquals(1_000_000L, totals().spentPaise)
        now += 1
        val excluded = repo.setCounted(hash, counted = false)!!
        assertEquals(ExclusionSource.USER, paymentOf(bill).exclusion)

        repo.undo(excluded)
        assertTrue(paymentOf(bill).counted)
        repo.undo(counted)
        assertEquals(ExclusionSource.CARD_BILL, paymentOf(bill).exclusion)
        assertTrue(db.exclusions().list().isEmpty())
    }

    @Test
    fun anExclusionSurvivesAReparse() = runTest {
        val swiggySms = RawSms(1, "AX-HDFCBK-S", swiggy, 0)
        repo.ingestAll(sequenceOf(swiggySms, RawSms(2, "AX-HDFCBK-S", cardBill, minute)))
        repo.setCounted(SmsHash.of(swiggySms), counted = false)
        repo.setCounted(SmsHash.of(RawSms(2, "AX-HDFCBK-S", cardBill, minute)), counted = true)
        val idsBefore = db.transactions().all().map { it.id }
        val choices = db.exclusions().list()

        repo.reparseStored()

        assertNotEquals(idsBefore, db.transactions().all().map { it.id })
        assertEquals(choices, db.exclusions().list())
        assertEquals(ExclusionSource.USER, paymentOf(swiggySms).exclusion)
        assertEquals(MonthTotals(spentPaise = 1_000_000, receivedPaise = 0, count = 1, excludedPaise = 45_000, excludedCount = 1), totals())
    }

    @Test
    fun aReparseLeavesTheUserTablesUnchanged() = runTest {
        val inbox = listOf(
            RawSms(1, "JM-HDFCBK-S", sentViaUpi, 0),
            RawSms(2, "AX-HDFCBK-S", swiggy, minute),
            RawSms(3, "AX-HDFCBK-S", cardBill, 2 * minute),
            RawSms(4, "AX-HDFCBK-S", "482913 is your OTP for txn of Rs 1,200 at Myntra", 3 * minute),
        )
        repo.ingestAll(inbox.asSequence())
        repo.setCounted(SmsHash.of(inbox[0]), counted = false)
        now += 1
        repo.setCounted(SmsHash.of(inbox[2]), counted = true)
        // Choices whose message is a rejection, or in neither table, are kept too: a parser fix can bring them back.
        db.exclusions().upsert(
            listOf(
                ExclusionEntity(SmsHash.of(inbox[3]), ExclusionMode.EXCLUDE.name, now),
                ExclusionEntity("gone", ExclusionMode.INCLUDE.name, now),
            ),
        )
        val before = db.exclusions().list()
        assertEquals(5, before.size)

        repo.reparseStored()
        repo.reparseStored()

        assertEquals(before, db.exclusions().list())
    }

    @Test
    fun aRescanOfTheWholeInboxKeepsExclusions() = runTest {
        val inbox = sequenceOf(
            RawSms(id = 1, sender = "AX-HDFCBK-S", body = swiggy, date = minute),
            RawSms(id = 2, sender = "JM-HDFCBK-S", body = sentViaUpi, date = 2 * minute),
            RawSms(id = 3, sender = "AX-HDFCBK-S", body = transferOut, date = 3 * minute),
        )
        repo.ingestAll(inbox)
        repo.setCounted(SmsHash.of(inbox.first()), counted = false)
        val choices = db.exclusions().list()
        val before = totals()

        repo.ingestAll(inbox)

        assertEquals(choices, db.exclusions().list())
        assertEquals(before, totals())
        assertEquals(MonthTotals(spentPaise = 500_000, receivedPaise = 0, count = 1, excludedPaise = 45_000, excludedCount = 1), before)
    }

    @Test
    fun anExclusionHoldsWhenABetterMessageReplacesTheExcludedOne() = runTest {
        val poor = RawSms(1, "JM-HDFCBK-S", sentViaUpi, 0)
        repo.ingest(poor)
        repo.setCounted(SmsHash.of(poor), counted = false)

        // The bank's richer SMS becomes the kept row, and a third message merges in later.
        assertEquals(Outcome.DUPLICATE, repo.ingest(RawSms(2, "AX-HDFCBK-S", swiggy, minute)))
        assertEquals(Outcome.DUPLICATE, repo.ingest(RawSms(3, "VM-HDFCBK-S", "Paid Rs 450 to swiggy. Ref 427512345678", 2 * minute)))

        val payment = payments().single()
        assertEquals("Swiggy", payment.txn.merchant)
        assertEquals(3, payment.hashes.size)
        assertEquals(ExclusionSource.USER, payment.exclusion)
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 0, count = 0, excludedPaise = 45_000, excludedCount = 1), totals())
    }

    @Test
    fun anExclusionFollowsAMessageThatIsRejectedAndLaterParsesAgain() = runTest {
        // An old parser stored a mandate request as a debit, and the user excluded it.
        val m1 = sample("M1")
        storeAsOldParserDid(101, m1.sender, m1.body, 99_900, 0)
        repo.setCounted("old-101", counted = false)
        assertEquals(1, totals().excludedCount)

        // The current parser rejects it: it is gone from the list, and the choice stays stored.
        repo.reparseStored()
        assertTrue(payments().isEmpty())
        assertEquals(listOf("old-101"), db.exclusions().list().map { it.smsHash })

        // A message an earlier parser rejected, excluded while a parser in between read it: it parses again.
        db.rejections().upsert(
            RejectionEntity(smsId = 4, smsHash = "old-4", sender = "AX-HDFCBK-S", body = swiggy, reason = "NO_AMOUNT", date = minute, looksFinancial = true),
        )
        db.exclusions().upsert(listOf(ExclusionEntity("old-4", ExclusionMode.EXCLUDE.name, now)))
        repo.reparseStored()
        assertEquals(ExclusionSource.USER, payments().single().exclusion)
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 0, count = 0, excludedPaise = 45_000, excludedCount = 1), totals())
    }

    @Test
    fun whenAReparseMergesTwoPaymentsTheNewestChoiceWins() = runTest {
        for (includeLast in listOf(true, false)) {
            db.transactions().deleteAll()
            db.rejections().deleteAll()
            db.exclusions().list().forEach { db.exclusions().delete(it.smsHash) }
            // Both credits stored as counted by an earlier parser, so the user saw two payments.
            upiPair(sbiFirst = true).forEachIndexed { i, sms ->
                db.transactions().insert(
                    txn(type = "CREDIT", amountPaise = 60_000, ref = null, date = sms.date)
                        .copy(smsId = sms.id, smsHash = "stored-$i", sender = sms.sender, rawBody = sms.body),
                )
            }
            repo.setCounted("stored-0", counted = false)
            now += 1
            repo.setCounted("stored-1", counted = false)
            now += 1
            repo.setCounted(if (includeLast) "stored-1" else "stored-0", counted = true)
            now += 1
            if (!includeLast) repo.setCounted("stored-1", counted = false)

            repo.reparseStored()

            assertOneCountedCredit()
            val payment = payments().single()
            assertEquals("includeLast=$includeLast", includeLast, payment.counted)
        }
    }

    @Test
    fun aDuplicateInTheNextMonthStillBelongsToThePayment() = runTest {
        repo.ingest(RawSms(1, "AX-HDFCBK-S", swiggy, 10 * minute - 1))
        repo.ingest(RawSms(2, "JM-HDFCBK-S", sentViaUpi, 10 * minute + 1))
        val month = MonthRange(0, 10 * minute)
        val payment = repo.paymentsIn(month).first().single()
        assertEquals(2, payment.hashes.size)
        assertTrue(repo.paymentsIn(MonthRange(10 * minute, 20 * minute)).first().isEmpty())
    }

    @Test
    fun excludingOneSideOfATransferFindsTheOther() = runTest {
        val out = RawSms(1, "AX-HDFCBK-S", transferOut, 0)
        val inn = RawSms(2, "AX-SBIINB-S", transferIn, minute)
        repo.ingestAll(sequenceOf(out, inn, RawSms(3, "AX-SBIINB-S", "Your A/c XX9876 is credited with Rs 5,000.00 by NEFT. Ref UTR999", 2 * minute)))

        repo.setCounted(SmsHash.of(out), counted = false)
        val pair = repo.transferPairFor(SmsHash.of(out))
        assertEquals(SmsHash.of(inn), pair?.txn?.smsHash)
        // Only a debit looks for its credit.
        assertNull(repo.transferPairFor(SmsHash.of(inn)))

        repo.setCounted(SmsHash.of(inn), counted = false)
        assertNull(repo.transferPairFor(SmsHash.of(out)))
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 500_000, count = 1, excludedPaise = 1_000_000, excludedCount = 2), totals())
    }

    @Test
    fun csvSaysWhyEachPaymentIsExcluded() = runTest {
        val swiggySms = RawSms(1, "AX-HDFCBK-S", swiggy, 0)
        repo.ingestAll(sequenceOf(swiggySms, RawSms(2, "AX-HDFCBK-S", cardBill, minute), RawSms(3, "AX-HDFCBK-S", transferOut, 2 * minute)))
        repo.setCounted(SmsHash.of(swiggySms), counted = false)

        val rows = repo.exportCsv(java.time.ZoneOffset.UTC).trimEnd().split("\r\n").drop(1)
        assertEquals(listOf("user", "card_bill", ""), rows.map { csvField(it, "excluded_by") })
        assertEquals("vpa:swiggy@icici", csvField(rows.first(), "payee_key"))
    }

    @Test
    fun aMissingMessageChangesNothing() = runTest {
        assertNull(repo.setCounted("unknown", counted = false))
        assertNull(repo.payment("unknown"))
        assertNull(repo.transferPairFor("unknown"))
        assertTrue(db.exclusions().list().isEmpty())
    }

    @Test
    fun aDescriptionIsWrittenToEveryMessageCutToTheLimitAndSurvivesAReparse() = runTest {
        repo.ingest(RawSms(id = 1, sender = "AX-HDFCBK-S", body = swiggy, date = minute))
        repo.ingest(RawSms(id = 2, sender = "JM-HDFCBK-S", body = "Rs 450.00 sent via UPI Ref 427512345678", date = 2 * minute))
        val hashes = payments().single().hashes
        assertEquals(2, hashes.size)

        val undo = repo.setDescription(hashes[1], "  Dinner   with\nAsha  " + "x".repeat(200))!!
        val description = payments().single().description!!
        assertEquals(TextLimits.TEXT, description.length)
        assertTrue(description.startsWith("Dinner with Asha xxx"))
        assertEquals(hashes.sorted(), db.notes().list().map { it.smsHash })

        repo.reparseStored()
        assertEquals(description, payments().single().description)

        repo.undo(undo)
        assertNull(payments().single().description)
        repo.setDescription(hashes[0], "Dinner")
        repo.setDescription(hashes[0], "   ")
        assertNull(payments().single().description)
        assertTrue(db.notes().list().isEmpty())
    }

    @Test
    fun namesAndNotesAreCutToTheirLimitsWhereverTheyAreWritten() = runTest {
        assertEquals("Goa trip", TextLimits.clip("  Goa \t trip ", TextLimits.NAME))
        // An emoji is two chars; one cut in half is dropped.
        assertEquals("ab", TextLimits.clip("ab\uD83C\uDF55", 3))
        assertEquals(TextLimits.NAME, repo.createGroup("g".repeat(150))!!.name.length)
        assertEquals(TextLimits.NAME, repo.createGroup("r".repeat(150), GroupKind.REFUND)!!.name.length)
        assertEquals(TextLimits.CATEGORY_NAME, repo.createCategory("c".repeat(60), null, CategoryKind.EXPENSE, 0).name.length)
        val refund = repo.createGroup("Dinner", GroupKind.REFUND)!!
        repo.addByHand(refund.id, 100, 0, "n".repeat(200))
        assertEquals(TextLimits.TEXT, db.splits().settlementList().single().note!!.length)
        // A plain group has no money.
        val plain = repo.createGroup("Trip")!!
        assertNull(repo.addByHand(plain.id, 100, 0))
    }

    @Test
    fun aCreditAddedToARefundGroupCountsByItselfAndOneStillLinkedTheOldWayIsRefused() = runTest {
        repo.ingest(RawSms(id = 1, sender = "AX-HDFCBK-S", body = swiggy, date = minute))
        repo.ingest(RawSms(id = 2, sender = "VM-SBIINB-S", body = "Rs 200.00 credited to A/c XX9876 on 01-10-26. Ref 998877665544", date = 2 * minute))
        repo.ingest(RawSms(id = 3, sender = "VM-SBIINB-S", body = "Rs 100.00 credited to A/c XX9876 on 01-10-26. Ref 998877665545", date = 3 * minute))
        val (debit, big, small) = db.transactions().all().sortedBy { it.date }
        val group = repo.createGroup("Dinner", GroupKind.REFUND)!!
        repo.addToGroup(listOf(debit.smsHash), Repository.GroupTarget.Existing(group.id), kind = GroupKind.REFUND)
        repo.setOwed(group.id, 20_000)

        // A credit still linked to a group the old way is refused, so it can't count twice.
        db.moneyLinks().insert(MoneyLinkEntity(smsHash = small.smsHash, kind = MoneyLinkKind.REPAYMENT.name, groupId = group.id, amountPaise = 5_000, createdAt = 1))
        assertEquals(
            Repository.GroupResult.Blocked(1),
            repo.addToGroup(listOf(small.smsHash), Repository.GroupTarget.Existing(group.id), kind = GroupKind.REFUND),
        )
        assertNull(repo.payment(small.smsHash)!!.refundGroup)

        // A credit just added counts as money back at once, with no link: ₹200 owed, ₹200 back, and it is not income. The
        // old link's ₹50 comes after it, so it is the surplus.
        repo.addToGroup(listOf(big.smsHash), Repository.GroupTarget.Existing(group.id), kind = GroupKind.REFUND) as Repository.GroupResult.Added
        val money = repo.groupDetail(group.id).first()!!.summary.money!!
        assertEquals(listOf(20_000L, 0L, 5_000L, RefundStatus.SURPLUS), listOf(money.backPaise, money.pendingPaise, money.surplusPaise, money.status))
        assertEquals(0L, repo.payment(big.smsHash)!!.countedPaise)
    }
}
