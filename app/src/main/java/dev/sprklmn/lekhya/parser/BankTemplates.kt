package dev.sprklmn.lekhya.parser

/**
 * Step 7 of the parser: a per-bank override of the generic result. A template is added only when the
 * generic rules get a bank's messages wrong, so the registry starts empty; the labeled test set
 * (README, "Adding labeled SMS") shows which banks need one.
 */
fun interface BankTemplate {
    /**
     * Returns the result for this bank's message, given the generic one. [normalized] is the text after
     * step 1. Return [generic] unchanged when the template does not apply to this message.
     */
    fun apply(sms: RawSms, normalized: String, generic: ParseResult): ParseResult
}

object BankTemplates {
    /** Templates keyed by the 6-character sender header, e.g. "HDFCBK". */
    val ALL: Map<String, BankTemplate> = emptyMap()
}
