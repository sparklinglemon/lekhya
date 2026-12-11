package dev.sprklmn.lekhya.data

import java.math.BigInteger

/**
 * Where a refund group stands. Money back rarely matches to the paisa, so it is Settled when what came back is within
 * [RefundLedger.SETTLED_TOLERANCE_PAISE] of what was expected, either way.
 */
enum class RefundStatus {
    /** More than the tolerance is still pending, including a group nothing has come back for yet. */
    ACTIVE,

    /** What came back matches what was expected, within the tolerance. */
    SETTLED,

    /** More than the tolerance came beyond what was expected (what others owed, or what the payments cost). */
    SURPLUS,
}

/**
 * A refund group's money, worked out from its payments, the credits added to it, the older partial links and the money
 * added by hand. [paidPaise] is what the user paid for its payments that count, after shops' refunds. [owedPaise] is what
 * the others owe the user ("Others owe me": the amount typed, at most [paidPaise]; [owedTooHigh] when it was more), 0 when
 * none was typed. [backPaise] is the money back that counts: credits in the group, links and money added by hand, oldest
 * first, up to what the others owe (with none typed, up to [paidPaise]). What arrives beyond that is the [surplusPaise];
 * a credit's part of it stays in Received. [forgottenPaise] is what "Settle" gave up. What the group waits for is what
 * the others owe, or with none typed the payments' whole cost.
 */
class RefundLedger(
    val group: GroupEntity,
    val paidPaise: Long,
    val owedPaise: Long,
    val backPaise: Long,
    val forgottenPaise: Long,
    val surplusPaise: Long,
    val owedTooHigh: Boolean,
    /** Version 10's partial links to credits not in the group, oldest first, as they count here. Read only; they can be removed. */
    val links: List<MoneyBack>,
    /** Money added by hand and "Settle", oldest first. */
    val entries: List<SettleEntity>,
    /** What the money back and the others' part take off each payment that counts, by its kept message's hash. */
    val cuts: Map<String, Long>,
    /** How much of each credit in the group counts as money back, by its kept message's hash. */
    val credits: Map<String, Long>,
) {
    /** What the payments cost the user: what they paid, less what the others owe and the money back that lowered it. */
    val yourCostPaise: Long get() = paidPaise - cuts.values.sum()

    /** What is still to receive: what the group waits for, less the money back and what was settled; never below 0. */
    val pendingPaise: Long get() = ((if (owedPaise > 0) owedPaise else paidPaise) - backPaise - forgottenPaise).coerceAtLeast(0)

    /** Surplus or Active only beyond [SETTLED_TOLERANCE_PAISE]; a small gap either way is Settled. */
    val status: RefundStatus
        get() = when {
            surplusPaise > SETTLED_TOLERANCE_PAISE -> RefundStatus.SURPLUS
            pendingPaise > SETTLED_TOLERANCE_PAISE -> RefundStatus.ACTIVE
            else -> RefundStatus.SETTLED
        }

    companion object {
        /** How far what came back may be from what was expected, either way, for a group to read Settled: ₹10. */
        const val SETTLED_TOLERANCE_PAISE = 1_000L

        /**
         * [group]'s ledger from [members] (its payments and credits, resolved without any ledger), the money linked to it
         * ([links], group side: see [MoneyBackBook.repaymentsTo]) and its [settlements]. Money back counts oldest first
         * against what others owe (the whole cost when none is typed). A link to a credit that is in the group is ignored,
         * so no credit counts twice.
         */
        fun of(
            group: GroupEntity,
            members: List<Payment>,
            links: List<MoneyBack>,
            settlements: List<SettleEntity>,
        ): RefundLedger {
            val counted = members.filter { it.counted }
            val debits = counted.filter { it.txn.type == "DEBIT" }.sortedWith(compareBy<Payment> { it.txn.date }.thenBy { it.txn.id })
            val nets = debits.map { (it.txn.amountPaise - it.moneyBackPaise).coerceAtLeast(0) }
            val paid = nets.sum()
            val typed = group.owedPaise.coerceAtLeast(0)
            val owed = typed.coerceAtMost(paid)
            val cap = if (owed > 0) owed else paid
            val inGroup = members.flatMap { it.hashes }.toSet()
            val moneyIn = counted.filter { it.txn.type == "CREDIT" }.map { credit ->
                // A credit a shop refunded a purchase with has only the rest to give.
                val left = credit.txn.amountPaise - credit.moneyBack.filter { !it.withFriend }.sumOf { it.paise }
                In(left.coerceAtLeast(0), credit.txn.date, 0, credit.txn.id, creditHash = credit.txn.smsHash)
            } + links.filter { it.live && it.paise > 0 && it.link.smsHash !in inGroup }
                .map { In(it.paise, it.other?.date ?: it.link.createdAt, 1, it.link.id, linkId = it.link.id) } +
                settlements.filter { it.kind == SettleKind.CASH.name || it.kind == SettleKind.OTHER.name }
                    .map { In(it.amountPaise, it.date, 2, it.id) }
            val appliedCredits = mutableMapOf<String, Long>()
            val appliedLinks = mutableMapOf<Long, Long>()
            var back = 0L
            for (entry in moneyIn.sortedWith(compareBy<In> { it.date }.thenBy { it.rank }.thenBy { it.id })) {
                val take = entry.paise.coerceIn(0, cap - back)
                back += take
                entry.creditHash?.let { appliedCredits[it] = take }
                entry.linkId?.let { appliedLinks[it] = take }
            }
            // With none owed, settling only stops the wait: the payments already cost what came back did not cover.
            val forgot = settlements.filter { it.kind == SettleKind.FORGET.name }.sumOf { it.amountPaise }.coerceIn(0, cap - back)
            val reduction = if (owed > 0) owed - forgot else back
            return RefundLedger(
                group = group,
                paidPaise = paid,
                owedPaise = owed,
                backPaise = back,
                forgottenPaise = forgot,
                surplusPaise = moneyIn.sumOf { it.paise } - back,
                owedTooHigh = paid > 0 && typed > paid,
                links = links.map { link ->
                    appliedLinks[link.link.id]?.let { link.copy(paise = it, keptPaise = link.paise - it) } ?: link
                }.sortedWith(compareBy<MoneyBack> { it.other?.date ?: it.link.createdAt }.thenBy { it.link.id }),
                entries = settlements.filter { it.kind != SettleKind.WONT_PAY.name }.sortedWith(compareBy<SettleEntity> { it.date }.thenBy { it.id }),
                cuts = spread(reduction, debits.map { it.txn.smsHash }.zip(nets)),
                credits = appliedCredits,
            )
        }

        /**
         * [total] shared out over the [nets] (kept hash to what each payment cost), in proportion to each; leftover paise
         * go to the oldest that has room. Nothing is taken off a payment beyond what it cost.
         */
        private fun spread(total: Long, nets: List<Pair<String, Long>>): Map<String, Long> {
            val whole = nets.sumOf { it.second }
            val amount = total.coerceIn(0, whole)
            if (amount == 0L) return emptyMap()
            val each = nets.map { (_, net) -> proportion(amount, net, whole) }.toMutableList()
            var leftover = amount - each.sum()
            for (i in each.indices) {
                if (leftover == 0L) break
                val room = minOf(nets[i].second - each[i], leftover)
                each[i] += room
                leftover -= room
            }
            return nets.mapIndexedNotNull { i, (hash, _) -> (hash to each[i]).takeIf { each[i] > 0 } }.toMap()
        }

        /** [amount] × [part] / [whole], rounded down, without overflowing for any amounts in paise. */
        fun proportion(amount: Long, part: Long, whole: Long): Long =
            BigInteger.valueOf(amount).multiply(BigInteger.valueOf(part)).divide(BigInteger.valueOf(whole)).toLong()
    }

    /** Money in: a credit in the group ([creditHash]), an older link ([linkId]) or money added by hand; [rank] orders same-day money. */
    private class In(
        val paise: Long,
        val date: Long,
        val rank: Int,
        val id: Long,
        val creditHash: String? = null,
        val linkId: Long? = null,
    )
}

