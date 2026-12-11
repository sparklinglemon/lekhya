package dev.sprklmn.lekhya.parser

/**
 * Regexes and keyword lists used by [SmsParser]. They run on the normalized text, where every currency
 * marker (`Rs`, `Rs.`, `INR`, `₹`) has already been rewritten to `Rs `.
 */
object Patterns {
    // Step 1: currency markers directly in front of a number. The lookbehind keeps "rs" inside words
    // such as "hours 5" from matching.
    val CURRENCY = Regex("""(?i)(?<![a-z])(?:rs\.?|inr|₹)\s*(?=\d)""")
    val WHITESPACE = Regex("""\s+""")

    // Step 2: sender IDs such as AX-HDFCBK-S, JM-SBIUPI-T, VM-ICICIB or a bare HDFCBK. Group 1 is the
    // 6-character header, group 2 the optional traffic-type suffix (S service, T transactional, P promo).
    val SENDER_ID = Regex("""^(?:[A-Z0-9]{2}-)?([A-Z0-9]{6})(?:-([A-Z]))?$""", RegexOption.IGNORE_CASE)
    val PHONE_NUMBER = Regex("""^\+?[\d\s\-]+$""")

    // Step 3: non-transactions, checked in this order.
    val OTP = Regex("""(?i)\b(?:otp|one[\s-]time password|verification code)\b""")
    val FUTURE = Regex("""(?i)\b(?:will be (?:debited|deducted|charged)|is scheduled)\b""")
    val BILL_REMINDER = Regex("""(?i)\b(?:is due|(?:minimum|min\.?) (?:amount|amt)\.? due|statement)\b""")
    val FAILED = Regex("""(?i)\b(?:failed|declined|unsuccessful)\b""")
    val OFFER = Regex("""(?i)(?:\bcashback (?:of )?up ?to\b|\bpre-?approved\b|\bapply now\b)""")

    // Step 4: evidence of a completed debit or credit. A direction verb counts only when it is attached to
    // an amount: "Rs 999.00 debited", "Rs 500 has been successfully debited", "debited by 150.0",
    // "Paid Rs 120", "purchase of Rs 1,000", "Debited from A/c XX1234 for Rs 500". The same verb anywhere
    // else in the message ("has sent you a collect request", "ignore if already paid") is not evidence.
    // The first non-empty group of a match is the bound amount.
    val BOUND_DEBIT = bound(DEBIT_VERB)
    val BOUND_CREDIT = bound(CREDIT_VERB, COMPLETED_REFUND)

    // "Payment of Rs 649.56 has been received": the payee (a biller, merchant or card issuer) confirming
    // what the owner paid, not money coming in. Never a credit.
    val PAYEE_RECEIPT = Regex("""(?i)\bpayment\s+of\s+$AMT\s*$AUX\breceived\b""")

    // "received" is money coming in only when the owner's account or card is where the money went, in the
    // same sentence: "in A/c XX1234", "to your account", "A/c XX1234 has received". Without one, "We have
    // received payment of Rs 649.56", "Rs 649.56 received towards your Airtel bill" and "received payment
    // ... from your card ending 5678" are payee receipts in any word order.
    val RECEIVED = Regex("""(?i)\breceived\b""")
    val OWNER_DESTINATION = Regex(
        """(?i)\b(?:in|to|into)\s+(?:(?:your|ur)\s+)?(?:(?:[a-z]+\s+)?bank\s+)?(?:a/c|ac|acct|account|card)\b|\b(?:a/c|ac|acct|account|card)\.?(?:\s*no\.?)?\s*[x*]*\d{3,6}\s+(?:(?:has|is|was|got)\s+(?:been\s+)?)?(?:credited|received)\b""",
    )

    // A credit or refund that has not happened yet: "will be credited", "refund has been initiated", "is
    // being processed", "will reflect within 2-4 business days". A pending verb never binds (NOT_DONE), so
    // this only names the reason (FUTURE) when nothing bound; "Rs 2,000 credited ... It will reflect
    // shortly" still counts.
    val PENDING = Regex(
        """(?i)\b(?:(?:will|shall|to) be (?:credited|refunded|deposited|reversed)|(?:has been|have been|is being|is|was) initiated|refund initiated|(?:is|are) being (?:processed|credited|refunded|reversed)|under process(?:ing)?|will (?:be )?reflect(?:ed)?|(?:with)?in \d+(?:\s*-\s*\d+)? (?:working |business )?days)\b""",
    )

