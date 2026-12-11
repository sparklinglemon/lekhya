package dev.sprklmn.lekhya.categorize

import dev.sprklmn.lekhya.categorize.BuiltInCategories.BILLS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.CABS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.CAFES
import dev.sprklmn.lekhya.categorize.BuiltInCategories.CASH
import dev.sprklmn.lekhya.categorize.BuiltInCategories.CLOTHING
import dev.sprklmn.lekhya.categorize.BuiltInCategories.DOCTORS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.DTH
import dev.sprklmn.lekhya.categorize.BuiltInCategories.EDUCATION
import dev.sprklmn.lekhya.categorize.BuiltInCategories.ELECTRICITY
import dev.sprklmn.lekhya.categorize.BuiltInCategories.ELECTRONICS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.EMI
import dev.sprklmn.lekhya.categorize.BuiltInCategories.FITNESS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.FLIGHTS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.FOOD_DELIVERY
import dev.sprklmn.lekhya.categorize.BuiltInCategories.FUEL
import dev.sprklmn.lekhya.categorize.BuiltInCategories.GROCERIES
import dev.sprklmn.lekhya.categorize.BuiltInCategories.INTEREST
import dev.sprklmn.lekhya.categorize.BuiltInCategories.INVESTMENTS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.MEDICINES
import dev.sprklmn.lekhya.categorize.BuiltInCategories.METRO_BUS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.MOBILE_INTERNET
import dev.sprklmn.lekhya.categorize.BuiltInCategories.MOVIES_EVENTS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.MUTUAL_FUNDS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.PERSONAL_CARE
import dev.sprklmn.lekhya.categorize.BuiltInCategories.REFUND
import dev.sprklmn.lekhya.categorize.BuiltInCategories.RESTAURANTS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.SALARY
import dev.sprklmn.lekhya.categorize.BuiltInCategories.SHOPPING
import dev.sprklmn.lekhya.categorize.BuiltInCategories.STAYS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.STOCKS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.STREAMING
import dev.sprklmn.lekhya.categorize.BuiltInCategories.TOLLS_PARKING
import dev.sprklmn.lekhya.categorize.BuiltInCategories.TRAINS
import dev.sprklmn.lekhya.categorize.BuiltInCategories.TRAVEL
import dev.sprklmn.lekhya.parser.TxnHint

/**
 * A built-in guess: the category's seed key and what it was guessed from ("ATM withdrawal", "Swiggy"). The key may be
 * a built-in subcategory's; the resolver falls back to its parent when the user archived it.
 */
data class Guess(val seedKey: String, val from: String)

/**
 * The category a parser [TxnHint] names; null for a hint that names no kind of spending (AutoPay). Whether it fits the
 * payment's direction is checked by the resolver.
 */
object HintCategories {
    fun guess(hint: TxnHint): Guess? = when (hint) {
        TxnHint.ATM -> Guess(CASH, "ATM withdrawal")
        TxnHint.LOAN -> Guess(EMI, "EMI or loan")
        TxnHint.SIP -> Guess(MUTUAL_FUNDS, "SIP or mutual fund")
        TxnHint.FASTAG -> Guess(TOLLS_PARKING, "FASTag")
        TxnHint.SALARY -> Guess(SALARY, "Salary")
        TxnHint.REFUND -> Guess(REFUND, "Refund")
        TxnHint.INTEREST -> Guess(INTEREST, "Interest")
        TxnHint.CASHBACK -> Guess(INTEREST, "Cashback")
        TxnHint.MANDATE -> null
    }
}

/**
 * Well-known merchants, matched against a payee key. A word matches a whole token of the payee (the UPI ID's
 * name part or a merchant name, split at anything not a letter or digit), never a bare substring, so "ola" is
 * not found in "motorola". A word of [PREFIX_MIN] or more letters also matches the start of a UPI ID's first
 * token ("swiggyinstamart@…", "amazonpay@…"); the longest such word wins, so "jiomart" beats "jio". Shorter
 * words, and words that are also people's names, only match whole tokens.
 */
object MerchantDictionary {
    const val PREFIX_MIN = 5

