package dev.sprklmn.lekhya.parser

import org.junit.Assert.assertEquals
import org.junit.Test

class OtpMaskTest {
    @Test
    fun everyDigitOfAnOtpMessageIsMasked() {
        assertEquals(
            "•••••• is your OTP for txn of Rs •,••• at Myntra on card XX••••",
            OtpMask.apply("482913 is your OTP for txn of Rs 1,200 at Myntra on card XX1234"),
        )
        assertEquals("Your verification code is ••••", OtpMask.apply("Your verification code is 4821"))
        assertEquals("One-Time Password ••••••, valid • min", OtpMask.apply("One-Time Password 551298, valid 5 min"))
    }

    @Test
    fun otherMessagesAreLeftAsTheyAre() {
        val reminder = "Your card bill of Rs 4,500 is due on 05-10-26"
        assertEquals(reminder, OtpMask.apply(reminder))
        // "otp" inside a word is not an OTP.
        assertEquals("Hotpot order 1234 delivered", OtpMask.apply("Hotpot order 1234 delivered"))
    }

    @Test
    fun maskingIsStable() {
        val masked = OtpMask.apply("123456 is your OTP")
        assertEquals(masked, OtpMask.apply(masked))
    }
}
