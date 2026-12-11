package dev.sprklmn.lekhya.notify

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How the listener reads the messages out of an SMS app's notification. */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class SmsNotificationReadTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val bank = Person.Builder().setName("AX-HDFCBK-S").build()

    private fun builder() = NotificationCompat.Builder(context, "sms").setSmallIcon(android.R.drawable.sym_def_app_icon)

    @Test
    fun conversationGivesEveryMessageWithItsTime() {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("Me").build())
            .addMessage("123456 is your OTP", 1_000L, bank)
            .addMessage("Rs 600.00 debited", 2_000L, bank)
        val messages = SmsNotificationListener.messagesOf(builder().setStyle(style).build())
        assertEquals(listOf(NotifiedMessage("123456 is your OTP", 1_000L), NotifiedMessage("Rs 600.00 debited", 2_000L)), messages)
    }

    @Test
    fun inboxStyleGivesEachLine() {
        val style = NotificationCompat.InboxStyle().addLine("AX-HDFCBK-S: Rs 600.00 debited").addLine("JD-ICICIB-S: Rs 20 credited")
        val messages = SmsNotificationListener.messagesOf(builder().setContentText("2 new messages").setStyle(style).build())
        assertEquals(listOf("AX-HDFCBK-S: Rs 600.00 debited", "JD-ICICIB-S: Rs 20 credited"), messages.map { it.text })
    }

    @Test
    fun plainNotificationGivesItsFullText() {
        val big = NotificationCompat.BigTextStyle().bigText("Rs 600.00 debited from A/c XX5530 to VPA neha@okhdfc")
        val messages = SmsNotificationListener.messagesOf(builder().setContentText("Rs 600.00 debited from…").setStyle(big).build())
        assertEquals(listOf(NotifiedMessage("Rs 600.00 debited from A/c XX5530 to VPA neha@okhdfc", null)), messages)

        assertEquals(listOf("Rs 600.00 debited"), SmsNotificationListener.messagesOf(builder().setContentText("Rs 600.00 debited").build()).map { it.text })
        assertEquals(emptyList<NotifiedMessage>(), SmsNotificationListener.messagesOf(builder().setContentTitle("AX-HDFCBK-S").build()))
    }

    // Google Messages-shaped: a conversation per sender, MessagingStyle with one message, category "msg", in a group.
    private val debit = "Rs.600.00 debited from A/c XX5530 on 05-10-26 to VPA neha@okhdfc (UPI Ref 615203940498). Avl Bal Rs 1,234.00"
    private val received = 1_790_000_000_000L

    private fun googleMessages(text: CharSequence, time: Long = received - 800) = builder()
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .setGroup("com.google.android.apps.messaging.NOTIFICATIONS")
        .setContentTitle("AX-HDFCBK-S")
        .setContentText(text)
        .setStyle(
            NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                .setConversationTitle("AX-HDFCBK-S")
                .addMessage(text, time, bank),
        )
        .build()

    private fun asSmsNotification(content: NotificationContent) =
        SmsNotification("0|com.google.android.apps.messaging|1|null|10150", "g", false, true, received + 400, content.messages, content.hidden)

    @Test
    fun googleMessagesNotificationWithDisplayWrappedTextIsDismissed() {
        // Bidi isolates and a no-break space, as an app adds when it wraps text for display.
        val shown = "\u2068" + debit.replaceFirst(" debited", "\u00A0debited") + "\u2069"
        val content = SmsNotificationListener.read(googleMessages(shown), emptySet())
        assertEquals("MessagingStyle", content.source)
        assertEquals(listOf(NotifiedMessage(shown, received - 800)), content.messages)
        val sms = ReplacedSms("AX-HDFCBK-S", debit, receivedAt = received, sentAt = received - 3_000)
        assertEquals(listOf("0|com.google.android.apps.messaging|1|null|10150"), Replacement.toCancel(listOf(asSmsNotification(content)), listOf(sms)))
    }

    @Test
    fun contentAndroidHidAsSensitiveIsDetectedAndKept() {
        // Android 15+ shows listeners without RECEIVE_SENSITIVE_NOTIFICATIONS this placeholder instead.
        val placeholder = "Sensitive notification content hidden"
        val content = SmsNotificationListener.read(googleMessages(placeholder), setOf(placeholder))
        assertTrue(content.hidden)
        val sms = ReplacedSms("AX-HDFCBK-S", debit, received, received)
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(asSmsNotification(content)), listOf(sms)))

        assertFalse(SmsNotificationListener.read(googleMessages(debit), setOf(placeholder)).hidden)
    }

    @Test
    fun sourceSaysWhereTheMessagesWereRead() {
        assertEquals("text", SmsNotificationListener.read(builder().setContentText("Rs 600.00 debited").build(), emptySet()).source)
        assertEquals("nothing readable", SmsNotificationListener.read(builder().setContentTitle("AX-HDFCBK-S").build(), emptySet()).source)
    }
}
