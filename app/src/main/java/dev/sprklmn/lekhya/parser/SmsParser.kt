package dev.sprklmn.lekhya.parser

import java.text.Normalizer

/**
 * One SMS as read from the inbox or the live receiver.
 *
 * [id] is the inbox `_id` (null for a live message until a rescan matches it). [date] is when the phone
 * received the message; [dateSent] is the service-centre timestamp, which the inbox (`date_sent`) and
 * the live receiver (`SmsMessage.timestampMillis`) report identically, so it is the time used for the
 * duplicate hash.
 */
data class RawSms(
    val id: Long?,
    val sender: String,
    val body: String,
    val date: Long,
    val dateSent: Long = date,
)

enum class TxnType { DEBIT, CREDIT }

/** A well-known kind of payment, named by the message's keywords. Stored as the enum name. */
enum class TxnHint {
    /** Cash taken out at an ATM (debit). */
    ATM,

    /** A loan or EMI instalment, or a NACH / ECS / ACH debit that is not for an insurance premium or a SIP. */
    LOAN,

    /** A SIP or mutual fund purchase (debit). */
    SIP,

    /** A FASTag recharge or toll. */
    FASTAG,

    /** Salary (credit). */
    SALARY,

    /** A refund or reversal (credit). */
    REFUND,

    /** Interest paid by the bank (credit). */
    INTEREST,

    /** Cashback (credit). */
    CASHBACK,

    /** A UPI AutoPay, e-mandate or standing instruction carried out (debit): a sign the payment recurs. */
    MANDATE,
}

/** Why a message is not a transaction. Stored as the enum name. */
enum class RejectReason {
    /** Sender is a phone number or not a bank-style header (step 2). */
    NOT_BANK_SENDER,

    /** Sender header ends in -P, the promotional traffic type (step 2). */
    PROMO_SENDER,

    /** One-time password or verification code (step 3). */
    OTP,

    /**
     * A debit that has not happened yet: "will be debited", "is scheduled" (step 3); or a credit or refund
     * that is still pending and binds no completed verb: "will be credited", "initiated" (step 4).
     */
    FUTURE,

    /** Bill or statement reminder: "is due", "minimum amount due", "statement" (step 3). */
    BILL_REMINDER,

    /** Failed, declined or unsuccessful payment (step 3). */
    FAILED,

    /** Offer or marketing text: "cashback up to", "pre-approved", "apply now" (step 3). */
    PROMO,

    /** Neither a debit nor a credit word (step 4). */
    NO_DIRECTION,

    /** No amount left once balance and limit phrases are removed (step 4). */
    NO_AMOUNT,

    /** A collect or payment request: "has sent you a UPI Mandate collect request of Rs 999" (step 4). */
    REQUEST,

    /** A mandate or autopay set-up, pre-debit notice, pause or revoke; not the debit itself (step 4). */
    MANDATE,

    /** A bill, EMI or card due notice: "due date", "pay by", "ignore if already paid" (step 4). */
    BILL_NOTICE,

    /**
     * Has an amount and a direction word, but no completed debit or credit is attached to the amount, e.g. a
     * biller's "Payment of Rs 649.56 for Airtel mobile has been received" (step 4).
     */
    NOT_COMPLETED,
    ;

    /** True when the message was not recognised, as opposed to recognised as a non-transaction. */
    val isParseFailure: Boolean
        get() = this == NO_DIRECTION || this == NO_AMOUNT || this == NOT_COMPLETED ||
            this == NOT_BANK_SENDER || this == PROMO_SENDER
}

sealed class ParseResult {
    data class Txn(
        val type: TxnType,
        /** Money is integer paise, never a floating-point type: ₹450.00 is 45000. */
        val amountPaise: Long,
        val accountLast4: String?,
        /** Cleaned merchant name or UPI ID. */
        val merchant: String?,
        val refNo: String?,
        /** Sender header, e.g. HDFCBK. */
        val bank: String?,
        /** The bank the payment was paid from or into, from the sender or the owner's account in the body; null when unknown. */
        val payingBank: Bank? = null,
        val date: Long,
        /** A credit card bill payment, which is kept out of the totals. */
        val cardBillPayment: Boolean = false,
        /**
         * Who the money went to or came from, exactly enough to tell two payees apart: "vpa:" and the UPI ID in
         * lower case, else "name:" and the merchant in upper case. Null when the message names neither.
         */
        val payeeKey: String? = null,
        /** The kind of payment its keywords name, if any. */
        val hint: TxnHint? = null,
    ) : ParseResult()

