package dev.sprklmn.lekhya.data

/**
 * Version 7's splits, kept for one release only to convert refund groups from before version 10 (see
 * [Repository.convertLegacySplits]). Then each payment had its own split (equally, by shares, by percent, exact amounts,
 * "just my share" or "only me"), or followed its group's "split every payment equally"; people could be written off.
 * Their tables are kept, never written again, as a backup. Removable once no install older than version 10 is left.
 */
object LegacySplits {
    /** One payment's split as version 7 applied it: [mode], the user's value and each person's (0 for "others"). */
    data class Spec(val mode: SplitMode, val my: Long, val parts: Map<Long, Long> = emptyMap())

    /** What a refund group becomes: its [split], with [ways] or [owedPaise], and each named person's part ([owed], by id). */
    data class Converted(val split: RefundSplit, val ways: Int = 0, val owedPaise: Long = 0, val owed: Map<Long, Long> = emptyMap())

    /**
     * The split of the payment whose messages are [hashes] (the kept message first) in refund group [group]: the newest
     * of its own made in that group (on a tie the kept message's own), else the group's "split every payment equally"
     * among the user and [people], else null. A mode this version does not know is null.
     */
    fun specOf(hashes: List<String>, group: GroupEntity, splits: Map<String, SplitEntity>, parts: Map<String, List<SplitPartEntity>>, people: List<GroupPersonEntity>): Spec? {
        val keptHash = hashes.firstOrNull()
        val head = hashes.mapNotNull { splits[it] }
            .filter { it.groupId == group.id }
            .maxWithOrNull(compareBy<SplitEntity> { it.updatedAt }.thenBy { it.smsHash == keptHash })
        if (head != null) {
            val mode = runCatching { SplitMode.valueOf(head.mode) }.getOrNull() ?: return null
            return Spec(mode, head.myValue, parts[head.smsHash].orEmpty().associate { it.personId to it.value })
        }
        if (!group.splitAll || people.isEmpty()) return null
        return Spec(SplitMode.EQUAL, group.myWeight.toLong(), people.associate { it.personId to it.weight.toLong() })
    }

    /**
     * What the others were to pay under [group]'s version 10 split, when its payments that count cost the user [paid]: what
     * becomes its "others owe me" amount (see [Repository.convertSplitsToOwed]). Nothing for no split; for
     * [RefundSplit.EQUAL] `paid − paid / n` as the split worked it out (the leftover paise were the user's); for
     * [RefundSplit.OWED] the amount typed, or what the named people's parts add up to ([namedOwed]) when that is more,
     * at most [paid] once something was paid (the split counted no more than that).
     */
    fun othersOwed(group: GroupEntity, paid: Long, namedOwed: Long): Long = when (group.split) {
        RefundSplit.NONE, RefundSplit.SIMPLE -> 0L
        RefundSplit.EQUAL -> {
            val ways = group.splitWays.coerceAtLeast(1)
            (paid / ways) * (ways - 1)
        }
        RefundSplit.OWED -> maxOf(group.owedPaise, namedOwed).coerceAtLeast(0).let { if (paid > 0) it.coerceAtMost(paid) else it }
    }

    /**
     * What each person (0 for "others") owed of a payment that cost [netCost] under [spec], as version 7 worked it out:
     * to the paisa, leftover paise to the user (or, with "not me", to the first person by id).
     */
    fun others(netCost: Long, spec: Spec?): Map<Long, Long> {
        val net = netCost.coerceAtLeast(0)
        return when (spec?.mode) {
            null, SplitMode.ONLY_ME -> emptyMap()
            SplitMode.MINE -> {
                val mine = spec.my.coerceIn(0, net)
                if (net > mine) mapOf(SplitPartEntity.OTHERS to net - mine) else emptyMap()
            }
            SplitMode.EQUAL, SplitMode.SHARES, SplitMode.PERCENT -> weighted(net, spec.my.coerceAtLeast(0), spec.parts.filterValues { it > 0 })
            SplitMode.EXACT -> {
                val typed = spec.parts.filterValues { it > 0 }
                if (typed.values.sum() <= net) typed else weighted(net, 0, typed)
            }
        }
    }

    private fun weighted(net: Long, myWeight: Long, people: Map<Long, Long>): Map<Long, Long> {
        val sorted = people.toSortedMap()
        val total = myWeight + sorted.values.sum()
        if (sorted.isEmpty() || total <= 0) return emptyMap()
        val each = sorted.mapValuesTo(LinkedHashMap()) { (_, weight) -> RefundLedger.proportion(net, weight, total) }
        if (myWeight <= 0) {
            val first = sorted.firstKey()
            each[first] = each.getValue(first) + net - each.values.sum()
        }
        return each.filterValues { it > 0 }
    }

    /**
     * What refund group [group] becomes, from its [debits] (its payments that count, resolved), its version 7 [splits] and
     * [parts] by message hash, its [people] in the order they were added, and its [settlements]. What each person owed,
     * less what they won't pay back, stays what they owe: [RefundSplit.EQUAL] when every split payment was split equally
     * the same number of ways with the user in, and that gives every person the same part to the paisa; else
     * [RefundSplit.OWED] with each person's part; [RefundSplit.NONE] when nothing was owed.
     */
    fun convert(
        group: GroupEntity,
        debits: List<Payment>,
        splits: Map<String, SplitEntity>,
        parts: Map<String, List<SplitPartEntity>>,
        people: List<GroupPersonEntity>,
        settlements: List<SettleEntity>,
    ): Converted {
        val specs = debits.map { it to specOf(it.hashes, group, splits, parts, people) }
        val owes = mutableMapOf<Long, Long>()
        for ((payment, spec) in specs) {
            others(payment.txn.amountPaise - payment.moneyBackPaise, spec).forEach { (id, paise) -> owes[id] = (owes[id] ?: 0) + paise }
        }
        val wontPay = settlements.filter { it.kind == SettleKind.WONT_PAY.name }
            .groupBy { it.personId ?: SplitPartEntity.OTHERS }.mapValues { (_, entries) -> entries.sumOf { it.amountPaise } }
        val owed = owes.mapValues { (id, share) -> share - (wontPay[id] ?: 0).coerceIn(0, share) }.filterValues { it > 0 }
        if (owed.isEmpty()) return Converted(RefundSplit.NONE)
        val named = owed - SplitPartEntity.OTHERS
        equalWays(specs.filter { (payment, spec) -> others(payment.txn.amountPaise - payment.moneyBackPaise, spec).isNotEmpty() }.map { it.second!! })?.let { ways ->
            val paid = debits.sumOf { (it.txn.amountPaise - it.moneyBackPaise).coerceAtLeast(0) }
            val each = paid / ways
            val inOrder = people.take(ways - 1).map { it.personId }
            val equal = inOrder.associateWith { each } + mapOf(SplitPartEntity.OTHERS to each * (ways - 1) - each * inOrder.size)
            if (wontPay.isEmpty() && equal.filterValues { it > 0 } == owed) return Converted(RefundSplit.EQUAL, ways = ways)
        }
        return Converted(RefundSplit.OWED, owedPaise = owed.values.sum(), owed = named)
    }

    /** How many ways [specs] all split equally, the user in with weight 1 and everyone else 1; null when they don't. */
    private fun equalWays(specs: List<Spec>): Int? {
        val ways = specs.map { spec ->
            val people = spec.parts.filterValues { it > 0 }
            if (spec.mode != SplitMode.EQUAL || spec.my != 1L || people.values.any { it != 1L }) return null
            people.size + 1
        }.distinct()
        return ways.singleOrNull()
    }
}
