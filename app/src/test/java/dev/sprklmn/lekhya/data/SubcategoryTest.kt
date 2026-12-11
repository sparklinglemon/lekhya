package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.categorize.CategoryBook
import dev.sprklmn.lekhya.categorize.CategorySource
import dev.sprklmn.lekhya.parser.TxnHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Subcategories in the category precedence and in the By category card. */
class SubcategoryTest {
    /** The built-ins with their subcategories, ids 1…n, as a fresh install has them. */
    private val builtIns: List<CategoryEntity> = run {
        val tops = BuiltInCategories.ALL.mapIndexed { i, c ->
            CategoryEntity(
                id = i + 1L, seedKey = c.key, name = c.name, emoji = c.emoji, color = c.color, kind = c.kind.name,
                excludes = c.excludes, sortOrder = i + 1, createdAt = 0,
            )
        }
        val subs = BuiltInCategories.SUBCATEGORIES.mapIndexed { i, c ->
            val n = tops.size + i + 1
            CategoryEntity(
                id = n.toLong(), seedKey = c.key, name = c.name, emoji = c.emoji, color = c.color, kind = c.kind.name,
                sortOrder = n, createdAt = 0, parentId = tops.single { it.seedKey == c.parent }.id,
            )
        }
        tops + subs
    }

    private fun id(key: String) = builtIns.single { it.seedKey == key }.id

    private fun archived(vararg keys: String) = builtIns.map { if (it.seedKey in keys) it.copy(archived = true) else it }

    private fun resolve(t: TransactionEntity, categories: List<CategoryEntity> = builtIns, rules: List<CategoryRuleEntity> = emptyList(), choices: List<CategoryChoiceEntity> = emptyList()) =
        PaymentResolver.resolve(listOf(t), emptyMap(), CategoryBook(categories, rules, choices.associateBy { it.smsHash })).single()

    private fun to(payeeKey: String, id: Long = 1, amount: Long = 45_000, date: Long = 1_500, hint: TxnHint? = null) =
        txn(id = id, amountPaise = amount, date = date).copy(payeeKey = payeeKey, hint = hint?.name)

    @Test
    fun aWellKnownMerchantIsGuessedIntoItsSubcategoryUnderItsParent() {
        val p = resolve(to("vpa:uber@axisbank"))
        assertEquals(id(BuiltInCategories.CABS), p.category?.category?.id)
        assertEquals(id(BuiltInCategories.TRANSPORT), p.category?.parent?.id)
        assertEquals(id(BuiltInCategories.TRANSPORT), p.category?.top?.id)
        assertEquals(CategorySource.DICTIONARY, p.category?.source)
        assertEquals(id(BuiltInCategories.TOLLS_PARKING), resolve(to("name:NHAI", hint = TxnHint.FASTAG)).category?.category?.id)
    }

    @Test
    fun anArchivedBuiltInSubcategoryFallsBackToItsParent() {
        val p = resolve(to("vpa:uber@axisbank"), archived(BuiltInCategories.CABS))
        assertEquals(id(BuiltInCategories.TRANSPORT), p.category?.category?.id)
        assertNull(p.category?.parent)
    }

    @Test
    fun anArchivedParentTakesItsSubcategoriesOutOfRulesAndGuesses() {
        val categories = archived(BuiltInCategories.TRANSPORT)
        assertNull(resolve(to("vpa:uber@axisbank"), categories).category)
        val rule = CategoryRuleEntity(txnType = "DEBIT", payeeKey = "vpa:pump@okaxis", categoryId = id(BuiltInCategories.FUEL), createdAt = 0, updatedAt = 0)
        assertNull(resolve(to("vpa:pump@okaxis"), categories, rules = listOf(rule)).category)
        // The user's own choice stays, as it does for an archived category.
        val t = to("vpa:pump@okaxis")
        val chosen = resolve(t, categories, choices = listOf(CategoryChoiceEntity(t.smsHash, id(BuiltInCategories.FUEL), 1)))
        assertEquals(id(BuiltInCategories.FUEL), chosen.category?.category?.id)
        assertEquals(id(BuiltInCategories.TRANSPORT), chosen.category?.top?.id)
    }

    @Test
    fun aRuleToASubcategoryApplies() {
        val rule = CategoryRuleEntity(txnType = "DEBIT", payeeKey = "vpa:pump@okaxis", categoryId = id(BuiltInCategories.FUEL), createdAt = 0, updatedAt = 0)
        val p = resolve(to("vpa:pump@okaxis"), rules = listOf(rule))
        assertEquals(CategorySource.RULE, p.category?.source)
        assertEquals(id(BuiltInCategories.TRANSPORT), p.category?.top?.id)
    }

    @Test
    fun theBreakdownRollsSubcategoriesUpIntoTheirParentWithTheParentsOwnPaymentsAsAChild() {
        val book = CategoryBook(builtIns, emptyList(), emptyMap())
        val direct = txn(id = 4, amountPaise = 5_000, date = 1_500)
        val rows = listOf(
            to("vpa:uber@axisbank", id = 1, amount = 20_000),
            to("vpa:rapido@ybl", id = 2, amount = 10_000),
            to("name:BPCL", id = 3, amount = 40_000),
            direct,
            to("vpa:swiggy@icici", id = 5, amount = 30_000),
        )
        val choices = mapOf(direct.smsHash to CategoryChoiceEntity(direct.smsHash, id(BuiltInCategories.TRANSPORT), 1))
        val payments = PaymentResolver.resolve(rows, emptyMap(), CategoryBook(builtIns, emptyList(), choices))
        val range = MonthRange(1_000, 2_000)
        val breakdown = CategoryBreakdown.of(payments, range)

        assertEquals(listOf(BuiltInCategories.TRANSPORT to 75_000L, BuiltInCategories.FOOD to 30_000L), breakdown.map { it.category?.seedKey to it.paise })
        val transport = breakdown.first()
        assertEquals(4, transport.count)
        // Subcategories biggest first, the parent's own payments last.
        assertEquals(
            listOf(Triple(BuiltInCategories.FUEL, 40_000L, false), Triple(BuiltInCategories.CABS, 30_000L, false), Triple(BuiltInCategories.TRANSPORT, 5_000L, true)),
            transport.children.map { Triple(it.category?.seedKey, it.paise, it.direct) },
        )
        assertEquals(transport.paise, transport.children.sumOf { it.paise })
        assertEquals(MonthTotals.of(payments, range).spentPaise, breakdown.sumOf { it.paise })
        // Food's only payment is in a subcategory, so it has one child.
        assertEquals(listOf(BuiltInCategories.FOOD_DELIVERY), breakdown[1].children.map { it.category?.seedKey })
        assertTrue(book.childrenOf(id(BuiltInCategories.TRANSPORT)).size == 4)
    }

    @Test
    fun aCategoryWithNoSubcategoryInUseHasNoChildren() {
        val t = to("vpa:landlord@okaxis")
        val payments = PaymentResolver.resolve(
            listOf(t),
            emptyMap(),
            CategoryBook(builtIns, emptyList(), mapOf(t.smsHash to CategoryChoiceEntity(t.smsHash, id(BuiltInCategories.RENT), 1))),
        )
        assertEquals(emptyList<CategorySpend>(), CategoryBreakdown.of(payments, MonthRange(1_000, 2_000)).single().children)
    }
}
