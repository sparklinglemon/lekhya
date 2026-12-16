package dev.sprklmn.lekhya.parser

/**
 * Regexes and keyword lists used by [SmsParser]. They run on the normalized text, where every currency
 * marker (`Rs`, `Rs.`, `INR`, `₹`) has already been rewritten to `Rs `.
 */
object Patterns {
    // Step 1: currency markers directly in front of a number. The lookbehind keeps "rs" inside words
    // such as "hours 5" from matching.
    // "INR Rs.15000" (South Indian Bank) names the currency twice; both markers become one.
    val CURRENCY = Regex("""(?i)(?<![a-z])(?:inr\s*(?=rs|₹))?(?:rs\.?|inr|₹)\s*(?=\d)""")
    val WHITESPACE = Regex("""\s+""")

    // Step 2: sender IDs such as AX-HDFCBK-S, JM-SBIUPI-T, VM-ICICIB or a bare HDFCBK. Group 1 is the
    // 6-character header, group 2 the optional traffic-type suffix (S service, T transactional, P promo).
    val SENDER_ID = Regex("""^(?:[A-Z0-9]{2}-)?([A-Z0-9]{6})(?:-([A-Z]))?$""", RegexOption.IGNORE_CASE)
    val PHONE_NUMBER = Regex("""^\+?[\d\s\-]+$""")

    // Step 3: non-transactions, checked in this order.
    // "OTP" may touch its digits ("OTP123456"), so only letters may not border it.
    val OTP = Regex("""(?i)(?<![a-z])otps?(?![a-z])|\bone[\s-]?time password\b|\bverification code\b""")
    val FUTURE = Regex("""(?i)\b(?:will be (?:debited|deducted|charged)|is scheduled)\b""")
    // A statement notice, not any mention of one: "Download e-statement" or "Your smart statement" in a footer
    // does not reject a real payment.
    val BILL_REMINDER = Regex(
        """(?i)\b(?:is due|(?:minimum|min\.?) (?:amount|amt)\.? due)\b|(?<![\w-])statement\s+(?:(?:is|has\s+been)\s+)?(?:generated|ready|available|sent|for\s+(?:the\s+)?(?:month|period|billing))\b""",
    )

    // A failed or declined payment, but not a refund or reversal of one ("credited towards reversal of failed
    // UPI txn") and not a footer about failures in general ("Your declined txns can be viewed in iMobile").
    val FAILED = Regex(
        """(?i)(?<!\b(?:reversal|refund|reversed|refunded|reverted|against)\s(?:(?:of|for|towards)\s)?(?:(?:a|an|the|your|ur)\s)?(?:\w{1,10}\s)?(?:\w{1,10}\s)?)\b(?:failed|declined|unsuccessful)\b(?!\s+(?:transactions|txns|payments)\b)""",
    )

    // "explore possibility of retention of funds" is SBI's cross-sell alert to branch staff about someone
    // else's account, not the owner's money.
    val OFFER = Regex("""(?i)(?:\bcashback (?:of )?up ?to\b|\bpre-?approved\b|\bapply now\b|\bretention of funds\b)""")

    // Step 4: evidence of a completed debit or credit. A direction verb counts only when it is attached to
    // an amount: "Rs 999.00 debited", "Rs 500 has been successfully debited", "debited by 150.0",
    // "Paid Rs 120", "purchase of Rs 1,000", "Debited from A/c XX1234 for Rs 500". The same verb anywhere
    // else in the message ("has sent you a collect request", "ignore if already paid") is not evidence.
    // The first non-empty group of a match is the bound amount.
    val BOUND_DEBIT = bound(DEBIT_VERB, PAYEE_REPORT, DR, DEBIT_NOUN)
    val BOUND_CREDIT = bound(CREDIT_VERB, COMPLETED_REFUND, SENT_TO_OWNER, REFUNDED_FROM, CR, CREDIT_NOUN)

