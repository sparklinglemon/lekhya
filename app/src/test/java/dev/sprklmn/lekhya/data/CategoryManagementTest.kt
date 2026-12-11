package dev.sprklmn.lekhya.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.categorize.CategorySource
import dev.sprklmn.lekhya.data.Repository.CategoryResult
import dev.sprklmn.lekhya.data.Repository.CategorySave
import dev.sprklmn.lekhya.data.Repository.RuleScope
import dev.sprklmn.lekhya.parser.RawSms
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Categories screen's edits, archive and merge; the rules screen; and the uncategorized payees triage. */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class CategoryManagementTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val day = 86_400_000L
    private var now = 1_000L
    private val purple = 0xFFBA68C8.toInt()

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

    /** A UPI credit from [vpa] on day [n]. */
    private fun credit(n: Int, vpa: String, rupees: String = "450.00") = RawSms(
        id = n.toLong(),
        sender = "AX-HDFCBK-S",
        body = "Credit Alert!\nRs.$rupees credited to HDFC Bank A/c XX1234 on 02-10-26 from VPA $vpa (UPI ${615203940000 + n})",
        date = n * day,
    )

    private suspend fun ingest(vararg sms: RawSms) = sms.forEach { repo.ingest(it) }

    private suspend fun paymentOf(sms: RawSms): Payment = repo.payment(SmsHash.of(sms))!!

    private suspend fun categoryOf(sms: RawSms): CategoryEntity? = paymentOf(sms).category?.category

    private suspend fun sourceOf(sms: RawSms): CategorySource? = paymentOf(sms).category?.source

    private suspend fun category(key: String) = db.categories().list().single { it.seedKey == key }

    private suspend fun id(key: String) = category(key).id

    private suspend fun choose(sms: RawSms, categoryId: Long, scope: RuleScope = RuleScope.AUTO): CategoryResult {
        now += 1
        return repo.chooseCategory(SmsHash.of(sms), categoryId, scope)!!
    }

    private suspend fun overview() = repo.categoryOverview().first()

    private val ramesh = "ramesh@okaxis"
    private val swiggy = "swiggy@icici"

    @Test
    fun aNewCategoryGetsTheColourChosenForIt() = runTest {
        val pets = repo.createCategory("Pets", "🐶", CategoryKind.EXPENSE, purple)
        assertEquals(purple, db.categories().byId(pets.id)!!.color)
        val gifts = repo.createCategory("Gifts in", null, CategoryKind.INCOME, purple, excludes = true)
        assertTrue(db.categories().byId(gifts.id)!!.excludes)
    }

    @Test
    fun aCategoryIsRenamedRecolouredAndReEmojiedAndKeepsItsGuesses() = runTest {
        val payment = debit(1, swiggy)
        ingest(payment)
        val food = category(BuiltInCategories.FOOD)

        val saved = repo.updateCategory(food.id, "  Eating   out ", "🍔", purple, CategoryKind.EXPENSE, excludes = false)

        assertEquals(CategorySave.Saved, saved)
        val edited = db.categories().byId(food.id)!!
        assertEquals(listOf("Eating out", "🍔", purple, BuiltInCategories.FOOD), listOf(edited.name, edited.emoji, edited.color, edited.seedKey))
        // The built-in guess still finds it by its seed key: Swiggy is in its Food delivery subcategory.
        assertEquals("Eating out", paymentOf(payment).category?.top?.name)
        assertEquals(CategorySource.DICTIONARY, sourceOf(payment))
    }

    @Test
    fun namesAreUniqueIgnoringCaseAmongCategoriesInUse() = runTest {
        val groceries = category(BuiltInCategories.GROCERIES)

        val taken = repo.updateCategory(groceries.id, "food & DINING", null, groceries.color, CategoryKind.EXPENSE, false)

        assertEquals(BuiltInCategories.FOOD, (taken as CategorySave.NameTaken).taken.seedKey)
        assertEquals("Groceries", db.categories().byId(groceries.id)!!.name)
        // Keeping its own name in another case is fine, and so is an archived category's name.
        assertEquals(CategorySave.Saved, repo.updateCategory(groceries.id, "GROCERIES", null, groceries.color, CategoryKind.EXPENSE, false))
        repo.archiveCategory(id(BuiltInCategories.RENT))
        assertEquals(CategorySave.Saved, repo.updateCategory(groceries.id, "Rent", null, groceries.color, CategoryKind.EXPENSE, false))
        // An empty name is refused.
        assertEquals(CategorySave.Invalid, repo.updateCategory(groceries.id, "   ", null, groceries.color, CategoryKind.EXPENSE, false))
    }

    @Test
    fun markingACategoryAsNotCountingTakesItsPaymentsOutOfTheTotals() = runTest {
        val sip = debit(1, "zerodha@hdfcbank", "5,000.00")
        val lunch = debit(2, swiggy)
        ingest(sip, lunch)
        val investments = category(BuiltInCategories.INVESTMENTS)
        // In its Stocks subcategory, which the parent's choice covers.
        assertEquals(investments.id, paymentOf(sip).category?.top?.id)

        repo.updateCategory(investments.id, investments.name, investments.emoji, investments.color, CategoryKind.EXPENSE, excludes = true)

        assertEquals(ExclusionSource.CATEGORY, paymentOf(sip).exclusion)
        val everything = MonthRange(Long.MIN_VALUE, Long.MAX_VALUE)
        assertEquals(45_000L, MonthTotals.of(repo.paymentsIn(everything).first(), everything).spentPaise)
    }

    @Test
    fun archivingKeepsHandChosenPaymentsStopsItsRulesAndGuessesAndRestoringBringsThemBack() = runTest {
        val chosen = debit(1, ramesh)
        val ruled = debit(2, ramesh)
        val guessed = debit(3, swiggy)
        ingest(chosen, ruled, guessed)
        val family = id(BuiltInCategories.FAMILY)
        choose(chosen, family)
        val food = id(BuiltInCategories.FOOD)
        assertEquals(family, categoryOf(ruled)?.id)

        assertTrue(repo.archiveCategory(family))
        assertTrue(repo.archiveCategory(food))

        // The hand choice still shows, marked archived; the rule and the guess no longer apply.
        assertEquals(family, categoryOf(chosen)?.id)
        assertTrue(categoryOf(chosen)!!.archived)
        assertNull(categoryOf(ruled))
        assertNull(categoryOf(guessed))
        assertFalse(repo.categoryOptions().first().any { it.id == family })
        // Nothing was deleted.
        assertEquals(1, db.categories().ruleList().size)
        assertFalse(repo.archiveCategory(family))

        assertEquals(CategorySave.Saved, repo.restoreCategory(family))
        assertEquals(CategorySave.Saved, repo.restoreCategory(food))
        assertEquals(family, categoryOf(ruled)?.id)
        assertEquals(food, paymentOf(guessed).category?.top?.id)
    }

    @Test
    fun anArchivedCategoryIsNotRestoredOverANameNowInUse() = runTest {
        val rent = id(BuiltInCategories.RENT)
        repo.archiveCategory(rent)
        val other = repo.createCategory("rent", "🏡", CategoryKind.EXPENSE, purple)

        val restored = repo.restoreCategory(rent)

        assertEquals(other.id, (restored as CategorySave.NameTaken).taken.id)
        assertTrue(db.categories().byId(rent)!!.archived)
    }

    @Test
    fun mergingMovesChoicesAndRulesAndDeletesTheUsersOwnCategory() = runTest {
        val (a, b, c) = (1..3).map { debit(it, ramesh) }
        val d = debit(4, "suresh@okaxis")
        ingest(a, b, c, d)
        val friends = repo.createCategory("Friends", "🧑‍🤝‍🧑", CategoryKind.EXPENSE, purple)
        choose(a, friends.id)
        choose(d, friends.id, RuleScope.ONLY_THIS)
        val family = id(BuiltInCategories.FAMILY)

        val moved = repo.mergeCategory(friends.id, family)

        assertEquals(Moved(choices = 2, rules = 1), moved)
        assertNull(db.categories().byId(friends.id))
        assertEquals(listOf(family), db.categories().ruleList().map { it.categoryId })
        assertEquals(setOf(family), db.categories().choiceList().map { it.categoryId }.toSet())
        assertEquals(listOf(family, family, family, family), listOf(a, b, c, d).map { categoryOf(it)?.id })
        assertEquals(listOf(CategorySource.USER, CategorySource.RULE), listOf(sourceOf(a), sourceOf(b)))
    }

    @Test
    fun mergingABuiltInCategoryArchivesItAndItsGuessesStop() = runTest {
        val blinkit = debit(1, "blinkit@icici")
        val bigBasket = debit(2, "bigbasket@icici")
        ingest(blinkit, bigBasket)
        val groceries = id(BuiltInCategories.GROCERIES)
        val food = id(BuiltInCategories.FOOD)
        choose(bigBasket, groceries, RuleScope.ONLY_THIS)

        val moved = repo.mergeCategory(groceries, food)

        assertEquals(Moved(choices = 1, rules = 0), moved)
        val archived = db.categories().byId(groceries)!!
        assertTrue(archived.archived)
        assertEquals(BuiltInCategories.GROCERIES, archived.seedKey)
        assertEquals(food, categoryOf(bigBasket)?.id)
        assertNull(categoryOf(blinkit))
        // The starting set is not inserted again over it.
        CategorySeed.insert(db.openHelper.writableDatabase)
        assertEquals(1, db.categories().list().count { it.seedKey == BuiltInCategories.GROCERIES })
    }

    @Test
    fun aMergeIntoItselfOrAnArchivedCategoryDoesNothing() = runTest {
        val a = debit(1, ramesh)
        ingest(a)
        val family = id(BuiltInCategories.FAMILY)
        val gifts = id(BuiltInCategories.GIFTS)
        choose(a, family)
        repo.archiveCategory(gifts)
        val tables = db.categories().list() to db.categories().choiceList()

        assertNull(repo.mergeCategory(family, family))
        assertNull(repo.mergeCategory(family, gifts))
        assertNull(repo.mergeCategory(family, 999))

        assertEquals(tables, db.categories().list() to db.categories().choiceList())
    }

    @Test
    fun deletingARuleBringsBackTheGuessesAndUndoPutsItBack() = runTest {
        val a = debit(1, swiggy)
        val b = debit(2, swiggy)
        ingest(a, b)
        val rule = (choose(a, id(BuiltInCategories.GROCERIES)) as CategoryResult.Applied).rule!!
        assertEquals(CategorySource.RULE, sourceOf(b))

        val deleted = repo.deleteRule(rule.id)

        assertEquals(rule, deleted)
        assertEquals(CategorySource.DICTIONARY, sourceOf(b))
        assertEquals(BuiltInCategories.FOOD_DELIVERY, categoryOf(b)?.seedKey)
        // The payment chosen by hand keeps its category.
        assertEquals(BuiltInCategories.GROCERIES, categoryOf(a)?.seedKey)
        assertNull(repo.deleteRule(rule.id))

        repo.restoreRule(deleted!!)
        assertEquals(listOf(rule), db.categories().ruleList())
        assertEquals(CategorySource.RULE, sourceOf(b))
    }

    @Test
    fun eachRuleSaysHowManyPaymentsItCategorizes() = runTest {
        val toRamesh = (1..4).map { debit(it, ramesh) }
        val toSwiggy = (5..6).map { debit(it, swiggy) }
        ingest(*(toRamesh + toSwiggy).toTypedArray())
        choose(toRamesh[0], id(BuiltInCategories.FAMILY))
        choose(toRamesh[1], id(BuiltInCategories.GIFTS), RuleScope.ONLY_THIS)
        choose(toSwiggy[0], id(BuiltInCategories.FOOD))

        val uses = overview().ruleUses()

        // Hand-chosen payments are not the rule's doing.
        assertEquals(listOf("vpa:ramesh@okaxis" to 2, "vpa:swiggy@icici" to 1), uses.map { it.rule.payeeKey to it.payments })
        assertEquals(listOf(BuiltInCategories.FAMILY, BuiltInCategories.FOOD), uses.map { it.category?.seedKey })
        // A rule whose category is archived categorizes nothing.
        repo.archiveCategory(id(BuiltInCategories.FAMILY))
        assertEquals(0, overview().ruleUses().single { it.rule.payeeKey == "vpa:ramesh@okaxis" }.payments)
    }

    @Test
    fun triageListsPayeesByUncategorizedPaymentsAndOneTapCategorizesThemAll() = runTest {
        val toRamesh = (1..3).map { debit(it, ramesh) }
        val toSuresh = listOf(debit(4, "suresh@okaxis"))
        val fromRamesh = listOf(credit(5, ramesh))
        val guessed = debit(6, swiggy)
        val noPayee = RawSms(7, "JM-HDFCBK-S", "Rs 450.00 sent via UPI Ref 427519999999", 7 * day)
        ingest(*(toRamesh + toSuresh + fromRamesh + guessed + noPayee).toTypedArray())
        // One of Ramesh's payments was categorized by hand already, only for itself.
        choose(toRamesh[0], id(BuiltInCategories.GIFTS), RuleScope.ONLY_THIS)

        val before = overview().uncategorized()
        assertEquals(
            listOf(Triple("DEBIT", "vpa:ramesh@okaxis", 2), Triple("CREDIT", "vpa:ramesh@okaxis", 1), Triple("DEBIT", "vpa:suresh@okaxis", 1)),
            before.payees.map { Triple(it.type, it.payeeKey, it.payments) },
        )
        assertEquals(90_000L, before.payees.first().paise)
        assertEquals(1, before.withoutPayee)

        now += 1
        val assigned = repo.assignPayee("DEBIT", "vpa:ramesh@okaxis", id(BuiltInCategories.FAMILY))!!

        assertEquals(2, assigned.payments)
        assertEquals(CategoryRuleEntity.ANY_AMOUNT, assigned.rule.amountPaise)
        assertEquals(listOf(CategorySource.RULE, CategorySource.RULE), toRamesh.drop(1).map { sourceOf(it) })
        assertEquals(BuiltInCategories.FAMILY, categoryOf(toRamesh[1])?.seedKey)
        // The hand choice and the other direction are left alone, and so is a future payment's fate: it follows the rule.
        assertEquals(BuiltInCategories.GIFTS, categoryOf(toRamesh[0])?.seedKey)
        assertNull(categoryOf(fromRamesh[0]))
        val later = debit(8, ramesh, "99.00")
        ingest(later)
        assertEquals(BuiltInCategories.FAMILY, categoryOf(later)?.seedKey)
        assertEquals(listOf("CREDIT", "DEBIT"), overview().uncategorized().payees.map { it.type })

        repo.undoRules(assigned.undo)
        assertEquals(emptyList<CategoryRuleEntity>(), db.categories().ruleList())
        assertNull(categoryOf(toRamesh[1]))
    }

    @Test
    fun triageCategorizesAPaymentGatewayWhenAskedAndReplacesARuleForAnArchivedCategory() = runTest {
        val a = debit(1, "razorpay@icici")
        val b = debit(2, "razorpay@icici", "99.00")
        ingest(a, b)
        val gone = repo.createCategory("Old", null, CategoryKind.EXPENSE, purple)
        choose(b, gone.id, RuleScope.THIS_AMOUNT)
        repo.archiveCategory(gone.id)
        // b keeps the archived category chosen for it by hand, so only a is uncategorized.
        assertEquals(1, overview().uncategorized().payees.single().payments)
        assertTrue(overview().uncategorized().payees.single().shared)

        val assigned = repo.assignPayee("DEBIT", "vpa:razorpay@icici", id(BuiltInCategories.SHOPPING))!!

        // b keeps the category chosen by hand (archived); a follows the new rule. The stale rule for ₹99 is gone.
        assertEquals(1, assigned.payments)
        assertEquals(BuiltInCategories.SHOPPING, categoryOf(a)?.seedKey)
        assertEquals(gone.id, categoryOf(b)?.id)
        assertEquals(listOf(CategoryRuleEntity.ANY_AMOUNT), db.categories().ruleList().map { it.amountPaise })
        // Undo puts both rules back as they were.
        repo.undoRules(assigned.undo)
        assertEquals(listOf(9_900L), db.categories().ruleList().map { it.amountPaise })
        // A category no longer in use can't be assigned.
        assertNull(repo.assignPayee("DEBIT", "vpa:razorpay@icici", gone.id))
    }

    @Test
    fun theOverviewCountsPaymentsAndRulesPerCategory() = runTest {
        val (a, b) = (1..2).map { debit(it, ramesh) }
        val c = debit(3, swiggy)
        ingest(a, b, c)
        choose(a, id(BuiltInCategories.FAMILY))

        val uses = overview().uses()

        assertEquals(CategoryUse(payments = 2, rules = 1), uses[id(BuiltInCategories.FAMILY)])
        // Each payment counts in its own category: Swiggy's is the Food delivery subcategory.
        assertEquals(CategoryUse(payments = 1, rules = 0), uses[id(BuiltInCategories.FOOD_DELIVERY)])
        assertEquals(CategoryUse(0, 0), uses[id(BuiltInCategories.FOOD)])
        assertEquals(CategoryUse(0, 0), uses[id(BuiltInCategories.RENT)])
    }
}
