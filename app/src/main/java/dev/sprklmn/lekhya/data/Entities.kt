package dev.sprklmn.lekhya.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Whether a stored transaction counts in the monthly totals. */
enum class TxnStatus {
    /** Counts in Spent (debit) or Received (credit). */
    COUNTED,

    /** A second message about a payment already stored; linked to it through [TransactionEntity.duplicateOf]. */
    DUPLICATE,

    /** Kept out of the totals: a credit card bill payment, whose card purchases already count. */
    EXCLUDED,
}

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["sms_id"], unique = true),
        Index(value = ["sms_hash"], unique = true),
        Index(value = ["ref_no"]),
        Index(value = ["date"]),
        Index(value = ["duplicate_of"]),
        Index(value = ["payee_key"]),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Inbox `_id`; null for a live message until a rescan matches it by [smsHash]. */
    @ColumnInfo(name = "sms_id") val smsId: Long?,
    /** Hash of sender + body + minute, the fallback duplicate key (see [SmsHash]). */
    @ColumnInfo(name = "sms_hash") val smsHash: String,
    /** DEBIT or CREDIT. */
    val type: String,
    /** ₹450.00 is 45000. */
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "account_last4") val accountLast4: String?,
    val merchant: String?,
    @ColumnInfo(name = "ref_no") val refNo: String?,
    /** Sender header, e.g. HDFCBK. */
    val bank: String?,
    /** Epoch millis when the phone received the message. */
    val date: Long,
    val sender: String,
    /** Kept so old messages can be re-parsed after parser fixes. */
    @ColumnInfo(name = "raw_body") val rawBody: String,
    /** A [TxnStatus] name. */
    val status: String,
    /** For a DUPLICATE, the id of the transaction it was merged into. */
    @ColumnInfo(name = "duplicate_of") val duplicateOf: Long? = null,
    /** For a DUPLICATE, the [Dedup.Rule] name that merged it. */
    @ColumnInfo(name = "duplicate_rule") val duplicateRule: String? = null,
    /**
     * Who the money went to or came from, "vpa:<UPI ID>" or "name:<MERCHANT>" (see
     * [dev.sprklmn.lekhya.parser.ParseResult.Txn.payeeKey]). Derived by the parser like every column above, so a
     * re-parse rebuilds it; [merchant] stays the name shown.
     */
    @ColumnInfo(name = "payee_key") val payeeKey: String? = null,
    /** A [dev.sprklmn.lekhya.parser.TxnHint] name, the kind of payment the message's keywords name. */
    val hint: String? = null,
    /** A [dev.sprklmn.lekhya.parser.Bank] name, the bank the payment was paid from or into; null when this message does not say. */
    @ColumnInfo(name = "paying_bank") val payingBank: String? = null,
)

/** A message the parser rejected, kept for the debug view. */
@Entity(
    tableName = "rejections",
    indices = [
        Index(value = ["sms_id"], unique = true),
        Index(value = ["sms_hash"], unique = true),
        Index(value = ["date"]),
    ],
)
data class RejectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "sms_id") val smsId: Long?,
    @ColumnInfo(name = "sms_hash") val smsHash: String,
    val sender: String,
    val body: String,
    /** A [dev.sprklmn.lekhya.parser.RejectReason] name. */
    val reason: String,
    val date: Long,
    /** The body mentions a rupee amount and a money word, so a failed parse may be a missed transaction. */
    @ColumnInfo(name = "looks_financial") val looksFinancial: Boolean,
)

/** The user's choice about whether a payment counts in the totals, overriding what the parser decided. */
enum class ExclusionMode {
    /** Left out of Spent or Received. */
    EXCLUDE,

    /** Counted, even when the parser left it out (a card bill payment). */
    INCLUDE,
}

/**
 * The user's choice for one message, keyed by its [SmsHash] rather than a transaction id: a re-parse deletes
 * and rebuilds `transactions` with new ids, and must never touch this table. A choice is written to every
 * message of a payment (see [PaymentResolver]), so it survives merges and splits. There is no foreign key, so
 * a row can outlive its message's transaction (rejected by a newer parser) and reattach if it parses again.
 */
