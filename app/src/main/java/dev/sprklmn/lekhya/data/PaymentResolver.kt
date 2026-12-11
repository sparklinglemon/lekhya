package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.Categorized
import dev.sprklmn.lekhya.categorize.CategoryBook
import dev.sprklmn.lekhya.categorize.CategoryResolver
import dev.sprklmn.lekhya.categorize.PayeeKeys
import dev.sprklmn.lekhya.parser.Bank

/** Why a payment is left out of the totals. */
enum class ExclusionSource {
    /** The parser's call: a credit card bill payment, whose card purchases already count. */
    CARD_BILL,

    /** The user turned off Counts in totals. */
    USER,

    /** Its category does not count in the totals (Self transfer). */
    CATEGORY,
}

/**
 * One payment as the user sees it: the kept transaction [txn] and every message merged into it. [hashes] are
 * the hashes of all those messages, kept one first; a user choice is written to each of them.
 */
data class Payment(
    val txn: TransactionEntity,
    val hashes: List<String>,
    val counted: Boolean,
    /** Why it is left out; null when [counted]. */
    val exclusion: ExclusionSource?,
    /** The user's choice, newest across [hashes]; null when they made none. */
    val userMode: ExclusionMode?,
    /** Who the payment went to or came from: the kept message's payee key, else the earliest duplicate's that has one. */
    val payeeKey: String? = null,
    /** The kept message's hint, else the earliest duplicate's that has one. */
    val hint: String? = null,
    /** The bank it was paid from or into, the kept message's, else the earliest duplicate's that names one; null when unknown. */
    val payingBank: Bank? = null,
    /** The last 4 digits of the account or card, the kept message's, else the earliest duplicate's that has them. */
    val accountLast4: String? = null,
    /** Its category and where that came from; null when uncategorized. */
    val category: Categorized? = null,
    /** The group the user put it in, newest across [hashes]; null when it is in none. It changes no totals. */
    val group: GroupEntity? = null,
    /** The refund group the user put it in, newest across [hashes]; null when it is in none. Its ledger lives there. */
    val refundGroup: GroupEntity? = null,
    /** The user's description of it, newest across [hashes]; null when they wrote none. */
    val description: String? = null,
    /**
     * Its money-back links, oldest first, on any of [hashes]: for a credit, the purchases it refunds; for a debit, the
     * refunds linked to it. They apply whether or not it [counted].
     */
    val moneyBack: List<MoneyBack> = emptyList(),
    /**
     * What its [refundGroup] takes off it when it counts: for a debit, its share of what the others owe (or, with none
     * typed, of the money back there); for a credit, how much of it counts as money back there, see [RefundLedger].
     */
    val sharedOutPaise: Long = 0,
) {
    /**
     * What [moneyBack] takes off it now: for a credit the part linked as money back, for a purchase what was refunded
     * and what it returned to friends.
     */
    val moneyBackPaise: Long get() = moneyBack.sumOf { it.paise }.coerceAtMost(txn.amountPaise)

    /**
     * What it adds to Spent (a debit) or Received (a credit): its amount less [moneyBackPaise], or nothing when it is
     * left out. A fully refunded purchase costs ₹0, and a credit linked as money back is not income. A payment in a refund
     * group also leaves out [sharedOutPaise].
     */
    val countedPaise: Long get() = if (counted) (txn.amountPaise - moneyBackPaise - sharedOutPaise).coerceAtLeast(0) else 0

    /** What is left out of the totals by the switch, a card bill or a category: the part not linked as money back. */
    val leftOutPaise: Long get() = if (counted) 0 else txn.amountPaise - moneyBackPaise

    /** The parser left it out as a card bill payment, whether or not the user counted it again. */
    val cardBill: Boolean get() = txn.status == TxnStatus.EXCLUDED.name

    /** The payee as the user knows it: the merchant's name, else the UPI ID or name the rules key on. */
    val payeeName: String get() = txn.merchant ?: payeeKey?.let(PayeeKeys::display) ?: txn.bank ?: txn.sender

    /** The account or card it was paid from or into; null when its messages name neither the bank nor the account. */
    val account: AccountKey? get() = AccountKey.of(payingBank, txn.bank, accountLast4)
}

/**
 * Turns stored transactions, the user's exclusions, categories, groups and money links into payments. A payment is a cluster:
 * the kept row plus the DUPLICATE rows linked to it (links never chain). The user's choice is stored per
 * message, so on read the newest choice on any message of the cluster wins. That keeps it through a re-parse
 * (new row ids, same hashes), a later message merging in, a better message becoming the kept row, and a merge
 * of two payments the user decided on separately.
 */
