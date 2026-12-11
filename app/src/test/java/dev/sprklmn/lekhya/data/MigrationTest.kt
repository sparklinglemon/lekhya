package dev.sprklmn.lekhya.data

import android.database.Cursor
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.sprklmn.lekhya.categorize.BuiltInCategories
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Each schema step against the exported schemas in app/schemas, with real rows: version 1 has shipped, and
 * a migration that loses the stored messages or the user's choices cannot be taken back.
 */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val name = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    private val transactionColumns =
        "id, sms_id, sms_hash, type, amount_paise, account_last4, merchant, ref_no, bank, date, sender, raw_body, status, duplicate_of, duplicate_rule"

    private fun SupportSQLiteDatabase.rows(sql: String): List<List<String?>> = query(sql).use { c ->
        buildList { while (c.moveToNext()) add((0 until c.columnCount).map { c.text(it) }) }
    }

    private fun Cursor.text(i: Int): String? = if (isNull(i)) null else getString(i)

    private fun SupportSQLiteDatabase.insertVersion1Rows() {
        execSQL(
            "INSERT INTO transactions ($transactionColumns) VALUES " +
                "(1, 10, 'hash-kept', 'DEBIT', 45000, '1234', 'Swiggy', '427512345678', 'AX-HDFCBK', 1000, 'AX-HDFCBK-S', 'Rs.450.00 debited', 'COUNTED', NULL, NULL), " +
                "(2, NULL, 'hash-dup', 'DEBIT', 45000, NULL, NULL, '427512345678', NULL, 2000, 'JM-HDFCBK-S', 'Rs 450.00 sent via UPI', 'DUPLICATE', 1, 'SAME_REF'), " +
                "(3, 12, 'hash-bill', 'DEBIT', 1000000, '1234', NULL, '998877665544', 'AX-HDFCBK', 3000, 'AX-HDFCBK-S', 'towards Credit Card', 'EXCLUDED', NULL, NULL)",
        )
        execSQL(
            "INSERT INTO rejections (id, sms_id, sms_hash, sender, body, reason, date, looks_financial) VALUES " +
                "(1, 13, 'hash-otp', 'AX-HDFCBK-S', '482913 is your OTP', 'OTP', 4000, 0)",
        )
    }

    @Test
    fun migrate1To2KeepsEveryRowAndAddsAnEmptyExclusionsTable() = runTest {
        val before = helper.createDatabase(name, 1).use { db ->
            db.insertVersion1Rows()
            db.rows("SELECT * FROM transactions ORDER BY id") to db.rows("SELECT * FROM rejections ORDER BY id")
        }

        // Validates the migrated schema against 2.json.
        helper.runMigrationsAndValidate(name, 2, true).use { db ->
            assertEquals(before.first, db.rows("SELECT * FROM transactions ORDER BY id"))
            assertEquals(before.second, db.rows("SELECT * FROM rejections ORDER BY id"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM txn_exclusions"))
        }

        // The app opens the migrated file, reads the payments and stores a choice.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name).build()
        try {
            val repo = Repository(room, clock = { 5_000 })
            repo.setCounted("hash-dup", counted = false)
            val payments = repo.paymentsIn(MonthRange(Long.MIN_VALUE, Long.MAX_VALUE)).first()
            assertEquals(listOf("hash-bill", "hash-kept"), payments.map { it.txn.smsHash })
            assertEquals(listOf(ExclusionSource.CARD_BILL, ExclusionSource.USER), payments.map { it.exclusion })
            assertEquals(listOf("hash-dup", "hash-kept"), room.exclusions().list().map { it.smsHash })
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate2To3AddsEmptyPayeeKeysThatAReparseFills() = runTest {
        val before = helper.createDatabase(name, 2).use { db ->
            db.insertVersion1Rows()
            db.execSQL(
                "INSERT INTO transactions ($transactionColumns) VALUES (4, 14, 'hash-zomato', 'DEBIT', 12000, '1234', 'Zomato', " +
                    "'427512349999', 'HDFCBK', 5000, 'AX-HDFCBK-S', " +
                    "'Rs.120.00 debited from A/c XX1234 on 02-10-26 to VPA zomato@icici (UPI Ref 427512349999)', 'COUNTED', NULL, NULL)",
            )
            db.execSQL("INSERT INTO txn_exclusions (sms_hash, mode, updated_at) VALUES ('hash-zomato', 'EXCLUDE', 4000)")
            Triple(
                db.rows("SELECT * FROM transactions ORDER BY id"),
                db.rows("SELECT * FROM rejections ORDER BY id"),
                db.rows("SELECT * FROM txn_exclusions"),
            )
        }

        // Validates the migrated schema against 3.json. The new columns stay empty until the re-parse.
        helper.runMigrationsAndValidate(name, 3, true).use { db ->
            assertEquals(before.first, db.rows("SELECT $transactionColumns FROM transactions ORDER BY id"))
            assertEquals(List(4) { listOf<String?>(null, null) }, db.rows("SELECT payee_key, hint FROM transactions ORDER BY id"))
            assertEquals(before.second, db.rows("SELECT * FROM rejections ORDER BY id"))
            assertEquals(before.third, db.rows("SELECT * FROM txn_exclusions"))
        }

        // The RULES_VERSION 6 re-parse fills them, and the user's choice still applies.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name).build()
        try {
            val repo = Repository(room)
            repo.reparseStored()
            assertEquals("vpa:zomato@icici", room.transactions().byHash("hash-zomato")?.payeeKey)
            assertEquals("Zomato", room.transactions().byHash("hash-zomato")?.merchant)
            assertEquals(ExclusionSource.USER, repo.payment("hash-zomato")?.exclusion)
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate3To4KeepsEveryRowAndSeedsTheBuiltInCategoriesOnce() = runTest {
        val before = helper.createDatabase(name, 3).use { db ->
            db.insertVersion1Rows()
            db.execSQL("UPDATE transactions SET payee_key = 'vpa:swiggy@icici' WHERE id IN (1, 2)")
            db.execSQL("INSERT INTO txn_exclusions (sms_hash, mode, updated_at) VALUES ('hash-bill', 'INCLUDE', 4000)")
            Triple(
                db.rows("SELECT * FROM transactions ORDER BY id"),
                db.rows("SELECT * FROM rejections ORDER BY id"),
                db.rows("SELECT * FROM txn_exclusions"),
            )
        }

        // Validates the migrated schema against 4.json.
        helper.runMigrationsAndValidate(name, 4, true).use { db ->
            assertEquals(before.first, db.rows("SELECT * FROM transactions ORDER BY id"))
            assertEquals(before.second, db.rows("SELECT * FROM rejections ORDER BY id"))
            assertEquals(before.third, db.rows("SELECT * FROM txn_exclusions"))
            assertEquals(BuiltInCategories.ALL.map { it.key }, db.rows("SELECT seed_key FROM categories ORDER BY sort_order").map { it[0] })
            assertEquals(listOf(listOf<String?>("self_transfer")), db.rows("SELECT seed_key FROM categories WHERE excludes = 1"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM txn_categories"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM category_rules"))
        }

        // The app opens the migrated file: the seeds are not inserted twice, and Swiggy is guessed as food.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name)
            .addCallback(AppDatabase.SEED_ON_CREATE)
            .build()
        try {
            assertEquals(BuiltInCategories.ALL.size + BuiltInCategories.SUBCATEGORIES.size, room.categories().list().size)
            val payment = Repository(room).payment("hash-kept")!!
            assertEquals(BuiltInCategories.FOOD_DELIVERY, payment.category?.category?.seedKey)
            assertEquals(BuiltInCategories.FOOD, payment.category?.top?.seedKey)
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate4To5KeepsEveryRowAndAddsEmptyGroupTables() = runTest {
        val before = helper.createDatabase(name, 4).use { db ->
            db.insertVersion1Rows()
            db.execSQL("INSERT INTO txn_exclusions (sms_hash, mode, updated_at) VALUES ('hash-kept', 'EXCLUDE', 4000)")
            db.execSQL(
                "INSERT INTO categories (id, seed_key, name, emoji, color, kind, excludes, archived, sort_order, created_at) " +
                    "VALUES (100, NULL, 'Trips', NULL, 0, 'EXPENSE', 0, 0, 100, 0)",
            )
            db.execSQL("INSERT INTO txn_categories (sms_hash, category_id, updated_at) VALUES ('hash-kept', 100, 4000)")
            listOf("transactions", "rejections", "txn_exclusions", "categories", "txn_categories", "category_rules")
                .associateWith { db.rows("SELECT * FROM $it ORDER BY 1") }
        }

        // Validates the migrated schema against 5.json.
        helper.runMigrationsAndValidate(name, 5, true).use { db ->
            before.forEach { (table, rows) -> assertEquals(table, rows, db.rows("SELECT * FROM $table ORDER BY 1")) }
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM expense_groups"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM group_members"))
        }

        // The app opens the migrated file and groups a payment by one of its messages.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name).build()
        try {
            val repo = Repository(room, clock = { 5_000 })
            val added = repo.addToGroup(listOf("hash-dup"), Repository.GroupTarget.New("Goa trip")) as Repository.GroupResult.Added
            assertEquals(listOf("hash-dup", "hash-kept"), room.groups().memberList().map { it.smsHash })
            val payment = repo.payment("hash-kept")!!
            assertEquals(added.group, payment.group)
            assertEquals(ExclusionSource.USER, payment.exclusion)
            assertEquals("Trips", payment.category?.category?.name)
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate5To6KeepsEveryRowAndAddsEmptyMoneyLinkTables() = runTest {
        val before = helper.createDatabase(name, 5).use { db ->
            db.insertVersion1Rows()
            db.execSQL(
                "INSERT INTO transactions ($transactionColumns) VALUES (4, 14, 'hash-refund', 'CREDIT', 45000, '1234', NULL, NULL, " +
                    "'AX-HDFCBK', 5000, 'AX-HDFCBK-S', 'Rs 450.00 refunded to your A/c XX1234 by SWIGGY', 'COUNTED', NULL, NULL)",
            )
            db.execSQL("INSERT INTO txn_exclusions (sms_hash, mode, updated_at) VALUES ('hash-refund', 'EXCLUDE', 4000)")
            db.execSQL("INSERT INTO expense_groups (id, name, emoji, note, created_at, archived) VALUES (7, 'Goa trip', NULL, NULL, 4000, 0)")
            db.execSQL("INSERT INTO group_members (group_id, sms_hash, added_at) VALUES (7, 'hash-kept', 4000), (7, 'hash-dup', 4000)")
            listOf("transactions", "rejections", "txn_exclusions", "categories", "txn_categories", "category_rules", "expense_groups", "group_members")
                .associateWith { db.rows("SELECT * FROM $it ORDER BY 1, 2") }
        }

        // Validates the migrated schema against 6.json.
        helper.runMigrationsAndValidate(name, 6, true).use { db ->
            before.forEach { (table, rows) -> assertEquals(table, rows, db.rows("SELECT * FROM $table ORDER BY 1, 2")) }
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM money_links"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM link_dismissals"))
        }

        // The app opens the migrated file and links the refund, which the user had excluded, to the payment its duplicate stands for.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name).build()
        try {
            val repo = Repository(room, clock = { 6_000 })
            val linked = repo.linkRefund("hash-refund", "hash-dup", 45_000) as Repository.LinkResult.Linked
            assertEquals("hash-kept", linked.link.targetHash)
            val purchase = repo.payment("hash-kept")!!
            assertEquals(0L, purchase.countedPaise)
            assertEquals("Goa trip", purchase.group?.name)
            assertEquals(0L, repo.payment("hash-refund")!!.leftOutPaise)
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate6To7KeepsEveryRowAndAddsEmptySplitTablesAndGroupDefaults() = runTest {
        val before = helper.createDatabase(name, 6).use { db ->
            db.insertVersion1Rows()
            db.execSQL(
                "INSERT INTO transactions ($transactionColumns) VALUES (4, 14, 'hash-asha', 'CREDIT', 22500, '1234', NULL, '427512340004', " +
                    "'AX-SBIINB', 5000, 'AX-SBIINB-S', 'Rs 225.00 credited to A/c XX1234 by VPA asha.k@okaxis', 'COUNTED', NULL, NULL)",
            )
            db.execSQL("INSERT INTO txn_exclusions (sms_hash, mode, updated_at) VALUES ('hash-bill', 'INCLUDE', 4000)")
            db.execSQL("INSERT INTO expense_groups (id, name, emoji, note, created_at, archived) VALUES (7, 'Dinner', NULL, NULL, 4000, 0)")
            db.execSQL("INSERT INTO group_members (group_id, sms_hash, added_at) VALUES (7, 'hash-kept', 4000), (7, 'hash-dup', 4000)")
            db.execSQL("INSERT INTO money_links (id, sms_hash, kind, target_hash, group_id, person_id, amount_paise, created_at) VALUES (1, 'hash-asha', 'REFUND', 'hash-kept', NULL, NULL, 100, 4500)")
            db.execSQL("INSERT INTO link_dismissals (sms_hash, target, created_at) VALUES ('hash-asha', 'any', 4600)")
            listOf("transactions", "rejections", "txn_exclusions", "categories", "txn_categories", "category_rules", "group_members", "money_links", "link_dismissals")
                .associateWith { db.rows("SELECT * FROM $it ORDER BY 1, 2") }
        }

        // Validates the migrated schema against 7.json: the new tables are empty and every group splits nothing.
        helper.runMigrationsAndValidate(name, 7, true).use { db ->
            before.forEach { (table, rows) -> assertEquals(table, rows, db.rows("SELECT * FROM $table ORDER BY 1, 2")) }
            assertEquals(listOf(listOf<String?>("7", "Dinner", "0", "1")), db.rows("SELECT id, name, split_all, my_weight FROM expense_groups"))
            for (table in listOf("people", "group_people", "txn_splits", "txn_split_parts", "settle_entries")) {
                assertEquals(table, emptyList<List<String?>>(), db.rows("SELECT * FROM $table"))
            }
        }

        // The app opens the migrated file: the old refund link is dropped, the dinner (in its plain group, which has no
        // money) goes in a refund group of its own, others owing half, and Asha's credit is added to it.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name).build()
        try {
            val repo = Repository(room, clock = { 6_000 })
            room.moneyLinks().delete(1)
            val target = Repository.GroupTarget.New("Dinner with Asha")
            val added = repo.addToGroup(listOf("hash-dup"), target, kind = GroupKind.REFUND) as Repository.GroupResult.Added
            assertEquals("Dinner", repo.payment("hash-kept")!!.group?.name)
            assertEquals(45_000L, repo.payment("hash-kept")!!.countedPaise)
            repo.setOwed(added.group.id, 22_500)
            assertEquals(22_500L, repo.payment("hash-kept")!!.countedPaise)
            repo.addToGroup(listOf("hash-asha"), Repository.GroupTarget.Existing(added.group.id), kind = GroupKind.REFUND) as Repository.GroupResult.Added
            assertEquals(0L, repo.payment("hash-asha")!!.countedPaise)
            val money = repo.groupDetail(added.group.id).first()!!.summary.money!!
            assertEquals(0L, money.pendingPaise)
            assertEquals(22_500L, money.backPaise)
            assertEquals(RefundStatus.SETTLED, money.status)
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate7To10MovesMoneyGroupsToRefundGroupsAndConvertsTheirSplitsToWhatOthersOweKeepingEveryShareAndWhatIsPending() = runTest {
        helper.createDatabase(name, 7).use { db ->
            db.insertVersion1Rows()
            db.execSQL(
                "INSERT INTO transactions ($transactionColumns) VALUES (4, 14, 'hash-asha', 'CREDIT', 15000, '1234', NULL, '427512340004', " +
                    "'AX-SBIINB', 5000, 'AX-SBIINB-S', 'Rs 150.00 credited to A/c XX1234 by VPA asha.k@okaxis', 'COUNTED', NULL, NULL)",
            )
            // Dinner (₹450) is split equally with Asha and Ravi; the card bill is in a plain group.
            db.execSQL(
                "INSERT INTO expense_groups (id, name, emoji, note, created_at, archived, split_all, my_weight) VALUES " +
                    "(7, 'Dinner', NULL, NULL, 4000, 0, 1, 1), (8, 'Bills', NULL, NULL, 4000, 0, 0, 1)",
            )
            db.execSQL("INSERT INTO group_members (group_id, sms_hash, added_at) VALUES (7, 'hash-kept', 4000), (7, 'hash-dup', 4000), (8, 'hash-bill', 4000)")
            db.execSQL("INSERT INTO people (id, name, created_at, archived) VALUES (1, 'Asha', 4000, 0), (2, 'Ravi', 4000, 0)")
            db.execSQL("INSERT INTO group_people (group_id, person_id, weight, added_at) VALUES (7, 1, 1, 4000), (7, 2, 1, 4001)")
            db.execSQL(
                "INSERT INTO money_links (id, sms_hash, kind, target_hash, group_id, person_id, amount_paise, created_at) VALUES " +
                    "(1, 'hash-asha', 'REPAYMENT', NULL, 7, 1, 15000, 4500)",
            )
            db.execSQL("INSERT INTO settle_entries (id, group_id, person_id, kind, amount_paise, date, note, created_at) VALUES (1, 7, 2, 'CASH', 5000, 4600, NULL, 4600)")
        }

        helper.runMigrationsAndValidate(name, 9, true).use { db ->
            assertEquals(listOf(listOf<String?>("7", "REFUND"), listOf("8", "GROUP")), db.rows("SELECT id, kind FROM expense_groups ORDER BY id"))
            assertEquals(listOf(listOf<String?>("7", "hash-dup"), listOf("7", "hash-kept")), db.rows("SELECT group_id, sms_hash FROM refund_members ORDER BY sms_hash"))
            assertEquals(listOf(listOf<String?>("8", "hash-bill")), db.rows("SELECT group_id, sms_hash FROM group_members"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM txn_notes"))
        }

        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name).build()
        try {
            val repo = Repository(room, clock = { 6_000 })
            val dinner = repo.payment("hash-kept")!!
            assertEquals("Dinner", dinner.refundGroup?.name)
            assertNull(dinner.group)
            assertEquals("Bills", repo.payment("hash-bill")!!.group?.name)
            // Converted from "equally, 3 ways" to others owing ₹300: your share and what is pending are as they were, and
            // Asha's linked credit is now in the group, with its link gone.
            assertEquals(15_000L, dinner.countedPaise)
            val asha = repo.payment("hash-asha")!!
            assertEquals(0L, asha.countedPaise)
            assertEquals("Dinner", asha.refundGroup?.name)
            assertEquals(emptyList<MoneyLinkEntity>(), room.moneyLinks().repaymentsOf(7))
            val money = repo.groupDetail(7).first()!!.summary.money!!
            assertEquals(RefundSplit.SIMPLE, money.group.split)
            assertEquals(15_000L, money.yourCostPaise)
            assertEquals(30_000L, money.owedPaise)
            assertEquals(20_000L, money.backPaise)
            assertEquals(10_000L, money.pendingPaise)
            assertEquals(RefundStatus.ACTIVE, money.status)
            assertNull(repo.groupDetail(8).first()!!.summary.money)
        } finally {
            room.close()
        }

        // Opening it again changes nothing: a converted group is not converted twice.
        val again = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name).build()
        try {
            val money = Repository(again, clock = { 7_000 }).groupDetail(7).first()!!.summary.money!!
            assertEquals(listOf(15_000L, 30_000L, 20_000L), listOf(money.yourCostPaise, money.owedPaise, money.backPaise))
        } finally {
            room.close()
        }
    }

    @Test
    fun aFreshInstallHasTheSameSchemaAsAnUpgradedOne() {
        val schema = "SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' ORDER BY name"
        helper.createDatabase(name, 1).close()
        val upgraded = helper.runMigrationsAndValidate(name, 12, true).use { it.rows(schema) }
        val fresh = helper.createDatabase("fresh-$name", 12).use { it.rows(schema) }
        // Adding a column makes SQLite rewrite the table's name as "transactions" rather than `transactions`. Version 11's
        // upgrade added `paying_bank` with DEFAULT NULL, which a fresh install leaves out: the same for a nullable column.
        fun List<List<String?>>.comparable() = filter { it[1] != "room_master_table" }
            .map { row -> row.map { it?.replace('"', '`')?.replace("`paying_bank` TEXT DEFAULT NULL", "`paying_bank` TEXT") } }
        assertEquals(fresh.comparable(), upgraded.comparable())
    }

    @Test
    fun aFreshInstallHasTheSameCategoriesAsAnUpgradedOne() {
        helper.createDatabase(name, 1).close()
        val upgraded = helper.runMigrationsAndValidate(name, 12, true).use { it.rows("SELECT * FROM categories ORDER BY id") }
        // A fresh install runs no migration: Room creates the file and the callback seeds it.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, "fresh-$name")
            .addCallback(AppDatabase.SEED_ON_CREATE)
            .build()
        val fresh = try {
            room.openHelper.readableDatabase.rows("SELECT * FROM categories ORDER BY id")
        } finally {
            room.close()
        }
        assertEquals(BuiltInCategories.ALL.size + BuiltInCategories.SUBCATEGORIES.size, fresh.size)
        assertEquals(fresh, upgraded)
    }

    @Test
    fun migrate11To12KeepsEveryCategoryAsTheUserMadeItAndSeedsSubcategoriesUnderTheBuiltIns() = runTest {
        val before = helper.createDatabase(name, 11).use { db ->
            db.insertVersion1Rows()
            CategorySeed.insert(db)
            // The user renamed Transport, archived Health and has their own Fuel category with a rule.
            db.execSQL("UPDATE categories SET name = 'Getting around' WHERE seed_key = 'transport'")
            db.execSQL("UPDATE categories SET archived = 1 WHERE seed_key = 'health'")
            db.execSQL("INSERT INTO categories (name, emoji, color, kind, excludes, archived, sort_order, created_at) VALUES ('Fuel', '⛽', 1, 'EXPENSE', 0, 0, 99, 5)")
            db.execSQL("INSERT INTO category_rules (txn_type, payee_key, amount_paise, category_id, created_at, updated_at) VALUES ('DEBIT', 'vpa:pump@okaxis', 0, (SELECT id FROM categories WHERE name = 'Fuel'), 5, 5)")
            db.rows("SELECT * FROM transactions ORDER BY id") to db.rows("SELECT * FROM categories ORDER BY id")
        }

        // Validates the migrated schema against 12.json.
        helper.runMigrationsAndValidate(name, 12, true).use { db ->
            assertEquals(before.first, db.rows("SELECT * FROM transactions ORDER BY id"))
            // Every category stays as it was, top-level.
            assertEquals(before.second.map { it + listOf<String?>(null) }, db.rows("SELECT * FROM categories WHERE id <= ${before.second.size} ORDER BY id"))
            assertEquals(BuiltInCategories.SUBCATEGORIES.map { it.key }, db.rows("SELECT seed_key FROM categories WHERE parent_id IS NOT NULL ORDER BY sort_order").map { it[0] })
            val fuel = db.rows("SELECT p.name, c.archived, c.kind FROM categories c JOIN categories p ON p.id = c.parent_id WHERE c.seed_key = 'fuel'")
            assertEquals(listOf(listOf<String?>("Getting around", "0", "EXPENSE")), fuel)
            // A subcategory of an archived built-in starts archived.
            assertEquals(listOf(listOf<String?>("1")), db.rows("SELECT DISTINCT archived FROM categories WHERE parent_id = (SELECT id FROM categories WHERE seed_key = 'health')"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM account_names"))
            assertEquals(emptyList<List<String?>>(), db.rows("SELECT * FROM recurring_choices"))
        }

        // The app opens the migrated file: the user's rule still wins, and the seeds are not inserted twice.
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, name)
            .addCallback(AppDatabase.SEED_ON_CREATE)
            .build()
        try {
            assertEquals(before.second.size + BuiltInCategories.SUBCATEGORIES.size, room.categories().list().size)
            room.openHelper.writableDatabase.execSQL("UPDATE transactions SET payee_key = 'vpa:pump@okaxis' WHERE id = 1")
            assertEquals("Fuel", Repository(room).payment("hash-kept")!!.category?.category?.name)
            assertNull(Repository(room).payment("hash-kept")!!.category?.parent)
        } finally {
            room.close()
        }
    }
}
