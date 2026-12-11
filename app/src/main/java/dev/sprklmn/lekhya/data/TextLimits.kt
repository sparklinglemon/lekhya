package dev.sprklmn.lekhya.data

/**
 * How long the text the user types can be, so a long name or note never overflows a row, a chip or a title. The
 * fields stop at these (see `LimitedTextField`), and every write path cuts to them too, so old data or a bug can never
 * store more. Text stored longer before these limits is kept as it is and shown cut short with "…".
 */
object TextLimits {
    /** A group's, a refund group's or a person's name. */
    const val NAME = 100

    /** An expense's description, or the note on money added by hand. */
    const val TEXT = 150

    /** A search in a picker. */
    const val SEARCH = 100

    /** An amount typed in rupees: "1,00,00,000.00" fits. */
    const val AMOUNT = 12

    const val CATEGORY_NAME = 40

    /** An emoji can take several chars (a flag, a skin tone, a family). */
    const val EMOJI = 8

    /**
     * [text] as stored: trimmed, inner runs of whitespace made one space, and cut to [max] chars, never in the middle
     * of a character made of two chars (an emoji).
     */
    fun clip(text: String, max: Int): String {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.length <= max) return clean
        val cut = if (Character.isHighSurrogate(clean[max - 1])) clean.take(max - 1) else clean.take(max)
        return cut.trimEnd()
    }
}
