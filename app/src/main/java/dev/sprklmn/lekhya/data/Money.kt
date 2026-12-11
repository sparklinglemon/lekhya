package dev.sprklmn.lekhya.data

/** Formats paise as rupees with Indian digit grouping: 12345678 → "₹1,23,456.78". */
fun formatRupees(paise: Long): String {
    val negative = paise < 0
    val abs = if (negative) -paise else paise
    val rupees = (abs / 100).toString()
    val fraction = (abs % 100).toString().padStart(2, '0')
    val grouped = if (rupees.length <= 3) {
        rupees
    } else {
        val head = rupees.dropLast(3)
        head.reversed().chunked(2).joinToString(",").reversed() + "," + rupees.takeLast(3)
    }
    return (if (negative) "-" else "") + "₹" + grouped + "." + fraction
}

/** Paise as a plain decimal string for CSV: 249900 → "2499.00". */
fun plainRupees(paise: Long): String {
    val negative = paise < 0
    val abs = if (negative) -paise else paise
    return (if (negative) "-" else "") + (abs / 100) + "." + (abs % 100).toString().padStart(2, '0')
}

/**
 * Rupees as the user types them, in paise: "1,200", "₹1,200.5" and "Rs 99.99" are 120000, 120050 and 9999. Null for
 * anything else, including more than two decimals.
 */
fun parseRupees(text: String): Long? {
    val plain = text.trim().removePrefix("₹").let { if (it.startsWith("rs", ignoreCase = true)) it.drop(2).removePrefix(".") else it }
        .trim().replace(",", "")
    val match = Regex("""(\d{1,12})(?:\.(\d{0,2}))?""").matchEntire(plain) ?: return null
    return match.groupValues[1].toLong() * 100 + match.groupValues[2].padEnd(2, '0').toLong()
}