@Entity(tableName = "txn_exclusions")
data class ExclusionEntity(
    @PrimaryKey @ColumnInfo(name = "sms_hash") val smsHash: String,
    /** An [ExclusionMode] name. */
    val mode: String,
    /** Epoch millis of the choice; the newest one wins when merged messages carry different choices. */
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Which payments a category fits: debits, credits, or either. Stored as the enum name. */
enum class CategoryKind {
    EXPENSE,
    INCOME,
    BOTH,
    ;

    /** Whether a payment of [type] (DEBIT or CREDIT) fits this kind. */
    fun fits(type: String): Boolean = this == BOTH || (this == EXPENSE) == (type == "DEBIT")

    companion object {
        /** The kind a new category made for a payment of [type] gets. */
        fun of(type: String): CategoryKind = if (type == "DEBIT") EXPENSE else INCOME
    }
}

/**
 * A category of payments. The built-in ones carry a [seedKey] ("food", "self_transfer") so the seeds are inserted
 * once and guesses can find them however the user renames them; the user's own have none. Never deleted by a
 * re-parse, so the id is stable. Deleting is archiving. A category with a [parentId] is a subcategory ("Fuel" in
 * "Transport"): one level only, so a parent never has a parent itself, and a subcategory has its parent's [kind].
 */
@Entity(tableName = "categories", indices = [Index(value = ["seed_key"], unique = true), Index(value = ["parent_id"])])
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "seed_key") val seedKey: String? = null,
    val name: String,
    val emoji: String? = null,
    /** ARGB. */
    val color: Int,
    /** A [CategoryKind] name. */
    val kind: String,
    /** Payments in this category are left out of the totals (Self transfer). */
    @ColumnInfo(defaultValue = "0") val excludes: Boolean = false,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    /** The category this one is a subcategory of; null for a top-level category. No foreign key, like every user table. */
    @ColumnInfo(name = "parent_id", defaultValue = "NULL") val parentId: Long? = null,
) {
    /** "🍽 Food & dining". */
    val label: String get() = listOfNotNull(emoji, name).joinToString(" ")
}

/**
 * The user's category for one message, keyed by its [SmsHash] like [ExclusionEntity] and written to every message
 * of a payment. It beats any rule or guess.
 */
@Entity(tableName = "txn_categories", indices = [Index(value = ["category_id"])])
data class CategoryChoiceEntity(
    @PrimaryKey @ColumnInfo(name = "sms_hash") val smsHash: String,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    /** Epoch millis of the choice; the newest one wins when merged messages carry different choices. */
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * A rule the user taught: payments of [txnType] to or from [payeeKey] go to [categoryId], past and future. An
 * [amountPaise] of 0 means any amount (the parser never stores 0, and a NULL would let two "any amount" rules
 * through the unique index); otherwise only payments of exactly that amount, which beats the any-amount rule.
 */
@Entity(
    tableName = "category_rules",
    indices = [Index(value = ["txn_type", "payee_key", "amount_paise"], unique = true), Index(value = ["category_id"])],
)
data class CategoryRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** DEBIT or CREDIT: a credit from Swiggy is a refund, not food. */
    @ColumnInfo(name = "txn_type") val txnType: String,
    @ColumnInfo(name = "payee_key") val payeeKey: String,
    @ColumnInfo(name = "amount_paise", defaultValue = "0") val amountPaise: Long = ANY_AMOUNT,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    companion object {
        const val ANY_AMOUNT = 0L
    }
}

/**
 * The user's description of one payment ("Dinner with Asha's parents"), keyed by its [SmsHash] like
 * [CategoryChoiceEntity] and written to every message of the payment, so it survives re-parses, merges and rescans.
 * At most [TextLimits.TEXT] chars when written.
 */
