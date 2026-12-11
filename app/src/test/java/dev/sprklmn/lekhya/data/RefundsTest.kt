package dev.sprklmn.lekhya.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.data.Repository.LinkRefusal
import dev.sprklmn.lekhya.data.Repository.LinkResult
import dev.sprklmn.lekhya.parser.RawSms
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * Shop refunds end to end, from the SMS: the worked examples of a full and a partial refund, linking by hand and by
 * suggestion (a reversed UPI payment too), Unlink and Undo, the limits, and links surviving re-parses, rescans,
 * merges and splits of their messages.
 */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class RefundsTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val india = ZoneId.of("Asia/Kolkata")
    private val everything = MonthRange(Long.MIN_VALUE, Long.MAX_VALUE)
    private val september = MonthRange.of(YearMonth.of(2026, 9), india)
    private val october = MonthRange.of(YearMonth.of(2026, 10), india)
    private var now = 1_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .addCallback(AppDatabase.SEED_ON_CREATE)
            .allowMainThreadQueries()
            .build()
        repo = Repository(db, clock = { now })
    }

    @After
    fun tearDown() = db.close()

    private fun at(text: String) = LocalDateTime.parse(text).atZone(india).toInstant().toEpochMilli()

    private val shoes = RawSms(1, "AX-ICICIB-S", "Thank you for using your Card XX5678 for a purchase of Rs 2,000.00 at AMAZON on 26-09-26.", at("2026-09-26T19:00"))
    private val coffee = RawSms(
        2, "AX-HDFCBK-S",
        "Rs.250.00 debited from A/c XX1234 on 27-09-26 to VPA cafe@okaxis (UPI Ref 427512340002). Avl Bal Rs 12,340.50",
        at("2026-09-27T09:00"),
    )
    private val salary = RawSms(3, "AX-HDFCBK-S", "Rs 60,000.00 credited to A/c XX1234 on 01-10-26 by NEFT. Info: SALARY FOR SEP 2026", at("2026-10-01T09:00"))
    private val shoesRefund = RawSms(
        4, "AX-ICICIB-S",
        "Refund of Rs 2,000.00 for your AMAZON order has been processed to your card XX5678 on 03-10-26.",
        at("2026-10-03T11:00"),
    )

    private val flipkart = RawSms(
        11, "AX-HDFCBK-S",
        "Rs.3,500.00 debited from A/c XX1234 on 01-10-26 to VPA flipkart@axisbank (UPI Ref 427512340011). Avl Bal Rs 12,340.50",
        at("2026-10-01T10:00"),
    )
    private val groceries = RawSms(
        12, "AX-HDFCBK-S",
        "Rs.2,400.00 debited from A/c XX1234 on 30-09-26 to VPA bigbasket@hdfcbank (UPI Ref 427512340012). Avl Bal Rs 12,340.50",
        at("2026-09-30T18:00"),
    )

    private fun orderRefund(id: Long, rupees: String, date: String) = RawSms(
        id, "AX-HDFCBK-S",
        "Refund of Rs $rupees for your order has been credited to your A/c XX1234 on ${date.substring(8, 10)}-10-26.",
        at("${date}T10:00"),
    )

    private val failedUpi = RawSms(21, "JM-HDFCBK-S", "Rs 450.00 sent via UPI Ref 427512345678", at("2026-10-02T12:00"))
    private val failedUpiFull = RawSms(
        22, "AX-HDFCBK-S",
        "Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA swiggy@icici (UPI Ref 427512345678). Avl Bal Rs 12,340.50",
        at("2026-10-02T12:01"),
    )
    private val reversal = RawSms(23, "AX-HDFCBK-S", "Rs 450.00 credited to A/c XX1234 on 02-10-26, reversal of UPI txn 427512345678", at("2026-10-02T13:00"))
    private val reversalAgain = RawSms(24, "AX-SBIINB-S", "Rs 450.00 credited to A/c XX1234 on 02-10-26. UPI Ref 427512345678", at("2026-10-02T13:01"))

    private suspend fun ingest(vararg sms: RawSms) = sms.forEach { repo.ingest(it) }

    private fun hash(sms: RawSms) = SmsHash.of(sms)

    private suspend fun paymentOf(sms: RawSms): Payment = repo.payment(hash(sms))!!

    private suspend fun totals(range: MonthRange) = MonthTotals.of(repo.paymentsIn(range).first(), range)

    private suspend fun breakdown(range: MonthRange) =
        CategoryBreakdown.of(repo.paymentsIn(range).first(), range).map { (it.category?.seedKey ?: "none") to it.paise }

    private suspend fun link(credit: RawSms, purchase: RawSms, rupees: Long): LinkResult {
        now += 1
        return repo.linkRefund(hash(credit), hash(purchase), rupees * 100)
    }

    private suspend fun linked(credit: RawSms, purchase: RawSms, rupees: Long) = link(credit, purchase, rupees) as LinkResult.Linked

    @Test
    fun aFullShopRefundMakesThePurchaseCostNothingInItsOwnMonth() = runTest {
        ingest(shoes, coffee, salary, shoesRefund)
        // Before the link the refund is income, as before.
        assertEquals(MonthTotals(spentPaise = 225_000, receivedPaise = 0, count = 2), totals(september))
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 6_200_000, count = 2), totals(october))
        assertEquals(BuiltInCategories.REFUND, paymentOf(shoesRefund).category?.category?.seedKey)
        assertEquals(listOf(BuiltInCategories.SHOPPING to 200_000L, "none" to 25_000L), breakdown(september))

        // Lekhya suggests the purchase from the refund keyword, the card, the amount and AMAZON in the text.
        val options = repo.refundOptions(hash(shoesRefund))!!
        val suggestion = options.suggestion!!
        assertEquals(hash(shoes), suggestion.purchase.txn.smsHash)
        assertTrue(RefundSignal.MERCHANT_WORD in suggestion.signals && RefundSignal.SAME_ACCOUNT in suggestion.signals)
        // Nothing is linked until the user taps.
        assertTrue(db.moneyLinks().list().isEmpty())

        val result = linked(shoesRefund, shoes, 2_000)
        assertEquals(hash(shoes), result.purchase!!.txn.smsHash)
        assertEquals(MonthTotals(spentPaise = 25_000, receivedPaise = 0, count = 1), totals(september))
        assertEquals(
            MonthTotals(spentPaise = 0, receivedPaise = 6_000_000, count = 1, paidBackPaise = 200_000, paidBackCount = 1),
            totals(october),
        )
        assertEquals(listOf("none" to 25_000L), breakdown(september))
        assertEquals(0L, paymentOf(shoes).countedPaise)
        assertEquals(0L, paymentOf(shoesRefund).countedPaise)
        // A credit linked in full has nothing left to link or suggest.
        assertNull(repo.refundOptions(hash(shoesRefund))!!.suggestion)
        assertEquals(emptyList<RefundMatch>(), repo.refundOptions(hash(shoesRefund))!!.matches)

        // Unlink from either side puts everything back, with Undo.
        val link = paymentOf(shoes).moneyBack.single().link
        val unlinked = repo.unlink(listOf(link.id))!!
        assertEquals(MonthTotals(spentPaise = 225_000, receivedPaise = 0, count = 2), totals(september))
        assertEquals(6_200_000L, totals(october).receivedPaise)
        repo.undo(unlinked)
        assertEquals(link, db.moneyLinks().list().single())
        assertEquals(25_000L, totals(september).spentPaise)
        repo.undo(result.undo)
        assertTrue(db.moneyLinks().list().isEmpty())
        assertEquals(225_000L, totals(september).spentPaise)
        assertNull(repo.unlink(listOf(link.id)))
    }

    @Test
    fun partialRefundsLowerThePurchaseAndNeverAddUpToMoreThanIt() = runTest {
        val first = orderRefund(13, "1,200.00", "2026-10-05")
        val second = orderRefund(14, "800.00", "2026-10-07")
        val third = orderRefund(15, "1,600.00", "2026-10-09")
        ingest(groceries, flipkart, first, second, third)
        assertEquals(350_000L, totals(october).spentPaise)

        // The refund names no shop: Flipkart heads the list but is not suggested over the other purchase on the account.
        val options = repo.refundOptions(hash(first))!!
        assertNull(options.suggestion)
        assertEquals(listOf(hash(flipkart), hash(groceries)), options.matches.map { it.purchase.txn.smsHash })

        linked(first, flipkart, 1_200)
        assertEquals(230_000L, paymentOf(flipkart).countedPaise)
        assertEquals(listOf(BuiltInCategories.SHOPPING to 230_000L), breakdown(october))
        assertEquals(MonthTotals(spentPaise = 230_000, receivedPaise = 240_000, count = 3, paidBackPaise = 120_000, paidBackCount = 1), totals(october))

        linked(second, flipkart, 800)
        assertEquals(150_000L, paymentOf(flipkart).countedPaise)

        assertEquals(LinkResult.Refused(LinkRefusal.MORE_THAN_PURCHASE, 150_000), link(third, flipkart, 1_600))
        linked(third, flipkart, 1_500)
        assertEquals(0L, paymentOf(flipkart).countedPaise)
        // The ₹100 of the third refund left unlinked is still income.
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 10_000, count = 1, paidBackPaise = 350_000, paidBackCount = 3), totals(october))
        assertEquals(LinkResult.Refused(LinkRefusal.MORE_THAN_CREDIT, 0), link(first, groceries, 100))
        assertEquals(240_000L, totals(september).spentPaise)
    }

    @Test
    fun aLinkIsRefusedWhenItDoesNotFit() = runTest {
        ingest(shoes, coffee, shoesRefund, salary)
        assertEquals(LinkResult.Refused(LinkRefusal.WRONG_DIRECTION), link(salary, shoesRefund, 100))
        assertEquals(LinkResult.Refused(LinkRefusal.WRONG_DIRECTION), link(coffee, shoes, 100))
        assertEquals(LinkResult.Refused(LinkRefusal.NO_AMOUNT), link(shoesRefund, shoes, 0))
        assertEquals(LinkResult.Refused(LinkRefusal.MORE_THAN_CREDIT, 200_000), link(shoesRefund, shoes, 2_001))
        // A refund bigger than the purchase: only the purchase's amount can be its refund.
        assertEquals(LinkResult.Refused(LinkRefusal.MORE_THAN_PURCHASE, 25_000), link(shoesRefund, coffee, 300))
        assertEquals(LinkResult.Refused(LinkRefusal.NOT_FOUND), repo.linkRefund("unknown", hash(shoes), 100))
        assertTrue(db.moneyLinks().list().isEmpty())
        // The rest of a credit can refund another purchase.
        linked(shoesRefund, coffee, 250)
        linked(shoesRefund, shoes, 1_750)
        assertEquals(listOf(25_000L, 0L), listOf(paymentOf(shoes).countedPaise, paymentOf(coffee).countedPaise))
    }

    @Test
    fun aReversedUpiPaymentIsSuggestedAndTheLinkFollowsMergedMessages() = runTest {
        ingest(failedUpi, reversal)
        val suggestion = repo.refundOptions(hash(reversal))!!.suggestion!!
        assertEquals(hash(failedUpi), suggestion.purchase.txn.smsHash)
        assertTrue(RefundSignal.SAME_REF in suggestion.signals)
        linked(reversal, failedUpi, 450)
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 0, count = 0, paidBackPaise = 45_000, paidBackCount = 1), totals(october))

        // A better message about the payment becomes its kept row; the link was made to the old one.
        ingest(failedUpiFull)
        assertEquals(hash(failedUpiFull), paymentOf(failedUpi).txn.smsHash)
        assertEquals(0L, paymentOf(failedUpiFull).countedPaise)
        // A second SMS about the reversal merges into it: still one link, counted once.
        ingest(reversalAgain)
        assertEquals(2, paymentOf(reversal).hashes.size)
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 0, count = 0, paidBackPaise = 45_000, paidBackCount = 1), totals(october))
        // The transfer-pair offer leaves a credit linked as a refund alone.
        repo.setCounted(hash(failedUpiFull), counted = false)
        assertNull(repo.transferPairFor(hash(failedUpiFull)))
        repo.setCounted(hash(failedUpiFull), counted = true)

        // A newer parser splits the reversal's two messages into two payments: only the one holding the link keeps
        // it, so the same ₹450 is not taken out of Received twice.
        db.openHelper.writableDatabase.execSQL(
            "UPDATE transactions SET status = 'COUNTED', duplicate_of = NULL, duplicate_rule = NULL WHERE status = 'DUPLICATE' AND type = 'CREDIT'",
        )
        val split = repo.paymentsIn(october).first().filter { it.txn.type == "CREDIT" }
        assertEquals(listOf(0L, 45_000L), split.map { it.countedPaise }.sorted())
        assertEquals(MonthTotals(spentPaise = 0, receivedPaise = 45_000, count = 1, paidBackPaise = 45_000, paidBackCount = 1), totals(october))
    }

    @Test
    fun linksAndDismissalsSurviveReparsesAndRescansUnchanged() = runTest {
        val inbox = listOf(shoes, coffee, salary, shoesRefund, groceries, flipkart)
        ingest(*inbox.toTypedArray())
        linked(shoesRefund, shoes, 2_000)
        now += 1
        repo.dismissRefund(hash(shoesRefund), hash(coffee))!!
        val links = db.moneyLinks().list()
        val dismissals = db.moneyLinks().dismissalList()
        val before = totals(everything)

        repo.reparseStored()
        assertEquals(links, db.moneyLinks().list())
        assertEquals(dismissals, db.moneyLinks().dismissalList())
        assertEquals(before, totals(everything))
        assertEquals(0L, paymentOf(shoes).countedPaise)

        val scan = repo.ingestAll(inbox.asSequence())
        assertEquals(inbox.size, scan.alreadyStored)
        assertEquals(links, db.moneyLinks().list())
        assertEquals(dismissals, db.moneyLinks().dismissalList())
        assertEquals(before, totals(everything))
    }

    @Test
    fun aRefundMessageNoLongerReadStopsCountingAndCountsAgainWhenReadAgain() = runTest {
        ingest(shoes, coffee, shoesRefund)
        linked(shoesRefund, shoes, 2_000)
        val group = (repo.addToGroup(listOf(hash(shoes)), Repository.GroupTarget.New("Shoes")) as Repository.GroupResult.Added).group
        assertEquals(0, repo.groupDetail(group.id).first()!!.summary.unread)

        // A newer parser rejects the refund message.
        val sql = db.openHelper.writableDatabase
        sql.execSQL(
            "INSERT INTO rejections (sms_id, sms_hash, sender, body, reason, date, looks_financial) " +
                "SELECT sms_id, sms_hash, sender, raw_body, 'NO_DIRECTION', date, 1 FROM transactions WHERE sms_hash = ?",
            arrayOf(hash(shoesRefund)),
        )
        sql.execSQL("DELETE FROM transactions WHERE sms_hash = ?", arrayOf(hash(shoesRefund)))
        val purchase = paymentOf(shoes)
        assertEquals(200_000L, purchase.countedPaise)
        assertNull(purchase.moneyBack.single().other)
        assertEquals(225_000L, totals(september).spentPaise)
        // The group's page counts the link's message among those no longer read.
        assertEquals(1, repo.groupDetail(group.id).first()!!.summary.unread)
        // The link is kept for when the message is read again, and nothing else is offered meanwhile.
        assertEquals(1, db.moneyLinks().list().size)

        repo.reparseStored()
        assertEquals(0L, paymentOf(shoes).countedPaise)
        assertEquals(0, repo.groupDetail(group.id).first()!!.summary.unread)
    }

    @Test
    fun aDismissedSuggestionDoesNotComeBack() = runTest {
        ingest(shoes, coffee, shoesRefund)
        assertNotNull(repo.refundOptions(hash(shoesRefund))!!.suggestion)
        now += 1
        val notThis = repo.dismissRefund(hash(shoesRefund), hash(shoes))!!
        val options = repo.refundOptions(hash(shoesRefund))!!
        assertNull(options.suggestion)
        // The purchase can still be picked by hand.
        assertEquals(hash(shoes), options.matches.first().purchase.txn.smsHash)
        repo.reparseStored()
        assertNull(repo.refundOptions(hash(shoesRefund))!!.suggestion)
        repo.undo(notThis)
        assertNotNull(repo.refundOptions(hash(shoesRefund))!!.suggestion)
        assertTrue(db.moneyLinks().dismissalList().isEmpty())

        repo.dismissRefund(hash(shoesRefund), purchaseHash = null)!!
        assertNull(repo.refundOptions(hash(shoesRefund))!!.suggestion)
        assertNull(repo.dismissRefund("unknown", null))
    }

    @Test
    fun theCsvSaysWhatEachPaymentCountsAndWhatItIsLinkedTo() = runTest {
        ingest(shoes, shoesRefund)
        linked(shoesRefund, shoes, 1_500)
        val ids = db.transactions().all().associate { it.smsHash to it.id }
        val rows = repo.exportCsv(india).trimEnd().split("\r\n").drop(1).associateBy { it.split(",")[0].toLong() }
        fun fields(sms: RawSms) = rows.getValue(ids.getValue(hash(sms))).let { row ->
            listOf("counted_amount", "money_back", "money_back_for").map { csvField(row, it) }
        }
        assertEquals(listOf("500.00", "1500.00", ids.getValue(hash(shoesRefund)).toString()), fields(shoes))
        assertEquals(listOf("500.00", "1500.00", ids.getValue(hash(shoes)).toString()), fields(shoesRefund))
    }
}