object PaymentResolver {
    /**
     * [rows] holds kept rows and their duplicates in any order; the payments keep the kept rows' order.
     * A duplicate whose kept row is not in [rows] is ignored. [refunds] holds the refund groups' ledgers, worked out
     * from their payments resolved without one.
     */
    fun resolve(
        rows: List<TransactionEntity>,
        exclusions: Map<String, ExclusionEntity>,
        categories: CategoryBook = CategoryBook.EMPTY,
        groups: GroupBook = GroupBook.EMPTY,
        moneyBack: MoneyBackBook = MoneyBackBook.EMPTY,
        refunds: RefundBook = RefundBook.EMPTY,
        notes: Map<String, TxnNoteEntity> = emptyMap(),
    ): List<Payment> {
        val duplicates = rows.filter { it.status == TxnStatus.DUPLICATE.name }.groupBy { it.duplicateOf }
        return rows.filter { it.status != TxnStatus.DUPLICATE.name }.map { kept ->
            payment(kept, duplicates[kept.id].orEmpty(), exclusions, categories, groups, moneyBack, refunds, notes)
        }
    }

    /**
     * Whether it counts: the user's INCLUDE beats everything, then the user's EXCLUDE, then the parser's card bill
     * call, then a category that does not count (Self transfer), or a subcategory of one. Its groups never change whether it counts. Its
     * money links and its refund group change how much it counts ([Payment.countedPaise]), never whether.
     */
    fun payment(
        kept: TransactionEntity,
        duplicates: List<TransactionEntity>,
        exclusions: Map<String, ExclusionEntity>,
        categories: CategoryBook = CategoryBook.EMPTY,
        groups: GroupBook = GroupBook.EMPTY,
        moneyBack: MoneyBackBook = MoneyBackBook.EMPTY,
        refunds: RefundBook = RefundBook.EMPTY,
        notes: Map<String, TxnNoteEntity> = emptyMap(),
    ): Payment {
        val hashes = listOf(kept.smsHash) + duplicates.map { it.smsHash }
        val choice = newest(hashes.mapNotNull { exclusions[it] }, kept.smsHash)
        val userMode = choice?.let { runCatching { ExclusionMode.valueOf(it.mode) }.getOrNull() }
        // Earliest first, so the fallback does not depend on the order the rows were read in.
        val others = duplicates.sortedWith(compareBy<TransactionEntity> { it.date }.thenBy { it.id })
        val payeeKey = kept.payeeKey ?: others.firstNotNullOfOrNull { it.payeeKey }
        val hint = kept.hint ?: others.firstNotNullOfOrNull { it.hint }
        val payingBank = Bank.named(kept.payingBank) ?: others.firstNotNullOfOrNull { Bank.named(it.payingBank) }
        val accountLast4 = kept.accountLast4 ?: others.firstNotNullOfOrNull { it.accountLast4 }
        val category = CategoryResolver.resolve(hashes, kept.type, kept.amountPaise, payeeKey, hint, categories)
        val exclusion = when {
            userMode == ExclusionMode.INCLUDE -> null
            userMode == ExclusionMode.EXCLUDE -> ExclusionSource.USER
            kept.status == TxnStatus.EXCLUDED.name -> ExclusionSource.CARD_BILL
            category?.category?.excludes == true || category?.parent?.excludes == true -> ExclusionSource.CATEGORY
            else -> null
        }
        val refundGroup = groups.refundGroupOf(hashes)
        // The newest description; on a tie the kept message's own.
        val note = hashes.mapNotNull { notes[it] }.maxWithOrNull(compareBy<TxnNoteEntity> { it.updatedAt }.thenBy { it.smsHash == kept.smsHash })
        return Payment(
            kept,
            hashes,
            counted = exclusion == null,
            exclusion = exclusion,
            userMode = userMode,
            payeeKey = payeeKey,
            hint = hint,
            payingBank = payingBank,
            accountLast4 = accountLast4,
            category = category,
            group = groups.groupOf(hashes),
            refundGroup = refundGroup,
            description = note?.note,
            moneyBack = moneyBack.linksOf(hashes, kept.type).map(refunds::counted),
            sharedOutPaise = when {
                exclusion != null || refundGroup == null -> 0
                kept.type == "DEBIT" -> refunds.cutOf(kept.smsHash)
                else -> refunds.creditOf(kept.smsHash)
            },
        )
    }

    /** The newest choice. On a tie the kept message's own choice wins, then EXCLUDE, so the result never depends on order. */
    private fun newest(choices: List<ExclusionEntity>, keptHash: String): ExclusionEntity? =
        choices.maxWithOrNull(
            compareBy<ExclusionEntity> { it.updatedAt }
                .thenBy { it.smsHash == keptHash }
                .thenBy { it.mode == ExclusionMode.EXCLUDE.name },
        )
}
