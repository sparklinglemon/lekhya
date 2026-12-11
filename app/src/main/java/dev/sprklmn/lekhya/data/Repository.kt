package dev.sprklmn.lekhya.data

import android.content.Context
import androidx.room.withTransaction
import dev.sprklmn.lekhya.categorize.CategoryBook
import dev.sprklmn.lekhya.categorize.SharedPayees
import dev.sprklmn.lekhya.parser.Bank
import dev.sprklmn.lekhya.parser.OtpMask
import dev.sprklmn.lekhya.parser.ParseResult
import dev.sprklmn.lekhya.parser.RawSms
import dev.sprklmn.lekhya.parser.RejectReason
import dev.sprklmn.lekhya.parser.SmsParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** The single entry point for storing SMS: the inbox scan calls [ingest], the live receiver [ingestMessage]. */
class Repository(
    private val db: AppDatabase,
    private val parser: SmsParser = SmsParser(),
    /** Epoch millis, for when a user choice was made. */
    private val clock: () -> Long = System::currentTimeMillis,
    /** For the names of groups Lekhya makes ("The Brewhouse, 3 Oct"). */
    private val zone: ZoneId = ZoneId.systemDefault(),
) {

    enum class Outcome {
        /** Stored as a new transaction that counts (or is excluded as a card bill payment). */
        STORED,

        /** Stored and linked as a duplicate of another message about the same payment (rules 2 and 3). */
        DUPLICATE,

        /** This exact SMS was stored before (rule 1), e.g. on a rescan. */
        ALREADY_STORED,

        /** Rejected and kept for the debug view. */
        REJECTED,

        /** Not from a bank and not financial-looking, so nothing is stored. */
        IGNORED,
    }

    /**
     * What [ingestMessage] did with one message. [transaction] is the row it stored, if any. For a DUPLICATE,
     * [mergedWith] is the transaction it was merged with. [paymentStatus] is the status of the row that now
     * stands for the payment: the stored one, or for a DUPLICATE whichever of the two was kept.
     */
    data class Ingested(
        val outcome: Outcome,
        val transaction: TransactionEntity? = null,
        val mergedWith: Long? = null,
        val paymentStatus: TxnStatus? = null,
    )

    data class ScanSummary(val stored: Int, val duplicates: Int, val alreadyStored: Int, val rejected: Int, val ignored: Int)

    /**
     * What a [reparseStored] changed: [removed] transactions are now rejections, [added] rejections are now
     * transactions, and [changed] transactions kept their place but got a different type or amount.
     * [rulesMoved] category rules followed their payee to the key the parser now gives it; [rulesUnclear] stayed
     * on their old key because its payments now have several keys, or the new key already has a rule.
     */
    data class ReparseSummary(
        val messages: Int,
        val removed: Int,
        val added: Int,
        val changed: Int,
        val rulesMoved: Int = 0,
        val rulesUnclear: Int = 0,
    )

    /** What a payment's messages carried before [setCounted] changed them: null where there was no choice. */
    data class ExclusionUndo(val previous: Map<String, ExclusionEntity?>)

    /**
     * How far a category choice reaches. [AUTO] is a tap in the picker: Lekhya learns a rule for the payee when
     * it has none, and asks when its rule points elsewhere.
     */
    enum class RuleScope {
        AUTO,

        /** Only this payment. */
        ONLY_THIS,

        /** Every payment to the payee, past and future. */
        ALL,

        /** Every payment of exactly this amount to the payee. */
        THIS_AMOUNT,
    }

    /**
     * What a category choice changed, so it can be put back: the previous choice on each message of the payment
     * (null where there was none), and the previous rule in each (type, payee, amount) slot it touched.
     */
    data class CategoryUndo(val choices: Map<String, CategoryChoiceEntity?>, val rules: List<RuleSlot>)

    data class RuleSlot(val type: String, val payeeKey: String, val amountPaise: Long, val previous: CategoryRuleEntity?)

    sealed interface CategoryResult {
        /**
         * The choice is saved. [rule] is the rule it created or changed, which now also applies to [others] other
         * payments; [learned] says Lekhya made it without asking, so "Only this one" (undo the rules only) is offered.
         * [canApplyToAll] is set for a shared payee, which Lekhya never learns silently.
         */
        data class Applied(
            val category: CategoryEntity,
            val undo: CategoryUndo,
            val rule: CategoryRuleEntity? = null,
            val learned: Boolean = false,
            val others: Int = 0,
            val payeeKey: String? = null,
            val canApplyToAll: Boolean = false,
        ) : CategoryResult

        /** The payee's rule points at another category: ask how far the change reaches. Nothing is saved yet. */
        data class Ask(val conflict: CategoryConflict) : CategoryResult
    }

    /**
     * A payment changed to [chosen] while the rule for its payee says [current]. [payments] are all payments of
     * its direction to the payee, [paymentsOfAmount] those of exactly [amountPaise].
     */
    data class CategoryConflict(
        val payeeKey: String,
        val current: CategoryEntity,
        val chosen: CategoryEntity,
        val payments: Int,
        val amountPaise: Long,
        val paymentsOfAmount: Int,
    )

    private val transactions = db.transactions()
    private val rejections = db.rejections()
    private val exclusions = db.exclusions()
    private val categories = db.categories()
    private val groups = db.groups()
    private val moneyLinks = db.moneyLinks()
    private val splits = db.splits()
    private val notes = db.notes()
    private val accounts = db.accounts()
    private val recurring = db.recurring()

    suspend fun ingest(sms: RawSms): Outcome = ingestMessage(sms).outcome

    /** [ingest], also saying what was stored, so the live receiver can notify about a new payment. */
    suspend fun ingestMessage(sms: RawSms): Ingested = db.withTransaction {
        val hash = SmsHash.of(sms)

        // Rule 1: the same SMS twice. A live message stored without an inbox id gets it when a rescan matches it.
        if (sms.id != null && transactions.bySmsId(sms.id) != null) return@withTransaction Ingested(Outcome.ALREADY_STORED)
        transactions.byHash(hash)?.let { stored ->
            if (sms.id != null && stored.smsId == null) transactions.setSmsId(stored.id, sms.id)
            return@withTransaction Ingested(Outcome.ALREADY_STORED)
        }

        parseAndStore(sms, hash)
    }

    private suspend fun parseAndStore(sms: RawSms, hash: String): Ingested = when (val result = parser.parse(sms)) {
        is ParseResult.Txn -> {
            // A parser fix can turn an earlier rejection into a transaction on rescan.
            rejections.deleteFor(hash, sms.id)
            store(result.toEntity(sms, hash))
        }
        is ParseResult.Rejected -> Ingested(reject(sms, hash, result.reason))
    }

    /**
     * Re-parses every stored message (transactions and rejections) with the current parser, so a parser fix
     * also applies to messages a rescan skips as already stored, and to those no longer in the inbox.
     * Both tables are rebuilt in one database transaction, oldest message first, so duplicates are merged
     * again against what is now a transaction and the totals follow. The user's choices are keyed by message
     * hash, which is kept, so they are left alone and apply to the rebuilt rows.
     */
    suspend fun reparseStored(): ReparseSummary = db.withTransaction {
        val before = transactions.all()
        val stored = before.map { Stored(RawSms(it.smsId, it.sender, it.rawBody, it.date), it.smsHash) } +
            rejections.list().map { Stored(RawSms(it.smsId, it.sender, it.body, it.date), it.smsHash) }
        transactions.deleteAll()
        rejections.deleteAll()
        // The stored hash is kept: it was made from the time the message was sent, which is not stored.
        val hashes = mutableSetOf<String>()
        val smsIds = mutableSetOf<Long>()
        val messages = stored.filter { hashes.add(it.hash) && (it.sms.id == null || smsIds.add(it.sms.id)) }
            .sortedWith(compareBy<Stored> { it.sms.date }.thenBy { it.sms.id ?: Long.MAX_VALUE })
        messages.forEach { parseAndStore(it.sms, it.hash) }

        val after = transactions.all().associateBy { it.smsHash }
        val beforeByHash = before.associateBy { it.smsHash }
        val (moved, unclear) = rekeyRules(before, after)
        rekeyRecurring(before, after)
        rekeyAccountNames(before, after)
        ReparseSummary(
            messages = messages.size,
            removed = before.count { it.smsHash !in after },
            added = after.keys.count { it !in beforeByHash },
            changed = before.count { old ->
                after[old.smsHash]?.let { it.type != old.type || it.amountPaise != old.amountPaise } == true
            },
            rulesMoved = moved,
            rulesUnclear = unclear,
        )
    }

    /**
     * Follows a parser change to payee keys: a rule whose old key now maps to exactly one new key, on every
     * message that had it, moves to that key. One that maps to several, or whose new slot is taken, stays put and
     * is counted as unclear. Returns (moved, unclear).
     */
    private suspend fun rekeyRules(before: List<TransactionEntity>, after: Map<String, TransactionEntity>): Pair<Int, Int> {
        val newKeys = mutableMapOf<Pair<String, String>, MutableSet<String?>>()
        for (old in before) {
            val oldKey = old.payeeKey ?: continue
            val new = after[old.smsHash]?.takeIf { it.type == old.type } ?: continue
            newKeys.getOrPut(old.type to oldKey) { mutableSetOf() }.add(new.payeeKey)
        }
        var moved = 0
        var unclear = 0
        for (rule in categories.ruleList()) {
            val keys = newKeys[rule.txnType to rule.payeeKey] ?: continue
            if (keys == setOf(rule.payeeKey)) continue
            val target = keys.singleOrNull()
            if (target != null && categories.rule(rule.txnType, target, rule.amountPaise) == null) {
                categories.rekeyRule(rule.id, target)
                moved++
            } else {
                unclear++
            }
        }
        return moved to unclear
    }

    /** Moves each recurring choice to its payee's new key when every debit that had the old key now has one new key. */
    private suspend fun rekeyRecurring(before: List<TransactionEntity>, after: Map<String, TransactionEntity>) {
        val newKeys = mutableMapOf<String, MutableSet<String?>>()
        for (old in before) {
            val oldKey = old.payeeKey?.takeIf { old.type == "DEBIT" } ?: continue
            val new = after[old.smsHash]?.takeIf { it.type == old.type } ?: continue
            newKeys.getOrPut(oldKey) { mutableSetOf() }.add(new.payeeKey)
        }
        for (choice in recurring.choiceList()) {
            val target = newKeys[choice.payeeKey]?.singleOrNull() ?: continue
            if (target == choice.payeeKey || recurring.choice(target) != null) continue
            recurring.delete(choice.payeeKey)
            recurring.put(choice.copy(payeeKey = target))
        }
    }

    /**
     * Moves each account name to its account's new key when every message that had the old key now has one new key: a
     * parser that now reads the bank of an account named only by its sender header.
     */
    private suspend fun rekeyAccountNames(before: List<TransactionEntity>, after: Map<String, TransactionEntity>) {
        fun keyOf(t: TransactionEntity) = AccountKey.of(Bank.named(t.payingBank), t.bank, t.accountLast4)?.text
        val newKeys = mutableMapOf<String, MutableSet<String?>>()
        for (old in before) {
            val oldKey = keyOf(old) ?: continue
            val new = after[old.smsHash] ?: continue
            newKeys.getOrPut(oldKey) { mutableSetOf() }.add(keyOf(new))
        }
        for (name in accounts.nameList()) {
            val target = newKeys[name.accountKey]?.singleOrNull() ?: continue
            if (target == name.accountKey || accounts.name(target) != null) continue
            accounts.deleteName(name.accountKey)
            accounts.putName(name.copy(accountKey = target))
        }
    }

    private data class Stored(val sms: RawSms, val hash: String)

    suspend fun ingestAll(messages: Sequence<RawSms>): ScanSummary {
        val counts = Outcome.entries.associateWith { 0 }.toMutableMap()
        for (sms in messages) {
            val outcome = ingest(sms)
            counts[outcome] = counts.getValue(outcome) + 1
        }
        return ScanSummary(
            stored = counts.getValue(Outcome.STORED),
            duplicates = counts.getValue(Outcome.DUPLICATE),
            alreadyStored = counts.getValue(Outcome.ALREADY_STORED),
            rejected = counts.getValue(Outcome.REJECTED),
            ignored = counts.getValue(Outcome.IGNORED),
        )
    }

    private suspend fun store(entity: TransactionEntity): Ingested {
        val candidates = transactions.dedupCandidates(
            type = entity.type,
            amountPaise = entity.amountPaise,
            refNo = entity.refNo,
            from = entity.date - Dedup.WINDOW_MILLIS,
            to = entity.date + Dedup.WINDOW_MILLIS,
        )
        return when (val resolution = Dedup.resolve(entity, candidates)) {
            Dedup.Resolution.Unique -> {
                val id = transactions.insert(entity)
                Ingested(Outcome.STORED, entity.copy(id = id), paymentStatus = TxnStatus.valueOf(entity.status))
            }
            is Dedup.Resolution.NewIsDuplicate -> {
                val duplicate = entity.copy(
                    status = TxnStatus.DUPLICATE.name,
                    duplicateOf = resolution.existingId,
                    duplicateRule = resolution.rule.name,
                )
                val id = transactions.insert(duplicate)
                transactions.setStatus(resolution.existingId, resolution.existingStatus.name)
                Ingested(Outcome.DUPLICATE, duplicate.copy(id = id), resolution.existingId, resolution.existingStatus)
            }
            is Dedup.Resolution.ReplacesExisting -> {
                val kept = entity.copy(status = resolution.status.name)
                val keptId = transactions.insert(kept)
                transactions.markDuplicate(resolution.existingId, keptId, resolution.rule.name)
                transactions.relinkDuplicates(resolution.existingId, keptId)
                Ingested(Outcome.DUPLICATE, kept.copy(id = keptId), resolution.existingId, resolution.status)
            }
        }
    }

    private suspend fun reject(sms: RawSms, hash: String, reason: RejectReason): Outcome {
        val looksFinancial = SmsParser.looksFinancial(sms.body)
        // Personal and promotional texts are not kept unless they look like a missed transaction.
        if ((reason == RejectReason.NOT_BANK_SENDER || reason == RejectReason.PROMO_SENDER) && !looksFinancial) {
            return Outcome.IGNORED
        }
        rejections.upsert(
            RejectionEntity(
                smsId = sms.id,
                smsHash = hash,
                sender = sms.sender,
                // An OTP body is stored with its digits masked; smsHash is an unsalted SHA-256 of the full text, so the code stays guessable from it.
                body = OtpMask.apply(sms.body),
                reason = reason.name,
                date = sms.date,
                looksFinancial = looksFinancial,
            ),
        )
        return Outcome.REJECTED
    }

    /**
     * Masks the digits of OTP-like rejections stored before Lekhya masked them on arrival ([OtpMask]). Runs at
     * launch; transactions are never touched. Returns how many it masked.
     */
    suspend fun maskStoredOtps(): Int = db.withTransaction {
        rejections.otpCandidates().count { rejection ->
            val masked = OtpMask.apply(rejection.body)
            (masked != rejection.body).also { if (it) rejections.setBody(rejection.id, masked) }
        }
    }

    /** The payments dated in [range], newest first, with the user's exclusions, categories and groups applied. */
    fun paymentsIn(range: MonthRange): Flow<List<Payment>> = resolved(transactions.paymentsInRange(range.start, range.end))

    /** The payments dated from [start] on, newest first, resolved: what the Transactions list has read so far. */
    fun paymentsSince(start: Long): Flow<List<Payment>> = resolved(transactions.paymentsInRange(start, Long.MAX_VALUE))

    /** The date of the oldest stored payment; null when there is none. */
    fun oldestPaymentDate(): Flow<Long?> = transactions.oldestPaymentDate()

    /** Every stored payment, newest first, resolved: what the add-payments picker searches. */
    fun allPayments(): Flow<List<Payment>> = resolved(transactions.allFlow())

    /** [rows] (kept rows with their duplicates) as payments, following every change to the user's tables. */
    private fun resolved(rows: Flow<List<TransactionEntity>>): Flow<List<Payment>> =
        combine(rows, books()) { txns, books -> books.resolve(txns) }

    /**
     * The user's tables payments are resolved with, and every refund group's ledger (worked out from every payment of
     * those groups, wherever they are shown), as one snapshot. Refund groups from before version 10 are converted first.
     */
    private fun books(): Flow<Books> = flow {
        convertLegacySplits()
        emitAll(
            combine(
                combine(exclusions.all(), notes.all()) { choices, notes -> choices to notes },
                categoryBook(),
                groupBook(),
                moneyBackBook(),
                combine(settleBook(), transactions.paymentsInRefundGroups()) { settled, rows -> settled to rows },
            ) { (choices, notes), book, groupBook, moneyBack, (settled, refundRows) ->
                val byHash = choices.associateBy { it.smsHash }
                val refunds = RefundBook.of(groupBook.byId.values, PaymentResolver.resolve(refundRows, byHash, book, groupBook, moneyBack), moneyBack, settled)
                Books(byHash, book, groupBook, moneyBack, refunds, notes.associateBy { it.smsHash })
            },
        )
    }

    private class Books(
        val exclusions: Map<String, ExclusionEntity>,
        val categories: CategoryBook,
        val groups: GroupBook,
        val moneyBack: MoneyBackBook,
        val refunds: RefundBook,
        val notes: Map<String, TxnNoteEntity>,
    ) {
        fun resolve(rows: List<TransactionEntity>): List<Payment> = PaymentResolver.resolve(rows, exclusions, categories, groups, moneyBack, refunds, notes)
    }

    private fun categoryBook(): Flow<CategoryBook> = combine(categories.all(), categories.rules(), categories.choices()) { all, rules, choices ->
        CategoryBook(all, rules, choices.associateBy { it.smsHash })
    }

    private fun groupBook(): Flow<GroupBook> =
        combine(groups.all(), groups.members(), groups.refundMembers()) { all, members, refundMembers -> GroupBook(all, members, refundMembers) }

    /** Follows the money links and also every change to `transactions`, which decides whether each side is read. */
    private fun moneyBackBook(): Flow<MoneyBackBook> =
        combine(moneyLinks.rows(), moneyLinks.dismissals(), groups.all()) { rows, dismissals, all -> MoneyBackBook(rows, dismissals, all) }

    private fun settleBook(): Flow<SettleBook> = splits.settlements().map { SettleBook(it) }

    /** The user's account names, by [AccountKey.text]. */
    fun accountNames(): Flow<Map<String, String>> = accounts.names().map { names -> names.associate { it.accountKey to it.name } }

    /** Every account seen in a stored payment, with the user's names, the most recently used first. */
    fun accountUses(): Flow<List<AccountUse>> = combine(allPayments(), accountNames()) { payments, names -> AccountUses.of(payments, names) }

    /** What [nameAccount] replaced, so it can be put back. */
    data class AccountNameUndo(val accountKey: String, val previous: AccountNameEntity?)

    /** Names account [key] (an [AccountKey.text]); a blank [name] forgets the name, so Lekhya's label shows again. */
    suspend fun nameAccount(key: String, name: String?): AccountNameUndo = db.withTransaction {
        val previous = accounts.name(key)
        val trimmed = name?.let { TextLimits.clip(it, TextLimits.CATEGORY_NAME) }?.takeIf { it.isNotEmpty() }
        if (trimmed == null) accounts.deleteName(key) else accounts.putName(AccountNameEntity(key, trimmed, clock()))
        AccountNameUndo(key, previous)
    }

    suspend fun undo(undo: AccountNameUndo) = db.withTransaction {
        undo.previous?.let { accounts.putName(it) } ?: accounts.deleteName(undo.accountKey)
    }

    /**
     * The recurring payments among every stored payment, following every change to them and to the user's calls.
     * [today] is read again on each change, so a series ends on time.
     */
    fun recurring(today: () -> LocalDate = { LocalDate.now(zone) }): Flow<RecurringOverview> =
        combine(allPayments(), recurring.choices()) { payments, choices ->
            RecurringDetector.detect(payments, choices.associateBy { it.payeeKey }, today(), zone)
        }

    /** What [setRecurring] replaced, so it can be put back. */
    data class RecurringUndo(val payeeKey: String, val previous: RecurringChoiceEntity?)

    /** The user's call on debits to [payeeKey]: recurring or not; null hands it back to Lekhya. */
    suspend fun setRecurring(payeeKey: String, mode: RecurringMode?): RecurringUndo = db.withTransaction {
        val previous = recurring.choice(payeeKey)
        if (mode == null) recurring.delete(payeeKey) else recurring.put(RecurringChoiceEntity(payeeKey, mode.name, clock()))
        RecurringUndo(payeeKey, previous)
    }

    suspend fun undo(undo: RecurringUndo) = db.withTransaction {
        undo.previous?.let { recurring.put(it) } ?: recurring.delete(undo.payeeKey)
    }

    /** Every group with its totals and, for a refund group, its ledger, the one with the latest payment first. */
    fun groupSummaries(): Flow<List<GroupSummary>> = combine(
        groups.all(),
        transactions.paymentsInAnyGroup(),
        groups.unreadMembers(),
        books(),
    ) { all, rows, unread, books ->
        GroupStats.summaries(all, books.resolve(rows), unread.associate { it.groupId to it.messages }, books.refunds)
    }

    /** Group [id]'s page, following every change; null once the group is gone. */
    fun groupDetail(id: Long): Flow<GroupDetail?> = combine(
        groups.all(),
        transactions.paymentsInGroup(id),
        groups.unreadMembers(),
        books(),
    ) { all, rows, unread, books ->
        all.firstOrNull { it.id == id }?.let { group ->
            GroupStats.detail(group, books.resolve(rows), unread.firstOrNull { it.groupId == id }?.messages ?: 0, books.refunds)
        }
    }

    /**
     * The categories in use (a subcategory of an archived parent is not), the most recently chosen or taught first, then
     * in their own order. A top-level category counts as used when one of its subcategories was.
     */
    fun categoryOptions(): Flow<List<CategoryEntity>> =
        combine(categories.all(), categories.rules(), categories.choices()) { all, rules, choices ->
            val book = CategoryBook(all, emptyList(), emptyMap())
            val lastUsed = (rules.map { it.categoryId to it.updatedAt } + choices.map { it.categoryId to it.updatedAt })
                .flatMap { (id, time) -> listOfNotNull(id to time, book.byId[id]?.parentId?.let { it to time }) }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, times) -> times.max() }
            all.filter(book::inUse).sortedWith(compareByDescending<CategoryEntity> { lastUsed[it.id] ?: Long.MIN_VALUE }.thenBy { it.sortOrder })
        }

    /**
     * A new category of [kind] in [color] (ARGB), or the one in use with that name beside it already (ignoring case).
     * With a [parentId] it is a subcategory, and takes the parent's kind; a parent that is itself a subcategory, or is
     * missing, makes it top-level instead.
     */
    suspend fun createCategory(
        name: String,
        emoji: String?,
        kind: CategoryKind,
        color: Int,
        excludes: Boolean = false,
        parentId: Long? = null,
    ): CategoryEntity = db.withTransaction {
        val trimmed = cleanName(name)
        val parent = parentId?.let { categories.byId(it) }?.takeIf { it.parentId == null }
        categories.inUseNamed(trimmed, parent?.id)?.let { return@withTransaction it }
        val category = CategoryEntity(
            name = trimmed,
            emoji = cleanEmoji(emoji),
            color = color,
            kind = parent?.kind ?: kind.name,
            excludes = excludes,
            sortOrder = categories.maxSortOrder() + 1,
            createdAt = clock(),
            parentId = parent?.id,
        )
        category.copy(id = categories.insert(category))
    }

    /** The result of saving or restoring a category: [taken] is the category in use that already has its name. */
    sealed interface CategorySave {
        data object Saved : CategorySave

        data class NameTaken(val taken: CategoryEntity) : CategorySave

        /** The category is gone, or the edit was empty (no name). */
        data object Invalid : CategorySave

        /** The parent picked cannot hold it: the category has subcategories of its own, or the parent is a subcategory. */
        data object CannotNest : CategorySave
    }

    /**
     * Saves the user's edit of category [id]: its name, emoji, colour, kind, whether its payments count in the totals,
     * and its parent ([parentId] null for top-level). A name another category in use beside it has (ignoring case) is
     * refused, and so is a parent that would make two levels. A subcategory takes its parent's kind, and a parent's new
     * kind passes to its subcategories. Built-in categories are editable like the user's own; their seed key stays, so
     * guesses still find them.
     */
    suspend fun updateCategory(
        id: Long,
        name: String,
        emoji: String?,
        color: Int,
        kind: CategoryKind,
        excludes: Boolean,
        parentId: Long? = null,
    ): CategorySave = db.withTransaction {
        val category = categories.byId(id) ?: return@withTransaction CategorySave.Invalid
        val trimmed = cleanName(name).ifEmpty { return@withTransaction CategorySave.Invalid }
        val parent = parentId?.let { categories.byId(it) ?: return@withTransaction CategorySave.Invalid }
        if (parent != null && (parent.id == id || parent.parentId != null || categories.children(id).isNotEmpty())) {
            return@withTransaction CategorySave.CannotNest
        }
        val edited = category.copy(
            name = trimmed,
            emoji = cleanEmoji(emoji),
            color = color,
            kind = parent?.kind ?: kind.name,
            excludes = excludes,
            parentId = parent?.id,
        )
        categories.save(edited)?.let { return@withTransaction CategorySave.NameTaken(it) }
        if (parent == null) categories.setChildrenKind(id, edited.kind)
        CategorySave.Saved
    }

    /**
     * Archives category [id], the default way to remove one: it leaves the picker, its rules and Lekhya's guesses
     * for it stop, and payments the user put in it keep it (shown as archived). Nothing is deleted, so [restoreCategory]
     * puts it back as it was.
     */
    suspend fun archiveCategory(id: Long): Boolean = db.withTransaction {
        val category = categories.byId(id)?.takeUnless { it.archived } ?: return@withTransaction false
        categories.update(category.copy(archived = true))
        true
    }

    /** Puts an archived category back in use, unless a category in use has taken its name meanwhile. */
    suspend fun restoreCategory(id: Long): CategorySave = db.withTransaction {
        val category = categories.byId(id) ?: return@withTransaction CategorySave.Invalid
        if (!category.archived) return@withTransaction CategorySave.Saved
        categories.save(category.copy(archived = false))?.let { CategorySave.NameTaken(it) } ?: CategorySave.Saved
    }

    /** Merges category [from] into [into] (see [CategoryDao.merge]); null when nothing was merged. */
    suspend fun mergeCategory(from: Long, into: Long): Moved? = categories.merge(from, into, clock())

    /** Deletes a rule; its payments fall back to Lekhya's guesses. Returns the rule, for [restoreRule]. */
    suspend fun deleteRule(id: Long): CategoryRuleEntity? = db.withTransaction {
        categories.ruleList().firstOrNull { it.id == id }?.also { categories.deleteRule(it.id) }
    }

    /** Puts a deleted rule back in its slot, unless a newer rule has taken the slot meanwhile. */
    suspend fun restoreRule(rule: CategoryRuleEntity) = db.withTransaction {
        if (categories.rule(rule.txnType, rule.payeeKey, rule.amountPaise) == null) categories.putRule(rule)
    }

    /** What [assignPayee] did: the rule it wrote, how many payments it now categorizes, and how to undo it. */
    data class PayeeAssigned(val rule: CategoryRuleEntity, val payments: Int, val undo: CategoryUndo)

    /**
     * Puts every payment of [type] to or from [payeeKey] in [categoryId], past and future, by writing the payee's
     * rule for any amount, as "All payments to …" does: an explicit choice, so a shared payment gateway gets one
     * too. A rule for one amount that points at a category no longer in use is dropped, since it would otherwise
     * still claim those payments for nothing. Payments the user categorized by hand keep their category.
     */
    suspend fun assignPayee(type: String, payeeKey: String, categoryId: Long): PayeeAssigned? = db.withTransaction {
        val book = book()
        if (book.byId[categoryId]?.let(book::inUse) != true) return@withTransaction null
        val now = clock()
        val slots = mutableListOf<RuleSlot>()
        val rule = putRule(type, payeeKey, CategoryRuleEntity.ANY_AMOUNT, categoryId, now, slots)
        book.rulesFor(type, payeeKey)
            .filter { it.amountPaise != CategoryRuleEntity.ANY_AMOUNT && book.byId[it.categoryId]?.let(book::inUse) != true }
            .forEach { stale ->
                slots += RuleSlot(type, payeeKey, stale.amountPaise, stale)
                categories.deleteRule(stale.id)
            }
        val covered = paymentsWithPayee(type, payeeKey).count { it.category?.rule?.id == rule.id }
        PayeeAssigned(rule, covered, CategoryUndo(emptyMap(), slots))
    }

    /**
     * Every stored payment, resolved, with the category tables it was resolved against: what the Categories,
     * rules and uncategorized payees screens are worked out from. It follows every change to any of them.
     */
    fun categoryOverview(): Flow<CategoryOverview> = combine(
        transactions.allFlow(),
        exclusions.all(),
        categories.all(),
        categories.rules(),
        categories.choices(),
    ) { rows, choices, all, rules, categoryChoices ->
        val book = CategoryBook(all, rules, categoryChoices.associateBy { it.smsHash })
        CategoryOverview(all, rules, PaymentResolver.resolve(rows, choices.associateBy { it.smsHash }, book))
    }

    /**
     * Puts the payment [smsHash] belongs to in [categoryId], written to every message of it. With [RuleScope.AUTO]
     * Lekhya learns: a payee with no rule (and not a shared gateway) gets one for any amount, silently; a payee
     * whose rule points elsewhere makes this return [CategoryResult.Ask] and change nothing. A rule never
     * changes a payment the user categorized by hand.
     */
    suspend fun chooseCategory(smsHash: String, categoryId: Long, scope: RuleScope = RuleScope.AUTO): CategoryResult? = db.withTransaction {
        val (kept, duplicates) = cluster(smsHash) ?: return@withTransaction null
        val book = book()
        val category = book.byId[categoryId] ?: return@withTransaction null
        val payment = PaymentResolver.payment(kept, duplicates, emptyMap(), book)
        val payeeKey = payment.payeeKey
        val type = kept.type
        val amount = kept.amountPaise
        val shared = SharedPayees.isShared(payeeKey)
        // The rule this payment follows now; one pointing at an archived category no longer applies.
        val current = payeeKey?.let { key ->
            listOf(amount, CategoryRuleEntity.ANY_AMOUNT).firstNotNullOfOrNull { a ->
                book.rule(type, key, a)?.takeIf { rule -> book.byId[rule.categoryId]?.let(book::inUse) == true }
            }
        }
        val effective = when {
            payeeKey == null -> RuleScope.ONLY_THIS
            scope != RuleScope.AUTO -> scope
            current == null && !shared -> RuleScope.ALL
            current == null || current.categoryId == categoryId -> RuleScope.ONLY_THIS
            else -> {
                val toPayee = paymentsWithPayee(type, payeeKey)
                return@withTransaction CategoryResult.Ask(
                    CategoryConflict(
                        payeeKey = payeeKey,
                        current = book.byId.getValue(current.categoryId),
                        chosen = category,
                        payments = toPayee.size,
                        amountPaise = amount,
                        paymentsOfAmount = toPayee.count { it.txn.amountPaise == amount },
                    ),
                )
            }
        }

        val now = clock()
        val previousChoices = payment.hashes.associateWith { categories.choice(it) }
        categories.upsertChoices(payment.hashes.map { CategoryChoiceEntity(smsHash = it, categoryId = categoryId, updatedAt = now) })
        val slots = mutableListOf<RuleSlot>()
        val rule = when (effective) {
            RuleScope.ALL -> putRule(type, payeeKey!!, CategoryRuleEntity.ANY_AMOUNT, categoryId, now, slots).also {
                // A rule for this exact amount would still beat the new one for these payments.
                if (amount != CategoryRuleEntity.ANY_AMOUNT) {
                    categories.rule(type, payeeKey, amount)?.let { exact ->
                        slots += RuleSlot(type, payeeKey, amount, exact)
                        categories.deleteRule(exact.id)
                    }
                }
            }
            RuleScope.THIS_AMOUNT -> putRule(type, payeeKey!!, amount, categoryId, now, slots)
            else -> null
        }
        CategoryResult.Applied(
            category = category,
            undo = CategoryUndo(previousChoices, slots),
            rule = rule,
            learned = scope == RuleScope.AUTO && rule != null,
            others = rule?.let { r -> paymentsWithPayee(type, r.payeeKey).count { it.txn.id != kept.id && it.category?.rule?.id == r.id } } ?: 0,
            payeeKey = payeeKey,
            canApplyToAll = scope == RuleScope.AUTO && rule == null && shared && current == null,
        )
    }

    /** Writes [categoryId] into the (type, payee, amount) slot, remembering what was there in [slots]. */
    private suspend fun putRule(
        type: String,
        payeeKey: String,
        amountPaise: Long,
        categoryId: Long,
        now: Long,
        slots: MutableList<RuleSlot>,
    ): CategoryRuleEntity {
        val previous = categories.rule(type, payeeKey, amountPaise)
        slots += RuleSlot(type, payeeKey, amountPaise, previous)
        val rule = previous?.copy(categoryId = categoryId, updatedAt = now)
            ?: CategoryRuleEntity(txnType = type, payeeKey = payeeKey, amountPaise = amountPaise, categoryId = categoryId, createdAt = now, updatedAt = now)
        return rule.copy(id = categories.putRule(rule))
    }

    /** Puts back the rules a category choice changed, keeping the choice itself ("Only this one"). */
    suspend fun undoRules(undo: CategoryUndo) = db.withTransaction { restoreRules(undo) }

    /** Puts back everything a category choice changed. */
    suspend fun undo(undo: CategoryUndo) = db.withTransaction {
        restoreRules(undo)
        undo.choices.forEach { (hash, previous) ->
            if (previous == null) categories.deleteChoice(hash) else categories.upsertChoices(listOf(previous))
        }
    }

    private suspend fun restoreRules(undo: CategoryUndo) {
        // Latest first, so a slot touched twice ends up as it was before the first touch.
        undo.rules.asReversed().forEach { slot ->
            categories.deleteRule(slot.type, slot.payeeKey, slot.amountPaise)
            slot.previous?.let { categories.putRule(it) }
        }
    }

    /** The payments of [type] whose payee is [payeeKey], resolved. */
    private suspend fun paymentsWithPayee(type: String, payeeKey: String): List<Payment> {
        val book = book()
        return PaymentResolver.resolve(transactions.paymentsWithPayee(type, payeeKey), emptyMap(), book)
            .filter { it.payeeKey == payeeKey }
    }

    private suspend fun book() = CategoryBook(categories.list(), categories.ruleList(), categories.choiceList().associateBy { it.smsHash })

    /**
     * The payment the message with [smsHash] belongs to, whether it is the kept message or merged into it, as it counts
     * now (its refund group's ledger applied).
     */
    suspend fun payment(smsHash: String): Payment? {
        convertLegacySplits()
        return db.withTransaction {
            cluster(smsHash)?.let { (kept, duplicates) ->
                val moneyBack = moneyBackBookNow()
                resolve(kept, duplicates, moneyBack, refundBookNow(groupBookNow(), moneyBack))
            }
        }
    }

    /**
     * Counts the payment the message with [smsHash] belongs to in the totals, or leaves it out. The choice is
     * written to every message of the payment, so it holds if a later parser splits them. Counting a card bill
     * payment overrides the parser. Returns what [undo] needs to put the previous choices back.
     */
    suspend fun setCounted(smsHash: String, counted: Boolean): ExclusionUndo? = setCounted(listOf(smsHash), counted)

    /**
     * [setCounted] for several payments at once (multi-select), each picked by any of its messages' hashes, in one
     * database transaction. Null when none of them is stored.
     */
    suspend fun setCounted(smsHashes: Collection<String>, counted: Boolean): ExclusionUndo? = db.withTransaction {
        val hashes = clusterHashes(smsHashes).ifEmpty { return@withTransaction null }
        val undo = ExclusionUndo(hashes.associateWith { exclusions.byHash(it) })
        val mode = if (counted) ExclusionMode.INCLUDE else ExclusionMode.EXCLUDE
        val now = clock()
        exclusions.upsert(hashes.map { ExclusionEntity(smsHash = it, mode = mode.name, updatedAt = now) })
        undo
    }

    suspend fun undo(undo: ExclusionUndo) = db.withTransaction {
        undo.previous.forEach { (hash, previous) -> if (previous == null) exclusions.delete(hash) }
        exclusions.upsert(undo.previous.values.filterNotNull())
    }

    /**
     * For a debit, a counted credit of the same amount with the same reference number: the other side of a
     * transfer between the owner's own accounts, which duplicate rule 2 deliberately does not merge. The
     * closest in time if there are several. A credit linked as money back (a reversal linked as a refund) is not
     * income any more, so it is not offered.
     */
    suspend fun transferPairFor(smsHash: String): Payment? = db.withTransaction {
        val (kept, duplicates) = cluster(smsHash) ?: return@withTransaction null
        if (kept.type != "DEBIT") return@withTransaction null
        val refs = (listOf(kept) + duplicates).mapNotNull { SmsParser.normalizeRef(it.refNo) }.toSet()
        if (refs.isEmpty()) return@withTransaction null
        transactions.creditsWithRef(kept.amountPaise)
            .filter { SmsParser.normalizeRef(it.refNo) in refs }
            .sortedBy { abs(it.date - kept.date) }
            .map { resolve(it, transactions.duplicatesOf(it.id)) }
            .firstOrNull { it.countedPaise > 0 }
    }

    /** The kept row and the duplicates of the payment [smsHash] belongs to. */
    private suspend fun cluster(smsHash: String): Pair<TransactionEntity, List<TransactionEntity>>? {
        val row = transactions.byHash(smsHash) ?: return null
        val kept = row.duplicateOf?.let { transactions.byId(it) } ?: row
        return kept to transactions.duplicatesOf(kept.id)
    }

    /** The payments [smsHashes] belong to, each once (two hashes can be messages of one payment), in order. */
    private suspend fun clusters(smsHashes: Collection<String>): List<Pair<TransactionEntity, List<TransactionEntity>>> {
        val seen = mutableSetOf<Long>()
        return smsHashes.mapNotNull { cluster(it) }.filter { seen.add(it.first.id) }
    }

    /** Every message hash of the payments [smsHashes] belong to, kept ones first per payment. */
    private suspend fun clusterHashes(smsHashes: Collection<String>): List<String> =
        clusters(smsHashes).flatMap { (kept, duplicates) -> listOf(kept.smsHash) + duplicates.map { it.smsHash } }

    /**
     * The payment [kept] stands for, as it is now. Without [refunds] its refund group's ledger is left out: each link then
     * holds what was linked, which is what is left to link on a credit or to refund on a purchase.
     */
    private suspend fun resolve(
        kept: TransactionEntity,
        duplicates: List<TransactionEntity>,
        moneyBack: MoneyBackBook? = null,
        refunds: RefundBook = RefundBook.EMPTY,
    ): Payment {
        val messages = listOf(kept) + duplicates
        val choices = messages.mapNotNull { exclusions.byHash(it.smsHash) }
        val written = messages.mapNotNull { notes.byHash(it.smsHash) }
        return PaymentResolver.payment(
            kept,
            duplicates,
            choices.associateBy { it.smsHash },
            book(),
            groupBookNow(),
            moneyBack ?: moneyBackBookNow(),
            refunds,
            notes = written.associateBy { it.smsHash },
        )
    }

    private suspend fun groupBookNow() = GroupBook(groups.list(), groups.memberList(), groups.refundMemberList())

    private suspend fun moneyBackBookNow() = MoneyBackBook(moneyLinks.rowList(), moneyLinks.dismissalList(), groups.list())

    private suspend fun settleBookNow() = SettleBook(splits.settlementList())

    /** Every refund group's ledger as it is now. */
    private suspend fun refundBookNow(groupBook: GroupBook? = null, moneyBack: MoneyBackBook? = null): RefundBook {
        val groupsNow = groupBook ?: groupBookNow()
        val linksNow = moneyBack ?: moneyBackBookNow()
        val members = PaymentResolver.resolve(transactions.paymentsInRefundGroupList(), exclusions.list().associateBy { it.smsHash }, book(), groupsNow, linksNow)
        return RefundBook.of(groupsNow.byId.values, members, linksNow, settleBookNow())
    }

    /**
     * Puts each of the payments [smsHashes] belong to in [categoryId], written to every message of each, as "Only
     * this payment" does: several payees at once teach no rule. Null when none of them is stored or the category
     * is gone.
     */
    suspend fun setCategory(smsHashes: Collection<String>, categoryId: Long): CategoryResult.Applied? = db.withTransaction {
        val category = categories.byId(categoryId) ?: return@withTransaction null
        val hashes = clusterHashes(smsHashes).ifEmpty { return@withTransaction null }
        val previous = hashes.associateWith { categories.choice(it) }
        val now = clock()
        categories.upsertChoices(hashes.map { CategoryChoiceEntity(smsHash = it, categoryId = categoryId, updatedAt = now) })
        CategoryResult.Applied(category, CategoryUndo(previous, emptyList()))
    }

    /** What [setDescription] changed: the previous description on each message of the payment, null where there was none. */
    data class DescriptionUndo(val previous: Map<String, TxnNoteEntity?>)

    /**
     * Describes the payment [smsHash] belongs to with [text], written to every message of it like a category, so it
     * survives re-parses, merges and rescans. It is stored trimmed, with runs of whitespace made one space and cut to
     * [TextLimits.TEXT] chars; a blank one removes the description. Null when the payment is not stored.
     */
    suspend fun setDescription(smsHash: String, text: String?): DescriptionUndo? = db.withTransaction {
        val hashes = clusterHashes(listOf(smsHash)).ifEmpty { return@withTransaction null }
        val undo = DescriptionUndo(hashes.associateWith { notes.byHash(it) })
        val clean = text?.let { TextLimits.clip(it, TextLimits.TEXT) }.orEmpty()
        if (clean.isEmpty()) {
            hashes.forEach { notes.delete(it) }
        } else {
            val now = clock()
            notes.upsert(hashes.map { TxnNoteEntity(smsHash = it, note = clean, updatedAt = now) })
        }
        undo
    }

    suspend fun undo(undo: DescriptionUndo) = db.withTransaction {
        undo.previous.forEach { (hash, previous) -> if (previous == null) notes.delete(hash) }
        notes.upsert(undo.previous.values.filterNotNull())
    }

    /** Which group payments go to: one that exists, or a new one made with [New.name]. */
    sealed interface GroupTarget {
        data class Existing(val id: Long) : GroupTarget

        data class New(val name: String) : GroupTarget
    }

    /** What to do with payments that are already in another group: ask first, move them, or leave them there. */
    enum class GroupMove { ASK, MOVE, KEEP }

    /**
     * What group writes changed, so they can be put back: the previous membership of each message (null where it
     * was in no group), and the group made for the change, if one was.
     */
    data class GroupUndo(
        val previous: Map<String, GroupMemberEntity?>,
        val createdGroupId: Long? = null,
        /** [previous] are refund-group memberships. */
        val refund: Boolean = false,
    )

    sealed interface GroupResult {
        /** [added] payments are now in [group], [moved] of them from another group; [kept] stayed in theirs. */
        data class Added(val group: GroupEntity, val added: Int, val moved: Int, val kept: Int, val undo: GroupUndo, val blocked: Int = 0) : GroupResult

        /** Some payments are in another group: ask whether to move them. Nothing is saved yet. */
        data class Ask(val conflict: GroupConflict) : GroupResult

        /** Every credit asked for still has a version 10 link to a refund group: remove the link before adding it. Nothing is saved. */
        data class Blocked(val credits: Int) : GroupResult
    }

    /**
     * Adding [payments] payments to [target] (a group's name) would take [elsewhere] of them out of other groups:
     * [from] says which, and how many from each.
     */
    data class GroupConflict(val target: String, val payments: Int, val elsewhere: Int, val from: List<Pair<GroupEntity, Int>>)

    /** A new, empty group of [kind] named [name] (trimmed); a blank name makes none. */
    suspend fun createGroup(name: String, kind: GroupKind = GroupKind.GROUP): GroupEntity? =
        db.withTransaction { newGroup(name, kind) }

    private suspend fun newGroup(name: String, kind: GroupKind = GroupKind.GROUP): GroupEntity? {
        val trimmed = GroupNames.clean(name).ifEmpty { return null }
        val group = if (kind == GroupKind.REFUND) {
            GroupEntity(name = trimmed, createdAt = clock(), kind = kind.name, splitMode = RefundSplit.SIMPLE.name)
        } else {
            GroupEntity(name = trimmed, createdAt = clock(), kind = kind.name)
        }
        return group.copy(id = groups.insert(group))
    }

    /** The membership of message [hash] in a group, or with [refund] in a refund group. */
    private suspend fun memberOf(refund: Boolean, hash: String): GroupMemberEntity? =
        if (refund) groups.refundMemberOf(hash) else groups.memberOf(hash)

    private suspend fun putMembers(refund: Boolean, rows: List<GroupMemberEntity>) =
        if (refund) groups.putRefundMembers(rows) else groups.putMembers(rows)

    private suspend fun deleteMember(refund: Boolean, hash: String) =
        if (refund) groups.deleteRefundMember(hash) else groups.deleteMember(hash)

    /** Renames group [id]; false when it is gone or the name is blank. */
    suspend fun renameGroup(id: Long, name: String): Boolean {
        val trimmed = GroupNames.clean(name).ifEmpty { return false }
        return groups.rename(id, trimmed) > 0
    }

    /** Everything [deleteGroup] removed, so [undo] can put the group back as it was. */
    data class GroupDeleted(
        val group: GroupEntity,
        val members: List<GroupMemberEntity>,
        val refundMembers: List<GroupMemberEntity>,
        val people: List<GroupPersonEntity>,
        val splits: List<SplitEntity>,
        val parts: List<SplitPartEntity>,
        val repayments: List<MoneyLinkEntity>,
        val settlements: List<SettleEntity>,
    )

    /**
     * Deletes group [id] with its people, the money linked to it and the money added by hand (see [GroupDao.delete]),
     * and version 7's splits made in it. Its payments stay and count in full again, and the credits linked to it count in
     * Received again. Null when it is gone already.
     */
    suspend fun deleteGroup(id: Long): GroupDeleted? = db.withTransaction {
        val group = groups.byId(id) ?: return@withTransaction null
        val deleted = GroupDeleted(
            group = group,
            members = groups.membersOf(id),
            refundMembers = groups.refundMembersOf(id),
            people = splits.peopleOf(id),
            splits = splits.splitsOf(id),
            parts = splits.partsInGroup(id),
            repayments = moneyLinks.repaymentsOf(id),
            settlements = splits.settlementsOf(id),
        )
        groups.delete(id)
        deleted
    }

    /** Puts back a group [deleteGroup] removed, with everything in it. A payment added to another group since moves back. */
    suspend fun undo(deleted: GroupDeleted) = db.withTransaction {
        groups.restore(deleted.group)
        groups.putMembers(deleted.members)
        groups.putRefundMembers(deleted.refundMembers)
        splits.putGroupPeople(deleted.people)
        splits.upsertSplits(deleted.splits)
        splits.putParts(deleted.parts)
        moneyLinks.restore(deleted.repayments)
        splits.restoreSettlements(deleted.settlements)
    }

    /**
     * Puts the payments [smsHashes] belong to in [target], a group of [kind], written to every message of each, so the
     * membership survives re-parses, merges and splits. A payment is in at most one group and one refund group: with
     * [GroupMove.ASK], payments in another group of that kind make this return [GroupResult.Ask] and change nothing (no
     * group is made either); [GroupMove.MOVE] moves them, [GroupMove.KEEP] leaves them where they are. One database
     * transaction. Null when none of the payments is stored, the group is gone or of the other kind, or a new group's
     * name is blank.
     */
    suspend fun addToGroup(
        smsHashes: Collection<String>,
        target: GroupTarget,
        move: GroupMove = GroupMove.ASK,
        kind: GroupKind = GroupKind.GROUP,
    ): GroupResult? =
        db.withTransaction {
            if (target is GroupTarget.New && GroupNames.clean(target.name).isEmpty()) return@withTransaction null
            val found = clusters(smsHashes).ifEmpty { return@withTransaction null }
            val book = groupBookNow()
            val refund = kind == GroupKind.REFUND
            val existing = (target as? GroupTarget.Existing)?.let { book.byId[it.id]?.takeIf { g -> g.refund == refund } ?: return@withTransaction null }
            fun groupOf(hashes: List<String>) = if (refund) book.refundGroupOf(hashes) else book.groupOf(hashes)
            // A credit added to a refund group counts there by itself: one still linked there by version 10's link would count twice.
            val linked = if (refund) found.filter { (kept, _) -> kept.type == "CREDIT" && moneyLinks.repaymentsFrom(clusterHashes(listOf(kept.smsHash))).isNotEmpty() } else emptyList()
            if (linked.isNotEmpty() && linked.size == found.size) return@withTransaction GroupResult.Blocked(linked.size)
            val hashesOf = (found - linked.toSet()).map { (kept, duplicates) -> listOf(kept.smsHash) + duplicates.map { it.smsHash } }
            val elsewhere = hashesOf.filter { hashes -> groupOf(hashes)?.let { it.id != existing?.id } == true }
            if (elsewhere.isNotEmpty() && move == GroupMove.ASK) {
                val from = elsewhere.groupingBy { groupOf(it)!! }.eachCount().toList().sortedByDescending { it.second }
                val name = existing?.name ?: GroupNames.clean((target as GroupTarget.New).name)
                return@withTransaction GroupResult.Ask(GroupConflict(name, found.size, elsewhere.size, from))
            }
            val adding = if (move == GroupMove.KEEP) hashesOf - elsewhere.toSet() else hashesOf
            val group = existing ?: (target as GroupTarget.New).let { newGroup(it.name, kind) } ?: return@withTransaction null
            val hashes = adding.flatten()
            val previous = hashes.associateWith { memberOf(refund, it) }
            val now = clock()
            putMembers(refund, hashes.map { GroupMemberEntity(groupId = group.id, smsHash = it, addedAt = now) })
            GroupResult.Added(
                group = group,
                added = adding.size,
                moved = if (move == GroupMove.MOVE) elsewhere.size else 0,
                kept = hashesOf.size - adding.size,
                blocked = linked.size,
                undo = GroupUndo(previous, createdGroupId = group.id.takeIf { existing == null }, refund),
            )
        }

    /**
     * Takes the payments [smsHashes] belong to out of their group of [kind]: every message of each leaves whatever
     * group of that kind it is in, so no older membership of a merged message shows up instead. Null when none of them
     * is stored.
     */
    suspend fun removeFromGroup(smsHashes: Collection<String>, kind: GroupKind = GroupKind.GROUP): GroupUndo? = db.withTransaction {
        val refund = kind == GroupKind.REFUND
        val hashes = clusterHashes(smsHashes).ifEmpty { return@withTransaction null }
        val previous = hashes.associateWith { memberOf(refund, it) }
        hashes.forEach { deleteMember(refund, it) }
        GroupUndo(previous, refund = refund)
    }

    /** Puts back what [addToGroup] or [removeFromGroup] changed; a group made for the change goes if it is left empty. */
    suspend fun undo(undo: GroupUndo) = db.withTransaction {
        undo.previous.keys.forEach { deleteMember(undo.refund, it) }
        putMembers(undo.refund, undo.previous.values.filterNotNull())
        undo.createdGroupId?.let { id -> if (groups.memberCount(id) == 0) groups.delete(id) }
    }

    /** What [refundOptions] found for a credit: the purchases it could refund, best first, and the one to suggest. */
    data class RefundOptions(val credit: Payment, val matches: List<RefundMatch>, val suggestion: RefundMatch?)

    /**
     * The purchases the credit [smsHash] belongs to could refund, from up to [PICKER_DAYS] before it, best first, and
     * the one Lekhya suggests, if any (see [MoneyBackMatcher]). Null when the message is not a stored credit.
     */
    suspend fun refundOptions(smsHash: String): RefundOptions? = db.withTransaction {
        val (kept, duplicates) = cluster(smsHash)?.takeIf { it.first.type == "CREDIT" } ?: return@withTransaction null
        val moneyBack = moneyBackBookNow()
        val credit = resolve(kept, duplicates, moneyBack)
        val purchases = PaymentResolver.resolve(
            transactions.debitsBetween(kept.date - PICKER_DAYS * DAY, kept.date),
            exclusions.list().associateBy { it.smsHash },
            book(),
            groupBookNow(),
            moneyBack,
        )
        val matches = MoneyBackMatcher.refundMatches(credit, purchases)
        RefundOptions(credit, matches, MoneyBackMatcher.suggestion(credit, matches) { moneyBack.dismissed(credit.hashes, it.hashes) })
    }

    /** Why a link was refused. */
    enum class LinkRefusal {
        /** One of the payments is gone (a re-parse, say). */
        NOT_FOUND,

        /** Money back is a credit, and what it refunds is a debit. */
        WRONG_DIRECTION,

        /** The amount is not more than ₹0. */
        NO_AMOUNT,

        /** More than is left on the credit to link. */
        MORE_THAN_CREDIT,

        /** More than is left on the purchase to refund. */
        MORE_THAN_PURCHASE,

        /** More than is left on the payment returning money to a friend (its refunds and other returns take the rest). */
        MORE_THAN_PAYMENT,

    }

    /** What a money-link change did, so it can be put back: the links it added (by id) and the ones it removed. */
    data class MoneyLinkUndo(val added: List<Long> = emptyList(), val removed: List<MoneyLinkEntity> = emptyList())

    sealed interface LinkResult {
        /**
         * Linked; [purchase] is the payment refunded, as it was before the link.
         */
        data class Linked(
            val link: MoneyLinkEntity,
            val purchase: Payment,
            val undo: MoneyLinkUndo,
        ) : LinkResult

        /** Nothing was saved. [leftPaise] is what is left on the credit or the purchase, for the "more than" reasons. */
        data class Refused(val reason: LinkRefusal, val leftPaise: Long = 0) : LinkResult
    }

    /**
     * Links the credit [creditHash] belongs to as a refund of the purchase [purchaseHash] belongs to: [amountPaise] of it,
     * or with none, as much as fits, which is the whole credit unless less is left on either. The links on a credit
     * never add up to more than it, nor the refunds of a purchase to more than the purchase. The link is written once,
     * on the credit's kept message, pointing at the purchase's kept message.
     */
    suspend fun linkRefund(creditHash: String, purchaseHash: String, amountPaise: Long? = null): LinkResult = db.withTransaction {
        val moneyBack = moneyBackBookNow()
        val credit = cluster(creditHash)?.let { (kept, duplicates) -> resolve(kept, duplicates, moneyBack) }
        val purchase = cluster(purchaseHash)?.let { (kept, duplicates) -> resolve(kept, duplicates, moneyBack) }
        if (credit == null || purchase == null) return@withTransaction LinkResult.Refused(LinkRefusal.NOT_FOUND)
        if (credit.txn.type != "CREDIT" || purchase.txn.type != "DEBIT") return@withTransaction LinkResult.Refused(LinkRefusal.WRONG_DIRECTION)
        val creditLeft = credit.txn.amountPaise - credit.moneyBackPaise
        val purchaseLeft = purchase.txn.amountPaise - purchase.moneyBackPaise
        val amount = amountPaise ?: minOf(creditLeft, purchaseLeft)
        if (amount <= 0) return@withTransaction LinkResult.Refused(LinkRefusal.NO_AMOUNT)
        if (amount > creditLeft) return@withTransaction LinkResult.Refused(LinkRefusal.MORE_THAN_CREDIT, creditLeft)
        if (amount > purchaseLeft) return@withTransaction LinkResult.Refused(LinkRefusal.MORE_THAN_PURCHASE, purchaseLeft)
        val link = MoneyLinkEntity(
            smsHash = credit.txn.smsHash,
            kind = MoneyLinkKind.REFUND.name,
            targetHash = purchase.txn.smsHash,
            amountPaise = amount,
            createdAt = clock(),
        )
        val id = moneyLinks.insert(link)
        LinkResult.Linked(link.copy(id = id), purchase, MoneyLinkUndo(added = listOf(id)))
    }

    /** Removes the money links [ids]; null when none of them is stored. */
    suspend fun unlink(ids: Collection<Long>): MoneyLinkUndo? = db.withTransaction {
        val removed = ids.distinct().mapNotNull { moneyLinks.byId(it) }.ifEmpty { return@withTransaction null }
        removed.forEach { moneyLinks.delete(it.id) }
        MoneyLinkUndo(removed = removed)
    }

    /** Puts back what [linkRefund], [unlink] or [setLinkAmount] changed. */
    suspend fun undo(undo: MoneyLinkUndo) = db.withTransaction {
        undo.added.forEach { moneyLinks.delete(it) }
        moneyLinks.restore(undo.removed)
    }

    /** What a dismissal changed: the previous row in each (message, target) slot it wrote, null where there was none. */
    data class DismissUndo(val previous: List<Pair<LinkDismissalEntity, LinkDismissalEntity?>>)

    /**
     * Remembers that the credit [creditHash] belongs to is not a refund of the purchase [purchaseHash] belongs to,
     * or with no purchase, not a refund at all, so the suggestion does not come back. Written to every message of
     * the credit. Null when either is not stored.
     */
    suspend fun dismissRefund(creditHash: String, purchaseHash: String?): DismissUndo? = db.withTransaction {
        val (kept, duplicates) = cluster(creditHash) ?: return@withTransaction null
        val target = if (purchaseHash == null) {
            LinkDismissalEntity.ANY
        } else {
            LinkDismissalEntity.refund(cluster(purchaseHash)?.first?.smsHash ?: return@withTransaction null)
        }
        val now = clock()
        val rows = (listOf(kept) + duplicates).map { LinkDismissalEntity(smsHash = it.smsHash, target = target, createdAt = now) }
        val undo = DismissUndo(rows.map { it to moneyLinks.dismissal(it.smsHash, it.target) })
        moneyLinks.upsertDismissals(rows)
        undo
    }

    suspend fun undo(undo: DismissUndo) = db.withTransaction {
        undo.previous.forEach { (row, previous) -> if (previous == null) moneyLinks.deleteDismissal(row.smsHash, row.target) }
        moneyLinks.upsertDismissals(undo.previous.mapNotNull { it.second })
    }

    sealed interface ChangeResult {
        data class Changed(val undo: MoneyLinkUndo) : ChangeResult

        /** Nothing was saved. [leftPaise] is what is left on its credit, debit or purchase, for the "more than" reasons. */
        data class Refused(val reason: LinkRefusal, val leftPaise: Long = 0) : ChangeResult
    }

    /**
     * Changes the amount of money link [id] to [amountPaise]: less, to keep more of a credit in Received, or more. It fits
     * as a new link would: within what is left on its credit or debit besides its other links, and for a refund, on its
     * purchase too.
     */
    suspend fun setLinkAmount(id: Long, amountPaise: Long): ChangeResult = db.withTransaction {
        val link = moneyLinks.byId(id) ?: return@withTransaction ChangeResult.Refused(LinkRefusal.NOT_FOUND)
        if (amountPaise <= 0) return@withTransaction ChangeResult.Refused(LinkRefusal.NO_AMOUNT)
        val moneyBack = moneyBackBookNow()
        val own = cluster(link.smsHash)?.let { (kept, duplicates) -> resolve(kept, duplicates, moneyBack) }
            ?: return@withTransaction ChangeResult.Refused(LinkRefusal.NOT_FOUND)
        val counted = own.moneyBack.firstOrNull { it.link.id == id }?.paise ?: 0
        val left = own.txn.amountPaise - own.moneyBackPaise + counted
        if (amountPaise > left) {
            val reason = if (link.kind == MoneyLinkKind.RETURN.name) LinkRefusal.MORE_THAN_PAYMENT else LinkRefusal.MORE_THAN_CREDIT
            return@withTransaction ChangeResult.Refused(reason, left)
        }
        if (link.kind == MoneyLinkKind.REFUND.name) {
            val purchase = link.targetHash?.let { cluster(it) }?.let { (kept, duplicates) -> resolve(kept, duplicates, moneyBack) }
                ?: return@withTransaction ChangeResult.Refused(LinkRefusal.NOT_FOUND)
            val purchaseLeft = purchase.txn.amountPaise - purchase.moneyBackPaise + (purchase.moneyBack.firstOrNull { it.link.id == id }?.paise ?: 0)
            if (amountPaise > purchaseLeft) return@withTransaction ChangeResult.Refused(LinkRefusal.MORE_THAN_PURCHASE, purchaseLeft)
        }
        moneyLinks.restore(listOf(link.copy(amountPaise = amountPaise)))
        ChangeResult.Changed(MoneyLinkUndo(added = listOf(id), removed = listOf(link)))
    }

    /** What [setOwed] changed: the amount the group had before. */
    data class OwedUndo(val groupId: Long, val previousPaise: Long)

    /**
     * Sets what the others owe the user in refund group [groupId] to [owedPaise] ("Others owe me"); 0 or less clears it, so
     * all of what the payments cost is the user's. Null when the group is gone or is a plain group.
     */
    suspend fun setOwed(groupId: Long, owedPaise: Long): OwedUndo? = db.withTransaction {
        val group = groups.byId(groupId)?.takeIf { it.refund } ?: return@withTransaction null
        groups.setOwed(groupId, owedPaise.coerceAtLeast(0))
        OwedUndo(groupId, group.owedPaise)
    }

    suspend fun undo(undo: OwedUndo) = db.withTransaction { groups.setOwed(undo.groupId, undo.previousPaise) }

    /** What a change to the money added by hand did: the entry it added, or the one it deleted. */
    data class SettleUndo(val added: Long? = null, val removed: SettleEntity? = null)

    /**
     * Records [amountPaise] paid back to refund group [groupId] with no message to add (cash, say), on [date]. It counts as
     * money back, like a credit, and never touches Received. Null when the group is gone or the amount is not more than ₹0.
     */
    suspend fun addByHand(groupId: Long, amountPaise: Long, date: Long, note: String? = null): SettleUndo? = db.withTransaction {
        groups.byId(groupId)?.takeIf { it.refund } ?: return@withTransaction null
        if (amountPaise <= 0) return@withTransaction null
        val entry = SettleEntity(
            groupId = groupId,
            kind = SettleKind.CASH.name,
            amountPaise = amountPaise,
            date = date,
            note = note?.let { TextLimits.clip(it, TextLimits.TEXT) }?.takeIf { it.isNotEmpty() },
            createdAt = clock(),
        )
        SettleUndo(added = splits.insertSettlement(entry))
    }

    /**
     * Settles refund group [groupId]: what is pending there becomes the user's cost, so Spent rises in its payments'
     * months, and the group reads Settled. Money that arrives later takes it back first. Null when nothing is pending.
     */
    suspend fun settle(groupId: Long): SettleUndo? {
        convertLegacySplits()
        return db.withTransaction {
            val still = refundBookNow().ledgerOf(groupId)?.pendingPaise?.takeIf { it > 0 } ?: return@withTransaction null
            val now = clock()
            SettleUndo(added = splits.insertSettlement(SettleEntity(groupId = groupId, kind = SettleKind.FORGET.name, amountPaise = still, date = now, createdAt = now)))
        }
    }

    /** Deletes money added by hand, or a settle, [id]; null when it is gone. */
    suspend fun deleteSettlement(id: Long): SettleUndo? = db.withTransaction {
        splits.settlement(id)?.also { splits.deleteSettlement(id) }?.let { SettleUndo(removed = it) }
    }

    suspend fun undo(undo: SettleUndo) = db.withTransaction {
        undo.added?.let { splits.deleteSettlement(it) }
        undo.removed?.let { splits.restoreSettlements(listOf(it)) }
    }

    @Volatile private var converted = false
    private val converting = Mutex()

    /**
     * Brings every refund group up to date, once, before anything reads one: first the groups from before version 10 get
     * their split (see [LegacySplits.convert]), worked out from version 7's splits, then [convertSplitsToOwed].
     * Version 7's split rows are kept, unused. One database transaction; a group converted is never converted again.
     */
    suspend fun convertLegacySplits() {
        if (converted) return
        converting.withLock {
            if (converted) return
            db.withTransaction {
                convertVersion7Splits()
                convertSplitsToOwed()
            }
            converted = true
        }
    }

    private suspend fun convertVersion7Splits() {
        val legacy = groups.list().filter { it.refund && it.splitMode == null }
        if (legacy.isEmpty()) return
        val choices = exclusions.list().associateBy { it.smsHash }
        val groupBook = groupBookNow()
        val payments = PaymentResolver.resolve(transactions.paymentsInRefundGroupList(), choices, book(), groupBook, moneyBackBookNow())
        val heads = splits.splitList().associateBy { it.smsHash }
        val parts = splits.partList().groupBy { it.smsHash }
        val settlements = splits.settlementList().groupBy { it.groupId }
        val now = clock()
        for (group in legacy) {
            val debits = payments.filter { it.refundGroup?.id == group.id && it.counted && it.txn.type == "DEBIT" }
            val people = splits.peopleOf(group.id)
            val result = LegacySplits.convert(group, debits, heads, parts, people, settlements[group.id].orEmpty())
            splits.putGroupPeople(
                result.owed.map { (id, owed) ->
                    people.firstOrNull { it.personId == id }?.copy(owedPaise = owed) ?: GroupPersonEntity(groupId = group.id, personId = id, addedAt = now, owedPaise = owed)
                },
            )
            groups.setSplit(group.id, result.split.name, result.ways, result.owedPaise)
        }
    }

    /**
     * Turns each refund group with version 10's split into a simple one: what the others were to pay becomes the group's
     * "others owe me" amount ([LegacySplits.othersOwed]), and each link carrying a whole credit becomes that credit's
     * membership of the group, with the link removed. A link carrying part of a credit stays, counted as before. People,
     * their parts and tags are no longer read, and stay in their tables. What each group costs the user, what is pending
     * and what Spent holds do not change. A group already converted (or made since) is not touched, so it runs again safely.
     */
    private suspend fun convertSplitsToOwed() {
        val old = groups.list().filter { it.refund && it.splitMode in OLD_SPLITS }
        if (old.isEmpty()) return
        val payments = PaymentResolver.resolve(transactions.paymentsInRefundGroupList(), exclusions.list().associateBy { it.smsHash }, book(), groupBookNow(), moneyBackBookNow())
        val rows = moneyLinks.rowList().filter { it.link.kind == MoneyLinkKind.REPAYMENT.name }
        val now = clock()
        for (group in old) {
            val paid = payments.filter { it.refundGroup?.id == group.id && it.counted && it.txn.type == "DEBIT" }
                .sumOf { (it.txn.amountPaise - it.moneyBackPaise).coerceAtLeast(0) }
            val named = splits.peopleOf(group.id).sumOf { it.owedPaise.coerceAtLeast(0) }
            groups.setSplit(group.id, RefundSplit.SIMPLE.name, 0, LegacySplits.othersOwed(group, paid, named))
            for (row in rows.filter { it.link.groupId == group.id }) {
                val credit = row.credit ?: continue
                if (row.link.amountPaise < credit.amountPaise) continue
                val hashes = clusterHashes(listOf(row.link.smsHash))
                if (hashes.isEmpty() || hashes.any { groups.refundMemberOf(it) != null }) continue
                groups.putRefundMembers(hashes.map { GroupMemberEntity(groupId = group.id, smsHash = it, addedAt = now) })
                moneyLinks.delete(row.link.id)
            }
        }
    }

    fun duplicates(): Flow<List<TransactionEntity>> = transactions.duplicates()

    fun mergeTargets(): Flow<List<TransactionEntity>> = transactions.mergeTargets()

    fun rejections(): Flow<List<RejectionEntity>> = rejections.all()

    suspend fun byId(id: Long): TransactionEntity? = transactions.byId(id)

    /**
     * The transaction a notification about the message with [smsHash] should open: that message's row, or the
     * one it was merged into. The hash survives a re-parse, which gives every row a new id.
     */
    suspend fun forNotification(smsHash: String): TransactionEntity? {
        val txn = transactions.byHash(smsHash) ?: return null
        return txn.duplicateOf?.let { transactions.byId(it) } ?: txn
    }

    suspend fun exportCsv(zone: ZoneId): String {
        convertLegacySplits()
        val payments = db.withTransaction {
            val all = transactions.all()
            val choices = exclusions.list().associateBy { it.smsHash }
            val book = book()
            val groupBook = groupBookNow()
            val moneyBack = moneyBackBookNow()
            val refunds = refundBookNow(groupBook, moneyBack)
            all to PaymentResolver.resolve(all, choices, book, groupBook, moneyBack, refunds, notes.list().associateBy { it.smsHash })
        }
        val byId = payments.second.associateBy { it.txn.id }
        return CsvExport.write(payments.first, zone) { byId[it.id] }
    }

    companion object {
        private const val DAY = 86_400_000L

        /** The splits version 10 stored, which [convertSplitsToOwed] replaces. */
        private val OLD_SPLITS = listOf(RefundSplit.NONE, RefundSplit.EQUAL, RefundSplit.OWED).map { it.name }

        /** How far back the refund picker looks for the purchase. */
        const val PICKER_DAYS = 365L

        /** A category name as stored: trimmed, inner runs of whitespace made one space, at most [TextLimits.CATEGORY_NAME] chars. */
        private fun cleanName(name: String) = TextLimits.clip(name, TextLimits.CATEGORY_NAME)

        private fun cleanEmoji(emoji: String?) = emoji?.let { TextLimits.clip(it, TextLimits.EMOJI) }?.takeIf { it.isNotEmpty() }

        @Volatile private var instance: Repository? = null

        fun get(context: Context): Repository = instance ?: synchronized(this) {
            instance ?: Repository(AppDatabase.get(context)).also { instance = it }
        }
    }
}

private fun ParseResult.Txn.toEntity(sms: RawSms, hash: String) = TransactionEntity(
    smsId = sms.id,
    smsHash = hash,
    type = type.name,
    amountPaise = amountPaise,
    accountLast4 = accountLast4,
    merchant = merchant,
    refNo = refNo,
    bank = bank,
    date = date,
    sender = sms.sender,
    rawBody = sms.body,
    status = if (cardBillPayment) TxnStatus.EXCLUDED.name else TxnStatus.COUNTED.name,
    payeeKey = payeeKey,
    hint = hint?.name,
    payingBank = payingBank?.name,
)
