package dev.sprklmn.lekhya.categorize

import dev.sprklmn.lekhya.data.CategoryChoiceEntity
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.CategoryRuleEntity
import dev.sprklmn.lekhya.parser.TxnHint

/** Where a payment's category came from, strongest first. */
enum class CategorySource {
    /** The user chose it for this payment. */
    USER,

    /** A rule the user taught for the payee. */
    RULE,

    /** Guessed from the message's keywords (ATM, salary, refund…). */
    HINT,

    /** Guessed from a well-known merchant. */
    DICTIONARY,
}

/**
 * A payment's category and why. [rule] is the rule that applied, for [CategorySource.RULE]; [guessedFrom] names
 * what a guess was made from ("ATM withdrawal", "Swiggy"). [parent] is the category's parent when it is a subcategory.
 */
data class Categorized(
    val category: CategoryEntity,
    val source: CategorySource,
    val rule: CategoryRuleEntity? = null,
    val guessedFrom: String? = null,
    val parent: CategoryEntity? = null,
) {
    /** The top-level category it counts under: its parent, or itself. */
    val top: CategoryEntity get() = parent ?: category
}

/** The user's category tables, read whole (they are small) and indexed for [CategoryResolver]. */
class CategoryBook(
    val categories: List<CategoryEntity>,
    rules: List<CategoryRuleEntity>,
    val choices: Map<String, CategoryChoiceEntity>,
) {
    val byId: Map<Long, CategoryEntity> = categories.associateBy { it.id }
    private val children: Map<Long, List<CategoryEntity>> = categories.filter { it.parentId != null }.groupBy { it.parentId!! }
    private val bySeed: Map<String, CategoryEntity> = categories.filter { it.seedKey != null }.associateBy { it.seedKey!! }
    private val rules: Map<RuleKey, CategoryRuleEntity> = rules.associateBy { RuleKey(it.txnType, it.payeeKey, it.amountPaise) }

    fun rule(type: String, payeeKey: String, amountPaise: Long): CategoryRuleEntity? = rules[RuleKey(type, payeeKey, amountPaise)]

    /** Every rule for payments of [type] to or from [payeeKey], whatever the amount. */
    fun rulesFor(type: String, payeeKey: String): List<CategoryRuleEntity> =
        rules.values.filter { it.txnType == type && it.payeeKey == payeeKey }

    fun seeded(key: String): CategoryEntity? = bySeed[key]

    /** [category]'s parent; null for a top-level category. */
    fun parentOf(category: CategoryEntity): CategoryEntity? = category.parentId?.let(byId::get)

    /** [parentId]'s subcategories, archived ones too, in their own order. */
    fun childrenOf(parentId: Long): List<CategoryEntity> = children[parentId].orEmpty()

    /** In use: neither it nor its parent is archived, so rules and guesses may still pick it. */
    fun inUse(category: CategoryEntity): Boolean = !category.archived && parentOf(category)?.archived != true

    private data class RuleKey(val type: String, val payeeKey: String, val amountPaise: Long)

    companion object {
        val EMPTY = CategoryBook(emptyList(), emptyList(), emptyMap())
    }
}

/**
 * A payment's category, worked out when it is read rather than stored, so a rule applies to past payments as
 * well as future ones and deleting it brings the guesses back. First match wins:
 * 1. the user's choice for the payment (newest across its messages), even in an archived category;
 * 2. the user's rule for the payee and this exact amount;
 * 3. the user's rule for the payee, any amount;
 * 4. a guess from the message's keywords ([HintCategories]);
 * 5. a guess from a well-known merchant ([MerchantDictionary]), for debits only;
 * 6. none.
 * A rule or guess pointing at a category not in use (archived, or in an archived parent) or missing falls through to
 * the next level, and a guess must fit the payment's direction. A guess of a built-in subcategory the user archived
 * falls back to its built-in parent: Swiggy is still Food when Food delivery is gone.
 */
object CategoryResolver {
    fun resolve(
        hashes: List<String>,
        type: String,
        amountPaise: Long,
        payeeKey: String?,
        hint: String?,
        book: CategoryBook,
    ): Categorized? {
        choice(hashes, book)?.let { return it }
        if (payeeKey != null) {
            for (amount in listOf(amountPaise, CategoryRuleEntity.ANY_AMOUNT)) {
                val rule = book.rule(type, payeeKey, amount) ?: continue
                val category = book.byId[rule.categoryId]?.takeIf(book::inUse) ?: continue
                return Categorized(category, CategorySource.RULE, rule = rule, parent = book.parentOf(category))
            }
        }
        hint?.let { runCatching { TxnHint.valueOf(it) }.getOrNull() }?.let(HintCategories::guess)
            ?.let { guess(it, type, CategorySource.HINT, book) }
            ?.let { return it }
        if (type == "DEBIT") {
            MerchantDictionary.guess(payeeKey)?.let { guess(it, type, CategorySource.DICTIONARY, book) }?.let { return it }
        }
        return null
    }

    /** The newest choice on any of [hashes] (the kept message first); on a tie the kept message's own wins. */
    private fun choice(hashes: List<String>, book: CategoryBook): Categorized? {
        val keptHash = hashes.firstOrNull()
        return hashes.mapNotNull { book.choices[it] }
            .filter { it.categoryId in book.byId }
            .maxWithOrNull(compareBy<CategoryChoiceEntity> { it.updatedAt }.thenBy { it.smsHash == keptHash }.thenBy { it.categoryId })
            ?.let { book.byId.getValue(it.categoryId) }
            ?.let { Categorized(it, CategorySource.USER, parent = book.parentOf(it)) }
    }

    private fun guess(guess: Guess, type: String, source: CategorySource, book: CategoryBook): Categorized? {
        val category = book.seeded(guess.seedKey)?.takeIf(book::inUse)
            ?: BuiltInCategories.parentOf(guess.seedKey)?.let(book::seeded)?.takeIf(book::inUse)
            ?: return null
        if (!runCatching { CategoryKind.valueOf(category.kind) }.getOrDefault(CategoryKind.BOTH).fits(type)) return null
        return Categorized(category, source, guessedFrom = guess.from, parent = book.parentOf(category))
    }
}
