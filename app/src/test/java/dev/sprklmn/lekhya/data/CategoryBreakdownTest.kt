package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.categorize.CategoryBook
import org.junit.Assert.assertEquals
import org.junit.Test

/** The By category card: counted spending only, biggest first, the uncategorized last, adding up to Spent. */
class CategoryBreakdownTest {
    private val builtIns = BuiltInCategories.ALL.mapIndexed { i, c ->
        CategoryEntity(
            id = i + 1L, seedKey = c.key, name = c.name, emoji = c.emoji, color = c.color, kind = c.kind.name,
            excludes = c.excludes, sortOrder = i + 1, createdAt = 0,
        )
    }

    private fun id(key: String) = builtIns.single { it.seedKey == key }.id

    private val range = MonthRange(1_000, 2_000)

    /** A payment in the month put in [category] by the user (null for none). */
    private fun row(id: Long, amount: Long, category: String?, type: String = "DEBIT", date: Long = 1_500, status: TxnStatus = TxnStatus.COUNTED) =
        txn(id = id, type = type, amountPaise = amount, date = date, status = status) to category

    private fun breakdown(rows: List<Pair<TransactionEntity, String?>>, excluded: List<TransactionEntity> = emptyList()): Pair<List<CategorySpend>, MonthTotals> {
        val choices = rows.mapNotNull { (t, key) -> key?.let { CategoryChoiceEntity(t.smsHash, id(it), 1) } }
        val payments = PaymentResolver.resolve(
            rows.map { it.first },
            excluded.associate { it.smsHash to ExclusionEntity(it.smsHash, ExclusionMode.EXCLUDE.name, 1) },
            CategoryBook(builtIns, emptyList(), choices.associateBy { it.smsHash }),
        )
        return CategoryBreakdown.of(payments, range) to MonthTotals.of(payments, range)
    }

    private fun List<CategorySpend>.summary() = map { (it.category?.seedKey ?: "none") to it.paise }

    @Test
    fun spendingIsSummedPerCategoryBiggestFirstWithTheUncategorizedLast() {
        val (rows, totals) = breakdown(
            listOf(
                row(1, 30_000, BuiltInCategories.FOOD),
                row(2, 20_000, BuiltInCategories.FOOD),
                row(3, 90_000, null),
                row(4, 70_000, BuiltInCategories.RENT),
                row(5, 10_000, BuiltInCategories.GROCERIES),
            ),
        )
        assertEquals(
            listOf(BuiltInCategories.RENT to 70_000L, BuiltInCategories.FOOD to 50_000L, BuiltInCategories.GROCERIES to 10_000L, "none" to 90_000L),
            rows.summary(),
        )
        assertEquals(listOf(1, 2, 1, 1), rows.map { it.count })
        assertEquals(totals.spentPaise, rows.sumOf { it.paise })
    }

    @Test
    fun onlyCountedSpendingInTheMonthIsBrokenDown() {
        val excludedByUser = row(2, 5_000, BuiltInCategories.FOOD)
        val (rows, totals) = breakdown(
            listOf(
                row(1, 30_000, BuiltInCategories.FOOD),
                excludedByUser,
                row(3, 7_000, null, status = TxnStatus.EXCLUDED), // a card bill payment
                row(4, 100_000, BuiltInCategories.SELF_TRANSFER), // its category doesn't count
                row(5, 40_000, BuiltInCategories.SALARY, type = "CREDIT"),
                row(6, 9_000, BuiltInCategories.FOOD, date = 2_000), // next month
                row(7, 4_000, null, date = 999), // last month
            ),
            excluded = listOf(excludedByUser.first),
        )
        assertEquals(listOf(BuiltInCategories.FOOD to 30_000L), rows.summary())
        assertEquals(totals.spentPaise, rows.sumOf { it.paise })
    }

    @Test
    fun aMonthWithNoSpendingHasNoRows() {
        val (rows, _) = breakdown(listOf(row(1, 40_000, BuiltInCategories.SALARY, type = "CREDIT")))
        assertEquals(emptyList<CategorySpend>(), rows)
    }

    @Test
    fun refundsLowerTheirPurchasesCategoryAndAFullRefundDropsOut() {
        val rows = listOf(
            row(1, 350_000, BuiltInCategories.SHOPPING),
            row(2, 200_000, BuiltInCategories.SHOPPING),
            row(3, 30_000, BuiltInCategories.FOOD),
            row(4, 120_000, BuiltInCategories.REFUND, type = "CREDIT"),
            row(5, 200_000, BuiltInCategories.REFUND, type = "CREDIT", date = 2_500), // arrives next month
        )
        val t = rows.associate { it.first.id to it.first }
        val payments = PaymentResolver.resolve(
            rows.map { it.first },
            emptyMap(),
            CategoryBook(builtIns, emptyList(), rows.associate { (txn, key) -> txn.smsHash to CategoryChoiceEntity(txn.smsHash, id(key!!), 1) }),
            moneyBack = book(refund(1, t.getValue(4), t.getValue(1), 120_000), refund(2, t.getValue(5), t.getValue(2), 200_000)),
        )
        val breakdown = CategoryBreakdown.of(payments, range)
        assertEquals(listOf(BuiltInCategories.SHOPPING to 230_000L, BuiltInCategories.FOOD to 30_000L), breakdown.summary())
        assertEquals(listOf(1, 1), breakdown.map { it.count })
        assertEquals(MonthTotals.of(payments, range).spentPaise, breakdown.sumOf { it.paise })
    }
}