@Entity(tableName = "txn_notes")
data class TxnNoteEntity(
    @PrimaryKey @ColumnInfo(name = "sms_hash") val smsHash: String,
    val note: String,
    /** Epoch millis it was written; the newest one wins when merged messages carry different descriptions. */
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * The user's name for one of their accounts ("Salary", "Travel card"), keyed by its [AccountKey] text. The key is
 * worked out from what the parser reads (bank and last 4 digits), so a re-parse that reads a payment's bank differently
 * moves the name along with it (see [Repository.reparseStored]). At most [TextLimits.CATEGORY_NAME] chars when written.
 */
@Entity(tableName = "account_names")
data class AccountNameEntity(
    @PrimaryKey @ColumnInfo(name = "account_key") val accountKey: String,
    val name: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** The user's call on whether payments to a payee recur. Stored as the name. */
enum class RecurringMode {
    /** Recurring, whether or not Lekhya spotted it. */
    RECURRING,

    /** Not recurring, even when Lekhya would spot it. */
    NOT_RECURRING,
}

/**
 * The user's call on whether debits to [payeeKey] are a recurring payment (a subscription, rent, an EMI), beating what
 * [RecurringDetector] spots. Keyed by payee rather than by message, as a rule is, so it applies to past and future
 * payments; a re-parse that changes a payee's key moves it like a category rule.
 */
@Entity(tableName = "recurring_choices")
data class RecurringChoiceEntity(
    @PrimaryKey @ColumnInfo(name = "payee_key") val payeeKey: String,
    /** A [RecurringMode] name. */
    val mode: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** What a [GroupEntity] is for. Stored as the name; a kind from a newer version of Lekhya reads as [GROUP]. */
enum class GroupKind {
    /** A label for a set of payments ("Goa trip"): it changes no totals. Its payments are in `group_members`. */
    GROUP,

    /**
     * A refund group: payments and the money that came back for them (friends paying back their shares, cash), which
     * lowers what the payments cost the user. Its payments are in `refund_members`, so a payment can be in one group of
     * each kind.
     */
    REFUND,
}

/**
 * A named set of payments the user made ("Goa trip"); linking two payments makes a group of two. Never touched by
 * a re-parse, so the id is stable. [emoji], [note] and [archived] are kept for later; nothing sets them yet. Groups of
 * both [kind]s share this table, so their ids never clash.
 */
@Entity(tableName = "expense_groups")
data class GroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val emoji: String? = null,
    val note: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    /** Version 7's "split every payment equally"; read only by [LegacySplits] when converting, never written. */
    @ColumnInfo(name = "split_all", defaultValue = "0") val splitAll: Boolean = false,
    /** Version 7's weight of the user in that split; read only by [LegacySplits]. */
    @ColumnInfo(name = "my_weight", defaultValue = "1") val myWeight: Int = 1,
    /** A [GroupKind] name. */
    @ColumnInfo(defaultValue = "GROUP") val kind: String = GroupKind.GROUP.name,
    /**
     * A refund group's [RefundSplit] name: [RefundSplit.SIMPLE] for every group made or converted since refund groups
     * dropped splits; null for a plain group, and for a refund group from before version 10 that
     * [Repository.convertLegacySplits] has not converted yet.
     */
    @ColumnInfo(name = "split_mode", defaultValue = "NULL") val splitMode: String? = null,
    /** Version 10's [RefundSplit.EQUAL] count of people; read only by [LegacySplits] when converting, never written. */
    @ColumnInfo(name = "split_ways", defaultValue = "0") val splitWays: Int = 0,
    /**
     * What the others owe the user in all, in paise ("Others owe me"); 0 when nothing is. It is at most what the group's
     * payments cost the user (see [RefundLedger]). The rest of what the payments cost is the user's.
     */
    @ColumnInfo(name = "owed_paise", defaultValue = "0") val owedPaise: Long = 0,
) {
    /** A refund group: its payments and credits are in `refund_members`, and money added by hand lives in it. */
    val refund: Boolean get() = kind == GroupKind.REFUND.name

    /** How a refund group was split before it was converted; a mode from a newer version of Lekhya, or none yet, is [RefundSplit.NONE]. */
    val split: RefundSplit get() = splitMode?.let { runCatching { RefundSplit.valueOf(it) }.getOrNull() } ?: RefundSplit.NONE
}

/**
 * How a refund group's cost was split. Stored as the name in [GroupEntity.splitMode]. Only [SIMPLE] is written now: the
 * others are version 10's, read by [Repository.convertSplitsToOwed] to turn each group into one "others owe me" amount.
 */
enum class RefundSplit {
    /** Version 10's: not split. */
    NONE,

    /** Version 10's: equally among [GroupEntity.splitWays] people, the user included. */
    EQUAL,

    /** Version 10's: the others pay [GroupEntity.owedPaise] in all, and the rest is the user's. */
    OWED,

    /** A refund group with one optional [GroupEntity.owedPaise], what the others owe the user; no split, no names. */
    SIMPLE,
}

/**
 * One message in a group, keyed by its [SmsHash] like [ExclusionEntity] and written to every message of a payment,
 * so it survives re-parses, merges and splits. A message is in at most one group (the unique index on [smsHash]), and
 * at most one refund group (`refund_members`, the same shape);
 * there is no foreign key to `transactions`, so a row outlives its message's transaction and reattaches if it
 * parses again. Deleting a group deletes its rows here and nothing else.
 */
@Entity(
    tableName = "group_members",
    primaryKeys = ["group_id", "sms_hash"],
    indices = [Index(value = ["sms_hash"], unique = true)],
)
data class GroupMemberEntity(
    @ColumnInfo(name = "group_id") val groupId: Long,
    @ColumnInfo(name = "sms_hash") val smsHash: String,
    /** Epoch millis it was added; the newest one wins when merged messages are in different groups. */
    @ColumnInfo(name = "added_at") val addedAt: Long,
)

/**
 * One message in a refund group, kept like [GroupMemberEntity] but in its own table, so a payment can be in one group
 * and one refund group. Read and written as [GroupMemberEntity] rows (see [GroupDao.refundMembers]).
 */
@Entity(
    tableName = "refund_members",
    primaryKeys = ["group_id", "sms_hash"],
    indices = [Index(value = ["sms_hash"], unique = true)],
)
data class RefundMemberEntity(
    @ColumnInfo(name = "group_id") val groupId: Long,
    @ColumnInfo(name = "sms_hash") val smsHash: String,
    @ColumnInfo(name = "added_at") val addedAt: Long,
)

/** What a [MoneyLinkEntity] says its credit is. */
enum class MoneyLinkKind {
    /** A shop refunding a purchase, [MoneyLinkEntity.targetHash]. */
    REFUND,

    /**
     * Version 10's money back for refund group [MoneyLinkEntity.groupId]: part of a credit, counted until the group has
     * what it needs (see [RefundLedger]). Nothing makes one any more (a credit is added to the group instead);
     * [Repository.convertSplitsToOwed] turns one carrying a whole credit into that credit's membership, and one carrying
     * part of a credit stays, counted as before, until the user removes it.
     */
    REPAYMENT,

    /**
     * Version 7's money returned from a debit, [MoneyLinkEntity.smsHash], to [MoneyLinkEntity.personId] in group
     * [MoneyLinkEntity.groupId], when they paid more than their share. Still read (it leaves Spent and lowers what they
     * paid back), but nothing makes one any more.
     */
    RETURN,
}

/**
 * Part of a credit linked as money back: [amountPaise] of the credit [smsHash] refunds the purchase [targetHash], or
 * repays a friend's share in a group; or part of a debit [smsHash] returned to a friend who paid more than their share.
 * Keyed by message hash like [ExclusionEntity], but written to **one** message of the credit (its kept one when
 * linked), never to every message: if a newer parser splits the credit's messages into two payments, only the one
 * holding [smsHash] keeps the link, so the same rupees are never taken out of Received twice. [targetHash] is the
 * purchase's kept message when linked; on read either side is found through any message of its payment. There are
 * no foreign keys, so a link outlives a message no longer read as a payment and counts again if it parses again.
 * A repayment has no [targetHash]: [amountPaise] of the credit is [personId]'s (null for "others") money back for
 * their share in group [groupId], counted against everything they owe there rather than one payment. A return is
 * stored the same way on its debit, [smsHash].
 */
@Entity(
    tableName = "money_links",
    indices = [Index(value = ["sms_hash"]), Index(value = ["target_hash"]), Index(value = ["group_id"])],
)
data class MoneyLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "sms_hash") val smsHash: String,
    /** A [MoneyLinkKind] name. */
    val kind: String,
    @ColumnInfo(name = "target_hash") val targetHash: String? = null,
    @ColumnInfo(name = "group_id") val groupId: Long? = null,
    @ColumnInfo(name = "person_id") val personId: Long? = null,
    /** More than 0. */
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * A suggestion the user turned down for the credit [smsHash]: [target] is "refund:<hash>" for one purchase (any
 * message of it), or [ANY] for "not a refund". Written to every message of the credit, like [ExclusionEntity].
 */
@Entity(tableName = "link_dismissals", primaryKeys = ["sms_hash", "target"])
data class LinkDismissalEntity(
    @ColumnInfo(name = "sms_hash") val smsHash: String,
    val target: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
) {
    companion object {
        const val ANY = "any"

        fun refund(purchaseHash: String) = "refund:$purchaseHash"
    }
}

/**
 * A friend, by the name the user typed; Lekhya never reads the phone's contacts. Remembered across groups, so the
 * same Asha can be added to the next trip. Names are unique among people not archived, ignoring case (see
 * [SplitDao.personNamed]). Never touched by a re-parse, so the id is stable.
 */
@Entity(tableName = "people")
data class PersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
)