    data class Rejected(val reason: RejectReason) : ParseResult()
}

/**
 * Turns a bank SMS into a [ParseResult.Txn] or a [ParseResult.Rejected] with a reason. Pure Kotlin with no
 * Android dependencies, so it runs in plain JVM unit tests.
 */
class SmsParser(private val templates: Map<String, BankTemplate> = BankTemplates.ALL) {

    fun parse(sms: RawSms): ParseResult {
        // 1. Normalize: collapse whitespace, unify currency markers, keep a lowercase copy for keywords.
        val text = normalize(sms.body)
        val lower = text.lowercase()

        // 2. Sender filter.
        val bank = when (val sender = senderHeader(sms.sender)) {
            is SenderCheck.Rejected -> return ParseResult.Rejected(sender.reason)
            is SenderCheck.Bank -> sender.header
        }

        // 3. Reject non-transactions.
        rejectionReason(lower)?.let { return ParseResult.Rejected(it) }

        // 5 (applied first, so step 4 binds to the real amount). Strip balance and limit phrases so a
        // balance is never read as the transaction amount.
        val stripped = stripBalances(text)

        // 4. Require evidence of a completed debit or credit: a direction verb attached to an amount. That
        // amount is the transaction amount.
        val generic = when (val bound = bind(stripped)) {
            null -> ParseResult.Rejected(unboundReason(stripped))
            // 6. Extract fields.
            else -> extract(bound.first, stripped, bound.second, bank, Bank.of(bank, stripped), sms.date)
        }

        // 7. Bank template overrides the generic result.
        val result = templates[bank]?.apply(sms, text, generic) ?: generic

        // 8. Return.
        return result
    }

    private fun extract(
        type: TxnType,
        stripped: String,
        amountMatch: MatchResult,
        bank: String,
        payingBank: Bank?,
        date: Long,
    ): ParseResult {
        val amount = amountMatch.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let(::parsePaise)
        if (amount == null || amount <= 0L) return ParseResult.Rejected(RejectReason.NO_AMOUNT)
        return ParseResult.Txn(
            type = type,
            amountPaise = amount,
            accountLast4 = Patterns.ACCOUNT.find(stripped)?.groupValues?.get(1),
            merchant = merchant(stripped),
            refNo = refNo(stripped),
            bank = bank,
            payingBank = payingBank,
            date = date,
            cardBillPayment = Patterns.CARD_BILL_PAYMENT.containsMatchIn(stripped),
            payeeKey = payeeKey(type, stripped),
            hint = hint(type, stripped),
        )
    }

