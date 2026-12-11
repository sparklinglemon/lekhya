package dev.sprklmn.lekhya.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Every member message of a group or a refund group (their ids never clash). */
private const val ALL_MEMBERS = "(SELECT group_id, sms_hash FROM group_members UNION ALL SELECT group_id, sms_hash FROM refund_members)"

/** See [TransactionDao.paymentsInRefundGroups]. */
private const val PAYMENTS_IN_REFUND_GROUPS = """
    SELECT * FROM transactions
    WHERE id IN (SELECT COALESCE(t.duplicate_of, t.id) FROM transactions t JOIN refund_members m ON m.sms_hash = t.sms_hash)
       OR duplicate_of IN (SELECT COALESCE(t.duplicate_of, t.id) FROM transactions t JOIN refund_members m ON m.sms_hash = t.sms_hash)
    ORDER BY date DESC, id DESC
"""

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(txn: TransactionEntity): Long

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun byId(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE sms_id = :smsId")
    suspend fun bySmsId(smsId: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE sms_hash = :hash")
    suspend fun byHash(hash: String): TransactionEntity?

    @Query("UPDATE transactions SET sms_id = :smsId WHERE id = :id")
    suspend fun setSmsId(id: Long, smsId: Long)

    /** Non-duplicate transactions that rule 2 or 3 could match (see [Dedup.resolve]). */
    @Query(
        """
        SELECT * FROM transactions
        WHERE status != 'DUPLICATE' AND type = :type AND amount_paise = :amountPaise
          AND ((:refNo IS NOT NULL AND ref_no = :refNo) OR date BETWEEN :from AND :to)
        """,
    )
    suspend fun dedupCandidates(type: String, amountPaise: Long, refNo: String?, from: Long, to: Long): List<TransactionEntity>

    @Query("UPDATE transactions SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: String)

    @Query("UPDATE transactions SET status = 'DUPLICATE', duplicate_of = :keptId, duplicate_rule = :rule WHERE id = :id")
    suspend fun markDuplicate(id: Long, keptId: Long, rule: String)

    /** Re-points everything linked to [oldId] at [newId], so links never chain through a duplicate. */
    @Query("UPDATE transactions SET duplicate_of = :newId WHERE duplicate_of = :oldId")
    suspend fun relinkDuplicates(oldId: Long, newId: Long)

    /**
     * The month's payments: the non-duplicate transactions in [from, to), newest first, followed by the
     * duplicates merged into them. A duplicate is found by its link, not its date, which can fall in the next month.
     */
    @Query(
        """
        SELECT * FROM transactions
        WHERE (status != 'DUPLICATE' AND date >= :from AND date < :to)
           OR (status = 'DUPLICATE' AND duplicate_of IN
                (SELECT id FROM transactions WHERE status != 'DUPLICATE' AND date >= :from AND date < :to))
        ORDER BY date DESC, id DESC
        """,
    )
    fun paymentsInRange(from: Long, to: Long): Flow<List<TransactionEntity>>

    /** The date of the oldest payment (not a duplicate); null when there is none. */
    @Query("SELECT MIN(date) FROM transactions WHERE status != 'DUPLICATE'")
    fun oldestPaymentDate(): Flow<Long?>

    /**
     * Every payment of [type] whose kept row or a duplicate has [payeeKey]: their kept rows and all their
     * duplicates. A payment's own key is the kept row's, so the caller checks it after resolving.
     */
    @Query(
        """
        SELECT * FROM transactions
        WHERE id IN (SELECT COALESCE(duplicate_of, id) FROM transactions WHERE type = :type AND payee_key = :payeeKey)
           OR duplicate_of IN (SELECT COALESCE(duplicate_of, id) FROM transactions WHERE type = :type AND payee_key = :payeeKey)
        ORDER BY date DESC, id DESC
        """,
    )
    suspend fun paymentsWithPayee(type: String, payeeKey: String): List<TransactionEntity>

    /**
     * The payments any message of which is in group or refund group [groupId]: their kept rows and all their duplicates. A member
     * message is mapped to its kept row through its link, so a payment shows once however many of its messages
     * are members. Whether the payment is in this group, or a newer membership of another message puts it in
     * another, is for the caller to work out after resolving.
     */
    @Query(
        """
        SELECT * FROM transactions
        WHERE id IN (SELECT COALESCE(t.duplicate_of, t.id) FROM transactions t
                     JOIN $ALL_MEMBERS m ON m.sms_hash = t.sms_hash WHERE m.group_id = :groupId)
           OR duplicate_of IN (SELECT COALESCE(t.duplicate_of, t.id) FROM transactions t
                     JOIN $ALL_MEMBERS m ON m.sms_hash = t.sms_hash WHERE m.group_id = :groupId)
        ORDER BY date DESC, id DESC
        """,
    )
    fun paymentsInGroup(groupId: Long): Flow<List<TransactionEntity>>

    /**
     * [paymentsInGroup] for every refund group at once: what their ledgers are worked out from, wherever their payments
     * and the money linked to them are shown.
     */
    @Query(PAYMENTS_IN_REFUND_GROUPS)
    fun paymentsInRefundGroups(): Flow<List<TransactionEntity>>

    /** [paymentsInRefundGroups], read once. */
    @Query(PAYMENTS_IN_REFUND_GROUPS)
    suspend fun paymentsInRefundGroupList(): List<TransactionEntity>

    /** [paymentsInGroup] for every group and refund group at once, for the Groups and Refunds screens. */
    @Query(
        """
        SELECT * FROM transactions
        WHERE id IN (SELECT COALESCE(t.duplicate_of, t.id) FROM transactions t JOIN $ALL_MEMBERS m ON m.sms_hash = t.sms_hash)
           OR duplicate_of IN (SELECT COALESCE(t.duplicate_of, t.id) FROM transactions t JOIN $ALL_MEMBERS m ON m.sms_hash = t.sms_hash)
        ORDER BY date DESC, id DESC
        """,
    )
    fun paymentsInAnyGroup(): Flow<List<TransactionEntity>>

    /**
     * The debits dated in [from, to] and the duplicates merged into them: the purchases a refund can be for. A
     * duplicate is found by its link, as in [paymentsInRange].
     */
    @Query(
        """
        SELECT * FROM transactions
        WHERE (status != 'DUPLICATE' AND type = 'DEBIT' AND date BETWEEN :from AND :to)
           OR (status = 'DUPLICATE' AND duplicate_of IN
                (SELECT id FROM transactions WHERE status != 'DUPLICATE' AND type = 'DEBIT' AND date BETWEEN :from AND :to))
        ORDER BY date DESC, id DESC
        """,
    )
    suspend fun debitsBetween(from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE duplicate_of = :keptId")
    suspend fun duplicatesOf(keptId: Long): List<TransactionEntity>

    /** Non-duplicate credits of [amountPaise] with a reference number: the other side of a transfer. */
    @Query("SELECT * FROM transactions WHERE status != 'DUPLICATE' AND type = 'CREDIT' AND amount_paise = :amountPaise AND ref_no IS NOT NULL")
    suspend fun creditsWithRef(amountPaise: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE status = 'DUPLICATE' ORDER BY date DESC, id DESC")
    fun duplicates(): Flow<List<TransactionEntity>>

    /** The transactions that duplicates were merged into. */
    @Query("SELECT * FROM transactions WHERE id IN (SELECT duplicate_of FROM transactions WHERE status = 'DUPLICATE')")
    fun mergeTargets(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY date ASC, id ASC")
    suspend fun all(): List<TransactionEntity>

    /** Every transaction, newest first, for the screens that look across all months. */
    @Query("SELECT * FROM transactions ORDER BY date DESC, id DESC")
    fun allFlow(): Flow<List<TransactionEntity>>

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()
}

@Dao
interface RejectionDao {
    /** Replaces an earlier rejection of the same message (a rescan re-parses it). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rejection: RejectionEntity): Long

    @Query("DELETE FROM rejections WHERE sms_hash = :hash OR (:smsId IS NOT NULL AND sms_id = :smsId)")
    suspend fun deleteFor(hash: String, smsId: Long?)

    @Query("SELECT * FROM rejections ORDER BY date DESC, id DESC")
    fun all(): Flow<List<RejectionEntity>>

    @Query("SELECT * FROM rejections ORDER BY date ASC, id ASC")
    suspend fun list(): List<RejectionEntity>

    /** Rejections that may be OTPs, a superset of what [dev.sprklmn.lekhya.parser.OtpMask] masks. */
    @Query("SELECT * FROM rejections WHERE body LIKE '%otp%' OR body LIKE '%one%time%password%' OR body LIKE '%verification%code%'")
    suspend fun otpCandidates(): List<RejectionEntity>

    @Query("UPDATE rejections SET body = :body WHERE id = :id")
    suspend fun setBody(id: Long, body: String)

    @Query("DELETE FROM rejections")
    suspend fun deleteAll()
}

/** The user's exclusions. The table is small, so it is read whole rather than through long `IN` lists. */
@Dao
interface ExclusionDao {
    /** Room's upsert, not SQL `ON CONFLICT DO UPDATE`, which Android 8's SQLite 3.18 lacks. */
    @Upsert
    suspend fun upsert(rows: List<ExclusionEntity>)

    @Query("SELECT * FROM txn_exclusions WHERE sms_hash = :hash")
    suspend fun byHash(hash: String): ExclusionEntity?

    @Query("DELETE FROM txn_exclusions WHERE sms_hash = :hash")
    suspend fun delete(hash: String)

    @Query("SELECT * FROM txn_exclusions")
    fun all(): Flow<List<ExclusionEntity>>

    @Query("SELECT * FROM txn_exclusions ORDER BY sms_hash")
    suspend fun list(): List<ExclusionEntity>
}

/** The user's descriptions of payments. The table is small, so it is read whole or one message at a time. */
@Dao
interface NoteDao {
    @Upsert
    suspend fun upsert(rows: List<TxnNoteEntity>)

    @Query("SELECT * FROM txn_notes WHERE sms_hash = :hash")
    suspend fun byHash(hash: String): TxnNoteEntity?

    @Query("DELETE FROM txn_notes WHERE sms_hash = :hash")
    suspend fun delete(hash: String)

    @Query("SELECT * FROM txn_notes")
    fun all(): Flow<List<TxnNoteEntity>>

    @Query("SELECT * FROM txn_notes ORDER BY sms_hash")
    suspend fun list(): List<TxnNoteEntity>
}

/** Categories, the user's choices and their rules. All three are small, so they are read whole. */
@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sort_order, id")
    fun all(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sort_order, id")
    suspend fun list(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun byId(id: Long): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(category: CategoryEntity): Long

    @Update
    suspend fun update(category: CategoryEntity)

    /**
     * Names are unique among categories in use with the same parent ([parentId] null for the top level), ignoring case:
     * "Other" can be a category and a subcategory of Transport.
     */
    @Query("SELECT * FROM categories WHERE archived = 0 AND name = :name COLLATE NOCASE AND parent_id IS :parentId LIMIT 1")
    suspend fun inUseNamed(name: String, parentId: Long?): CategoryEntity?

    /**
     * Saves an edit to [category] unless another category in use beside it already has its name (ignoring case);
     * returns that other category then, and saves nothing.
     */
    @Transaction
    suspend fun save(category: CategoryEntity): CategoryEntity? {
        if (!category.archived) inUseNamed(category.name, category.parentId)?.takeIf { it.id != category.id }?.let { return it }
        update(category)
        return null
    }

    @Query("SELECT * FROM categories WHERE parent_id = :parentId ORDER BY sort_order, id")
    suspend fun children(parentId: Long): List<CategoryEntity>

    /** Gives [parentId]'s subcategories its kind, which a subcategory always shares. */
    @Query("UPDATE categories SET kind = :kind WHERE parent_id = :parentId")
    suspend fun setChildrenKind(parentId: Long, kind: String)

    @Query("UPDATE txn_categories SET category_id = :into WHERE category_id = :from")
    suspend fun moveChoices(from: Long, into: Long): Int

    @Query("UPDATE category_rules SET category_id = :into, updated_at = :now WHERE category_id = :from")
    suspend fun moveRules(from: Long, into: Long, now: Long): Int

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteCategoryRow(id: Long)

    /**
     * Merges [from] into [into] in one transaction: the user's choices and rules in [from] move to [into], then
     * [from] goes. A built-in one is archived rather than deleted, so the starting set is never inserted again
     * and its guesses stop; the user's own is deleted. Nothing happens when either is missing, they are the
     * same, [into] is archived, or [into] is one of [from]'s subcategories. There are no foreign keys, so the moves are
     * explicit here.
     *
     * A category with subcategories only merges into a top-level one, since there is one level: each subcategory moves
     * under [into], or merges into [into]'s subcategory of the same name. Its archived subcategories move along, so
     * nothing points at a parent that is gone.
     */
    @Transaction
    suspend fun merge(from: Long, into: Long, now: Long): Moved? {
        if (from == into) return null
        val source = byId(from) ?: return null
        val target = byId(into)?.takeUnless { it.archived } ?: return null
        if (target.parentId == from) return null
        val children = children(from)
        if (children.isNotEmpty() && target.parentId != null) return null
        var moved = Moved(choices = moveChoices(from, into), rules = moveRules(from, into, now))
        for (child in children) {
            val twin = if (child.archived) null else inUseNamed(child.name, into)
            if (twin == null) {
                update(child.copy(parentId = into, kind = target.kind))
                continue
            }
            moved += Moved(choices = moveChoices(child.id, twin.id), rules = moveRules(child.id, twin.id, now))
            if (child.seedKey != null) update(child.copy(archived = true, parentId = into, kind = target.kind)) else deleteCategoryRow(child.id)
        }
        if (source.seedKey != null) update(source.copy(archived = true)) else deleteCategoryRow(from)
        return moved
    }

    @Query("SELECT COALESCE(MAX(sort_order), 0) FROM categories")
    suspend fun maxSortOrder(): Int

    @Upsert
    suspend fun upsertChoices(rows: List<CategoryChoiceEntity>)

    @Query("SELECT * FROM txn_categories WHERE sms_hash = :hash")
    suspend fun choice(hash: String): CategoryChoiceEntity?

    @Query("DELETE FROM txn_categories WHERE sms_hash = :hash")
    suspend fun deleteChoice(hash: String)

    @Query("SELECT * FROM txn_categories")
    fun choices(): Flow<List<CategoryChoiceEntity>>

    @Query("SELECT * FROM txn_categories ORDER BY sms_hash")
    suspend fun choiceList(): List<CategoryChoiceEntity>

    @Query("SELECT * FROM category_rules")
    fun rules(): Flow<List<CategoryRuleEntity>>

    @Query("SELECT * FROM category_rules ORDER BY id")
    suspend fun ruleList(): List<CategoryRuleEntity>

    @Query("SELECT * FROM category_rules WHERE txn_type = :type AND payee_key = :payeeKey AND amount_paise = :amountPaise")
    suspend fun rule(type: String, payeeKey: String, amountPaise: Long): CategoryRuleEntity?

    /** Inserts or overwrites the rule in its (type, payee, amount) slot. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRule(rule: CategoryRuleEntity): Long

    @Query("DELETE FROM category_rules WHERE id = :id")
    suspend fun deleteRule(id: Long)

    @Query("DELETE FROM category_rules WHERE txn_type = :type AND payee_key = :payeeKey AND amount_paise = :amountPaise")
    suspend fun deleteRule(type: String, payeeKey: String, amountPaise: Long)

    @Query("UPDATE category_rules SET payee_key = :payeeKey WHERE id = :id")
    suspend fun rekeyRule(id: Long, payeeKey: String)
}

/**
 * Groups and their member messages. Members are read whole (the table is small) or one hash at a time, never
 * through long `IN` lists, which Android 8's SQLite caps at 999 variables.
 */
@Dao
interface GroupDao {
    @Query("SELECT * FROM expense_groups ORDER BY created_at DESC, id DESC")
    fun all(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM expense_groups ORDER BY id")
    suspend fun list(): List<GroupEntity>

    @Query("SELECT * FROM expense_groups WHERE id = :id")
    suspend fun byId(id: Long): GroupEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(group: GroupEntity): Long

    @Query("UPDATE expense_groups SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String): Int

    @Query("DELETE FROM expense_groups WHERE id = :id")
    suspend fun deleteGroupRow(id: Long): Int

    @Query("DELETE FROM group_members WHERE group_id = :groupId")
    suspend fun deleteMembersOf(groupId: Long): Int

    @Query("DELETE FROM refund_members WHERE group_id = :groupId")
    suspend fun deleteRefundMembersOf(groupId: Long): Int

    @Query("DELETE FROM group_people WHERE group_id = :groupId")
    suspend fun deletePeopleOf(groupId: Long)

    @Query("DELETE FROM txn_split_parts WHERE sms_hash IN (SELECT sms_hash FROM txn_splits WHERE group_id = :groupId)")
    suspend fun deleteSplitPartsOf(groupId: Long)

    @Query("DELETE FROM txn_splits WHERE group_id = :groupId")
    suspend fun deleteSplitsOf(groupId: Long)

    @Query("DELETE FROM money_links WHERE group_id = :groupId AND kind IN ('REPAYMENT', 'RETURN')")
    suspend fun deleteRepaymentsOf(groupId: Long)

    @Query("DELETE FROM settle_entries WHERE group_id = :groupId")
    suspend fun deleteSettlementsOf(groupId: Long)

    /**
     * Deletes group [id] in one transaction with everything that belongs to it: its member rows, its people (the
     * people themselves are remembered), the splits made in it, the repayments and returns linked to it and its settlements. The
     * payments themselves stay, and count in full again. There are no foreign keys, so each table is cleared here.
     */
    @Transaction
    suspend fun delete(id: Long): Boolean {
        deleteMembersOf(id)
        deleteRefundMembersOf(id)
        deletePeopleOf(id)
        deleteSplitPartsOf(id)
        deleteSplitsOf(id)
        deleteRepaymentsOf(id)
        deleteSettlementsOf(id)
        return deleteGroupRow(id) > 0
    }

    /** Puts back a deleted group with its id. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restore(group: GroupEntity)

    /** Sets refund group [id]'s [RefundSplit] name, with [ways] for version 10's EQUAL and [owedPaise], what the others owe. */
    @Query("UPDATE expense_groups SET split_mode = :mode, split_ways = :ways, owed_paise = :owedPaise WHERE id = :id")
    suspend fun setSplit(id: Long, mode: String, ways: Int, owedPaise: Long): Int

    /** Sets what the others owe the user in refund group [id]. */
    @Query("UPDATE expense_groups SET owed_paise = :owedPaise WHERE id = :id")
    suspend fun setOwed(id: Long, owedPaise: Long): Int

    @Query("SELECT * FROM group_members WHERE group_id = :groupId ORDER BY sms_hash")
    suspend fun membersOf(groupId: Long): List<GroupMemberEntity>

    /**
     * Puts each message in its group. SQLite's `INSERT OR REPLACE` also deletes the row the unique index on
     * `sms_hash` conflicts with, so a message in another group moves; Room's upsert would update by primary key
     * (group, hash) and miss it.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMembers(rows: List<GroupMemberEntity>)

    @Query("SELECT * FROM group_members WHERE sms_hash = :hash")
    suspend fun memberOf(hash: String): GroupMemberEntity?

    @Query("DELETE FROM group_members WHERE sms_hash = :hash")
    suspend fun deleteMember(hash: String)

    @Query("SELECT (SELECT COUNT(*) FROM group_members WHERE group_id = :groupId) + (SELECT COUNT(*) FROM refund_members WHERE group_id = :groupId)")
    suspend fun memberCount(groupId: Long): Int

    @Query("SELECT * FROM group_members")
    fun members(): Flow<List<GroupMemberEntity>>

    @Query("SELECT * FROM group_members ORDER BY sms_hash")
    suspend fun memberList(): List<GroupMemberEntity>

    /** The refund groups' member messages, read as [GroupMemberEntity] rows; [putRefundMembers] and the rest likewise. */
    @Query("SELECT * FROM refund_members")
    fun refundMembers(): Flow<List<GroupMemberEntity>>

    @Query("SELECT * FROM refund_members ORDER BY sms_hash")
    suspend fun refundMemberList(): List<GroupMemberEntity>

    @Query("SELECT * FROM refund_members WHERE group_id = :groupId ORDER BY sms_hash")
    suspend fun refundMembersOf(groupId: Long): List<GroupMemberEntity>

    /** Puts each message in its refund group, moving it from another one, as [putMembers] does. */
    @Insert(entity = RefundMemberEntity::class, onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRefundMembers(rows: List<GroupMemberEntity>)

    @Query("SELECT * FROM refund_members WHERE sms_hash = :hash")
    suspend fun refundMemberOf(hash: String): GroupMemberEntity?

    @Query("DELETE FROM refund_members WHERE sms_hash = :hash")
    suspend fun deleteRefundMember(hash: String)

    /**
     * How many member messages of each group are no longer read as a payment: rejected by a newer parser, or in
     * neither table. Groups with none are left out.
     */
    @Query(
        """
        SELECT group_id AS groupId, COUNT(*) AS messages FROM $ALL_MEMBERS m
        WHERE NOT EXISTS (SELECT 1 FROM transactions t WHERE t.sms_hash = m.sms_hash)
        GROUP BY group_id
        """,
    )
    fun unreadMembers(): Flow<List<UnreadMembers>>
}

/**
 * Money links with what each side's message is read as now. A side is null when its message is not read as a payment
 * of the right kind (a credit for the link's own message, a debit for a return's own message and a refund's purchase):
 * rejected by a newer parser, or read the other way round. One query with joins rather than `IN` lists, so a September purchase finds
 * its October refund without reading October.
 */
private const val MONEY_LINK_ROWS = """
    SELECT l.*,
           COALESCE(c.duplicate_of, c.id) AS credit_kept, c.amount_paise AS credit_amount_paise, c.date AS credit_date,
           c.merchant AS credit_merchant, c.payee_key AS credit_payee_key, c.bank AS credit_bank, c.sender AS credit_sender,
           COALESCE(p.duplicate_of, p.id) AS target_kept, p.amount_paise AS target_amount_paise, p.date AS target_date,
           p.merchant AS target_merchant, p.payee_key AS target_payee_key, p.bank AS target_bank, p.sender AS target_sender
    FROM money_links l
    LEFT JOIN transactions c ON c.sms_hash = l.sms_hash AND c.type = (CASE l.kind WHEN 'RETURN' THEN 'DEBIT' ELSE 'CREDIT' END)
    LEFT JOIN transactions p ON p.sms_hash = l.target_hash AND p.type = 'DEBIT'
    ORDER BY l.created_at, l.id
"""

/**
 * Money links and dismissed suggestions. Both tables are small, so they are read whole or one row at a time, never
 * through long `IN` lists.
 */
@Dao
interface MoneyLinkDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(link: MoneyLinkEntity): Long

    /** Puts back links an unlink removed, with their ids. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restore(links: List<MoneyLinkEntity>)

    @Query("SELECT * FROM money_links WHERE id = :id")
    suspend fun byId(id: Long): MoneyLinkEntity?

    @Query("DELETE FROM money_links WHERE id = :id")
    suspend fun delete(id: Long): Int

    /** The version 10 repayments on the credit whose messages are [hashes]. */
    @Query("SELECT * FROM money_links WHERE kind = 'REPAYMENT' AND sms_hash IN (:hashes)")
    suspend fun repaymentsFrom(hashes: List<String>): List<MoneyLinkEntity>

    @Query("SELECT * FROM money_links ORDER BY id")
    suspend fun list(): List<MoneyLinkEntity>

    @Query(MONEY_LINK_ROWS)
    fun rows(): Flow<List<MoneyLinkRow>>

    @Query(MONEY_LINK_ROWS)
    suspend fun rowList(): List<MoneyLinkRow>

    @Upsert
    suspend fun upsertDismissals(rows: List<LinkDismissalEntity>)

    @Query("SELECT * FROM link_dismissals WHERE sms_hash = :hash AND target = :target")
    suspend fun dismissal(hash: String, target: String): LinkDismissalEntity?

    @Query("DELETE FROM link_dismissals WHERE sms_hash = :hash AND target = :target")
    suspend fun deleteDismissal(hash: String, target: String)

    @Query("SELECT * FROM link_dismissals")
    fun dismissals(): Flow<List<LinkDismissalEntity>>

    @Query("SELECT * FROM link_dismissals ORDER BY sms_hash, target")
    suspend fun dismissalList(): List<LinkDismissalEntity>

    /** The repayments linked to group [groupId] and the returns in it. */
    @Query("SELECT * FROM money_links WHERE kind IN ('REPAYMENT', 'RETURN') AND group_id = :groupId ORDER BY id")
    suspend fun repaymentsOf(groupId: Long): List<MoneyLinkEntity>
}

/**
 * People, the refund groups they are named in, the money added by hand, and version 7's splits (read only to convert
 * them, and kept with a group deleted for its undo). All are small, so they are read whole or by group, never through
 * long `IN` lists.
 */
@Dao
interface SplitDao {
    @Query("SELECT * FROM people ORDER BY id")
    fun people(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM group_people")
    fun groupPeople(): Flow<List<GroupPersonEntity>>

    @Query("SELECT * FROM group_people WHERE group_id = :groupId ORDER BY added_at, person_id")
    suspend fun peopleOf(groupId: Long): List<GroupPersonEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putGroupPeople(rows: List<GroupPersonEntity>)

    @Query("SELECT * FROM txn_splits ORDER BY sms_hash")
    suspend fun splitList(): List<SplitEntity>

    @Query("SELECT * FROM txn_splits WHERE group_id = :groupId ORDER BY sms_hash")
    suspend fun splitsOf(groupId: Long): List<SplitEntity>

    @Upsert
    suspend fun upsertSplits(rows: List<SplitEntity>)

    @Query("SELECT * FROM txn_split_parts ORDER BY sms_hash, person_id")
    suspend fun partList(): List<SplitPartEntity>

    /** The parts of every split made in group [groupId]. */
    @Query("SELECT * FROM txn_split_parts WHERE sms_hash IN (SELECT sms_hash FROM txn_splits WHERE group_id = :groupId) ORDER BY sms_hash, person_id")
    suspend fun partsInGroup(groupId: Long): List<SplitPartEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putParts(rows: List<SplitPartEntity>)

    @Query("SELECT * FROM settle_entries")
    fun settlements(): Flow<List<SettleEntity>>

    @Query("SELECT * FROM settle_entries ORDER BY id")
    suspend fun settlementList(): List<SettleEntity>

    @Query("SELECT * FROM settle_entries WHERE id = :id")
    suspend fun settlement(id: Long): SettleEntity?

    @Query("SELECT * FROM settle_entries WHERE group_id = :groupId ORDER BY id")
    suspend fun settlementsOf(groupId: Long): List<SettleEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSettlement(settlement: SettleEntity): Long

    /** Puts back settlements with their ids. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreSettlements(rows: List<SettleEntity>)

    @Query("DELETE FROM settle_entries WHERE id = :id")
    suspend fun deleteSettlement(id: Long): Int
}

/** [GroupDao.unreadMembers]: [messages] member messages of group [groupId] are not read as a payment. */
data class UnreadMembers(val groupId: Long, val messages: Int)

/** What a category merge moved: the user's choices (one per message) and rules. */
data class Moved(val choices: Int, val rules: Int) {
    operator fun plus(other: Moved) = Moved(choices + other.choices, rules + other.rules)
}

/** The user's names for their accounts. Small, so read whole. */
@Dao
interface AccountDao {
    @Query("SELECT * FROM account_names")
    fun names(): Flow<List<AccountNameEntity>>

    @Query("SELECT * FROM account_names ORDER BY account_key")
    suspend fun nameList(): List<AccountNameEntity>

    @Query("SELECT * FROM account_names WHERE account_key = :key")
    suspend fun name(key: String): AccountNameEntity?

    @Upsert
    suspend fun putName(name: AccountNameEntity)

    @Query("DELETE FROM account_names WHERE account_key = :key")
    suspend fun deleteName(key: String)
}

/** The user's calls on which payees recur. Small, so read whole. */
@Dao
interface RecurringDao {
    @Query("SELECT * FROM recurring_choices")
    fun choices(): Flow<List<RecurringChoiceEntity>>

    @Query("SELECT * FROM recurring_choices ORDER BY payee_key")
    suspend fun choiceList(): List<RecurringChoiceEntity>

    @Query("SELECT * FROM recurring_choices WHERE payee_key = :payeeKey")
    suspend fun choice(payeeKey: String): RecurringChoiceEntity?

    @Upsert
    suspend fun put(choice: RecurringChoiceEntity)

    @Query("DELETE FROM recurring_choices WHERE payee_key = :payeeKey")
    suspend fun delete(payeeKey: String)
}
