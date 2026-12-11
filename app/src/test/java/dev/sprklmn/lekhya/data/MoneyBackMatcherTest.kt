package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.categorize.CategoryBook
import dev.sprklmn.lekhya.categorize.CategorySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which purchase a refund looks like: each signal, the reversal of a UPI payment, and when Lekhya suggests one. */
class MoneyBackMatcherTest {
    private val day = 86_400_000L
    private val now = 200 * day

    private val builtIns = BuiltInCategories.ALL.mapIndexed { i, c ->
        CategoryEntity(
            id = i + 1L, seedKey = c.key, name = c.name, emoji = c.emoji, color = c.color, kind = c.kind.name,
            excludes = c.excludes, sortOrder = i + 1, createdAt = 0,
        )
    }

    private fun refundSms(id: Long, rupees: Long, body: String, account: String? = "1234", ref: String? = null, daysAgo: Long = 0) =
        txn(id = id, type = "CREDIT", amountPaise = rupees * 100, account = account, ref = ref, date = now - daysAgo * day)
            .copy(rawBody = body, hint = "REFUND")

    /** A purchase from [merchant], keyed by its name as the parser keys a card payment, unless [payeeKey] says otherwise. */
    private fun purchase(id: Long, rupees: Long, merchant: String?, account: String? = "1234", daysAgo: Long, ref: String? = null, payeeKey: String? = null) =
        txn(id = id, amountPaise = rupees * 100, account = account, merchant = merchant, ref = ref, date = now - daysAgo * day)
            .copy(payeeKey = payeeKey ?: merchant?.let { "name:$it" })

    /** The payments of [rows], with the user's [choices] (category seed keys by row) and [links]. */
    private fun resolve(
        rows: List<TransactionEntity>,
        choices: Map<TransactionEntity, String> = emptyMap(),
        excluded: List<TransactionEntity> = emptyList(),
        links: MoneyBackBook = MoneyBackBook.EMPTY,
    ): Map<Long, Payment> {
        val book = CategoryBook(
            builtIns,
            emptyList(),
            choices.entries.associate { (t, key) -> t.smsHash to CategoryChoiceEntity(t.smsHash, builtIns.single { it.seedKey == key }.id, 1) },
        )
        val exclusions = excluded.associate { it.smsHash to ExclusionEntity(it.smsHash, ExclusionMode.EXCLUDE.name, 1) }
        return PaymentResolver.resolve(rows, exclusions, book, moneyBack = links).associateBy { it.txn.id }
    }

    private fun matches(credit: Payment, payments: Map<Long, Payment>) = MoneyBackMatcher.refundMatches(credit, payments.values.toList())

    private fun suggest(credit: Payment, payments: Map<Long, Payment>, dismissed: (Payment) -> Boolean = { false }) =
        MoneyBackMatcher.suggestion(credit, matches(credit, payments), dismissed)

    @Test
    fun aCardRefundFromTheShopIsSuggestedForItsPurchase() {
        val shoes = purchase(1, 2_000, "AMAZON", account = "5678", daysAgo = 7)
        val other = purchase(2, 2_000, "BIGBASKET", account = "1234", daysAgo = 3)
        val sameCard = purchase(3, 650, "ZOMATO", account = "5678", daysAgo = 2)
        val refund = refundSms(9, 2_000, "Rs 2,000.00 refunded to your Credit Card XX5678 by AMAZON on 03-10-26.", account = "5678")
        val p = resolve(listOf(shoes, other, sameCard, refund))
        val best = suggest(p.getValue(9), p)!!
        assertEquals(1L, best.purchase.txn.id)
        assertEquals(
            setOf(RefundSignal.REFUND_WORD, RefundSignal.SAME_ACCOUNT, RefundSignal.SAME_AMOUNT, RefundSignal.MERCHANT_WORD, RefundSignal.SHOPPING),
            best.signals,
        )
        // 25 + 20 + 20 + 15 + 5 (Amazon is a shopping merchant Lekhya knows), less a point for each 3 days.
        assertEquals(83, best.score)
        // Zomato is food, not shopping, so no +5: the same card (45) edges out the same amount on another card (44).
        assertEquals(listOf(1L, 3L, 2L),matches(p.getValue(9), p).map { it.purchase.txn.id })
        val food = matches(p.getValue(9), p).single { it.purchase.txn.id == 3L }
        assertEquals(CategorySource.DICTIONARY, p.getValue(3).category?.source)
        assertEquals(BuiltInCategories.FOOD, p.getValue(3).category?.category?.seedKey)
        assertTrue(RefundSignal.SHOPPING !in food.signals)
    }

