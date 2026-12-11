package dev.sprklmn.lekhya.parser

/**
 * One-time passwords and verification codes are secrets with no use once read. A rejected SMS that looks like
 * one (it names an OTP, a one-time password or a verification code) is kept for the Debug screen with every
 * digit masked, so the stored body holds neither the code nor the amount or account around it. The row's
 * smsHash (an unsalted SHA-256 of sender + full original body + minute, stored beside the sender and date)
 * is unchanged because it identifies the user's choices, so a code could in principle still be guessed by
 * brute force against that hash.
 */
object OtpMask {
    const val MASK = '•'

    private val DIGIT = Regex("""\p{Nd}""")

    fun looksLikeOtp(body: String): Boolean = Patterns.OTP.containsMatchIn(body)

    /** [body] with every digit replaced by [MASK] when it looks like an OTP message; otherwise [body] as is. */
    fun apply(body: String): String = if (looksLikeOtp(body)) body.replace(DIGIT, MASK.toString()) else body
}