    // ". " ends a sentence unless it closes an abbreviation: "A/c. No. XX1234", "Rs. 500", "Mr. Ramesh", "Pvt. Ltd.".
    val SENTENCE_END = Regex("""(?i)(?<!\b(?:no|nos|a/c|ac|acct|rs|inr|mr|mrs|ms|dr|m/s|pvt|ltd|co|st|sr|jr))\.\s""")

    // Direction words anywhere in the text. Used only to explain a rejection (NO_DIRECTION) and by the
    // falsification test, never to accept a message.
    val DEBIT_WORDS = Regex(
        """(?i)\b(?:debited|spent|paid|sent|withdrawn|purchase|deducted|transferred to)\b""",
    )
    val CREDIT_WORDS = Regex("""(?i)\b(?:credited|received|deposited|refund(?:ed)?|reversed)\b""")

    // Why nothing bound, checked in this order once binding fails. A mandate that executes ("Rs 999.00
    // debited ... towards UPI Mandate") binds first and counts; only its set-up, collect request,
    // pre-debit notice, pause and revoke messages reach these. A mandate collect request is a REQUEST.
    val REQUEST = Regex(
        """(?i)\b(?:collect request|payment request|money request|has requested|requested (?:by|from)|request(?:ed)? (?:of|for) rs)\b""",
    )
    val MANDATE = Regex("""(?i)\b(?:e-?mandate|mandate|auto-?pay|standing instruction|umrn|umn)\b""")
    val BILL_NOTICE = Regex(
        """(?i)\b(?:bill (?:for|of)|bill (?:has been |is )?generated|due date|due (?:on|by)|(?:total )?(?:amount|amt)\.? due|payable|pay by|ignore if (?:already )?paid)\b""",
    )

    // Step 5: balance and limit phrases, removed before any amount is read. BALANCE is the plan's
    // starting pattern; BARE_BALANCE also catches "Bal: Rs 500" and "Balance is Rs 500" without a prefix.
    // BARE_BALANCE requires the currency marker so it never swallows a nearby reference number.
    val BALANCE = Regex("""(?i)(avl|avbl|available|total)\.?\s*(bal|balance|lmt|limit)\.?[^\d]{0,12}[\d,]+(\.\d+)?""")
    val BARE_BALANCE = Regex("""(?i)\b(?:bal|balance)\b\s*[:.\-]?\s*(?:is\s+)?(?:of\s+)?rs\s*[\d,]+(?:\.\d+)?""")

    // Step 6: field extraction.
    val AMOUNT = Regex("""(?i)(?:rs\.?|inr|₹)\s*([\d,]+(?:\.\d{1,2})?)""")
    val ACCOUNT = Regex("""(?i)(?:a/c|acct|account|card)\D{0,15}(\d{4})\b""")
    val UPI_ID = Regex("""\b[\w.\-]{2,}@[a-z]{2,}\b""", RegexOption.IGNORE_CASE)
    // A payee given only as a UPI ID: "To arjunv731-1@okaxis", "to VPA swiggy@icici". Group 1 is the UPI ID.
    val PAYEE_UPI_ID = Regex("""(?i)\b(?:to|towards|at)\s+(?:vpa\s+)?([\w.\-]{2,}@[a-z]{2,})\b""")
    val MERCHANT = Regex(
        """(?i)\b(?:at|to|towards|info:?)\s+([a-z0-9 &.\-]{3,30}?)(?=\s+(?:on|via|ref|upi|avl|from)\b|\.|$)""",
    )

    // Payee identity (payee_key). The payer of a credit: "credited by Rs500 ... from ramesh@okaxis". Group 1 is the UPI ID.
    val PAYER_UPI_ID = Regex("""(?i)\b(?:from|by)\s+(?:vpa\s+)?([\w.\-]{2,}@[a-z]{2,})\b""")
    // A UPI ID that is no one's payee: a mandate's "UMN 8a1b2c3d@hdfcbank" (the text before it ends in this), or
    // an e-mail address such as care@hdfcbank.com (the text after it starts with this).
    val MANDATE_ID_BEFORE = Regex("""(?i)\b(?:umn|umrn)[\s:.#\-]*$""")
    val EMAIL_DOMAIN_AFTER = Regex("""(?i)^\.[a-z]""")

