package dev.sprklmn.lekhya.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.sprklmn.lekhya.data.Repository.GroupMove
import dev.sprklmn.lekhya.data.Repository.GroupResult
import dev.sprklmn.lekhya.data.Repository.GroupTarget
import dev.sprklmn.lekhya.parser.EvidenceSamples
import dev.sprklmn.lekhya.parser.RawSms
import dev.sprklmn.lekhya.parser.UpiRefSamples
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Groups end to end: one group per payment, membership written to every message and surviving re-parses, rescans
 * and merges, group totals, and the multi-select bulk actions.
 */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class GroupsTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val minute = 60_000L
    private val day = 86_400_000L
    private val everything = MonthRange(Long.MIN_VALUE, Long.MAX_VALUE)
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

    private val swiggy = "Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA swiggy@icici (UPI Ref 427512345678). Avl Bal Rs 12,340.50"
    private val sentViaUpi = "Rs 450.00 sent via UPI Ref 427512345678"

    /** A UPI debit to [vpa] on day [n], with its own reference number. */
    private fun debit(n: Int, vpa: String = "shop$n@okaxis", rupees: String = "450.00") = RawSms(
        id = n.toLong(),
        sender = "AX-HDFCBK-S",
        body = "Rs.$rupees debited from A/c XX1234 on 02-10-26 to VPA $vpa (UPI Ref ${427512340000 + n}). Avl Bal Rs 12,340.50",
        date = n * day,
    )

    private fun credit(n: Int, rupees: String) = RawSms(
        id = n.toLong(),
        sender = "AX-SBIINB-S",
        body = "Rs $rupees credited to A/c XX9876 on 01-10-26. Ref ${998877660000 + n}",
        date = n * day,
    )

    private suspend fun ingest(vararg sms: RawSms) = sms.forEach { repo.ingest(it) }

    private fun hash(sms: RawSms) = SmsHash.of(sms)

    private suspend fun paymentOf(sms: RawSms): Payment = repo.payment(hash(sms))!!

    private suspend fun add(target: GroupTarget, vararg sms: RawSms, move: GroupMove = GroupMove.ASK): GroupResult? {
        now += 1
        return repo.addToGroup(sms.map { hash(it) }, target, move)
    }

    private suspend fun newGroup(name: String, vararg sms: RawSms): GroupEntity =
        (add(GroupTarget.New(name), *sms) as GroupResult.Added).group

    private suspend fun detail(group: GroupEntity) = repo.groupDetail(group.id).first()

    @Test
    fun linkingTwoPaymentsMakesAGroupOfTwo() = runTest {
        val a = debit(1)
        val b = debit(2)
        ingest(a, b, debit(3))
        val added = add(GroupTarget.New("  Swiggy + 1,  2 Oct "), a, b) as GroupResult.Added
        assertEquals("Swiggy + 1, 2 Oct", added.group.name)
        assertEquals(2, added.added)
        assertEquals(added.group, paymentOf(a).group)
        assertEquals(added.group, paymentOf(b).group)
        assertNull(paymentOf(debit(3)).group)
        assertEquals(2, repo.groupSummaries().first().single().payments)
        // A blank name makes no group.
        assertNull(add(GroupTarget.New("  "), a))
        assertEquals(1, db.groups().list().size)
    }

    @Test
    fun renamingAndDeletingAGroupLeavesItsPaymentsAlone() = runTest {
        val a = debit(1)
        ingest(a, debit(2))
        repo.setCounted(hash(a), counted = false)
        val group = newGroup("Goa", a)
        val transactions = db.transactions().all()
        val exclusions = db.exclusions().list()

        assertTrue(repo.renameGroup(group.id, " Goa trip "))
        assertEquals("Goa trip", paymentOf(a).group?.name)
        assertFalse(repo.renameGroup(group.id, " "))
        assertFalse(repo.renameGroup(999, "Nothing"))

        assertEquals(group.id, repo.deleteGroup(group.id)?.group?.id)
        assertNull(paymentOf(a).group)
        assertTrue(db.groups().memberList().isEmpty())
        assertTrue(db.groups().list().isEmpty())
        assertEquals(transactions, db.transactions().all())
        assertEquals(exclusions, db.exclusions().list())
        assertNull(repo.groupDetail(group.id).first())
        assertNull(repo.deleteGroup(group.id))
    }

    @Test
    fun anEmptyGroupCanBeMadeAndFilledLater() = runTest {
        val a = debit(1)
        ingest(a)
        val group = repo.createGroup("Wedding")!!
        assertNull(repo.createGroup(""))
        assertEquals(0, detail(group)!!.summary.payments)
        add(GroupTarget.Existing(group.id), a)
        assertEquals(listOf(hash(a)), detail(group)!!.payments.map { it.txn.smsHash })
        // A group that is gone takes nothing.
        assertNull(add(GroupTarget.Existing(999), a))
    }

    @Test
    fun membershipIsWrittenToEveryMessageOfThePayment() = runTest {
        repo.ingest(RawSms(1, "JM-HDFCBK-S", sentViaUpi, 0))
        repo.ingest(RawSms(2, "AX-HDFCBK-S", swiggy, minute))
        val payment = repo.paymentsIn(everything).first().single()
        assertEquals(2, payment.hashes.size)

        // Picked by the duplicate message, and twice in one selection.
        repo.addToGroup(listOf(payment.hashes.last(), payment.hashes.first()), GroupTarget.New("Dinner"))

        assertEquals(payment.hashes.sorted(), db.groups().memberList().map { it.smsHash })
        assertEquals("Dinner", repo.paymentsIn(everything).first().single().group?.name)
    }

    @Test
    fun aPaymentIsInOneGroupAndMovingItAsksFirst() = runTest {
        val a = debit(1)
        val b = debit(2)
        ingest(a, b)
        val trip = newGroup("Goa trip", a)

        // Asking changes nothing, and makes no group.
        val ask = add(GroupTarget.New("Wedding"), a, b) as GroupResult.Ask
        assertEquals(Repository.GroupConflict("Wedding", payments = 2, elsewhere = 1, from = listOf(trip to 1)), ask.conflict)
        assertEquals(listOf(trip), db.groups().list())
        assertNull(paymentOf(b).group)

        // Keeping it there adds only the other.
        val kept = add(GroupTarget.New("Wedding"), a, b, move = GroupMove.KEEP) as GroupResult.Added
        assertEquals(1, kept.added)
        assertEquals(1, kept.kept)
        assertEquals(trip, paymentOf(a).group)
        assertEquals(kept.group, paymentOf(b).group)

        // Moving it takes it out of the first group.
        val moved = add(GroupTarget.Existing(kept.group.id), a, move = GroupMove.MOVE) as GroupResult.Added
        assertEquals(1, moved.moved)
        assertEquals(kept.group, paymentOf(a).group)
        assertEquals(0, detail(trip)!!.summary.payments)
        assertEquals(db.groups().memberList().map { it.smsHash }.toSet().size, db.groups().memberList().size)

        // Adding a payment to the group it is already in asks nothing.
        assertTrue(add(GroupTarget.Existing(kept.group.id), a, b) is GroupResult.Added)
    }

    @Test
    fun undoPutsBackWhatAnAddOrARemoveChanged() = runTest {
        val a = debit(1)
        val b = debit(2)
        ingest(a, b)
        val trip = newGroup("Goa trip", a)
        val before = db.groups().memberList()

        // A new group made for the add goes when the add is undone.
        val wedding = add(GroupTarget.New("Wedding"), a, b, move = GroupMove.MOVE) as GroupResult.Added
        repo.undo(wedding.undo)
        assertEquals(before, db.groups().memberList())
        assertEquals(listOf(trip), db.groups().list())

        val removed = repo.removeFromGroup(listOf(hash(a)))!!
        assertNull(paymentOf(a).group)
        repo.undo(removed)
        assertEquals(before, db.groups().memberList())
        assertEquals(trip, paymentOf(a).group)
    }

    @Test
    fun removingAPaymentTakesEveryMessageOutOfAnyGroup() = runTest {
        // Two messages of one payment carry different groups, as after a merge.
        repo.ingest(RawSms(1, "JM-HDFCBK-S", sentViaUpi, 0))
        repo.ingest(RawSms(2, "AX-HDFCBK-S", swiggy, minute))
        val payment = repo.paymentsIn(everything).first().single()
        val old = repo.createGroup("Old")!!
        val new = repo.createGroup("New")!!
        db.groups().putMembers(
            listOf(GroupMemberEntity(old.id, payment.hashes[0], 5), GroupMemberEntity(new.id, payment.hashes[1], 6)),
        )
        assertEquals("New", repo.paymentsIn(everything).first().single().group?.name)

        repo.removeFromGroup(listOf(payment.txn.smsHash))

        // The older membership does not show up instead.
        assertNull(repo.paymentsIn(everything).first().single().group)
        assertTrue(db.groups().memberList().isEmpty())
    }

    @Test
    fun membershipSurvivesAReparseAndARescan() = runTest {
        val inbox = listOf(
            RawSms(1, "JM-HDFCBK-S", sentViaUpi, 0),
            RawSms(2, "AX-HDFCBK-S", swiggy, minute),
            debit(3),
            RawSms(4, "AX-HDFCBK-S", "482913 is your OTP for txn of Rs 1,200 at Myntra", 3 * day),
        )
        repo.ingestAll(inbox.asSequence())
        val trip = newGroup("Goa trip", inbox[1], inbox[2])
        // A membership whose message is a rejection, or in neither table, is kept too: a parser fix can bring it back.
        db.groups().putMembers(listOf(GroupMemberEntity(trip.id, hash(inbox[3]), now), GroupMemberEntity(trip.id, "gone", now)))
        val members = db.groups().memberList()
        val groups = db.groups().list()
        val ids = db.transactions().all().map { it.id }
        val before = detail(trip)!!

        repo.reparseStored()
        repo.ingestAll(inbox.asSequence())

        assertNotEquals(ids, db.transactions().all().map { it.id })
        assertEquals(members, db.groups().memberList())
        assertEquals(groups, db.groups().list())
        val after = detail(trip)!!
        assertEquals(before.summary, after.summary)
        assertEquals(before.payments.map { it.hashes }, after.payments.map { it.hashes })
        assertEquals(2, after.summary.unread)
    }

    @Test
    fun membershipHoldsWhenABetterMessageReplacesTheGroupedOne() = runTest {
        val poor = RawSms(1, "JM-HDFCBK-S", sentViaUpi, 0)
        repo.ingest(poor)
        val trip = newGroup("Goa trip", poor)

        // The bank's richer SMS becomes the kept row, and a third message merges in later.
        repo.ingest(RawSms(2, "AX-HDFCBK-S", swiggy, minute))
        repo.ingest(RawSms(3, "VM-HDFCBK-S", "Paid Rs 450 to swiggy. Ref 427512345678", 2 * minute))

        val payment = repo.paymentsIn(everything).first().single()
        assertEquals("Swiggy", payment.txn.merchant)
        assertEquals(3, payment.hashes.size)
        assertEquals(trip, payment.group)
        assertEquals(listOf(payment.txn.id), detail(trip)!!.payments.map { it.txn.id })
    }

    @Test
    fun whenAReparseMergesPaymentsInTwoGroupsTheNewestAddedWins() = runTest {
        for (secondLast in listOf(true, false)) {
            db.transactions().deleteAll()
            db.groups().list().forEach { db.groups().delete(it.id) }
            // Both credits stored as counted by an earlier parser, so the user saw two payments and grouped each.
            listOf(
                RawSms(id = 30, sender = "JD-SBIUPI-S", body = UpiRefSamples.SBI, date = 0),
                RawSms(id = 31, sender = "AX-HDFCBK-S", body = UpiRefSamples.HDFC, date = 3 * 60 * minute),
            ).forEachIndexed { i, sms ->
                db.transactions().insert(
                    txn(type = "CREDIT", amountPaise = 60_000, ref = null, date = sms.date)
                        .copy(smsId = sms.id, smsHash = "stored-$i", sender = sms.sender, rawBody = sms.body),
                )
            }
            val first = repo.createGroup("First")!!
            val second = repo.createGroup("Second")!!
            val order = if (secondLast) listOf("stored-0" to first, "stored-1" to second) else listOf("stored-1" to second, "stored-0" to first)
            order.forEach { (hash, group) ->
                now += 1
                repo.addToGroup(listOf(hash), GroupTarget.Existing(group.id))
            }

            repo.reparseStored()

            val payment = repo.paymentsIn(everything).first().single()
            assertEquals("secondLast=$secondLast", if (secondLast) second else first, payment.group)
            // The other membership stays stored, out of sight; that group now has no payment.
            assertEquals(2, db.groups().memberList().size)
            val summaries = repo.groupSummaries().first().associateBy { it.group.name }
            assertEquals(1, summaries.getValue(payment.group!!.name).payments)
            assertEquals(1, summaries.values.sumOf { it.payments })
        }
    }

    private fun sample(id: String) = EvidenceSamples.ALL.single { it.id == id }

    @Test
    fun aMemberThatIsNoLongerReadAsAPaymentLeavesTheTotalsAndIsCountedApart() = runTest {
        // An old parser stored a mandate request as a debit, and the user grouped it.
        val m1 = sample("M1")
        db.transactions().insert(
            TransactionEntity(
                smsId = 101, smsHash = "old-101", type = "DEBIT", amountPaise = 99_900, accountLast4 = null,
                merchant = null, refNo = null, bank = null, date = 0, sender = m1.sender, rawBody = m1.body,
                status = TxnStatus.COUNTED.name,
            ),
        )
        val a = debit(1)
        ingest(a)
        val group = (repo.addToGroup(listOf("old-101", hash(a)), GroupTarget.New("Trip")) as GroupResult.Added).group
        assertEquals(99_900L + 45_000, detail(group)!!.totals.spentPaise)

        // The current parser rejects it.
        repo.reparseStored()

        val after = detail(group)!!
        assertEquals(listOf(hash(a)), after.payments.map { it.txn.smsHash })
        assertEquals(45_000L, after.totals.spentPaise)
        assertEquals(1, after.summary.unread)
        assertEquals(1, repo.groupSummaries().first().single().unread)

        // With every member gone the group stays, with nothing read.
        repo.removeFromGroup(listOf(hash(a)))
        assertEquals(0, detail(group)!!.summary.payments)
        assertEquals(1, detail(group)!!.summary.unread)
    }

    @Test
    fun aGroupsTotalsSpanMonthsAndCountOnlyWhatCounts() = runTest {
        val food = debit(1, rupees = "1,000.00")
        // About two months later.
        val hotel = debit(60, rupees = "5,000.00")
        val repaid = credit(61, "2,000.00")
        val bill = RawSms(62, "AX-HDFCBK-S", "Rs 10,000.00 debited from A/c XX1234 towards Credit Card XX5678. Ref 998877665544", 62 * day)
        val leftOut = debit(63, rupees = "300.00")
        ingest(food, hotel, repaid, bill, leftOut)
        repo.setCounted(hash(leftOut), counted = false)
        val trip = newGroup("Goa trip", food, hotel, repaid, bill, leftOut)

        val d = detail(trip)!!
        assertEquals(MonthTotals(spentPaise = 600_000, receivedPaise = 200_000, count = 3, excludedPaise = 1_030_000, excludedCount = 2), d.totals)
        assertEquals(-400_000L, d.totals.netPaise)
        assertEquals(1 * day, d.summary.first)
        assertEquals(63 * day, d.summary.last)
        assertEquals(listOf(63L, 62L, 61L, 60L, 1L), d.payments.map { it.txn.smsId })
        assertEquals(600_000L, d.breakdown.sumOf { it.paise })
    }

    @Test
    fun groupingLeavesTheMonthlyTotalsAsTheyWere() = runTest {
        val a = debit(1)
        val b = credit(2, "2,000.00")
        val c = RawSms(3, "AX-HDFCBK-S", "Rs 10,000.00 debited from A/c XX1234 towards Credit Card XX5678. Ref 998877665544", 3 * day)
        ingest(a, b, c)
        val before = MonthTotals.of(repo.paymentsIn(everything).first(), everything)
        newGroup("Everything", a, b, c)
        val payments = repo.paymentsIn(everything).first()
        assertEquals(before, MonthTotals.of(payments, everything))
        assertEquals(3, payments.size)
        assertTrue(payments.all { it.group?.name == "Everything" })
    }

    @Test
    fun aWholeMonthCanBeGroupedExcludedAndCategorizedAtOnce() = runTest {
        // More messages than SQLite's 999 bound variables would allow in one IN list: payments each with a duplicate.
        val count = 520
        (1..count).forEach { n ->
            val ref = 427500000000 + n
            val rupees = 100 + n
            repo.ingest(RawSms(2L * n, "JM-HDFCBK-S", "Rs $rupees.00 sent via UPI Ref $ref", n * minute))
            repo.ingest(RawSms(2L * n + 1, "AX-HDFCBK-S", "Rs.$rupees.00 debited from A/c XX1234 on 02-10-26 to VPA shop$n@okaxis (UPI Ref $ref).", n * minute + 1))
        }
        val payments = repo.paymentsIn(everything).first()
        assertEquals(count, payments.size)
        val picked = payments.map { it.txn.smsHash }

        val grouped = repo.addToGroup(picked, GroupTarget.New("October")) as GroupResult.Added
        assertEquals(count, grouped.added)
        assertEquals(2 * count, db.groups().memberList().size)

        val excluded = repo.setCounted(picked, counted = false)!!
        assertEquals(2 * count, db.exclusions().list().size)
        assertEquals(count, MonthTotals.of(repo.paymentsIn(everything).first(), everything).excludedCount)
        repo.undo(excluded)
        assertTrue(db.exclusions().list().isEmpty())

        val removed = repo.removeFromGroup(picked)!!
        assertTrue(db.groups().memberList().isEmpty())
        repo.undo(removed)
        assertEquals(2 * count, db.groups().memberList().size)
    }

    @Test
    fun bulkExcludeAndCategoryWriteEveryMessageOfEachPayment() = runTest {
        repo.ingest(RawSms(1, "JM-HDFCBK-S", sentViaUpi, 0))
        repo.ingest(RawSms(2, "AX-HDFCBK-S", swiggy, minute))
        val other = debit(3, vpa = "ramesh@okaxis")
        ingest(other)
        val picked = repo.paymentsIn(everything).first()
        assertEquals(2, picked.size)
        val allHashes = picked.flatMap { it.hashes }.sorted()

        val undoExclude = repo.setCounted(picked.map { it.txn.smsHash }, counted = false)!!
        assertEquals(allHashes, db.exclusions().list().map { it.smsHash })
        assertTrue(repo.paymentsIn(everything).first().none { it.counted })
        now += 1
        repo.setCounted(picked.map { it.txn.smsHash }, counted = true)
        assertTrue(repo.paymentsIn(everything).first().all { it.counted })
        repo.undo(undoExclude)

        val family = db.categories().list().single { it.seedKey == "family" }
        val result = repo.setCategory(picked.map { it.txn.smsHash }, family.id)!!
        assertEquals(family, result.category)
        assertEquals(allHashes, db.categories().choiceList().map { it.smsHash })
        assertTrue(repo.paymentsIn(everything).first().all { it.category?.category == family })
        // Several payees at once teach no rule.
        assertTrue(db.categories().ruleList().isEmpty())
        repo.undo(result.undo)
        assertTrue(db.categories().choiceList().isEmpty())

        assertNull(repo.setCategory(picked.map { it.txn.smsHash }, 9_999))
        assertNull(repo.setCounted(listOf("unknown"), counted = false))
        assertNull(repo.addToGroup(listOf("unknown"), GroupTarget.New("Nothing")))
        assertNull(repo.removeFromGroup(listOf("unknown")))
    }

    @Test
    fun csvSaysEachPaymentsGroup() = runTest {
        val a = debit(1)
        ingest(a, debit(2))
        newGroup("Goa trip", a)
        val rows = repo.exportCsv(java.time.ZoneOffset.UTC).trimEnd().split("\r\n").drop(1)
        assertEquals(listOf("Goa trip", ""), rows.map { csvField(it, "group") })
    }
}