    @Test
    fun aRefundThatNamesNoShopIsListedButNotSuggestedAmongLookAlikes() {
        // "Refund of Rs 1,200.00 for your order" on the account: Flipkart and the grocery order both fit.
        val flipkart = purchase(1, 3_500, null, daysAgo = 4, payeeKey = "vpa:flipkart@axisbank")
        val groceries = purchase(2, 2_400, null, daysAgo = 6, payeeKey = "vpa:bigbasket@hdfcbank")
        val refund = refundSms(9, 1_200, "Refund of Rs 1,200.00 for your order has been credited to your A/c XX1234 on 05-10-26.")
        val p = resolve(listOf(flipkart, groceries, refund), choices = mapOf(flipkart to BuiltInCategories.SHOPPING, groceries to BuiltInCategories.GROCERIES))
        assertNull(suggest(p.getValue(9), p))
        val list = matches(p.getValue(9), p)
        assertEquals(listOf(1L, 2L), list.map { it.purchase.txn.id })
        assertEquals(25 + 20 + 5 - 1, list.first().score)
    }

    @Test
    fun aReversedUpiPaymentIsSuggestedByItsReference() {
        val failed = purchase(1, 450, null, daysAgo = 0, ref = "427512345678", payeeKey = "vpa:ramesh@okaxis")
        val lookAlike = purchase(2, 450, "SWIGGY", daysAgo = 0)
        val reversal = refundSms(9, 450, "Rs 450.00 credited to A/c XX1234 on 02-10-26, reversal of UPI txn 427512345678", ref = "0427512345678")
        val p = resolve(listOf(failed, lookAlike, reversal))
        val best = suggest(p.getValue(9), p)!!
        assertEquals(1L, best.purchase.txn.id)
        assertTrue(RefundSignal.SAME_REF in best.signals)
        assertEquals(60 + 25 + 20 + 20, best.score)
    }

    @Test
    fun aCreditWithoutARefundKeywordIsNeverSuggested() {
        // The same reference without a reversal keyword is the other side of a transfer between the owner's accounts.
        val transfer = purchase(1, 5_000, null, daysAgo = 0, ref = "427512345678")
        val credit = refundSms(9, 5_000, "Rs 5,000.00 credited to A/c XX1234. Ref 427512345678", ref = "427512345678").copy(hint = null)
        val p = resolve(listOf(transfer, credit))
        assertNull(suggest(p.getValue(9), p))
        assertEquals(setOf(RefundSignal.SAME_ACCOUNT, RefundSignal.SAME_AMOUNT), matches(p.getValue(9), p).single().signals)
    }

    @Test
    fun aSuggestionNeedsAClearLead() {
        val a = purchase(1, 999, "MYNTRA", daysAgo = 2)
        val b = purchase(2, 999, "AJIO", daysAgo = 2)
        val refund = refundSms(9, 999, "Rs 999.00 refunded to your A/c XX1234")
        val p = resolve(listOf(a, b, refund))
        assertNull(suggest(p.getValue(9), p))
        // Naming the shop gives one the lead.
        val named = resolve(listOf(a, b, refund.copy(rawBody = "Rs 999.00 refunded to your A/c XX1234 by MYNTRA")))
        assertEquals(1L, suggest(named.getValue(9), named)?.purchase?.txn?.id)
    }

