package dev.sprklmn.lekhya.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The user's groups and refund groups and their member messages, read whole (they are small) and indexed for [PaymentResolver]. */
class GroupBook(
    groups: List<GroupEntity>,
    members: List<GroupMemberEntity>,
    /** The refund groups' member messages (`refund_members`). */
    refundMembers: List<GroupMemberEntity> = emptyList(),
) {
    val byId: Map<Long, GroupEntity> = groups.associateBy { it.id }
    private val members: Map<String, GroupMemberEntity> = members.associateBy { it.smsHash }
    private val refundMembers: Map<String, GroupMemberEntity> = refundMembers.associateBy { it.smsHash }

    /**
     * The group of the payment whose messages are [hashes] (the kept message first): the newest membership on any
     * of them, so a merge of payments in different groups keeps the one added last. On a tie the kept message's
     * own wins, then the newer group. A membership of a group that is gone is ignored.
     */
    fun groupOf(hashes: List<String>): GroupEntity? = newest(hashes, members, refund = false)

    /** The refund group of the payment whose messages are [hashes], picked as [groupOf] picks its group. */
    fun refundGroupOf(hashes: List<String>): GroupEntity? = newest(hashes, refundMembers, refund = true)

    /** The [groupOf] [hashes] by [index]; a membership of a group that is gone, or of the other kind, is ignored. */
    private fun newest(hashes: List<String>, index: Map<String, GroupMemberEntity>, refund: Boolean): GroupEntity? {
        val keptHash = hashes.firstOrNull()
        return hashes.mapNotNull { index[it] }
            .filter { byId[it.groupId]?.refund == refund }
            .maxWithOrNull(compareBy<GroupMemberEntity> { it.addedAt }.thenBy { it.smsHash == keptHash }.thenBy { it.groupId })
            ?.let { byId.getValue(it.groupId) }
    }

    companion object {
        val EMPTY = GroupBook(emptyList(), emptyList())
    }
}

/** Whether [group] holds this payment: as its group, or as its refund group for a refund group. */
fun Payment.isIn(group: GroupEntity): Boolean = (if (group.refund) refundGroup else this.group)?.id == group.id

/**
 * One group on the Groups or Refunds screen: its payments' totals (only those that count, as in a month), the dates of its
 * first and last payment (null when it has none), how many [payments] it has, counted or not, and [unread], its
 * member messages no longer read as a payment and the money-back messages linked to it or its payments that are not.
 * [money] is a refund group's ledger, null for a plain group.
 */
data class GroupSummary(
    val group: GroupEntity,
    val totals: MonthTotals,
    val first: Long?,
    val last: Long?,
    val payments: Int,
    val unread: Int = 0,
    val money: RefundLedger? = null,
)

/**
 * One group's page: its payments from every month, newest first, their totals and spending per category (only
 * payments that count), and [unread], its member messages no longer read as a payment.
 */
data class GroupDetail(
    val summary: GroupSummary,
    val payments: List<Payment>,
    val breakdown: List<CategorySpend>,
) {
    val group: GroupEntity get() = summary.group
    val totals: MonthTotals get() = summary.totals
}

/** Net is what came in less what went out: negative when the group cost money. */
val MonthTotals.netPaise: Long get() = receivedPaise - spentPaise

object GroupStats {
    private val everything = MonthRange(Long.MIN_VALUE, Long.MAX_VALUE)

    /**
     * Every group in [groups] with what [payments] (resolved, in any group) puts in it, and a refund group's ledger from
     * [refunds]. The groups with the most recent payment come first; a group with none sorts by when it was made.
     */
    fun summaries(
        groups: List<GroupEntity>,
        payments: List<Payment>,
        unread: Map<Long, Int>,
        refunds: RefundBook = RefundBook.EMPTY,
    ): List<GroupSummary> {
        val byGroup = payments.flatMap { p -> listOfNotNull(p.group, p.refundGroup).map { it.id to p } }.groupBy({ it.first }, { it.second })
        return groups.map { summary(it, byGroup[it.id].orEmpty(), unread[it.id] ?: 0, refunds) }
            .sortedWith(compareByDescending<GroupSummary> { it.last ?: it.group.createdAt }.thenByDescending { it.group.id })
    }

    /** [group]'s page from [payments] (resolved; those resolved into another group of its kind are left out). */
    fun detail(group: GroupEntity, payments: List<Payment>, unread: Int, refunds: RefundBook = RefundBook.EMPTY): GroupDetail {
        val members = payments.filter { it.isIn(group) }
        return GroupDetail(summary(group, members, unread, refunds), members, CategoryBreakdown.of(members, everything))
    }

    private fun summary(group: GroupEntity, members: List<Payment>, unread: Int, refunds: RefundBook): GroupSummary {
        val money = refunds.ledgerOf(group.id)?.takeIf { group.refund }
        return GroupSummary(
            group = group,
            totals = MonthTotals.of(members, everything),
            first = members.minOfOrNull { it.txn.date },
            last = members.maxOfOrNull { it.txn.date },
            payments = members.size,
            unread = unread + members.sumOf { p -> p.moneyBack.count { !it.live } } + money?.links.orEmpty().count { !it.live },
            money = money,
        )
    }
}

/** Names for a new group. */
object GroupNames {
    private val dayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

    /**
     * A name for a group of [payments], as when two are linked: the biggest one's payee, how many others, and the
     * day of the first, "Swiggy + 1, 2 Oct". Empty for no payments.
     */
    fun suggest(payments: List<Payment>, zone: ZoneId): String {
        val biggest = payments.maxWithOrNull(compareBy<Payment> { it.txn.amountPaise }.thenByDescending { it.txn.date }) ?: return ""
        val others = payments.size - 1
        val day = dayFormat.format(Instant.ofEpochMilli(payments.minOf { it.txn.date }).atZone(zone))
        return biggest.payeeName + (if (others > 0) " + $others" else "") + ", $day"
    }

    /** A group's or a person's name as stored: trimmed, inner runs of whitespace made one space, at most [TextLimits.NAME] chars. */
    fun clean(name: String): String = TextLimits.clip(name, TextLimits.NAME)
}