    // Hints: well-known kinds of payment, named by keywords. A debit is checked against DEBIT_HINTS, a credit
    // against CREDIT_HINTS, in order; the first match wins. A SIP is often collected by NACH, so SIP comes before
    // LOAN, and NACH for an insurance premium is not a loan. A debit's last hint is MANDATE (AutoPay, e-mandate,
    // standing instruction), so a SIP or an EMI collected by mandate keeps its own hint.
    val HINT_ATM = Regex("""(?i)\batm\b(?!\s+(?:cum\s+)?(?:debit\s+)?card)|\bcash\s+(?:withdrawal|withdrawn|wdl)\b""")
    val HINT_LOAN = Regex("""(?i)\b(?:nach|ecs|emi|loan|ach\s*-?\s*(?:dr|debit))\b""")
    val HINT_NOT_LOAN = Regex("""(?i)\b(?:premium|insurance|policy)\b""")
    val HINT_SIP = Regex("""(?i)\b(?:sip|mutual\s+funds?|systematic\s+investment)\b""")
    // "credited to your salary account" names the account, not the payment.
    val HINT_SALARY = Regex("""(?i)\bsalary\b(?!\s+(?:a/c|ac|acct|account))|\bpayroll\b""")
    val HINT_REFUND = Regex("""(?i)\b(?:refund(?:ed)?|reversal|reversed|reverted)\b""")
    val HINT_INTEREST = Regex("""(?i)\binterest\b(?![\s-]free)|\bint\.?\s?pd\b""")
    val HINT_CASHBACK = Regex("""(?i)\bcash\s?back\b""")
    val HINT_FASTAG = Regex("""(?i)\b(?:fastag|fast\s+tag|toll\s+plaza)\b""")

    // A transaction reference after a keyword: "UPI Ref 427512345678", "Ref No 615203940498", "Refno 406512345678",
    // "UTR No: 123456789", "IMPS Ref No. 427512345678", "UPI txn id 427512345678", "Reference number-1234567".
    // Only separators may sit between the keyword and the number, so "txn of Rs 123456" is not a reference.
    // Group 1 is the keyword phrase, group 2 the number.
    val REF_NO = Regex(
        """(?i)\b((?:upi|imps|neft|rtgs)?\s*(?:ref(?:erence)?|rrn|utr|txn|transaction)(?:\s*(?:ref(?:erence)?|rrn|utr|txn|transaction))?)$REF_SEP(?:(?:no|num|number|id)\b\.?)?$REF_SEP(\d{6,})(?!\d)""",
    )

    // HDFC's bare "(UPI 615203940498)": a payment network name directly before a 12-digit UPI or IMPS RRN.
    // The exact length keeps dates ("UPI 20261002") and shorter numbers out.
    val BARE_REF_NO = Regex("""(?i)\b(upi|imps)$REF_SEP(\d{12})(?![\d/-]\d|\d)""")

    // Keywords naming a UPI or IMPS RRN or a UTR, preferred over a bank's own "Txn ID" or "Ref" when both appear.
    val NETWORK_REF_KEYWORD = Regex("""(?i)\b(?:upi|imps|neft|rtgs|rrn|utr)\b""")

    // Credit card bill payments, flagged so they stay out of Spent (the card purchases already count).
    val CARD_BILL_PAYMENT = Regex(
        """(?i)\b(?:credit card (?:bill )?payment|towards (?:your )?(?:credit )?card|payment (?:of rs [\d,.]+ )?received (?:on|towards|for) (?:your )?(?:credit )?card)""",
    )

    // Merchant cleanup.
    val MERCHANT_PREFIX = Regex("""(?i)^(?:vpa|upi)\s+""")
    val MERCHANT_TRAILING = Regex("""(?i)(?:\s+(?:on|at|to|via|ref|upi|from|dated?)|\s+\d{1,2}[-/.]\d{1,2}(?:[-/.]\d{2,4})?)+$""")
    val UPI_HANDLE_DIGITS = Regex("""[\d.\-_]+$""")

    // Financial-looking text: a rupee amount plus a money word. Used to decide which rejected messages
    // from non-bank senders are worth keeping for the debug view, and which failed parses show as Unparsed.
    // BARE_DIRECTION_AMOUNT is SBI UPI's amount without a currency marker ("debited by 150.0").
    val MONEY_WORDS = Regex(
        """(?i)\b(?:debited|credited|spent|paid|sent|received|withdrawn|deposited|refund|a/c|acct|account|card|upi|txn|transaction)\b""",
    )
    val BARE_DIRECTION_AMOUNT = Regex("""(?i)\b(?:debited|credited)\s+(?:by|for|with)\s+\d""")

