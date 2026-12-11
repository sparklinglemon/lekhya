package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.categorize.CategoryBook
import dev.sprklmn.lekhya.categorize.CategorySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The category precedence, on payments resolved by [PaymentResolver]. */
class CategoryResolverTest {
    /** The built-ins with ids 1…n in their order, as a fresh install has them. */
    private val builtIns = BuiltInCategories.ALL.mapIndexed { i, c ->
        CategoryEntity(
            id = i + 1L, seedKey = c.key, name = c.name, emoji = c.emoji, color = c.color, kind = c.kind.name,
            excludes = c.excludes, sortOrder = i + 1, createdAt = 0,
        )
    }

    private fun id(key: String) = builtIns.single { it.seedKey == key }.id

    private val food = id(BuiltInCategories.FOOD)
    private val groceries = id(BuiltInCategories.GROCERIES)
    private val rent = id(BuiltInCategories.RENT)
    private val family = id(BuiltInCategories.FAMILY)
    private val selfTransfer = id(BuiltInCategories.SELF_TRANSFER)

    private val swiggy = "vpa:swiggy@icici"

    private fun rule(key: String, categoryId: Long, amount: Long = CategoryRuleEntity.ANY_AMOUNT, type: String = "DEBIT", id: Long = 0) =
        CategoryRuleEntity(id = id, txnType = type, payeeKey = key, amountPaise = amount, categoryId = categoryId, createdAt = 0, updatedAt = 0)

    private fun choice(t: TransactionEntity, categoryId: Long, at: Long) = CategoryChoiceEntity(t.smsHash, categoryId, at)

    private fun book(
        rules: List<CategoryRuleEntity> = emptyList(),
        choices: List<CategoryChoiceEntity> = emptyList(),
        categories: List<CategoryEntity> = builtIns,
    ) = CategoryBook(categories, rules, choices.associateBy { it.smsHash })

    private fun resolve(rows: List<TransactionEntity>, book: CategoryBook, exclusions: List<ExclusionEntity> = emptyList()) =
        PaymentResolver.resolve(rows, exclusions.associateBy { it.smsHash }, book).single()

    private fun payment(t: TransactionEntity, book: CategoryBook) = resolve(listOf(t), book)

    private val toSwiggy = txn(id = 1).copy(payeeKey = swiggy)

    @Test
    fun theUsersChoiceBeatsRulesAndGuesses() {
        val p = payment(toSwiggy, book(rules = listOf(rule(swiggy, groceries)), choices = listOf(choice(toSwiggy, family, 5))))
        assertEquals(family, p.category?.category?.id)
        assertEquals(CategorySource.USER, p.category?.source)
    }

    @Test
    fun aRuleForTheExactAmountBeatsOneForAnyAmount() {
        val ramesh = "vpa:ramesh@okaxis"
        val rules = listOf(rule(ramesh, family), rule(ramesh, rent, amount = 2_500_000))
        val rentPaid = txn(id = 1, amountPaise = 2_500_000).copy(payeeKey = ramesh)
        val small = txn(id = 2, amountPaise = 50_000).copy(payeeKey = ramesh)
        assertEquals(rent, payment(rentPaid, book(rules)).category?.category?.id)
        assertEquals(family, payment(small, book(rules)).category?.category?.id)
        assertEquals(CategorySource.RULE, payment(small, book(rules)).category?.source)
        assertEquals(CategoryRuleEntity.ANY_AMOUNT, payment(small, book(rules)).category?.rule?.amountPaise)
    }

    @Test
    fun aRuleBeatsTheBuiltInGuesses() {
        val p = payment(toSwiggy, book(listOf(rule(swiggy, groceries))))
        assertEquals(groceries, p.category?.category?.id)
    }

    @Test
    fun aHintBeatsTheMerchantDictionary() {
        // A Swiggy credit that says "refund" is a refund, not food.
        val refund = txn(id = 1, type = "CREDIT").copy(payeeKey = swiggy, hint = "REFUND")
        val p = payment(refund, book())
        assertEquals(id(BuiltInCategories.REFUND), p.category?.category?.id)
        assertEquals(CategorySource.HINT, p.category?.source)
        assertEquals("Refund", p.category?.guessedFrom)

        val atm = payment(txn(id = 2).copy(hint = "ATM"), book())
        assertEquals(id(BuiltInCategories.CASH), atm.category?.category?.id)
        assertEquals("ATM withdrawal", atm.category?.guessedFrom)
        assertEquals(id(BuiltInCategories.SALARY), payment(txn(id = 3, type = "CREDIT").copy(hint = "SALARY"), book()).category?.category?.id)
    }

    @Test
    fun theDictionaryGuessesDebitsOnly() {
        val p = payment(toSwiggy, book())
        assertEquals(food, p.category?.category?.id)
        assertEquals(CategorySource.DICTIONARY, p.category?.source)
        assertEquals("Swiggy", p.category?.guessedFrom)
        // Money from Swiggy without a refund keyword is not food.
        assertNull(payment(txn(id = 2, type = "CREDIT").copy(payeeKey = swiggy), book()).category)
    }

