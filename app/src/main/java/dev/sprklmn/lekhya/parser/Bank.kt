package dev.sprklmn.lekhya.parser

/**
 * A bank or card issuer whose account a payment was paid from or into. Stored on the transaction as the enum name;
 * null means unknown, which is the answer for a UPI app's message and for a bank not listed here.
 *
 * A payment is attributed by its sender's DLT header ("AX-HDFCBK-S" is HDFCBK). When the header names no listed bank,
 * the body is read only for the owner's own account: "from your HDFC Bank A/c XX1234". A payee's account ("to HDFC
 * Bank A/c") never counts, so a payment is never attributed to a bank it did not come from.
 */
enum class Bank(
    val label: String,
    /** DLT headers (six characters, without the operator prefix or the -S suffix) that name this bank. */
    val headers: Set<String>,
    /** Matches the owner's own account in a message body, e.g. "your HDFC Bank A/c". */
    private val ownAccount: Regex,
) {
    HDFC("HDFC", setOf("HDFCBK"), ownAccountRegex("HDFC Bank")),
    SBI("SBI", setOf("SBIINB", "SBIUPI", "ATMSBI", "CBSSBI"), ownAccountRegex("SBI|State Bank of India")),
    ICICI("ICICI", setOf("ICICIB", "ICICIT"), ownAccountRegex("ICICI")),
    KOTAK("Kotak", setOf("KOTAKB"), ownAccountRegex("Kotak(?: Mahindra)?(?: Bank)?")),
    AXIS("Axis", setOf("AXISBK"), ownAccountRegex("Axis Bank")),

    /** The meal card, formerly Sodexo. */
    PLUXEE("Pluxee", setOf("PLUXEE", "SODEXO"), ownAccountRegex("Pluxee|Sodexo")),
    ;

    companion object {
        /** The bank with [header] in its [headers], compared upper case; null for none. */
        fun fromHeader(header: String?): Bank? = header?.uppercase()?.let { h -> entries.firstOrNull { h in it.headers } }

        /** The bank whose owner's account [text] names, e.g. "your Axis Bank A/c"; null when none does. */
        fun fromOwnAccount(text: String): Bank? = entries.firstOrNull { it.ownAccount.containsMatchIn(text) }

        /**
         * The bank a payment came from: [header] (the sender's DLT header) names one, else the owner's own account named
         * in [text]. Null when neither does, which is what a UPI app's message usually gets.
         */
        fun of(header: String, text: String): Bank? = fromHeader(header) ?: fromOwnAccount(text)

        /** The bank stored under [name] (its enum name), or null for none or an unknown name. */
        fun named(name: String?): Bank? = entries.firstOrNull { it.name == name }
    }
}

private fun ownAccountRegex(bankName: String) =
    Regex("""(?i)\b(?:your|ur)\s+(?:$bankName)\s+(?:bank\s+)?(?:a/c|ac|acct|account|card)\b""")