    @Test
    fun aDismissedSuggestionDoesNotComeBack() {
        val shoes = purchase(1, 2_000, "AMAZON", daysAgo = 7)
        val refund = refundSms(9, 2_000, "Rs 2,000.00 refunded to your A/c XX1234 by AMAZON")
        val p = resolve(listOf(shoes, refund))
        assertNull(suggest(p.getValue(9), p, dismissed = { it.txn.id == 1L }))
        assertEquals(1L, suggest(p.getValue(9), p, dismissed = { false })?.purchase?.txn?.id)
    }

    @Test
    fun onlyPurchasesThatCanBeRefundedAreOffered() {
        val later = purchase(1, 2_000, "AMAZON", daysAgo = -1)
        val bill = purchase(2, 2_000, "AMAZON", daysAgo = 3).copy(status = TxnStatus.EXCLUDED.name)
        val toSelf = purchase(3, 2_000, "AMAZON", daysAgo = 3)
        val refunded = purchase(4, 2_000, "AMAZON", daysAgo = 3)
        val credit = refundSms(8, 2_000, "Rs 2,000.00 refunded by AMAZON", daysAgo = 2)
        val salary = txn(id = 5, type = "CREDIT", amountPaise = 200_000, date = now - 3 * day)
        val refund = refundSms(9, 2_000, "Rs 2,000.00 refunded to your A/c XX1234 by AMAZON")
        val p = resolve(
            listOf(later, bill, toSelf, refunded, credit, salary, refund),
            choices = mapOf(toSelf to BuiltInCategories.SELF_TRANSFER),
            links = book(refund(1, credit, refunded, 200_000)),
        )
        assertEquals(emptyList<RefundMatch>(), matches(p.getValue(9), p))
        // A credit linked in full has nothing left to link.
        assertEquals(emptyList<RefundMatch>(), matches(p.getValue(8), p))
    }

    @Test
    fun aPartlyRefundedPurchaseIsOfferedForWhatIsLeftAndSuggestedOnlyIfTheRestFits() {
        val order = purchase(1, 3_500, "FLIPKART", daysAgo = 6)
        val first = refundSms(8, 1_200, "Rs 1,200.00 refunded by FLIPKART", daysAgo = 2)
        val second = refundSms(9, 2_300, "Rs 2,300.00 refunded to your A/c XX1234 by FLIPKART")
        val tooBig = refundSms(10, 2_400, "Rs 2,400.00 refunded to your A/c XX1234 by FLIPKART")
        val p = resolve(listOf(order, first, second, tooBig), links = book(refund(1, first, order, 120_000)))
        val match = suggest(p.getValue(9), p)!!
        assertEquals(230_000L, match.refundablePaise)
        assertTrue(RefundSignal.SAME_AMOUNT in match.signals)
        assertNull(suggest(p.getValue(10), p))
        assertEquals(listOf(1L), matches(p.getValue(10), p).map { it.purchase.txn.id })
    }

    @Test
    fun aSuggestionLooksBackAWindowAndOnlyForACountedCredit() {
        val old = purchase(1, 2_000, "AMAZON", daysAgo = MoneyBackMatcher.SUGGEST_WINDOW_DAYS + 1)
        val refund = refundSms(9, 2_000, "Rs 2,000.00 refunded to your A/c XX1234 by AMAZON")
        val p = resolve(listOf(old, refund))
        assertNull(suggest(p.getValue(9), p))
        assertEquals(listOf(1L), matches(p.getValue(9), p).map { it.purchase.txn.id })

        val recent = purchase(1, 2_000, "AMAZON", daysAgo = 3)
        val left = resolve(listOf(recent, refund), excluded = listOf(refund))
        assertNull(suggest(left.getValue(9), left))
    }

    @Test
    fun merchantWordsComeFromTheNameAndTheUpiIdLeavingCommonWordsOut() {
        val p = resolve(listOf(purchase(1, 100, "AMAZON PAY INDIA PVT", daysAgo = 1, payeeKey = "vpa:amazonpay.store@apl"), purchase(2, 100, "CARD XX5678", daysAgo = 1)))
        assertEquals(setOf("AMAZON", "AMAZONPAY"), MoneyBackMatcher.merchantWords(p.getValue(1)))
        assertEquals(emptySet<String>(), MoneyBackMatcher.merchantWords(p.getValue(2)))
    }
}
