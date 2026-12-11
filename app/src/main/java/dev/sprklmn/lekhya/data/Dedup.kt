package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.parser.Bank
import dev.sprklmn.lekhya.parser.SmsParser

/**
 * Duplicate rules 2 to 4. Rule 1 (the same SMS twice) is the unique `sms_id` / `sms_hash` keys,
 * handled in [Repository.ingest] before parsing.
 *
 * Merged messages are kept and linked, not deleted, so the debug view can show why something merged.
 */
object Dedup {
    const val WINDOW_MILLIS: Long = 5 * 60_000L

    enum class Rule {
        /** Rule 2: same reference number and amount (and direction). */
        SAME_REF,

        /** Rule 3: two debits of the same amount on the same account within 5 minutes. */
        SAME_AMOUNT_ACCOUNT_TIME,

        /**
         * Rule 4: a listed bank's message and a UPI app's for one payment, in either order: same amount and direction
         * within 5 minutes, and no conflicting paying bank, account, reference or UPI ID.
         */
        BANK_AND_APP,
    }

    sealed interface Resolution {
        /** Not a duplicate: store as is. */
        data object Unique : Resolution

        /**
         * The new message duplicates [existingId], which has at least as many fields filled: store the new one
         * as its DUPLICATE, and set the existing one to [existingStatus].
         */
        data class NewIsDuplicate(val existingId: Long, val rule: Rule, val existingStatus: TxnStatus) : Resolution

        /**
         * The new message has more fields filled than [existingId]: store the new one with [status] and turn
         * the existing one (and anything linked to it) into its DUPLICATE.
         */
        data class ReplacesExisting(val existingId: Long, val rule: Rule, val status: TxnStatus) : Resolution
    }

    /**
     * Checks [new] against [existing], the stored non-duplicate transactions of the same type and amount
     * that share its reference number or fall within [WINDOW_MILLIS] of it. Rules are checked in order.
     *
     * Rule 2 also requires the same direction: a transfer between the owner's own accounts produces a
     * debit and a credit with one UTR, and both sides count.
     */
    fun resolve(new: TransactionEntity, existing: List<TransactionEntity>): Resolution {
        val candidates = existing.filter {
            it.id != new.id && it.status != TxnStatus.DUPLICATE.name &&
                it.type == new.type && it.amountPaise == new.amountPaise
        }
        val newRef = SmsParser.normalizeRef(new.refNo)
        val sameRef = newRef?.let { ref -> candidates.firstOrNull { SmsParser.normalizeRef(it.refNo) == ref } }
        if (sameRef != null) return keepBetter(new, sameRef, Rule.SAME_REF)

        val sameAccountAndTime = if (new.type == DEBIT && new.accountLast4 != null) {
            candidates
                .filter {
                    it.type == DEBIT &&
                        it.accountLast4 == new.accountLast4 &&
                        kotlin.math.abs(it.date - new.date) <= WINDOW_MILLIS &&
                        !(it.refNo != null && newRef != null && SmsParser.normalizeRef(it.refNo) != newRef)
                }
                .minByOrNull { kotlin.math.abs(it.date - new.date) }
        } else {
            null
        }
        if (sameAccountAndTime != null) return keepBetter(new, sameAccountAndTime, Rule.SAME_AMOUNT_ACCOUNT_TIME)

        // A UPI app's message can arrive before or after the bank's; the bank's sender header tells them apart.
        val newFromBank = Bank.fromHeader(new.bank) != null
        val bankAndApp = candidates
            .filter {
                (Bank.fromHeader(it.bank) != null) != newFromBank &&
                    kotlin.math.abs(it.date - new.date) <= WINDOW_MILLIS &&
                    !conflicts(it.payingBank, new.payingBank) &&
                    !conflicts(it.accountLast4, new.accountLast4) &&
                    !conflicts(SmsParser.normalizeRef(it.refNo), newRef) &&
                    !conflicts(upiId(it.payeeKey), upiId(new.payeeKey))
            }
            .minByOrNull { kotlin.math.abs(it.date - new.date) }
        if (bankAndApp != null) return keepBetter(new, bankAndApp, Rule.BANK_AND_APP)

        return Resolution.Unique
    }

    /** True when both sides name the field and name different values; a missing value never conflicts. */
    private fun conflicts(a: String?, b: String?): Boolean = a != null && b != null && a != b

    /** The UPI ID of a "vpa:" payee key; a merchant name is spelled differently by each sender, so it is not compared. */
    private fun upiId(payeeKey: String?): String? = payeeKey?.takeIf { it.startsWith("vpa:") }

    private fun keepBetter(new: TransactionEntity, old: TransactionEntity, rule: Rule): Resolution {
        // If either message marks the payment as a card bill payment, the one kept stays excluded.
        val excluded = new.status == TxnStatus.EXCLUDED.name || old.status == TxnStatus.EXCLUDED.name
        val status = if (excluded) TxnStatus.EXCLUDED else TxnStatus.COUNTED
        return if (filledFields(new) > filledFields(old)) {
            Resolution.ReplacesExisting(old.id, rule, status)
        } else {
            Resolution.NewIsDuplicate(old.id, rule, status)
        }
    }

    fun filledFields(t: TransactionEntity): Int =
        listOf(t.accountLast4, t.merchant, t.refNo, t.bank).count { !it.isNullOrBlank() }

    private const val DEBIT = "DEBIT"
}
