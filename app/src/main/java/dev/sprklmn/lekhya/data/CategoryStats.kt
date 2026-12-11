package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.PayeeKeys
import dev.sprklmn.lekhya.categorize.SharedPayees

/**
 * One category's share of a month's spending; [category] is null for the uncategorized payments. A top-level row lists
 * its [children] when any of its payments are in a subcategory: one row per subcategory, and one for the category itself
 * ([direct]) holding the payments put in it but in none of its subcategories. The children add up to the row.
 */
data class CategorySpend(
    val category: CategoryEntity?,
    val paise: Long,
    val count: Int,
    val children: List<CategorySpend> = emptyList(),
    /** A child row for the payments in the parent itself, not in a subcategory. */
    val direct: Boolean = false,
)

/** The By category card. */
object CategoryBreakdown {
    /**
     * The counted debits dated in [range], summed per top-level category after their refunds, biggest first, with the
     * uncategorized ones last whatever their size. Payments left out of the totals (by the user, as a card bill, or
     * by a category such as Self transfer) and fully refunded purchases are not spending and do not appear, so the
     * rows add up to Spent. A subcategory's payments count in its parent's row and again in the parent's children.
     */
    fun of(payments: List<Payment>, range: MonthRange): List<CategorySpend> {
        val spending = payments.filter { it.countedPaise > 0 && it.txn.type == "DEBIT" && it.txn.date >= range.start && it.txn.date < range.end }
        val (categorized, uncategorized) = spending.partition { it.category != null }
        val rows = categorized.groupBy { it.category!!.top.id }.values
            .map { group ->
                val top = group.first().category!!.top
                val children = if (group.all { it.category!!.parent == null }) {
                    emptyList()
                } else {
                    group.groupBy { it.category!!.category.id }.values
                        .map { sub ->
                            val category = sub.first().category!!.category
                            CategorySpend(category, sub.sumOf { it.countedPaise }, sub.size, direct = category.id == top.id)
                        }
                        .sortedWith(compareBy<CategorySpend> { it.direct }.thenByDescending { it.paise }.thenBy { it.category!!.sortOrder }.thenBy { it.category!!.id })
                }
                CategorySpend(top, group.sumOf { it.countedPaise }, group.size, children)
            }
            .sortedWith(compareByDescending<CategorySpend> { it.paise }.thenBy { it.category!!.sortOrder }.thenBy { it.category!!.id })
        val rest = uncategorized.takeIf { it.isNotEmpty() }?.let { CategorySpend(null, it.sumOf { p -> p.countedPaise }, it.size) }
        return rows + listOfNotNull(rest)
    }
}

/**
 * Every stored payment resolved against the category tables, for the screens that look across all months:
 * the Categories, rules and uncategorized payees screens.
 */
data class CategoryOverview(
    /** Every category, archived ones too, in their own order. */
    val categories: List<CategoryEntity>,
    val rules: List<CategoryRuleEntity>,
    val payments: List<Payment>,
) {
    /** How many payments are in each category now, by id, and how many rules point at it. */
    fun uses(): Map<Long, CategoryUse> {
        val payments = payments.mapNotNull { it.category?.category?.id }.groupingBy { it }.eachCount()
        val rules = rules.groupingBy { it.categoryId }.eachCount()
        return categories.associate { it.id to CategoryUse(payments[it.id] ?: 0, rules[it.id] ?: 0) }
    }

    /**
     * Each rule with its category and how many payments it categorizes now: those it decides, not those the
     * user chose a category for by hand. A rule whose category is archived decides none. Most used first.
     */
    fun ruleUses(): List<RuleUse> {
        val byId = categories.associateBy { it.id }
        val covered = payments.mapNotNull { it.category?.rule?.id }.groupingBy { it }.eachCount()
        return rules.map { RuleUse(it, byId[it.categoryId], covered[it.id] ?: 0) }
            .sortedWith(compareByDescending<RuleUse> { it.payments }.thenBy { PayeeKeys.display(it.rule.payeeKey).lowercase() }.thenBy { it.rule.id })
    }

    /**
     * The payees of uncategorized payments, by direction, the most payments first: one rule each would clear
     * them. Uncategorized payments with no payee can only be categorized one by one; [Uncategorized.withoutPayee]
     * counts them.
     */
    fun uncategorized(): Uncategorized {
        val (keyed, unkeyed) = payments.filter { it.category == null }.partition { it.payeeKey != null }
        val payees = keyed.groupBy { it.txn.type to it.payeeKey!! }
            .map { (key, group) ->
                val (type, payeeKey) = key
                UncategorizedPayee(
                    type = type,
                    payeeKey = payeeKey,
                    name = group.maxBy { it.txn.date }.txn.merchant,
                    payments = group.size,
                    paise = group.sumOf { it.txn.amountPaise },
                    shared = SharedPayees.isShared(payeeKey),
                )
            }
            .sortedWith(compareByDescending<UncategorizedPayee> { it.payments }.thenByDescending { it.paise }.thenBy { it.payeeKey })
        return Uncategorized(payees, unkeyed.size)
    }
}

data class CategoryUse(val payments: Int, val rules: Int)

/** A rule, its category (null if it is gone), and how many payments it categorizes. */
data class RuleUse(val rule: CategoryRuleEntity, val category: CategoryEntity?, val payments: Int)

/** Who uncategorized payments of [type] went to or came from. [name] is the newest payment's merchant name. */
data class UncategorizedPayee(
    val type: String,
    val payeeKey: String,
    val name: String?,
    val payments: Int,
    val paise: Long,
    /** A payment gateway collecting for many shops (see [SharedPayees]). */
    val shared: Boolean,
)

data class Uncategorized(val payees: List<UncategorizedPayee>, val withoutPayee: Int)
