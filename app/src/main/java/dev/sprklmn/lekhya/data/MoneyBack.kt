package dev.sprklmn.lekhya.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import dev.sprklmn.lekhya.categorize.PayeeKeys

/** What one side of a money link is read as now (see [MoneyLinkDao.rows]); [kept] is its payment's kept row id. */
data class LinkedMessage(
    val kept: Long,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val date: Long,
    val merchant: String?,
    @ColumnInfo(name = "payee_key") val payeeKey: String?,
    val bank: String?,
    val sender: String,
) {
    /** The payee as the user knows it, as [Payment.payeeName] names it. */
    val payeeName: String get() = merchant ?: payeeKey?.let(PayeeKeys::display) ?: bank ?: sender
}

/**
 * A money link and what its own message (the credit; the debit, for a return) and its purchase are read as now; null
 * where one is not read as a payment.
 */
data class MoneyLinkRow(
    @Embedded val link: MoneyLinkEntity,
    @Embedded(prefix = "credit_") val credit: LinkedMessage?,
    @Embedded(prefix = "target_") val target: LinkedMessage?,
)

/**
 * One money link as a payment or a group sees it. For a refund, [other] is the other side (the purchase, for the
 * credit; the refund, for a purchase), null while it is not read as a payment. For a repayment, [group] is the refund
 * group it pays back into (version 10's: no new ones are made); [other] is the credit when the group
 * sees it, and null on the credit's own side. A return is the same from a debit: money the user sent back to a friend.
 * [live] says both sides are read. [paise] is what the link takes off now: its amount, less any part that would make a
 * credit's links add up to more than the credit or a purchase's refunds and returns to more than the purchase (the oldest
 * links keep theirs), and 0 while it is not [live]. Once its refund group's [RefundLedger] counts a repayment, [paise] is
 * only what was still to receive there, and [keptPaise] the rest, which stays in Received.
 */
data class MoneyBack(
    val link: MoneyLinkEntity,
    val paise: Long,
    val other: LinkedMessage?,
    val group: GroupEntity? = null,
    val live: Boolean = other != null,
    val keptPaise: Long = 0,
) {
    val repayment: Boolean get() = link.kind == MoneyLinkKind.REPAYMENT.name

    /** Version 7's money the user returned to a friend who paid more than their share, from a debit. */
    val returned: Boolean get() = link.kind == MoneyLinkKind.RETURN.name

    /** Between the user and a friend in a group: a repayment or a return, not a shop's refund. */
    val withFriend: Boolean get() = repayment || returned

    /** Both sides are read, but only part of the link fits (a newer parser changed an amount, or two payments merged). */
    val capped: Boolean get() = live && paise < link.amountPaise
}

/**
 * The money links and dismissed suggestions, read whole (they are small) and indexed for [PaymentResolver]. A link
 * is found through the one message it is stored on, so a payment gathers the links on all of its messages, and each
 * link counts once whichever message of the payment is kept. [groups] names the repayments' and returns'
 * sides; one in a group that is gone counts for nothing.
 */
class MoneyBackBook(
    rows: List<MoneyLinkRow>,
    dismissals: List<LinkDismissalEntity>,
    groups: List<GroupEntity> = emptyList(),
) {
    private val onCredit = mutableMapOf<String, MutableList<MoneyBack>>()
    private val onPurchase = mutableMapOf<String, MutableList<MoneyBack>>()
    private val toGroup = mutableMapOf<Long, MutableList<MoneyBack>>()
    private val dismissed: Set<Pair<String, String>> = dismissals.mapTo(HashSet()) { it.smsHash to it.target }

    init {
        val groupsById = groups.associateBy { it.id }
        // What is left to link on each credit and to refund on each purchase, by payment, oldest links first.
        val creditLeft = mutableMapOf<Long, Long>()
        val purchaseLeft = mutableMapOf<Long, Long>()
        for (row in rows.sortedWith(compareBy<MoneyLinkRow> { it.link.createdAt }.thenBy { it.link.id })) {
            val link = row.link
            val credit = row.credit
            when (link.kind) {
                MoneyLinkKind.REFUND.name -> {
                    val purchase = row.target
                    val paise = if (credit != null && purchase != null) {
                        val left = minOf(creditLeft.getOrPut(credit.kept) { credit.amountPaise }, purchaseLeft.getOrPut(purchase.kept) { purchase.amountPaise })
                        link.amountPaise.coerceIn(0, left).also {
                            creditLeft[credit.kept] = creditLeft.getValue(credit.kept) - it
                            purchaseLeft[purchase.kept] = purchaseLeft.getValue(purchase.kept) - it
                        }
                    } else {
                        0
                    }
                    onCredit.getOrPut(link.smsHash) { mutableListOf() } += MoneyBack(link, paise, purchase)
                    link.targetHash?.let { onPurchase.getOrPut(it) { mutableListOf() } += MoneyBack(link, paise, credit) }
                }
                MoneyLinkKind.REPAYMENT.name, MoneyLinkKind.RETURN.name -> {
                    val group = link.groupId?.let(groupsById::get)
                    val live = credit != null && group != null
                    // A return is a debit: what is left on it is shared with the refunds of that debit.
                    val left = if (link.kind == MoneyLinkKind.RETURN.name) purchaseLeft else creditLeft
                    val paise = if (live) {
                        link.amountPaise.coerceIn(0, left.getOrPut(credit.kept) { credit.amountPaise }).also {
                            left[credit.kept] = left.getValue(credit.kept) - it
                        }
                    } else {
                        0
                    }
                    val own = if (link.kind == MoneyLinkKind.RETURN.name) onPurchase else onCredit
                    own.getOrPut(link.smsHash) { mutableListOf() } += MoneyBack(link, paise, null, group, live)
                    group?.let { toGroup.getOrPut(it.id) { mutableListOf() } += MoneyBack(link, paise, credit, group, live) }
                }
                // A kind from a newer version of Lekhya is left alone.
                else -> Unit
            }
        }
    }

    /**
     * The links of the payment whose messages are [hashes], oldest first: as a credit ([type] CREDIT), its refunds and
     * repayments; as a debit, the refunds of it and the money it returned to friends.
     */
    fun linksOf(hashes: List<String>, type: String): List<MoneyBack> {
        val index = if (type == "CREDIT") onCredit else onPurchase
        return hashes.flatMap { index[it].orEmpty() }.sortedWith(compareBy<MoneyBack> { it.link.createdAt }.thenBy { it.link.id })
    }

    /**
     * The credits linked as repayments to group [groupId] and the debits linked as money returned in it, oldest first,
     * each with its own message as [MoneyBack.other].
     */
    fun repaymentsTo(groupId: Long): List<MoneyBack> = toGroup[groupId].orEmpty()

    /**
     * Whether the user turned down the purchase whose messages are [purchaseHashes] as the refund of the credit whose
     * messages are [creditHashes], or said the credit is not a refund at all.
     */
    fun dismissed(creditHashes: List<String>, purchaseHashes: List<String>): Boolean = creditHashes.any { credit ->
        (credit to LinkDismissalEntity.ANY) in dismissed || purchaseHashes.any { (credit to LinkDismissalEntity.refund(it)) in dismissed }
    }

    /** Whether the user said the credit whose messages are [creditHashes] is not a refund. */
    fun notARefund(creditHashes: List<String>): Boolean = creditHashes.any { (it to LinkDismissalEntity.ANY) in dismissed }

    companion object {
        val EMPTY = MoneyBackBook(emptyList(), emptyList())
    }
}