    private val entries: Map<String, String> = buildMap {
        fun add(key: String, vararg words: String) = words.forEach { put(it, key) }
        add(FOOD_DELIVERY, "swiggy", "zomato", "eatsure", "faasos")
        add(RESTAURANTS, "dominos", "mcdonalds", "kfc", "pizzahut", "burgerking", "haldirams")
        add(CAFES, "starbucks")
        add(GROCERIES, "blinkit", "zepto", "bigbasket", "instamart", "swiggyinstamart", "jiomart", "dmart", "grofers", "dunzo", "milkbasket", "countrydelight")
        add(SHOPPING, "amazon", "flipkart", "meesho", "tatacliq", "snapdeal", "ikea", "decathlon", "lenskart")
        add(CLOTHING, "myntra", "ajio")
        add(ELECTRONICS, "croma")
        add(CABS, "uber", "ola", "olacabs", "rapido", "nammayatri")
        add(FUEL, "indianoil", "iocl", "bpcl", "hpcl")
        add(METRO_BUS, "dmrc", "bmrcl")
        add(TRAVEL, "makemytrip", "redbus", "goibibo", "cleartrip", "ixigo")
        add(TRAINS, "irctc")
        add(FLIGHTS, "indigo", "airindia")
        add(STAYS, "oyo", "airbnb")
        add(BILLS, "bbps")
        add(MOBILE_INTERNET, "airtel", "jio", "bsnl", "vodafone", "hathway")
        add(ELECTRICITY, "bescom", "tatapower", "bses", "adanielectricity")
        add(DTH, "tataplay")
        add(STREAMING, "netflix", "spotify", "hotstar", "jiocinema", "primevideo", "sonyliv", "zee5", "youtube")
        add(MOVIES_EVENTS, "bookmyshow", "pvr", "inox")
        add(MEDICINES, "apollo", "pharmeasy", "1mg", "tata1mg", "netmeds", "medplus")
        add(DOCTORS, "practo")
        add(FITNESS, "cultfit")
        add(STOCKS, "zerodha", "upstox", "angelone")
        add(MUTUAL_FUNDS, "kuvera")
        add(INVESTMENTS, "groww", "indmoney", "paytmmoney", "smallcase", "etmoney")
        add(EDUCATION, "udemy", "coursera", "byjus", "unacademy")
        add(PERSONAL_CARE, "nykaa", "urbancompany")
    }

    /** Words that are also people's names, so a UPI ID starting with them ("indigoraj@…") is a person. */
    private val wholeTokenOnly = setOf("indigo", "apollo", "croma")

    private val split = Regex("[^a-z0-9]+")

    fun guess(payeeKey: String?): Guess? {
        val (vpa, name) = parts(payeeKey) ?: return null
        val tokens = name.split(split).filter { it.isNotEmpty() }
        // "swiggy1" is the merchant swiggy: a UPI ID's trailing digits are not part of the name.
        val candidates = tokens.flatMap { listOf(it, it.trimEnd { c -> c.isDigit() }) }.filter { it.isNotEmpty() }
        candidates.firstNotNullOfOrNull { word -> entries[word]?.let { Guess(it, display(word)) } }?.let { return it }
        if (!vpa) return null
        val first = tokens.firstOrNull() ?: return null
        return entries.keys
            .filter { it.length >= PREFIX_MIN && it !in wholeTokenOnly && first.startsWith(it) }
            .maxByOrNull { it.length }
            ?.let { Guess(entries.getValue(it), display(it)) }
    }

    private fun display(word: String) = word.replaceFirstChar { it.uppercase() }
}

/**
 * Payment gateways whose one UPI ID collects for many unrelated merchants. Lekhya never learns a rule for one
 * silently: a payment to razorpay@icici says nothing about the next one. Merchant-specific gateway IDs such as
 * swiggy.rzp@icici are ordinary payees.
 */
object SharedPayees {
    private val gateways = listOf("razorpay", "payu", "billdesk", "cashfree")

    fun isShared(payeeKey: String?): Boolean {
        val (vpa, name) = parts(payeeKey) ?: return false
        val tokens = name.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (tokens.any { it in gateways }) return true
        return vpa && tokens.firstOrNull()?.let { first -> gateways.any { first.startsWith(it) } } == true
    }
}

/** A payee key's kind (true for a UPI ID) and its lowercased name part: the UPI ID before '@', or the merchant name. */
private fun parts(payeeKey: String?): Pair<Boolean, String>? = when {
    payeeKey == null -> null
    payeeKey.startsWith(PayeeKeys.VPA) -> true to payeeKey.removePrefix(PayeeKeys.VPA).substringBefore('@').lowercase()
    payeeKey.startsWith(PayeeKeys.NAME) -> false to payeeKey.removePrefix(PayeeKeys.NAME).lowercase()
    else -> null
}

/** The parser's payee keys: "vpa:swiggy@icici" or "name:AMAZON PAY INDIA". */
object PayeeKeys {
    const val VPA = "vpa:"
    const val NAME = "name:"

    /** The key as the user knows the payee: "swiggy@icici", "AMAZON PAY INDIA". */
    fun display(payeeKey: String): String = payeeKey.removePrefix(VPA).removePrefix(NAME)
}