    // A payment named as a noun and then said to be done, with no direction verb: "A transaction of Rs 2,379.11
    // was made using your ... Credit Card", "Your txn of Rs 882.00 at X on your ... credit card was successful",
    // "payment of Rs 199.00 for Netflix ... is processed successfully", "transaction number 1234 for Rs 383.00 by
    // SBI Debit Card 0000 done at", "Payment Successful! Rs 12345.67 from A/c". Always a debit, and it counts only
    // when its sentence names the owner's card, account or wallet ([OWNER_INSTRUMENT]), so a biller's "Payment of
    // Rs 649.56 for Airtel mobile was successful" is not a second copy of the bank's debit.
    val COMPLETED_PAYMENT = Regex(
        """(?i)\b(?:transaction|txn|payment|purchase)\s+(?:(?:number|no\.?|id)\s*[:#]?\s*\w+\s+)?(?:of|for)\s+$AMT\b$PAYMENT_GAP\s(?:(?:has\s+been|was|is)\s+)?$NOT_DONE(?:made|done|completed|successful|processed\s+successfully)\b|\bpayment\s+(?:(?:was|is)\s+)?successful\W{0,3}\s*(?:(?:of|for)\s+)?$AMT""",
    )
    val OWNER_INSTRUMENT = Regex(
        """(?i)\b(?:your|ur)\s+(?:[\w-]+\s+){0,5}?(?:card|a/c|ac|acct|account|wallet)\b|\b(?:card|a/c|ac|acct|account)(?:\s*no\.?)?\s*[x*]*\d{3,6}\b|\busing\s+(?:[\w-]+\s+){0,2}(?:balance|wallet)\b""",
    )

    // A debit's amount that is interest paid on a deposit: "Net interest INR 96.61 paid on your Deposit".
    val INTEREST_BEFORE = Regex("""(?i)\binterest\s+(?:of\s+)?$""")

    // A credit that is the delivery report of the owner's outgoing transfer: "NEFT ... for Rs 22050.00 has been
    // credited to the beneficiary account". Matched against the text right after the bound credit.
    val BENEFICIARY_AFTER = Regex("""(?i)^\s*(?:to|in|into)\s+(?:the\s+)?(?:beneficiary|benef|payee)\b""")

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

    // Direction words anywhere in the text. Used only to explain a rejection (NO_DIRECTION), never to accept a
    // message.
    val DEBIT_WORDS = Regex(
        """(?i)\b(?:debited|spent|paid|sent|withdrawn|purchase|deducted|transferred to|debit(?=\s*:))\b""",
    )
    val CREDIT_WORDS = Regex("""(?i)\b(?:credited|received|deposited|refund(?:ed)?|reversed|credit(?=\s*:))\b""")

