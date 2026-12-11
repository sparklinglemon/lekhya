package dev.sprklmn.lekhya.data

import androidx.sqlite.db.SupportSQLiteDatabase
import dev.sprklmn.lekhya.categorize.BuiltInCategories

/**
 * Inserts the built-in categories. Both a fresh install ([AppDatabase.SEED_ON_CREATE]) and the upgrades call it
 * (version 4 for [insert], version 12 for [insertSubcategories]), so the two end up with identical rows. Idempotent: a
 * category already there (by its seed key) is left as the user made it.
 */
object CategorySeed {
    /** The top-level categories, with the columns version 4 has. */
    fun insert(db: SupportSQLiteDatabase) {
        BuiltInCategories.ALL.forEachIndexed { i, c ->
            db.execSQL(
                "INSERT OR IGNORE INTO categories (seed_key, name, emoji, color, kind, excludes, archived, sort_order, created_at) " +
                    "VALUES (?, ?, ?, ?, ?, ?, 0, ?, 0)",
                arrayOf<Any?>(c.key, c.name, c.emoji, c.color, c.kind.name, if (c.excludes) 1 else 0, i + 1),
            )
        }
    }

    /**
     * The built-in subcategories, each under its parent's row whatever the user renamed it to. A parent the user merged
     * away is archived, not deleted, so it is always found; its subcategories then start archived too, out of the picker.
     * They are ordered after every category there is, so they never move a category the user ordered.
     */
    fun insertSubcategories(db: SupportSQLiteDatabase) {
        val base = db.query("SELECT COALESCE(MAX(sort_order), 0) FROM categories").use { it.moveToFirst(); it.getInt(0) }
        BuiltInCategories.SUBCATEGORIES.forEachIndexed { i, c ->
            db.execSQL(
                "INSERT OR IGNORE INTO categories (seed_key, name, emoji, color, kind, excludes, archived, sort_order, created_at, parent_id) " +
                    "SELECT ?, ?, ?, ?, kind, excludes, archived, ?, 0, id FROM categories WHERE seed_key = ? AND parent_id IS NULL",
                arrayOf<Any?>(c.key, c.name, c.emoji, c.color, base + i + 1, c.parent),
            )
        }
    }
}