    // Building blocks of BOUND_DEBIT and BOUND_CREDIT. The text is normalized, so currency is "Rs " and
    // whitespace is single spaces.

    /** Separators allowed between a reference keyword and its number: "Ref:", "Ref# ", "(UPI 4275...)", "No.-". */
    private const val REF_SEP = """[\s:.#\-/()]*"""

    /** An amount with its currency marker. */
    private const val AMT = """rs\s*([\d,]+(?:\.\d{1,2})?)"""

    /** An amount without a currency marker; never part of a date, time or longer number such as a reference. */
    private const val BARE_AMT = """((?:\d{1,3}(?:,\d{2,3})+|\d{1,7})(?:\.\d{1,2})?)(?![\d,]|\.\d|[-/:]\d)"""

    /** Words allowed between an amount and the verb after it: "Rs 500 has been successfully debited". */
    private const val AUX = """(?:(?:has|have)\s+been\s+|is\s+|was\s+|got\s+|been\s+)?(?:successfully\s+)?"""

    /** Words allowed between a verb and the amount after it: "received a payment of Rs 500". */
    private const val FILLER = """(?:(?:a|an)\s+)?(?:(?:payment|amount|sum|transfer|txn|transaction)\s+of\s*)?"""

    /** One account or date between a verb and its amount: "Debited from A/c XX1234 for Rs 500". */
    private const val TOKEN =
        """(?:(?:your|ur)\s+)?(?:a/c|ac|acct|account|card)(?:\s*no\.?)?\s*[x*]*\d{3,6}|\d{1,2}[-/.](?:\d{1,2}|[a-z]{3})[-/.]\d{2,4}|\d{1,2}[a-z]{3}\d{2,4}"""

    /**
     * A verb that has not happened or is conditional: "will be debited", "will get credited", "to be debited",
     * "once processed", "if already paid". One adverb or hyphenated prefix may sit in between: "will shortly
     * be debited", "will be auto-debited", "shall be duly credited", "being auto-debited".
     */
    private const val NOT_DONE =
        """(?<!\b(?:will|shall|would|to|not|may|must|should|can|could|if|being|once)\s)(?<!\b(?:will|shall|would|not|may|must|should|can|could|being|once)\s(?:\w{1,15}\s|\w{1,15}-))(?<!\b(?:will|shall|would|to|not|may|must|should|can|could)\s(?:\w{1,15}\s)?(?:be|get)\s(?:\w{1,15}\s|\w{1,15}-)?)(?<!\bif\salready\s)"""

    /** A prefix between an amount and its verb: "Rs 999.00 auto-debited", "Rs 999.00 auto debited". */
    private const val VERB_PREFIX = """(?:auto\s|[a-z]{2,12}-)?"""

    // "sent you" and "sent to you" describe a request someone sent the owner, not money the owner sent.
    private const val DEBIT_VERB = """\b(?:debited|spent|paid|sent(?!\s+(?:to\s+)?you\b)|withdrawn|deducted|purchase|transferred)\b"""
    private const val CREDIT_VERB = """\b(?:credited|received|deposited|refunded|reversed)\b"""

    /** Words between a refund's amount and its verb, never spanning a pending clause: "will", "once", "within". */
    private const val REFUND_GAP = """(?:(?!\b(?:will|shall|would|once|within|gets?)\b)[^.]){0,60}?"""

    /** A refund counts once it is done: "Refund of Rs 299.00 for your order has been processed", "Rs 500 refund credited". */
    private const val COMPLETED_REFUND =
        """\brefund\s+(?:of\s+)?$AMT\b$REFUND_GAP\s$AUX$NOT_DONE(?:processed|credited|completed)\b|$AMT\s+refund\s+$AUX$NOT_DONE(?:processed|credited|completed)\b"""

    private fun bound(verb: String, vararg extra: String) = Regex(
        listOf(
            """$AMT\s*$AUX$VERB_PREFIX$verb""",
            """$NOT_DONE$verb\s+(?:by|for|with)\s+(?:$AMT|$BARE_AMT)""",
            """$NOT_DONE$verb\s+(?:of\s+)?$FILLER$AMT""",
            """$NOT_DONE$verb\s+(?:from|on|in)\s+(?:$TOKEN)\s+(?:by|for|with)\s+$AMT""",
            *extra,
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )
}
