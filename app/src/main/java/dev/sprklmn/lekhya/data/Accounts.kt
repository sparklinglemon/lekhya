package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.parser.Bank

/**
 * One of the user's accounts or cards, as far as its messages tell: [bank] is a [Bank] name, else the sender header
 * of a bank Lekhya does not list ("IDFCFB"), and [last4] its last 4 digits, null when the messages give none ("HDFC,
 * no account number"). Worked out on read from parsed columns, never stored on a transaction; the user's name for it
 * is stored apart, under [text].
 */
data class AccountKey(val bank: String, val last4: String?) {
    /** How it is stored and filtered by: "HDFC/4821", or "HDFC/" with no digits. */
    val text: String get() = "$bank/${last4.orEmpty()}"

    /** The listed bank, for its mark; null for a bank Lekhya does not list. */
    val listedBank: Bank? get() = Bank.named(bank)

    /** What Lekhya calls it when the user has not named it: "HDFC ••4821", or "HDFC" with no digits. */
    val label: String get() = listOfNotNull(listedBank?.label ?: bank, last4?.let { "••$it" }).joinToString(" ")

    companion object {
        /**
         * The account a payment of [payingBank] (else sender header [header]) and [last4] was paid from or into. Digits
         * alone are enough, under the header; a bank alone is enough when it is a listed one. Null when the messages
         * name neither, as a UPI app's usually do.
         */
        fun of(payingBank: Bank?, header: String?, last4: String?): AccountKey? = when {
            payingBank != null -> AccountKey(payingBank.name, last4)
            last4 != null && !header.isNullOrBlank() -> AccountKey(header.uppercase(), last4)
            else -> null
        }

        /** The key stored as [text]; null for text no version of Lekhya writes. */
        fun parse(text: String): AccountKey? {
            val bank = text.substringBefore('/', missingDelimiterValue = "")
            if (bank.isEmpty()) return null
            return AccountKey(bank, text.substringAfter('/').ifEmpty { null })
        }
    }
}

/**
 * One account's share of a month: [spentPaise] is what it adds to Spent, [receivedPaise] to Received, from [count]
 * payments that count. [account] is null for the payments whose account is unknown; [name] is the user's name for it.
 */
data class AccountSpend(
    val account: AccountKey?,
    val name: String?,
    val spentPaise: Long,
    val receivedPaise: Long,
    val count: Int,
) {
    /** The user's name, else Lekhya's label, else "Unknown account". */
    val label: String get() = name ?: account?.label ?: UNKNOWN

    companion object {
        const val UNKNOWN = "Unknown account"
    }
}

/** The By account card. */
object AccountBreakdown {
    /**
     * The counted payments dated in [range], summed per account, the most spent first, then the most received, with the
     * unknown account last. Left-out payments and fully refunded ones add nothing, so the spent column adds up to Spent
     * and the received column to Received. An account with neither is not listed.
     */
    fun of(payments: List<Payment>, range: MonthRange, names: Map<String, String> = emptyMap()): List<AccountSpend> {
        val counted = payments.filter { it.countedPaise > 0 && it.txn.date >= range.start && it.txn.date < range.end }
        val rows = counted.groupBy { it.account }.map { (account, group) ->
            AccountSpend(
                account = account,
                name = account?.let { names[it.text] },
                spentPaise = group.filter { it.txn.type == "DEBIT" }.sumOf { it.countedPaise },
                receivedPaise = group.filter { it.txn.type == "CREDIT" }.sumOf { it.countedPaise },
                count = group.size,
            )
        }
        return rows.sortedWith(
            compareBy<AccountSpend> { it.account == null }
                .thenByDescending { it.spentPaise }
                .thenByDescending { it.receivedPaise }
                .thenBy { it.account?.text },
        )
    }
}

/** An account seen in any payment, for the Accounts screen: its name, how many payments name it, and the newest. */
data class AccountUse(val account: AccountKey, val name: String?, val payments: Int, val lastDate: Long) {
    val label: String get() = name ?: account.label
}

object AccountUses {
    /** Every known account, the most recently used first. Duplicates are part of their payment and not counted again. */
    fun of(payments: List<Payment>, names: Map<String, String>): List<AccountUse> =
        payments.mapNotNull { p -> p.account?.let { it to p } }
            .groupBy({ it.first }, { it.second })
            .map { (account, group) -> AccountUse(account, names[account.text], group.size, group.maxOf { it.txn.date }) }
            .sortedWith(compareByDescending<AccountUse> { it.lastDate }.thenBy { it.account.text })
}