    // Every word that can be the bound evidence of a transaction: the direction words plus the abbreviations,
    // nouns and completion words the other bound forms use. The falsification test scrubs these, and a message
    // that still counts without them is counted on something other than evidence.
    val EVIDENCE_WORDS = Regex(
        """(?i)\b(?:debited|spent|paid|sent|withdrawn|purchase|deducted|transferred|used|credited|received|deposited|refund(?:ed)?|reversed|dr|cr|debit|credit|made|done|completed|successful(?:ly)?)\b""",
    )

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
    // The name ends before a keyword, a full stop or a date: HDFC's UPI Mandate puts the date on the line after the
    // payee ("To Google Play\n20/10/26"), which normalizes to "To Google Play 20/10/26".
    val MERCHANT = Regex(
        """(?i)\b(?:at|to|towards|info:?)\s+([a-z0-9 &.\-]{3,30}?)(?=\s+(?:on|via|ref|upi|avl|from)\b|\s+\d{1,2}[-/.](?:\d{1,2}|[a-z]{3})[-/.]\d{2,4}\b|\.|$)""",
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

    /** Separators in a slash or dash laid-out alert: "Spent / Card no. XX7441 / Rs 562", "Debited; Rs 4,500". */
    private const val SEP = """(?:\s*[!/,:;|-]\s*|\s+)"""

    private const val POSTING_MODIFIER = """(?:(?:upi|neft|imps|ach|nach|card|account|automatic)[\s-])"""

    /** Excludes qualifiers that can precede a label, such as "next UPI debit" or "available card credit". */
    private const val NOT_A_POSTING =
        """(?<!\b(?:upcoming|next|scheduled|auto|pre|future|expected|pending|due|avl|avbl|available|remaining|total|min|minimum)[\s-]$POSTING_MODIFIER?$POSTING_MODIFIER?)"""

    /** What may follow a "Dr" or "Cr" amount: "Rs 80.00 Dr. from A/c", "Dr Rs 10.00 - AU A/c", "Cr Rs 5,000.00 to A/c". */
    private const val POSTING_NEXT = """(?=\s+(?:from|to|in|into|on|at|via|-)\s)"""

    /** The owner's account or card after "to your": "to your Kotak Bank A/c x5555". */
    private const val OWNER_ACCOUNT = """(?:your|ur)\s+(?:[a-z]+\s+){0,3}?(?:a/c|ac|acct|account|card)\b"""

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
    // "sent to your A/c" is money coming in; it binds as [SENT_TO_OWNER]. "used" counts only for a payment
    // ("Rs 1368.00 used on HDFC Bank PIXEL Card"), not for a limit or points.
    private const val DEBIT_VERB =
        """\b(?:debited|spent|paid|sent(?!\s+(?:to\s+)?(?:you|your|ur)\b)|withdrawn|deducted|purchase|transferred|used(?=\s+(?:on|at|for|via|through)\b))\b"""
    private const val CREDIT_VERB = """\b(?:credited|received|deposited|refunded|reversed)\b"""

    /** Words between a refund's amount and its verb, never spanning a pending clause: "will", "once", "within". */
    private const val REFUND_GAP = """(?:(?!\b(?:will|shall|would|once|within|gets?)\b)[^.]){0,60}?"""

    /** A refund counts once it is done: "Refund of Rs 299.00 for your order has been processed", "Rs 500 refund credited". */
    private const val COMPLETED_REFUND =
        """\brefund\s+(?:of\s+)?$AMT\b$REFUND_GAP\s$AUX$NOT_DONE(?:processed|credited|completed)\b|$AMT\s+refund\s+$AUX$NOT_DONE(?:processed|credited|completed)\b"""

    /** Words between a payment noun and its completion word, stopping at negation or a pending, failed or incoming clause. */
    private const val PAYMENT_GAP =
        """(?:(?!\b(?:will|shall|would|may|might|can|could|must|should|not|never|once|within|gets?|if|received|credited|refunded|reversed|deposited|failed|declined)\b)[^.]){0,120}?"""

    /** A payee named by the bank as having received the owner's money: "X has received Rs 21.00 from your A/c 7990". */
    private const val PAYEE_REPORT =
        """(?<!\d\s)\bhas\s+received\s+$FILLER$AMT\s+from\s+$OWNER_ACCOUNT"""

    /** Bank of Baroda and AU Bank's "Dr" for debited: "Rs 80.00 Dr. from A/c", "Dr Rs 29,000.00 from A/c". */
    private const val DR = """(?<![\w.])dr\.?\s+$AMT$POSTING_NEXT|$AMT\s+dr\b\.?$POSTING_NEXT"""

    /** The same banks' "Cr" for credited: "Rs 500.00 Cr. to x@ybl A/c", "Cr Rs 5,000.00 to A/c". */
    private const val CR = """(?<![\w.])cr\.?\s+$AMT$POSTING_NEXT|$AMT\s+cr\b\.?$POSTING_NEXT"""

    /** "Cashback of Rs 50.00 has been sent to your Kotak Bank A/c". */
    private const val SENT_TO_OWNER = """$AMT\s*$AUX${NOT_DONE}sent\s+to\s+$OWNER_ACCOUNT"""

    /** "Rs 2 from Airport Lounge refunded to your Kotak Credit Card", "Rs 500 from Ramesh credited to your A/c". */
    private const val REFUNDED_FROM =
        """$AMT\s+from\s+$REFUND_GAP\s$AUX$NOT_DONE(?:refunded|reversed|credited)\s+(?:to|in|into)\s+(?:your|ur)\b"""

    /** A debit as a noun in a labelled alert: "UPI debit:Rs 599.00", "A/c X7477 DEBIT:Rs 983.75". */
    private const val DEBIT_NOUN = """$NOT_A_POSTING\bdebit\s*:\s*$AMT"""

    /** A credit as a noun: "UPI Credit:Rs 15000.00", "there is an NEFT credit of Rs 48,796.00 in your account". */
    private const val CREDIT_NOUN =
        """$NOT_A_POSTING\bcredit\s*:\s*$AMT|$NOT_A_POSTING\bcredit\s+of\s+$AMT(?=\s+(?:in|to|into)\s+$OWNER_ACCOUNT)"""

    private fun bound(verb: String, vararg extra: String) = Regex(
        listOf(
            """$AMT\s*$AUX$VERB_PREFIX$verb""",
            """$NOT_DONE$verb\s+(?:by|for|with)\s+(?:$AMT|$BARE_AMT)""",
            """$NOT_DONE$verb(?:\s*[:;]\s*|\s+)(?:of\s+)?$FILLER$AMT""",
            // "Debited from A/c XX1234 for Rs 500", "Spent / Card no. XX7441 / Rs 562",
            // "Reversed!On HDFC Bank CREDIT Card xx5555 Amt: Rs 862.16".
            """$NOT_DONE$verb$SEP(?:(?:from|on|in|to|using)\s+)?(?:[a-z]+\s+){0,3}?(?:$TOKEN)$SEP(?:(?:by|for|with|of)\s+|(?:amt|amount)\.?\s*:?\s*)?$AMT""",
            *extra,
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )
}
