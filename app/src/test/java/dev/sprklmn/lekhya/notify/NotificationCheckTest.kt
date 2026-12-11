package dev.sprklmn.lekhya.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class NotificationCheckTest {
    private val minute = 60_000L
    private val now = 1_790_000_000_000L

    private val debit = "Rs.600.00 debited from A/c XX5530 on 05-10-26 to VPA neha@okhdfc (UPI Ref 615203940498). Avl Bal Rs 1,234.00"
    private val otp = "123456 is your OTP for a transaction of Rs 600.00 on HDFC Bank card XX5530. Do not share it with anyone."
    private val replaced = ReplacedSms("AX-HDFCBK-S", debit, receivedAt = now, sentAt = now - 5_000)

    private fun seen(vararg messages: NotifiedMessage, key: String = "k", summary: Boolean = false, clearable: Boolean = true, hidden: Boolean = false) =
        SeenNotification(SmsNotification(key, "g-$key", summary, clearable, now + 1_000, messages.toList(), hidden), "msg", "MessagingStyle")

    private fun sweep(vararg notifications: SeenNotification, cancelled: List<String> = emptyList()) =
        Sweep(now + 2_000, "payment stored", true, "com.google.android.apps.messaging", notifications.toList(), listOf(replaced), cancelled)

    private fun render(sweep: Sweep) = NotificationCheck.render(sweep, ZoneOffset.UTC)

    @Test
    fun invisibleCharactersAreSpelledOut() {
        assertEquals("\"Rs⟨U+00A0⟩600⟨U+200B⟩ ok⟨U+000A⟩⟨U+2069⟩\" [12]", NotificationCheck.quote("Rs 600​ ok\n⁩"))
    }

    @Test
    fun aDismissedNotificationShowsWhyItMatched() {
        val report = render(sweep(seen(NotifiedMessage(debit, now + 500)), cancelled = listOf("k")))
        assertTrue(report, report.contains("listener connected: yes · SMS app: com.google.android.apps.messaging"))
        assertTrue(report, report.contains("R1 AX-HDFCBK-S · received"))
        assertTrue(report, report.contains("R1: MATCH (message +0.5 s from received, +5.5 s from sent; posted +1.0 s from received)"))
        assertTrue(report, report.contains("→ dismissed"))
    }

    @Test
    fun aKeptBundleNamesTheMessageThatDidNotMatch() {
        val report = render(sweep(seen(NotifiedMessage(otp, now - minute), NotifiedMessage(debit, now + 500))))
        assertTrue(report, report.contains("m1 at "))
        assertTrue(report, report.contains("R1: no match: text differs at 0"))
        assertTrue(report, report.contains("→ kept: also shows m1, which match no replaced SMS (bundled other messages)"))
    }

    @Test
    fun textDifferenceGivesTheFirstDifferingPosition() {
        val shown = debit.replace("neha@okhdfc", "neha@okaxis")
        assertEquals(
            "text differs at 60 (after spacing is evened out): shown \"axis (UPI Re\" [12], SMS \"hdfc (UPI Re\" [12]",
            NotificationCheck.textDifference(shown, debit),
        )
        assertEquals(
            "shown text goes on after the SMS ends, at ${debit.length}: \" Reply STOP\" [11]",
            NotificationCheck.textDifference("$debit Reply STOP", debit),
        )
        assertEquals("cut short at 20; at least 40 characters must show", NotificationCheck.textDifference(debit.take(20) + "…", debit))
        assertEquals("shows no text (a picture, or unreadable)", NotificationCheck.textDifference("", debit))
    }

    @Test
    fun timeTooFarIsReportedWithTheGap() {
        val late = sweep(
            SeenNotification(
                SmsNotification("k", "g", false, true, now + 40 * minute, listOf(NotifiedMessage(debit, now + 30 * minute)), false),
                "msg",
                "MessagingStyle",
            ),
        )
        val report = render(late)
        assertTrue(report, report.contains("R1: no match: same text but time too far (message +30.0 min from received, +30.1 min from sent; posted +40.0 min from received, window 10 min)"))
        assertTrue(report, report.contains("→ kept: no message matches a replaced SMS"))
    }

    @Test
    fun keptReasonsFollowTheRules() {
        assertTrue(render(sweep(seen(NotifiedMessage("Sensitive notification content hidden", now), hidden = true))).contains("→ kept: Android hid its content from Lekhya"))
        assertTrue(render(sweep(seen(NotifiedMessage(debit, now), clearable = false))).contains("→ kept: cannot be cleared"))
        assertTrue(render(sweep(seen())).contains("→ kept: shows no message Lekhya can read"))
        val notConnected = Sweep(now, "payment stored", false, "com.google.android.apps.messaging", emptyList(), listOf(replaced), emptyList(), "Notification access is off")
        val report = render(notConnected)
        assertTrue(report, report.contains("listener connected: no"))
        assertTrue(report, report.contains("problem: Notification access is off"))
    }

    @Test
    fun unrelatedNotificationTextIsNotKept() {
        val chat = seen(NotifiedMessage("see you at 7, bring the keys", now), key = "chat")
        val code = seen(NotifiedMessage(otp, now), key = "otp")
        val payment = seen(NotifiedMessage(debit, now + 500), key = "pay")
        val kept = NotificationCheck.redactUnrelated(listOf(chat, code, payment), listOf(replaced))
        val report = render(sweep(*kept.toTypedArray()))
        assertTrue(report, !report.contains("123456"))
        assertTrue(report, !report.contains("bring the keys"))
        assertTrue(report, report.contains("<not a replaced payment: ${otp.length} chars>"))
        assertTrue(report, report.contains("Avl Bal Rs 1,234.00"))
        assertEquals(payment, kept[2])
    }
}