/**
 * A friend named in a refund group under version 10's splits: with [RefundSplit.OWED], [owedPaise] is what they pay of the
 * others' part. Names are dropped from refund groups now; the rows are kept, never written again, so no data is lost.
 * [weight] is version 7's, read only by [LegacySplits].
 */
@Entity(tableName = "group_people", primaryKeys = ["group_id", "person_id"], indices = [Index(value = ["person_id"])])
data class GroupPersonEntity(
    @ColumnInfo(name = "group_id") val groupId: Long,
    @ColumnInfo(name = "person_id") val personId: Long,
    @ColumnInfo(defaultValue = "1") val weight: Int = 1,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "owed_paise", defaultValue = "0") val owedPaise: Long = 0,
)

/**
 * How version 7 split one payment. Kept, with [SplitEntity] and [SplitPartEntity], only for [LegacySplits] to convert
 * refund groups from before version 10; nothing writes them any more.
 */
enum class SplitMode {
    /** Equally among the user (weight [SplitEntity.myValue], 0 for "not me") and the people in its parts. */
    EQUAL,

    /** By shares: the user's and each person's whole number of shares ("Kiran 2, everyone else 1"); 0 is not in it. */
    SHARES,

    /** By percent: the user's and each person's part in hundredths of a percent (4000 is 40%), adding up to 10000. */
    PERCENT,

