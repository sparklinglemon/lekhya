package dev.sprklmn.lekhya.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Version 1 has shipped, so every schema change needs a migration; never add a destructive fallback, which
 * would wipe the user's choices and every stored message no longer in the inbox. `MigrationTest` checks each
 * step against the exported schemas in app/schemas. Version 10's split of each older refund group is worked out in
 * Kotlin, after the migration, by [Repository.convertLegacySplits].
 */
@Database(
    entities = [
        TransactionEntity::class, RejectionEntity::class, ExclusionEntity::class,
        CategoryEntity::class, CategoryChoiceEntity::class, CategoryRuleEntity::class,
        GroupEntity::class, GroupMemberEntity::class, MoneyLinkEntity::class, LinkDismissalEntity::class,
        PersonEntity::class, GroupPersonEntity::class, SplitEntity::class, SplitPartEntity::class, SettleEntity::class,
        TxnNoteEntity::class, RefundMemberEntity::class, AccountNameEntity::class, RecurringChoiceEntity::class,
    ],
    version = 12,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = AppDatabase.SeedCategories::class),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9, spec = AppDatabase.SeparateRefundGroups::class),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11, spec = AppDatabase.BackfillPayingBank::class),
        AutoMigration(from = 11, to = 12, spec = AppDatabase.SeedSubcategories::class),
    ],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactions(): TransactionDao
    abstract fun rejections(): RejectionDao
    abstract fun exclusions(): ExclusionDao
    abstract fun categories(): CategoryDao
    abstract fun groups(): GroupDao
    abstract fun moneyLinks(): MoneyLinkDao
    abstract fun splits(): SplitDao
    abstract fun notes(): NoteDao
    abstract fun accounts(): AccountDao
    abstract fun recurring(): RecurringDao

    /** Upgrades to version 4 get the built-in categories. */
    class SeedCategories : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) = CategorySeed.insert(db)
    }

    /**
     * Upgrades to version 9 split groups in two: a group with a split, people, repayments, returns or settlements
     * becomes a refund group, its member rows moving to `refund_members`; every other group stays a plain group. Ids
     * don't change, so the splits, links, people and settlements pointing at it need no rewrite, and every share and
     * amount still owed stays as it was.
     */
    class SeparateRefundGroups : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) = separateRefundGroups(db)
    }

    /**
     * Upgrades to version 11 add `paying_bank`, filled from each row's stored sender header. The headers are written out
     * here, not read from [dev.sprklmn.lekhya.parser.Bank], so a later change to the banks cannot change what this upgrade
     * stored. A header that names no listed bank stays null; the re-parse that [dev.sprklmn.lekhya.parser.SmsParser.RULES_VERSION]
     * 7 triggers also reads the body.
     */
    class BackfillPayingBank : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) = backfillPayingBank(db)
    }

    /**
     * Upgrades to version 12 add subcategories (`parent_id`), account names and recurring choices, and get the built-in
     * subcategories. Every existing category stays top-level, and no payment changes category: only Lekhya's guesses move
     * to the new subcategories, and they are worked out on read.
     */
    class SeedSubcategories : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) = CategorySeed.insertSubcategories(db)
    }

    companion object {
        /** See [BackfillPayingBank]. */
        fun backfillPayingBank(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                UPDATE transactions SET paying_bank = CASE UPPER(bank)
                    WHEN 'HDFCBK' THEN 'HDFC'
                    WHEN 'SBIINB' THEN 'SBI' WHEN 'SBIUPI' THEN 'SBI' WHEN 'ATMSBI' THEN 'SBI' WHEN 'CBSSBI' THEN 'SBI'
                    WHEN 'KOTAKB' THEN 'KOTAK'
                    WHEN 'AXISBK' THEN 'AXIS'
                    WHEN 'PLUXEE' THEN 'PLUXEE' WHEN 'SODEXO' THEN 'PLUXEE'
                END
                WHERE paying_bank IS NULL
                """.trimIndent(),
            )
        }

        /** See [SeparateRefundGroups]. */
        fun separateRefundGroups(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                UPDATE expense_groups SET kind = 'REFUND'
                WHERE split_all = 1 OR id IN (
                    SELECT group_id FROM group_people
                    UNION SELECT group_id FROM txn_splits
                    UNION SELECT group_id FROM money_links WHERE group_id IS NOT NULL
                    UNION SELECT group_id FROM settle_entries)
                """,
            )
            db.execSQL(
                """
                INSERT OR REPLACE INTO refund_members (group_id, sms_hash, added_at)
                SELECT group_id, sms_hash, added_at FROM group_members
                WHERE group_id IN (SELECT id FROM expense_groups WHERE kind = 'REFUND')
                """,
            )
            db.execSQL("DELETE FROM group_members WHERE group_id IN (SELECT id FROM expense_groups WHERE kind = 'REFUND')")
        }

        @Volatile private var instance: AppDatabase? = null

        /** Fresh installs run no migration, so they get the built-in categories when the file is created. */
        val SEED_ON_CREATE = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                CategorySeed.insert(db)
                CategorySeed.insertSubcategories(db)
            }
        }

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "lekhya.db")
                .addCallback(SEED_ON_CREATE)
                .build()
                .also { instance = it }
        }
    }
}