    companion object {
        /**
         * Version of the parsing rules. Bump it when a change should apply to messages already stored: the
         * app re-parses them once after an update ([dev.sprklmn.lekhya.data.Repository.reparseStored]).
         * 2: step 4 requires a verb attached to an amount.
         * 3: "received" needs the owner's account or card as the destination; pending credits and refunds do
         *    not count.
         * 4: references in more shapes ("(UPI 615203940498)", "Ref No ..."), stored normalized, so one payment
         *    reported by two banks merges.
         * 5: the merchant comes from a "to <UPI ID>" payee, and a bare number (a helpline) is never a merchant.
         * 6: every transaction gets a payee key and a hint.
         * 7: every transaction gets the bank it was paid from, and a bank's message merges with a UPI app's for the
         *    same payment, whichever arrives first ([dev.sprklmn.lekhya.data.Dedup.Rule.BANK_AND_APP]).
         * 8: a debit made by a UPI AutoPay, e-mandate or standing instruction gets the [TxnHint.MANDATE] hint, and
         *    ICICI's messages get their bank.
         * 9: more bound shapes (Dr/Cr, "credited:Rs", slash-laid card alerts, "debit:Rs", "credit of Rs ... in your
         *    account", "X has received Rs ... from your A/c", "txn of Rs ... was successful" on the owner's card),
         *    NFKC text, "OTP123456" is an OTP, a refund of a failed payment and a footer "statement" no longer
         *    reject, and "sent to your A/c", interest on a deposit and a beneficiary's credit report are no longer
         *    misread; a merchant ends before a date, so HDFC's "UPI Mandate: Sent Rs ... To Google Play 20/10/26"
         *    has a payee.
         */
        const val RULES_VERSION = 9

        /**
         * The transaction reference in [text], normalized with [normalizeRef]. A UPI or IMPS RRN or a UTR wins over
         * a bank's own transaction id; among equals the first one wins.
         */
        fun refNo(text: String): String? {
            val matches = Patterns.REF_NO.findAll(text) + Patterns.BARE_REF_NO.findAll(text)
            val best = matches.sortedWith(
                compareBy<MatchResult> { if (Patterns.NETWORK_REF_KEYWORD.containsMatchIn(it.groupValues[1])) 0 else 1 }
                    .thenBy { it.range.first },
            ).firstOrNull()
            return best?.let { normalizeRef(it.groupValues[2]) }
        }

        /**
         * A reference in the form references are compared in: letters and digits only, upper case, without the
         * leading zeros some banks pad with. Null when nothing is left.
         */
        fun normalizeRef(ref: String?): String? =
            ref?.filter { it.isLetterOrDigit() }?.uppercase()?.trimStart('0')?.ifEmpty { null }

        /**
         * NFKC first: SBI Card writes words in Unicode mathematical letters ("𝗌𝗉𝖾𝗇𝗍"), and some senders use
         * full-width digits. Both become plain ASCII before any pattern runs.
         */
        fun normalize(body: String): String =
            Normalizer.normalize(body, Normalizer.Form.NFKC)
                .replace(Patterns.WHITESPACE, " ").trim().replace(Patterns.CURRENCY, "Rs ")

        fun stripBalances(text: String): String =
            text.replace(Patterns.BALANCE, " ").replace(Patterns.BARE_BALANCE, " ")

        /** True when [body] mentions a rupee amount (or SBI's "debited by 150.0") alongside a money word. */
        fun looksFinancial(body: String): Boolean {
            val text = normalize(body)
            val hasAmount = Patterns.AMOUNT.containsMatchIn(text) || Patterns.BARE_DIRECTION_AMOUNT.containsMatchIn(text)
            return hasAmount && Patterns.MONEY_WORDS.containsMatchIn(text)
        }

        internal sealed interface SenderCheck {
            data class Bank(val header: String) : SenderCheck
            data class Rejected(val reason: RejectReason) : SenderCheck
        }

        internal fun senderHeader(sender: String): SenderCheck {
            val trimmed = sender.trim()
            if (trimmed.isEmpty() || Patterns.PHONE_NUMBER.matches(trimmed)) {
                return SenderCheck.Rejected(RejectReason.NOT_BANK_SENDER)
            }
            val match = Patterns.SENDER_ID.matchEntire(trimmed)
                ?: return SenderCheck.Rejected(RejectReason.NOT_BANK_SENDER)
            val header = match.groupValues[1].uppercase()
            // A header needs at least one letter; all-digit IDs are short codes, not bank headers.
            if (header.none { it.isLetter() }) return SenderCheck.Rejected(RejectReason.NOT_BANK_SENDER)
            if (match.groupValues[2].equals("P", ignoreCase = true)) {
                return SenderCheck.Rejected(RejectReason.PROMO_SENDER)
            }
            return SenderCheck.Bank(header)
        }

        internal fun rejectionReason(lower: String): RejectReason? = when {
            Patterns.OTP.containsMatchIn(lower) -> RejectReason.OTP
            Patterns.FUTURE.containsMatchIn(lower) -> RejectReason.FUTURE
            Patterns.BILL_REMINDER.containsMatchIn(lower) -> RejectReason.BILL_REMINDER
            Patterns.FAILED.containsMatchIn(lower) -> RejectReason.FAILED
            Patterns.OFFER.containsMatchIn(lower) -> RejectReason.PROMO
            else -> null
        }

        /**
         * The first direction verb attached to an amount, with its match (whose first non-empty group is the
         * amount). Null when no verb is attached to an amount.
         */
        internal fun bind(text: String): Pair<TxnType, MatchResult>? {
            val verbDebits = Patterns.BOUND_DEBIT.findAll(text).filterNot {
                Patterns.INTEREST_BEFORE.containsMatchIn(text.substring(0, it.range.first))
            }
            val completedPayments = Patterns.COMPLETED_PAYMENT.findAll(text).filter {
                Patterns.OWNER_INSTRUMENT.containsMatchIn(sentenceOf(text, it))
            }
            val debit = (verbDebits + completedPayments).minByOrNull { it.range.first }
            // The payee confirming what the owner paid is not money coming in; a card issuer's confirmation
            // still binds so the bill payment is kept as excluded.
            val cardBill = Patterns.CARD_BILL_PAYMENT.containsMatchIn(text)
            val receipts = if (cardBill) emptySet() else Patterns.PAYEE_RECEIPT.findAll(text).map { it.range.last }.toSet()
            val credit = Patterns.BOUND_CREDIT.findAll(text).firstOrNull {
                val ownerCredit = !Patterns.RECEIVED.containsMatchIn(it.value) ||
                    Patterns.OWNER_DESTINATION.containsMatchIn(sentenceOf(text, it))
                val beneficiary = Patterns.BENEFICIARY_AFTER.containsMatchIn(text.substring(it.range.last + 1))
                !beneficiary && (cardBill || (it.range.last !in receipts && ownerCredit))
            }
            return when {
                debit != null && (credit == null || debit.range.first <= credit.range.first) -> TxnType.DEBIT to debit
                credit != null -> TxnType.CREDIT to credit
                else -> null
            }
        }

        /** The sentence around [match], split at [Patterns.SENTENCE_END], so "Rs 500.00" and "A/c No. 1234" do not split. */
        private fun sentenceOf(text: String, match: MatchResult): String {
            val ends = Patterns.SENTENCE_END.findAll(text).toList()
            val start = ends.lastOrNull { it.range.last < match.range.first }?.let { it.range.last + 1 } ?: 0
            val end = ends.firstOrNull { it.range.first >= match.range.last }?.range?.first ?: text.length
            return text.substring(start, end)
        }

        /** Why nothing bound. The notice reasons apply only here, so a mandate that executes still counts. */
        internal fun unboundReason(text: String): RejectReason = when {
            !Patterns.DEBIT_WORDS.containsMatchIn(text) && !Patterns.CREDIT_WORDS.containsMatchIn(text) -> RejectReason.NO_DIRECTION
            !Patterns.AMOUNT.containsMatchIn(text) && !Patterns.BARE_DIRECTION_AMOUNT.containsMatchIn(text) -> RejectReason.NO_AMOUNT
            Patterns.REQUEST.containsMatchIn(text) -> RejectReason.REQUEST
            Patterns.MANDATE.containsMatchIn(text) -> RejectReason.MANDATE
            Patterns.BILL_NOTICE.containsMatchIn(text) -> RejectReason.BILL_NOTICE
            Patterns.PENDING.containsMatchIn(text) -> RejectReason.FUTURE
            else -> RejectReason.NOT_COMPLETED
        }

        /** "2,499.00" → 249900, "1,200" → 120000, "450.5" → 45050. Null when it is not a number. */
        fun parsePaise(amount: String): Long? {
            val digits = amount.replace(",", "")
            val parts = digits.split('.')
            if (parts.size > 2 || parts[0].isEmpty() || parts[0].any { !it.isDigit() }) return null
            val rupees = parts[0].toLongOrNull() ?: return null
            val fraction = parts.getOrNull(1).orEmpty()
            if (fraction.length > 2 || fraction.any { !it.isDigit() }) return null
            return rupees * 100 + fraction.padEnd(2, '0').toLong()
        }

        /**
         * The payee: a "to <UPI ID>" first, then a named merchant, then any UPI ID. A candidate without a letter
         * is never a merchant, so a helpline footer such as "SMS BLOCK UPI to 7308080808" is skipped.
         */
        internal fun merchant(text: String): String? {
            val payee = Patterns.PAYEE_UPI_ID.find(text)?.groupValues?.get(1)?.let(::cleanMerchant)
            if (payee != null && payee.any(Char::isLetter)) return payee
            namedMerchant(text)?.let { return it }
            return Patterns.UPI_ID.find(text)?.value?.let(::cleanMerchant)?.takeIf { it.any(Char::isLetter) }
        }

        /** A merchant named in words ("at AMAZON", "to SWIGGY LTD"), cleaned; null for a bare number such as a helpline. */
        private fun namedMerchant(text: String): String? =
            Patterns.MERCHANT.find(text)?.groupValues?.get(1)?.let(::cleanMerchant)?.takeIf { it.any(Char::isLetter) }

        /**
         * The payee's identity, in the order [merchant] reads it but keeping the UPI ID whole, so rahul1@ybl and
         * rahul.2@okaxis stay two payees, and a phone-number UPI ID, which has no merchant, still has a key:
         * the UPI ID the money went to (a debit) or came from (a credit), then a named merchant, then any other
         * UPI ID. A helpline number is never a key: it has no '@' and no letter.
         */
        internal fun payeeKey(type: TxnType, text: String): String? {
            val directed = when (type) {
                TxnType.DEBIT -> listOf(Patterns.PAYEE_UPI_ID)
                TxnType.CREDIT -> listOf(Patterns.PAYER_UPI_ID, Patterns.PAYEE_UPI_ID)
            }
            directed.firstNotNullOfOrNull { upiIdIn(text, it) }?.let { return "vpa:" + it.lowercase() }
            namedMerchant(text)?.let { return "name:" + it.uppercase() }
            return upiIdIn(text, Patterns.UPI_ID)?.let { "vpa:" + it.lowercase() }
        }

        /** The first UPI ID [pattern] finds (its group 1, else the whole match) that is a payee's, not a mandate's or an e-mail address. */
        private fun upiIdIn(text: String, pattern: Regex): String? = pattern.findAll(text).firstNotNullOfOrNull { match ->
            val id = (if (match.groups.size > 1) match.groups[1] else null) ?: match.groups[0]!!
            id.value.takeUnless {
                Patterns.MANDATE_ID_BEFORE.containsMatchIn(text.substring(0, id.range.first)) ||
                    Patterns.EMAIL_DOMAIN_AFTER.containsMatchIn(text.substring(id.range.last + 1))
            }
        }

        private val DEBIT_HINTS = listOf(
            TxnHint.FASTAG to Patterns.HINT_FASTAG,
            TxnHint.ATM to Patterns.HINT_ATM,
            TxnHint.SIP to Patterns.HINT_SIP,
            TxnHint.LOAN to Patterns.HINT_LOAN,
            TxnHint.MANDATE to Patterns.MANDATE,
        )
        private val CREDIT_HINTS = listOf(
            TxnHint.REFUND to Patterns.HINT_REFUND,
            TxnHint.CASHBACK to Patterns.HINT_CASHBACK,
            TxnHint.INTEREST to Patterns.HINT_INTEREST,
            TxnHint.SALARY to Patterns.HINT_SALARY,
            TxnHint.FASTAG to Patterns.HINT_FASTAG,
        )

        /** The kind of payment [text]'s keywords name: the first of the direction's hints that matches. */
        internal fun hint(type: TxnType, text: String): TxnHint? {
            val hints = if (type == TxnType.DEBIT) DEBIT_HINTS else CREDIT_HINTS
            return hints.firstOrNull { (hint, pattern) ->
                pattern.containsMatchIn(text) && !(hint == TxnHint.LOAN && Patterns.HINT_NOT_LOAN.containsMatchIn(text))
            }?.first
        }

        /** "swiggy@icici" → "Swiggy", "VPA AMAZON PAY on" → "Amazon Pay". */
        fun cleanMerchant(raw: String): String {
            var name = raw.trim()
            if ('@' in name) {
                name = name.substringBefore('@').replace(Patterns.UPI_HANDLE_DIGITS, "")
                name = name.replace('.', ' ').replace('_', ' ').replace('-', ' ')
            }
            name = name.replace(Patterns.MERCHANT_PREFIX, "").replace(Patterns.MERCHANT_TRAILING, "")
            name = name.trim(' ', '.', '-', '&').replace(Patterns.WHITESPACE, " ")
            return name.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { word ->
                word.lowercase().replaceFirstChar { it.titlecase() }
            }
        }
    }
}
