package dev.sprklmn.lekhya.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.categorize.CategorySource
import dev.sprklmn.lekhya.data.Repository.CategoryResult
import dev.sprklmn.lekhya.data.Repository.RuleScope
import dev.sprklmn.lekhya.parser.RawSms
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Categories end to end: learning from a choice, asking on a conflict, undo, and surviving re-parses. */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class CategoryTeachingTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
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

    /** A UPI debit to [vpa] on day [n], with its own reference number. */
    private fun debit(n: Int, vpa: String, rupees: String = "450.00") = RawSms(
        id = n.toLong(),
        sender = "AX-HDFCBK-S",
        body = "Rs.$rupees debited from A/c XX1234 on 02-10-26 to VPA $vpa (UPI Ref ${427512340000 + n}). Avl Bal Rs 12,340.50",
        date = n * day,
    )

    private suspend fun ingest(vararg sms: RawSms) = sms.forEach { repo.ingest(it) }

    private suspend fun paymentOf(sms: RawSms): Payment = repo.payment(SmsHash.of(sms))!!

    private suspend fun categoryOf(sms: RawSms): String? = paymentOf(sms).category?.category?.seedKey

    private suspend fun sourceOf(sms: RawSms): CategorySource? = paymentOf(sms).category?.source

    private suspend fun id(key: String) = db.categories().list().single { it.seedKey == key }.id

    private suspend fun choose(sms: RawSms, key: String, scope: RuleScope = RuleScope.AUTO): CategoryResult {
        now += 1
        return repo.chooseCategory(SmsHash.of(sms), id(key), scope)!!
    }

    private val ramesh = "ramesh@okaxis"

    @Test
    fun aFreshDatabaseHasTheBuiltInCategoriesOnce() = runTest {
        val categories = db.categories().list()
        assertEquals((BuiltInCategories.ALL + BuiltInCategories.SUBCATEGORIES).map { it.key }, categories.map { it.seedKey })
        assertEquals(listOf(BuiltInCategories.SELF_TRANSFER), categories.filter { it.excludes }.map { it.seedKey })
        // Seeding again changes nothing, and leaves the user's edits alone.
        db.openHelper.writableDatabase.execSQL("UPDATE categories SET name = 'Eating out' WHERE seed_key = 'food'")
        CategorySeed.insert(db.openHelper.writableDatabase)
        CategorySeed.insertSubcategories(db.openHelper.writableDatabase)
        assertEquals(categories.map { if (it.seedKey == "food") it.copy(name = "Eating out") else it }, db.categories().list())
    }

    @Test
    fun theFirstChoiceForAPayeeTeachesARuleForItsPastAndFuturePayments() = runTest {
        val first = debit(1, ramesh)
        val second = debit(2, ramesh)
        val third = debit(3, ramesh)
        ingest(first, second, third)
        assertNull(categoryOf(second))

        val result = choose(second, BuiltInCategories.FAMILY) as CategoryResult.Applied

        assertTrue(result.learned)
        assertEquals(2, result.others)
        assertEquals("vpa:ramesh@okaxis", result.rule?.payeeKey)
        assertEquals(CategoryRuleEntity.ANY_AMOUNT, result.rule?.amountPaise)
        assertEquals(CategorySource.USER, sourceOf(second))
        assertEquals(listOf(CategorySource.RULE, CategorySource.RULE), listOf(sourceOf(first), sourceOf(third)))
        assertEquals(setOf(BuiltInCategories.FAMILY), listOf(first, second, third).map { categoryOf(it) }.toSet())
        // And a payment that arrives later.
        val later = debit(4, ramesh, "120.00")
        ingest(later)
        assertEquals(BuiltInCategories.FAMILY, categoryOf(later))
        // The month list shows it too.
        assertEquals(4, repo.paymentsIn(everything).first().count { it.category?.category?.seedKey == BuiltInCategories.FAMILY })
    }

    @Test
    fun onlyThisOneForgetsTheRuleAndKeepsTheChoice() = runTest {
        val first = debit(1, ramesh)
        val second = debit(2, ramesh)
        ingest(first, second)
        val result = choose(first, BuiltInCategories.FAMILY) as CategoryResult.Applied

        repo.undoRules(result.undo)

        assertEquals(emptyList<CategoryRuleEntity>(), db.categories().ruleList())
        assertEquals(BuiltInCategories.FAMILY, categoryOf(first))
        assertEquals(CategorySource.USER, sourceOf(first))
        assertNull(categoryOf(second))
    }

    @Test
    fun changingAPaymentAgainstItsPayeesRuleAsksAndChangesNothingYet() = runTest {
        val payments = (1..3).map { debit(it, ramesh) } + debit(4, ramesh, "25,000.00")
        ingest(*payments.toTypedArray())
        choose(payments[0], BuiltInCategories.FAMILY)
        val choicesBefore = db.categories().choiceList()

        val ask = choose(payments[3], BuiltInCategories.RENT) as CategoryResult.Ask

        assertEquals("vpa:ramesh@okaxis", ask.conflict.payeeKey)
        assertEquals(BuiltInCategories.FAMILY, ask.conflict.current.seedKey)
        assertEquals(BuiltInCategories.RENT, ask.conflict.chosen.seedKey)
        assertEquals(4, ask.conflict.payments)
        assertEquals(2_500_000L, ask.conflict.amountPaise)
        assertEquals(1, ask.conflict.paymentsOfAmount)
        assertEquals(choicesBefore, db.categories().choiceList())
        assertEquals(BuiltInCategories.FAMILY, categoryOf(payments[3]))
    }

    @Test
    fun onlyThisPaymentLeavesTheRuleAlone() = runTest {
        val (a, b, c) = (1..3).map { debit(it, ramesh) }
        ingest(a, b, c)
        choose(a, BuiltInCategories.FAMILY)

        val result = choose(b, BuiltInCategories.GIFTS, RuleScope.ONLY_THIS) as CategoryResult.Applied

        assertNull(result.rule)
        assertFalse(result.learned)
        assertEquals(BuiltInCategories.GIFTS, categoryOf(b))
        assertEquals(BuiltInCategories.FAMILY, categoryOf(c))
        assertEquals(1, db.categories().ruleList().size)
    }

    @Test
    fun allPaymentsOverwritesTheRuleButNeverAHandChosenCategory() = runTest {
        val (a, b, c) = (1..3).map { debit(it, ramesh) }
        ingest(a, b, c)
        choose(a, BuiltInCategories.FAMILY)

        val result = choose(b, BuiltInCategories.GIFTS, RuleScope.ALL) as CategoryResult.Applied

        assertEquals(1, result.others)
        assertEquals(BuiltInCategories.GIFTS, categoryOf(c))
        assertEquals(CategorySource.RULE, sourceOf(c))
        // The payment the user categorized by hand keeps its category.
        assertEquals(BuiltInCategories.FAMILY, categoryOf(a))
        assertEquals(CategorySource.USER, sourceOf(a))
        assertEquals(listOf(id(BuiltInCategories.GIFTS)), db.categories().ruleList().map { it.categoryId })
    }

    @Test
    fun aRuleForOneAmountSeparatesRentFromSmallTransfers() = runTest {
        val small = debit(1, ramesh, "500.00")
        val rentOct = debit(2, ramesh, "25,000.00")
        val rentNov = debit(3, ramesh, "25,000.00")
        val smallLater = debit(4, ramesh, "300.00")
        ingest(small, rentOct, rentNov, smallLater)
        choose(small, BuiltInCategories.FAMILY)

        val result = choose(rentOct, BuiltInCategories.RENT, RuleScope.THIS_AMOUNT) as CategoryResult.Applied

        assertEquals(2_500_000L, result.rule?.amountPaise)
        assertEquals(1, result.others)
        assertEquals(BuiltInCategories.RENT, categoryOf(rentNov))
        assertEquals(BuiltInCategories.FAMILY, categoryOf(smallLater))
        // Rent next month, too.
        val rentDec = debit(5, ramesh, "25,000.00")
        ingest(rentDec)
        assertEquals(BuiltInCategories.RENT, categoryOf(rentDec))
        // Choosing for all payments then also replaces the rule for this amount, which would still beat it.
        choose(rentOct, BuiltInCategories.GIFTS, RuleScope.ALL)
        assertEquals(BuiltInCategories.GIFTS, categoryOf(rentDec))
        assertEquals(listOf(CategoryRuleEntity.ANY_AMOUNT), db.categories().ruleList().map { it.amountPaise })
    }

    @Test
    fun undoPutsBackTheRulesAndTheChoices() = runTest {
        val (a, b, c) = (1..3).map { debit(it, ramesh) }
        ingest(a, b, c)
        choose(a, BuiltInCategories.FAMILY)
        val rules = db.categories().ruleList()
        val choices = db.categories().choiceList()

        val result = choose(b, BuiltInCategories.GIFTS, RuleScope.ALL) as CategoryResult.Applied
        repo.undo(result.undo)

        assertEquals(rules, db.categories().ruleList())
        assertEquals(choices, db.categories().choiceList())
        assertEquals(BuiltInCategories.FAMILY, categoryOf(b))
        assertEquals(CategorySource.RULE, sourceOf(b))
    }

    @Test
    fun confirmingAGuessTeachesItAndARuleAlreadyAgreeingIsLeftAlone() = runTest {
        val a = debit(1, "swiggy@icici")
        val b = debit(2, "swiggy@icici")
        ingest(a, b)
        assertEquals(CategorySource.DICTIONARY, sourceOf(a))

        val confirmed = choose(a, BuiltInCategories.FOOD) as CategoryResult.Applied
        assertTrue(confirmed.learned)
        assertEquals(CategorySource.RULE, sourceOf(b))

        val again = choose(b, BuiltInCategories.FOOD) as CategoryResult.Applied
        assertNull(again.rule)
        assertEquals(CategorySource.USER, sourceOf(b))
        assertEquals(1, db.categories().ruleList().size)
    }

    @Test
    fun deletingARuleBringsBackTheGuesses() = runTest {
        val a = debit(1, "swiggy@icici")
        val b = debit(2, "swiggy@icici")
        ingest(a, b)
        val result = choose(a, BuiltInCategories.GROCERIES) as CategoryResult.Applied
        assertEquals(BuiltInCategories.GROCERIES, categoryOf(b))

        db.categories().deleteRule(result.rule!!.id)

        assertEquals(BuiltInCategories.FOOD_DELIVERY, categoryOf(b))
        assertEquals(CategorySource.DICTIONARY, sourceOf(b))
    }

    @Test
    fun aPaymentGatewayIsNeverLearnedSilently() = runTest {
        val a = debit(1, "razorpay@icici")
        val b = debit(2, "razorpay@icici")
        ingest(a, b)

        val result = choose(a, BuiltInCategories.SHOPPING) as CategoryResult.Applied

        assertNull(result.rule)
        assertFalse(result.learned)
        assertTrue(result.canApplyToAll)
        assertNull(categoryOf(b))
        assertEquals(emptyList<CategoryRuleEntity>(), db.categories().ruleList())
        // Only when the user asks for all of them.
        val all = choose(a, BuiltInCategories.SHOPPING, RuleScope.ALL) as CategoryResult.Applied
        assertEquals(1, all.others)
        assertEquals(BuiltInCategories.SHOPPING, categoryOf(b))
    }

    @Test
    fun anAtmWithdrawalIsGuessedAsCash() = runTest {
        val atm = RawSms(1, "AX-HDFCBK-S", "Rs 2,000.00 withdrawn from A/c XX1234 at ATM S1AW000123 on 02-10-26", day)
        ingest(atm)
        assertEquals(BuiltInCategories.CASH, categoryOf(atm))
        assertEquals(CategorySource.HINT, sourceOf(atm))
        assertEquals("ATM withdrawal", paymentOf(atm).category?.guessedFrom)
    }

    @Test
    fun aPaymentWithNoPayeeIsCategorizedOnItsOwn() = runTest {
        val unnamed = RawSms(1, "JM-HDFCBK-S", "Rs 450.00 sent via UPI Ref 427512345678", day)
        ingest(unnamed)
        assertNull(paymentOf(unnamed).payeeKey)

        val result = choose(unnamed, BuiltInCategories.FAMILY) as CategoryResult.Applied
        assertNull(result.rule)
        assertFalse(result.learned)
        assertEquals(BuiltInCategories.FAMILY, categoryOf(unnamed))
        assertEquals(emptyList<CategoryRuleEntity>(), db.categories().ruleList())
    }

    @Test
    fun aSelfTransferIsLeftOutOfTheTotals() = runTest {
        val toMe = debit(1, "me.savings@okaxis", "10,000.00")
        val food = debit(2, "swiggy@icici")
        ingest(toMe, food)
        choose(toMe, BuiltInCategories.SELF_TRANSFER)

        val payments = repo.paymentsIn(everything).first()
        assertEquals(ExclusionSource.CATEGORY, paymentOf(toMe).exclusion)
        assertEquals(MonthTotals(45_000, 0, 1, excludedPaise = 1_000_000, excludedCount = 1), MonthTotals.of(payments, everything))
        // Counting it by hand beats the category.
        repo.setCounted(SmsHash.of(toMe), counted = true)
        assertTrue(paymentOf(toMe).counted)
    }

    @Test
    fun choicesAndRulesSurviveAReparseAndARescan() = runTest {
        val inbox = listOf(debit(1, ramesh), debit(2, ramesh), debit(3, "swiggy@icici"))
        ingest(*inbox.toTypedArray())
        choose(inbox[0], BuiltInCategories.FAMILY)
        choose(inbox[2], BuiltInCategories.GROCERIES, RuleScope.ONLY_THIS)
        val tables = Triple(db.categories().list(), db.categories().ruleList(), db.categories().choiceList())
        val categories = inbox.map { categoryOf(it) to sourceOf(it) }

        val summary = repo.reparseStored()
        repo.ingestAll(inbox.asSequence())

        assertEquals(0, summary.rulesMoved)
        assertEquals(0, summary.rulesUnclear)
        assertEquals(tables, Triple(db.categories().list(), db.categories().ruleList(), db.categories().choiceList()))
        assertEquals(categories, inbox.map { categoryOf(it) to sourceOf(it) })
    }

    @Test
    fun aChoiceHoldsWhenABetterMessageBecomesTheKeptOne() = runTest {
        // HDFC's short message first, then the full one about the same payment, which is kept instead.
        val short = RawSms(1, "JM-HDFCBK-S", "Rs 450.00 sent via UPI Ref 427512345678", day)
        val full = RawSms(
            2, "AX-HDFCBK-S",
            "Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA ramesh@okaxis (UPI Ref 427512345678). Avl Bal Rs 12,340.50",
            day + 60_000,
        )
        ingest(short)
        choose(short, BuiltInCategories.GIFTS)
        ingest(full)

        assertEquals(1, repo.paymentsIn(everything).first().size)
        assertEquals(BuiltInCategories.GIFTS, categoryOf(full))
        assertEquals(CategorySource.USER, sourceOf(full))
    }

    /** A row from before payee keys were taken from UPI IDs: [oldKey] where the parser now finds [sms]'s UPI ID. */
    private suspend fun storeWithOldKey(sms: RawSms, oldKey: String) {
        val parsed = db.transactions().all().size
        db.transactions().insert(
            TransactionEntity(
                smsId = sms.id, smsHash = SmsHash.of(sms), type = "DEBIT", amountPaise = 45_000, accountLast4 = "1234",
                merchant = null, refNo = "${parsed + 1}", bank = null, date = sms.date, sender = sms.sender, rawBody = sms.body,
                status = TxnStatus.COUNTED.name, payeeKey = oldKey,
            ),
        )
    }

    private suspend fun rule(payeeKey: String, key: String) = db.categories().putRule(
        CategoryRuleEntity(txnType = "DEBIT", payeeKey = payeeKey, categoryId = id(key), createdAt = 0, updatedAt = 0),
    )

    @Test
    fun aReparseMovesARuleToItsPayeesNewKey() = runTest {
        val a = debit(1, ramesh)
        val b = debit(2, ramesh)
        storeWithOldKey(a, "name:RAMESH")
        storeWithOldKey(b, "name:RAMESH")
        rule("name:RAMESH", BuiltInCategories.FAMILY)

        val summary = repo.reparseStored()

        assertEquals(1, summary.rulesMoved)
        assertEquals(listOf("vpa:ramesh@okaxis"), db.categories().ruleList().map { it.payeeKey })
        assertEquals(BuiltInCategories.FAMILY, categoryOf(a))
        assertEquals(CategorySource.RULE, sourceOf(b))
    }

    @Test
    fun aReparseLeavesARuleWhoseKeyNowNamesSeveralPayees() = runTest {
        // Two people the old key could not tell apart.
        val a = debit(1, "rahul1@ybl")
        val b = debit(2, "rahul.2@okaxis")
        storeWithOldKey(a, "name:RAHUL")
        storeWithOldKey(b, "name:RAHUL")
        rule("name:RAHUL", BuiltInCategories.FAMILY)

        val summary = repo.reparseStored()

        assertEquals(0, summary.rulesMoved)
        assertEquals(1, summary.rulesUnclear)
        assertEquals(listOf("name:RAHUL"), db.categories().ruleList().map { it.payeeKey })
        assertNull(categoryOf(a))
    }

    @Test
    fun aReparseDoesNotMoveARuleOntoOneTheUserAlreadyHas() = runTest {
        val a = debit(1, ramesh)
        storeWithOldKey(a, "name:RAMESH")
        rule("name:RAMESH", BuiltInCategories.FAMILY)
        rule("vpa:ramesh@okaxis", BuiltInCategories.RENT)

        val summary = repo.reparseStored()

        assertEquals(1, summary.rulesUnclear)
        assertEquals(BuiltInCategories.RENT, categoryOf(a))
    }

    @Test
    fun aNewCategoryIsPickableAndANameInUseIsReused() = runTest {
        val pets = repo.createCategory("  Pets ", "🐶", CategoryKind.EXPENSE, 0xFFBA68C8.toInt())
        assertEquals("Pets", pets.name)
        assertEquals("🐶 Pets", pets.label)
        assertEquals(pets, repo.createCategory("pets", null, CategoryKind.EXPENSE, 0xFF4DB6AC.toInt()))
        assertEquals(BuiltInCategories.ALL.size + BuiltInCategories.SUBCATEGORIES.size + 1, db.categories().list().size)

        val a = debit(1, ramesh)
        ingest(a)
        now += 1
        repo.chooseCategory(SmsHash.of(a), pets.id)
        assertEquals("Pets", paymentOf(a).category?.category?.name)
        // The most recently used comes first in the picker.
        assertEquals(pets.id, repo.categoryOptions().first().first().id)
    }

    @Test
    fun csvSaysEachPaymentsCategoryAndWhereItCameFrom() = runTest {
        val a = debit(1, ramesh)
        val b = debit(2, "swiggy@icici")
        ingest(a, b)
        choose(a, BuiltInCategories.FAMILY)
        val rows = repo.exportCsv(java.time.ZoneOffset.UTC).trimEnd().split("\r\n").drop(1)
        assertEquals(listOf("Family & friends,user", "Food delivery,dictionary"), rows.map { csvField(it, "category") + "," + csvField(it, "category_source") })
        assertEquals(listOf("", "Food & dining"), rows.map { csvField(it, "parent_category") })
    }
}