    /**
     * Exact amounts in paise, as typed: each person owes theirs and the user's is what is left ("the rest is mine"), so
     * when the payment's cost changes later (a refund, a parser fix) the user's part takes the difference.
     */
    EXACT,

    /** "Just my share": [SplitEntity.myValue] paise is the user's; the rest is owed by "others", no names. */
    MINE,

    /** Not split, even when its group splits every payment. */
    ONLY_ME,
}

/**
 * The user's split of one message's payment, keyed by its [SmsHash] and written to every message of the payment,
 * like [CategoryChoiceEntity]. It applies only while the payment is in group [groupId]: a split left over from a
 * group the payment has left is ignored. The newest one on any message of the payment wins.
 */
@Entity(tableName = "txn_splits", indices = [Index(value = ["group_id"])])
data class SplitEntity(
    @PrimaryKey @ColumnInfo(name = "sms_hash") val smsHash: String,
    @ColumnInfo(name = "group_id") val groupId: Long,
    /** A [SplitMode] name. */
    val mode: String,
    /**
     * The user's weight for [SplitMode.EQUAL] and [SplitMode.SHARES], hundredths of a percent for [SplitMode.PERCENT], or
     * their share in paise for [SplitMode.MINE] and [SplitMode.EXACT] (as typed; the share is what the others leave).
     */
    @ColumnInfo(name = "my_value") val myValue: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * One person's part of the split on message [smsHash], in the unit of its [SplitEntity.myValue]: a weight, hundredths
 * of a percent, or paise. [personId] is
 * [OTHERS] for people with no name (a primary-key column can't be NULL, as with [CategoryRuleEntity.ANY_AMOUNT]).
 */
@Entity(tableName = "txn_split_parts", primaryKeys = ["sms_hash", "person_id"])
data class SplitPartEntity(
    @ColumnInfo(name = "sms_hash") val smsHash: String,
    @ColumnInfo(name = "person_id") val personId: Long,
    val value: Long,
) {
    companion object {
        /** People ids start at 1. */
        const val OTHERS = 0L
    }
}

/** How a friend settled without an SMS Lekhya can link. */
enum class SettleKind {
    /** Paid in cash. */
    CASH,

    /** Paid some other way, or paid for something of the user's. */
    OTHER,

    /**
     * Version 7's "won't be paid back" for one person. [LegacySplits] takes it out of what they owe when converting;
     * nothing else reads it, and nothing writes it any more.
     */
    WONT_PAY,

    /**
     * "Settle": that much of what is pending in the group becomes the user's own cost, so Spent rises in its payments'
     * months. Money that arrives later takes it back first (see [RefundLedger]).
     */
    FORGET,
}

/**
 * Money added by hand to refund group [groupId] with no message to add (cash, say): it counts as money back and never
 * touches Received. [personId] is version 10's and is ignored. A [SettleKind.FORGET] entry instead gives up that much of
 * what is pending.
 */
@Entity(tableName = "settle_entries", indices = [Index(value = ["group_id"])])
data class SettleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "group_id") val groupId: Long,
    @ColumnInfo(name = "person_id") val personId: Long? = null,
    /** A [SettleKind] name. */
    val kind: String,
    /** More than 0. */
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    /** Epoch millis of the day it was paid. */
    val date: Long,
    val note: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
