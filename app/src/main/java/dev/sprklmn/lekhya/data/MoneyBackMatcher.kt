package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.BuiltInCategories
import dev.sprklmn.lekhya.parser.SmsParser
import dev.sprklmn.lekhya.parser.TxnHint

/** Why a purchase looks like the one a refund is for. */
enum class RefundSignal {
    /** The credit carries the purchase's reference number and says it is a reversal: a failed UPI payment sent back. */
    SAME_REF,

    /** The credit's keywords say refund or reversal. */
    REFUND_WORD,

    /** The same card or account. */
    SAME_ACCOUNT,

    /** The credit is the purchase's amount, or exactly what is left to refund on it. */
    SAME_AMOUNT,

    /** A word of the purchase's merchant ("AMAZON") is in the refund's text. */
    MERCHANT_WORD,

    /** The same payee key on both. */
    SAME_PAYEE,

    /** The purchase is shopping, where refunds are common. */
    SHOPPING,
}

/** A purchase a refund credit could be for, how strongly it looks like it, and why. */
data class RefundMatch(val purchase: Payment, val score: Int, val signals: Set<RefundSignal>) {
    /** What is left to refund on the purchase. */
    val refundablePaise: Long get() = purchase.txn.amountPaise - purchase.moneyBackPaise
}

/**
 * Finds the purchase a refund credit is for. Lekhya only suggests: nothing is linked without the user's tap. Shop
 * refund messages rarely name a payee the parser can key ("refunded … by AMAZON"), so the match leans on the refund
 * keyword, the card or account, the amount, the merchant's name in the text and, for a reversed UPI payment, its
 * reference number. The weights are starting points, tuned by the tests.
 */
object MoneyBackMatcher {
    private const val DAY = 86_400_000L

    /** How far back a suggestion looks for the purchase. */
    const val SUGGEST_WINDOW_DAYS = 120L

    /** A suggestion needs at least this score… */
    const val SUGGEST_SCORE = 40

    /** …and this much more than the next purchase, so a guess between look-alikes is left to the user. */
    const val SUGGEST_LEAD = 15

    /** Words of a merchant's name too common to say which shop it is. */
    private val COMMON_WORDS = setOf(
        "CARD", "BANK", "ACCOUNT", "CREDIT", "DEBIT", "REFUND", "PAYMENT", "PAYMENTS", "ONLINE", "INDIA", "LIMITED",
        "PRIVATE", "SERVICES", "SERVICE", "STORE", "STORES", "SHOP", "RETAIL", "TECHNOLOGIES", "SOLUTIONS", "ORDER",
    )

    /**
     * The purchases in [purchases] that [credit] could refund, best first: debits dated up to its date with something
     * left to refund, other than card bill payments and payments whose category leaves them out (Self transfer). The
     * credit must have something left to link.
     */
    fun refundMatches(credit: Payment, purchases: List<Payment>): List<RefundMatch> {
        val creditLeft = credit.txn.amountPaise - credit.moneyBackPaise
        if (credit.txn.type != "CREDIT" || creditLeft <= 0) return emptyList()
        val words = words(credit.txn.rawBody)
        val ref = SmsParser.normalizeRef(credit.txn.refNo)
        val reversal = credit.hint == TxnHint.REFUND.name
        return purchases.asSequence()
            .filter { it.txn.type == "DEBIT" && it.txn.date <= credit.txn.date }
            .filter { it.exclusion != ExclusionSource.CARD_BILL && it.exclusion != ExclusionSource.CATEGORY }
            .filter { it.txn.amountPaise - it.moneyBackPaise > 0 }
            .map { purchase ->
                val signals = buildSet {
                    if (reversal && ref != null && ref == SmsParser.normalizeRef(purchase.txn.refNo)) add(RefundSignal.SAME_REF)
                    if (reversal) add(RefundSignal.REFUND_WORD)
                    if (credit.txn.accountLast4 != null && credit.txn.accountLast4 == purchase.txn.accountLast4) add(RefundSignal.SAME_ACCOUNT)
                    val left = purchase.txn.amountPaise - purchase.moneyBackPaise
                    if (creditLeft == purchase.txn.amountPaise || creditLeft == left) add(RefundSignal.SAME_AMOUNT)
                    if (merchantWords(purchase).any { word -> words.any { it.startsWith(word) } }) add(RefundSignal.MERCHANT_WORD)
                    if (credit.payeeKey != null && credit.payeeKey == purchase.payeeKey) add(RefundSignal.SAME_PAYEE)
                    val category = purchase.category
                    if (category?.category?.seedKey == BuiltInCategories.SHOPPING) {
                        add(RefundSignal.SHOPPING)
                    }
                }
                val daysApart = (credit.txn.date - purchase.txn.date) / DAY
                RefundMatch(purchase, signals.sumOf { weight(it) } - (daysApart / 3).toInt(), signals)
            }
            .sortedWith(compareByDescending<RefundMatch> { it.score }.thenByDescending { it.purchase.txn.date }.thenByDescending { it.purchase.txn.id })
            .toList()
    }

    /**
     * The purchase to suggest for [credit] out of its [matches] (best first), or null. Only for a counted credit whose
     * keywords say refund or reversal, within [SUGGEST_WINDOW_DAYS], that covers the rest of the credit, and only when
     * it clearly leads ([SUGGEST_SCORE], [SUGGEST_LEAD]). [dismissed] says the user turned that purchase down, or
     * said the credit is not a refund; a dismissed suggestion never comes back.
     */
    fun suggestion(credit: Payment, matches: List<RefundMatch>, dismissed: (Payment) -> Boolean): RefundMatch? {
        if (!credit.counted || credit.hint != TxnHint.REFUND.name) return null
        val creditLeft = credit.txn.amountPaise - credit.moneyBackPaise
        val eligible = matches.filter {
            credit.txn.date - it.purchase.txn.date <= SUGGEST_WINDOW_DAYS * DAY && it.refundablePaise >= creditLeft && it.purchase.counted
        }
        val best = eligible.firstOrNull() ?: return null
        val next = eligible.getOrNull(1)
        if (best.score < SUGGEST_SCORE || (next != null && best.score - next.score < SUGGEST_LEAD)) return null
        return best.takeUnless { dismissed(it.purchase) }
    }

    private fun weight(signal: RefundSignal): Int = when (signal) {
        RefundSignal.SAME_REF -> 60
        RefundSignal.REFUND_WORD -> 25
        RefundSignal.SAME_ACCOUNT -> 20
        RefundSignal.SAME_AMOUNT -> 20
        RefundSignal.MERCHANT_WORD -> 15
        RefundSignal.SAME_PAYEE -> 10
        RefundSignal.SHOPPING -> 5
    }

    /** The words of [text] in upper case: runs of letters. */
    private fun words(text: String): List<String> = Regex("[A-Za-z]+").findAll(text).map { it.value.uppercase() }.toList()

    /**
     * The words that name a purchase's merchant: from its merchant name and its payee (a UPI ID's part before the @),
     * at least 4 letters, leaving out [COMMON_WORDS].
     */
    internal fun merchantWords(purchase: Payment): Set<String> {
        val payee = purchase.payeeKey?.substringAfter(':')?.substringBefore('@')
        return listOfNotNull(purchase.txn.merchant, payee)
            .flatMap { words(it) }
            .filter { it.length >= 4 && it !in COMMON_WORDS }
            .toSet()
    }
}