    @Test
    fun aPaymentWithNothingToGoOnIsUncategorized() {
        assertNull(payment(txn(id = 1).copy(payeeKey = "vpa:rahul1@ybl"), book()).category)
        assertNull(payment(txn(id = 2), book()).category)
    }

    @Test
    fun aGuessMustFitTheDirection() {
        // A FASTag credit is no transport spending.
        assertNull(payment(txn(id = 1, type = "CREDIT").copy(hint = "FASTAG"), book()).category)
        assertEquals(id(BuiltInCategories.TRANSPORT), payment(txn(id = 2).copy(hint = "FASTAG"), book()).category?.category?.id)
    }

    @Test
    fun rulesKeepDebitsAndCreditsApart() {
        val ramesh = "vpa:ramesh@okaxis"
        val received = txn(id = 1, type = "CREDIT").copy(payeeKey = ramesh)
        assertNull(payment(received, book(listOf(rule(ramesh, family)))).category)
        val fromFamily = id(BuiltInCategories.FROM_FAMILY)
        assertEquals(fromFamily, payment(received, book(listOf(rule(ramesh, fromFamily, type = "CREDIT")))).category?.category?.id)
    }

    @Test
    fun aRuleToAnArchivedCategoryFallsThroughButAChoiceStays() {
        val archived = builtIns.map { if (it.id == groceries) it.copy(archived = true) else it }
        val ruled = payment(toSwiggy, book(rules = listOf(rule(swiggy, groceries)), categories = archived))
        assertEquals(food, ruled.category?.category?.id)
        assertEquals(CategorySource.DICTIONARY, ruled.category?.source)

        val chosen = payment(toSwiggy, book(choices = listOf(choice(toSwiggy, groceries, 5)), categories = archived))
        assertEquals(groceries, chosen.category?.category?.id)
        assertTrue(chosen.category!!.category.archived)
        // An archived built-in is not guessed.
        val noFood = builtIns.map { if (it.id == food) it.copy(archived = true) else it }
        assertNull(payment(toSwiggy, book(categories = noFood)).category)
    }

    @Test
    fun aChoiceOfACategoryThatIsGoneIsIgnored() {
        assertEquals(CategorySource.DICTIONARY, payment(toSwiggy, book(choices = listOf(choice(toSwiggy, 999, 5)))).category?.source)
    }

    @Test
    fun theNewestChoiceAcrossThePaymentsMessagesWins() {
        val kept = txn(id = 1, date = 10).copy(payeeKey = swiggy)
        val dup = txn(id = 2, date = 20, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1)
        val older = book(choices = listOf(choice(kept, family, 5), choice(dup, groceries, 9)))
        assertEquals(groceries, resolve(listOf(kept, dup), older).category?.category?.id)
        // On a tie the kept message's own choice wins.
        val tie = book(choices = listOf(choice(kept, family, 5), choice(dup, groceries, 5)))
        assertEquals(family, resolve(listOf(dup, kept), tie).category?.category?.id)
    }

    @Test
    fun aRuleFindsThePayeeOnADuplicateWhenTheKeptMessageHasNone() {
        val kept = txn(id = 1, date = 10)
        val dup = txn(id = 2, date = 20, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1, payeeKey = "vpa:ramesh@okaxis")
        val p = resolve(listOf(kept, dup), book(listOf(rule("vpa:ramesh@okaxis", rent))))
        assertEquals(rent, p.category?.category?.id)
    }

    @Test
    fun theSentinelAmountIsAnyAmount() {
        val r = rule(swiggy, groceries)
        assertEquals(0L, r.amountPaise)
        listOf(1L, 45_000L, 9_999_999L).forEach { amount ->
            assertEquals(groceries, payment(txn(id = 1, amountPaise = amount).copy(payeeKey = swiggy), book(listOf(r))).category?.category?.id)
        }
    }

    @Test
    fun aSelfTransferIsLeftOutOfTheTotalsUnlessTheUserCountsIt() {
        val toMe = txn(id = 1).copy(payeeKey = "vpa:me@okaxis")
        val rules = listOf(rule("vpa:me@okaxis", selfTransfer))
        val p = payment(toMe, book(rules))
        assertFalse(p.counted)
        assertEquals(ExclusionSource.CATEGORY, p.exclusion)
        assertEquals(MonthTotals(0, 0, 0, excludedPaise = 45_000, excludedCount = 1), MonthTotals.of(listOf(p), MonthRange(0, Long.MAX_VALUE)))

        val included = resolve(listOf(toMe), book(rules), listOf(ExclusionEntity(toMe.smsHash, ExclusionMode.INCLUDE.name, 5)))
        assertTrue(included.counted)
        assertNull(included.exclusion)
        // The user's own exclusion and a card bill say so, rather than the category.
        val bill = txn(id = 2, status = TxnStatus.EXCLUDED).copy(payeeKey = "vpa:me@okaxis")
        assertEquals(ExclusionSource.CARD_BILL, payment(bill, book(rules)).exclusion)
        val excluded = resolve(listOf(toMe), book(rules), listOf(ExclusionEntity(toMe.smsHash, ExclusionMode.EXCLUDE.name, 5)))
        assertEquals(ExclusionSource.USER, excluded.exclusion)
        // Other categories count.
        assertTrue(payment(toSwiggy, book()).counted)
    }
}
