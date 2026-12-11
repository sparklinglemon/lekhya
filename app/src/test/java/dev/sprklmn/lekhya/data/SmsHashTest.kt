package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.parser.RawSms
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The user's choices are keyed by [SmsHash], so its output must never change. If this test fails, the change
 * to [SmsHash.of] would cut every stored choice off from its message: revert it rather than update the value.
 */
class SmsHashTest {
    private val body = "Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA swiggy@icici (UPI Ref 427512345678). Avl Bal Rs 12,340.50"

    @Test
    fun hashIsPinned() {
        val sms = RawSms(id = 10, sender = "AX-HDFCBK-S", body = body, date = 1_790_937_045_000, dateSent = 1_790_937_000_123)
        assertEquals("037c99c0ae0052bcd3938a5959ebfea4e4d2e57e794185224bfe12fd630b9cc6", SmsHash.of(sms))
    }

    @Test
    fun hashIgnoresInboxIdReceiveTimeAndSecondsAndSenderPadding() {
        val sms = RawSms(id = 10, sender = "AX-HDFCBK-S", body = body, date = 1_790_937_045_000, dateSent = 1_790_937_000_123)
        val same = RawSms(id = null, sender = " AX-HDFCBK-S ", body = body, date = 1_790_937_099_000, dateSent = 1_790_937_059_999)
        assertEquals(SmsHash.of(sms), SmsHash.of(same))
    }
}