/**
 * Every refund group's [RefundLedger], with what each takes off each payment, for [PaymentResolver]: a member debit's
 * cut, how much of a member credit counts as money back, and how much of each older partial link counts there.
 */
class RefundBook(private val ledgers: Map<Long, RefundLedger>) {
    private val cuts: Map<String, Long> = ledgers.values.flatMap { it.cuts.entries }.associate { it.key to it.value }
    private val credits: Map<String, Long> = ledgers.values.flatMap { it.credits.entries }.associate { it.key to it.value }
    private val links: Map<Long, MoneyBack> = ledgers.values.flatMap { it.links }.associateBy { it.link.id }

    fun ledgerOf(groupId: Long): RefundLedger? = ledgers[groupId]

    /** What money back and the others' part take off the debit whose kept message is [keptHash]. */
    fun cutOf(keptHash: String): Long = cuts[keptHash] ?: 0

    /** How much of the credit whose kept message is [keptHash] counts as money back in its refund group: not income. */
    fun creditOf(keptHash: String): Long = credits[keptHash] ?: 0

    /** [back] on its credit's side as its refund group counts it: only what was still needed. */
    fun counted(back: MoneyBack): MoneyBack = links[back.link.id]?.takeIf { back.repayment }?.let { back.copy(paise = it.paise, keptPaise = it.keptPaise) } ?: back

    companion object {
        val EMPTY = RefundBook(emptyMap())

        /** The ledgers of the refund groups in [groups], from [members] (resolved without a ledger), [moneyBack] and [settled]. */
        fun of(groups: Collection<GroupEntity>, members: List<Payment>, moneyBack: MoneyBackBook, settled: SettleBook): RefundBook {
            val byGroup = members.groupBy { it.refundGroup?.id }
            return RefundBook(
                groups.filter { it.refund }.associate { group ->
                    group.id to RefundLedger.of(group, byGroup[group.id].orEmpty(), moneyBack.repaymentsTo(group.id), settled.of(group.id))
                },
            )
        }
    }
}

/** The money added by hand and settled in each refund group, read whole (it is small). */
class SettleBook(settlements: List<SettleEntity>) {
    private val settled: Map<Long, List<SettleEntity>> = settlements.groupBy { it.groupId }

    /** Group [groupId]'s money added by hand, settled and (version 7's) written off, in any order. */
    fun of(groupId: Long): List<SettleEntity> = settled[groupId].orEmpty()

    companion object {
        val EMPTY = SettleBook(emptyList())
    }
}
