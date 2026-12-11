package dev.sprklmn.lekhya.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.data.Repository.CategorySave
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

/** Making, moving and merging subcategories; naming accounts; the user's calls on recurring payees. */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class SubcategoryManagementTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val day = 86_400_000L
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

    private fun debit(n: Int, vpa: String) = RawSms(
        id = n.toLong(),
        sender = "AX-HDFCBK-S",
        body = "Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA $vpa (UPI Ref ${427512340000 + n}). Avl Bal Rs 12,340.50",
        date = n * day,
    )

    private suspend fun category(key: String) = db.categories().list().single { it.seedKey == key }

    private suspend fun named(name: String, parentId: Long?) = db.categories().list().single { it.name == name && it.parentId == parentId }

    @Test
    fun aFreshInstallHasTheBuiltInSubcategoriesUnderTheirParents() = runTest {
        val transport = category(BuiltInCategories.TRANSPORT)
        val subs = db.categories().children(transport.id).map { it.seedKey }
        assertEquals(listOf(BuiltInCategories.FUEL, BuiltInCategories.CABS, BuiltInCategories.METRO_BUS, BuiltInCategories.TOLLS_PARKING), subs)
        repo.ingest(debit(1, "uber@axisbank"))
        val payment = repo.payment(SmsHash.of(debit(1, "uber@axisbank")))!!
        assertEquals(BuiltInCategories.CABS, payment.category?.category?.seedKey)
        assertEquals(transport.id, payment.category?.top?.id)
    }

    @Test
    fun aSubcategoryTakesItsParentsKindAndItsNameNeedOnlyDifferFromItsSiblings() = runTest {
        val transport = category(BuiltInCategories.TRANSPORT)
        val ev = repo.createCategory("EV charging", null, CategoryKind.INCOME, 1, parentId = transport.id)
        assertEquals(transport.id, ev.parentId)
        assertEquals(CategoryKind.EXPENSE.name, ev.kind)
        // "Other" is a top-level built-in, and may also be a subcategory.
        val other = repo.createCategory("Other", null, CategoryKind.EXPENSE, 1, parentId = transport.id)
        assertEquals(transport.id, other.parentId)
        // A second Fuel under Transport is the one there already.
        assertEquals(category(BuiltInCategories.FUEL).id, repo.createCategory("fuel", null, CategoryKind.EXPENSE, 1, parentId = transport.id).id)
        // A subcategory cannot hold one: the new one goes to the top level.
        assertNull(repo.createCategory("Diesel", null, CategoryKind.EXPENSE, 1, parentId = ev.id).parentId)
    }

    @Test
    fun aCategoryMovesBetweenParentsButNeverMakesTwoLevels() = runTest {
        val transport = category(BuiltInCategories.TRANSPORT)
        val travel = category(BuiltInCategories.TRAVEL)
        val fuel = category(BuiltInCategories.FUEL)
        assertEquals(CategorySave.Saved, repo.updateCategory(fuel.id, fuel.name, fuel.emoji, fuel.color, CategoryKind.EXPENSE, false, parentId = travel.id))
        assertEquals(travel.id, db.categories().byId(fuel.id)?.parentId)
        // Transport has subcategories, so it cannot become one; nor can anything go under a subcategory.
        assertEquals(CategorySave.CannotNest, repo.updateCategory(transport.id, transport.name, null, transport.color, CategoryKind.EXPENSE, false, parentId = travel.id))
        val cabs = category(BuiltInCategories.CABS)
        assertEquals(CategorySave.CannotNest, repo.updateCategory(cabs.id, cabs.name, null, cabs.color, CategoryKind.EXPENSE, false, parentId = fuel.id))
        // Back to the top level.
        assertEquals(CategorySave.Saved, repo.updateCategory(fuel.id, fuel.name, fuel.emoji, fuel.color, CategoryKind.EXPENSE, false, parentId = null))
        assertNull(db.categories().byId(fuel.id)?.parentId)
    }

    @Test
    fun aParentsNewKindPassesToItsSubcategories() = runTest {
        val bills = category(BuiltInCategories.BILLS)
        assertEquals(CategorySave.Saved, repo.updateCategory(bills.id, bills.name, bills.emoji, bills.color, CategoryKind.BOTH, false))
        assertTrue(db.categories().children(bills.id).all { it.kind == CategoryKind.BOTH.name })
    }

    @Test
    fun archivingAParentTakesItsSubcategoriesOutOfThePicker() = runTest {
        val transport = category(BuiltInCategories.TRANSPORT)
        repo.archiveCategory(transport.id)
        val options = repo.categoryOptions().first()
        assertTrue(options.none { it.id == transport.id || it.parentId == transport.id })
    }

    @Test
    fun mergingAParentMovesItsSubcategoriesAndMergesThoseWithTheSameName() = runTest {
        val travel = category(BuiltInCategories.TRAVEL)
        val trips = repo.createCategory("Trips", null, CategoryKind.EXPENSE, 1)
        val tripsFlights = repo.createCategory("Flights", null, CategoryKind.EXPENSE, 1, parentId = trips.id)
        val visas = repo.createCategory("Visas", null, CategoryKind.EXPENSE, 1, parentId = trips.id)
        repo.ingest(debit(1, "someair@okaxis"))
        repo.chooseCategory(SmsHash.of(debit(1, "someair@okaxis")), tripsFlights.id)

        assertNotNull(repo.mergeCategory(trips.id, travel.id))

        assertNull(db.categories().byId(trips.id))
        assertNull(db.categories().byId(tripsFlights.id))
        assertEquals(travel.id, db.categories().byId(visas.id)?.parentId)
        // The payment put in Trips › Flights is now in Travel › Flights, and its rule moved with it.
        val flights = category(BuiltInCategories.FLIGHTS)
        assertEquals(flights.id, repo.payment(SmsHash.of(debit(1, "someair@okaxis")))?.category?.category?.id)
        assertEquals(listOf(flights.id), db.categories().ruleList().map { it.categoryId })
        // A category with subcategories only merges into a top-level one.
        assertNull(repo.mergeCategory(travel.id, category(BuiltInCategories.FUEL).id))
        assertEquals(named("Visas", travel.id).id, visas.id)
    }

    @Test
    fun anAccountNameCanBeSetClearedAndUndone() = runTest {
        val first = repo.nameAccount("HDFC/1234", "  Salary  ".trim())
        assertEquals(mapOf("HDFC/1234" to "Salary"), repo.accountNames().first())
        val cleared = repo.nameAccount("HDFC/1234", " ")
        assertEquals(emptyMap<String, String>(), repo.accountNames().first())
        repo.undo(cleared)
        assertEquals(mapOf("HDFC/1234" to "Salary"), repo.accountNames().first())
        repo.undo(first)
        assertEquals(emptyMap<String, String>(), repo.accountNames().first())
    }

    @Test
    fun theUsersRecurringCallIsSavedPerPayeeAndCanBeUndone() = runTest {
        val dates = listOf(1, 32, 63)
        dates.forEach { repo.ingest(debit(it, "netflix@icici")) }
        val today = { java.time.LocalDate.ofEpochDay(70) }
        assertEquals(1, repo.recurring(today).first().active.size)
        val undo = repo.setRecurring("vpa:netflix@icici", RecurringMode.NOT_RECURRING)
        assertTrue(repo.recurring(today).first().active.isEmpty())
        repo.undo(undo)
        assertEquals(1, repo.recurring(today).first().active.size)
    }
}
