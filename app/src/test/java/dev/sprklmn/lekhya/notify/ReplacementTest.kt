package dev.sprklmn.lekhya.notify

import dev.sprklmn.lekhya.data.Repository.Ingested
import dev.sprklmn.lekhya.data.Repository.Outcome
import dev.sprklmn.lekhya.data.TxnStatus
import dev.sprklmn.lekhya.data.txn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplacementTest {
    private val minute = 60_000L
    private val now = 1_000_000_000L

    private val debit = "Rs.600.00 debited from A/c XX5530 on 05-10-26 to VPA neha@okhdfc (UPI Ref 615203940498). Avl Bal Rs 1,234.00"
    private val otp = "123456 is your OTP for a transaction of Rs 600.00 on HDFC Bank card XX5530. Do not share it with anyone."
    private val replaced = ReplacedSms("AX-HDFCBK-S", debit, receivedAt = now, sentAt = now - 5_000)

    private fun notification(
        vararg messages: NotifiedMessage,
        key: String = "k",
        group: String = "g-$key",
        summary: Boolean = false,
        clearable: Boolean = true,
        postTime: Long = now + 1_000,
    ) = SmsNotification(key, group, summary, clearable, postTime, messages.toList())

    private fun message(text: String, time: Long? = now + 500) = NotifiedMessage(text, time)

    // Which SMS get replaced.

    @Test
    fun newCountedPaymentIsNotified() {
        val stored = txn(id = 7)
        assertEquals(LiveAction.Notify(stored), Replacement.decide(Ingested(Outcome.STORED, stored, paymentStatus = TxnStatus.COUNTED), emptySet()))
    }

    @Test
    fun cardBillPaymentIsNotReplaced() {
        val stored = txn(id = 7, status = TxnStatus.EXCLUDED)
        assertEquals(LiveAction.None, Replacement.decide(Ingested(Outcome.STORED, stored, paymentStatus = TxnStatus.EXCLUDED), emptySet()))
    }

    @Test
    fun duplicateOfAPaymentStillNotifiedIsCoveredWithoutASecondNotification() {
        val dup = txn(id = 8, status = TxnStatus.DUPLICATE)
        val ingested = Ingested(Outcome.DUPLICATE, dup, mergedWith = 7, paymentStatus = TxnStatus.COUNTED)
        assertEquals(LiveAction.Covered, Replacement.decide(ingested, setOf(7L)))
    }

    @Test
    fun duplicateWhoseNotificationIsGoneOrNeverPostedKeepsItsOwn() {
        val dup = txn(id = 8, status = TxnStatus.DUPLICATE)
        // Lekhya's notification for 7 was swiped away, or 7 came from an inbox scan.
        assertEquals(LiveAction.None, Replacement.decide(Ingested(Outcome.DUPLICATE, dup, 7, TxnStatus.COUNTED), setOf(3L)))
        // The duplicate turned the payment into an excluded card bill payment.
        assertEquals(LiveAction.None, Replacement.decide(Ingested(Outcome.DUPLICATE, dup, 7, TxnStatus.EXCLUDED), setOf(7L)))
    }

    @Test
    fun rejectedIgnoredAndAlreadyStoredMessagesAreNotReplaced() {
        for (outcome in listOf(Outcome.REJECTED, Outcome.IGNORED, Outcome.ALREADY_STORED)) {
            assertEquals(outcome.name, LiveAction.None, Replacement.decide(Ingested(outcome), setOf(7L)))
        }
    }

    // Which notifications get cancelled.

    @Test
    fun notificationShowingTheReplacedSmsIsCancelled() {
        assertEquals(listOf("k"), Replacement.toCancel(listOf(notification(message(debit))), listOf(replaced)))
    }

    @Test
    fun spacingDifferencesStillMatch() {
        val shown = debit.replace(" ", "  ").replace("Avl", "\nAvl")
        assertEquals(listOf("k"), Replacement.toCancel(listOf(notification(message(" $shown "))), listOf(replaced)))
    }

    @Test
    fun otherMessagesKeepTheirNotification() {
        val notifications = listOf(notification(message(otp)), notification(message("Hi, are you coming?"), key = "k2"))
        assertEquals(emptyList<String>(), Replacement.toCancel(notifications, listOf(replaced)))
    }

    @Test
    fun nothingIsCancelledWhenNothingWasReplaced() {
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(notification(message(debit))), emptyList()))
    }

    @Test
    fun bundleWithAMessageLekhyaDidNotReplaceIsKept() {
        val bundle = notification(message(otp, now - minute), message(debit))
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(bundle), listOf(replaced)))
    }

    @Test
    fun bundleOfReplacedMessagesOnlyIsCancelled() {
        val second = "Rs.150.00 debited from A/c XX5530 on 05-10-26 to VPA chai@okaxis (UPI Ref 615203940499)."
        val bundle = notification(message(debit), message(second, now + 2 * minute))
        val both = listOf(replaced, ReplacedSms("AX-HDFCBK-S", second, now + 2 * minute, now + 2 * minute))
        assertEquals(listOf("k"), Replacement.toCancel(listOf(bundle), both))
    }

    @Test
    fun aPictureOrUnreadableNotificationIsKept() {
        val withPicture = notification(message(debit), message(""))
        val empty = notification(key = "k2")
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(withPicture, empty), listOf(replaced)))
    }

    @Test
    fun sameTextAtAnotherTimeIsNotTheSameSms() {
        val later = notification(message(debit, now + 2 * Replacement.TIME_WINDOW_MILLIS))
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(later), listOf(replaced)))
    }

    @Test
    fun messageWithoutTimeUsesThePostTime() {
        val untimed = message(debit, time = null)
        assertEquals(listOf("k"), Replacement.toCancel(listOf(notification(untimed)), listOf(replaced)))
        val repostedLater = notification(untimed, postTime = now + 2 * Replacement.TIME_WINDOW_MILLIS)
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(repostedLater), listOf(replaced)))
    }

    @Test
    fun notificationArrivingBeforeOrAfterTheIngestMatchesWithinTheWindow() {
        val early = notification(message(debit, now - 30_000), key = "early")
        val late = notification(message(debit, now + 3 * minute), key = "late")
        assertEquals(listOf("early", "late"), Replacement.toCancel(listOf(early, late), listOf(replaced)))
    }

    @Test
    fun cutShortTextMatchesOnlyWithAnEllipsisAndALongEnoughStart() {
        assertTrue(Replacement.sameText(debit.take(60) + "…", debit))
        assertTrue(Replacement.sameText(debit.take(60) + "...", debit))
        assertFalse("too short to tell", Replacement.sameText(debit.take(20) + "…", debit))
        assertFalse("no ellipsis: a different, shorter message", Replacement.sameText(debit.take(60), debit))
        assertFalse(Replacement.sameText("Rs.600.00 debited from A/c XX5530 on 05-10-26 to VPA other@ybl…", debit))
    }

    // What the SMS app's text and clocks may differ in.

    @Test
    fun invisibleCharactersAndNoBreakSpacesStillMatch() {
        // Shown the way an app wraps text for display: first-strong isolate around it, a direction mark, a
        // zero-width space, no-break and narrow no-break spaces where the SMS has plain ones.
        val shown = "\u2068" + debit.replaceFirst(" ", "\u00A0").replaceFirst(" ", "\u202F").replace("XX5530", "XX\u200B5530") + "\u200E\u2069"
        assertEquals(listOf("k"), Replacement.toCancel(listOf(notification(message(shown))), listOf(replaced)))
        assertTrue(Replacement.sameText("\uFEFF$debit\u00AD", debit))
    }

    @Test
    fun invisibleCharactersDoNotMakeAnotherMessageMatch() {
        val otpShown = "\u2068$otp\u2069"
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(notification(message(otpShown))), listOf(replaced)))
        // A different amount is still a different message, however it is spaced.
        assertFalse(Replacement.sameText(debit.replace("600.00", "6\u200B01.00"), debit))
    }

    @Test
    fun aShortSenderLabelBeforeTheTextStillMatches() {
        assertTrue(Replacement.sameText("AX-HDFCBK-S: $debit", debit))
        assertTrue(Replacement.sameText("HDFC Bank:\u00A0$debit", debit))
        assertEquals(listOf("k"), Replacement.toCancel(listOf(notification(message("HDFCBK: $debit"))), listOf(replaced)))
        // Only a label: anything else around the text is another message.
        assertFalse(Replacement.sameText("This is a much longer sentence than any sender name: $debit", debit))
        assertFalse(Replacement.sameText("HDFCBK: $otp", debit))
        assertFalse(Replacement.sameText("HDFCBK: $debit Reply STOP to unsubscribe", debit))
    }

    @Test
    fun contentHiddenByAndroidIsKept() {
        val hidden = SmsNotification("k", "g", false, true, now + 1_000, listOf(message(debit)), hiddenBySystem = true)
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(hidden), listOf(replaced)))
    }

    @Test
    fun notificationThatCannotBeClearedIsKept() {
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(notification(message(debit), clearable = false)), listOf(replaced)))
    }

    @Test
    fun groupSummaryGoesOnlyWithItsLastChild() {
        val summary = notification(message(debit), key = "sum", group = "msgs", summary = true)
        val child = notification(message(debit), key = "c1", group = "msgs")
        val otherChild = notification(message(otp), key = "c2", group = "msgs")

        assertEquals(listOf("c1", "sum"), Replacement.toCancel(listOf(summary, child), listOf(replaced)))
        assertEquals(listOf("c1"), Replacement.toCancel(listOf(summary, child, otherChild), listOf(replaced)))
        // A summary is never matched on its own text.
        assertEquals(emptyList<String>(), Replacement.toCancel(listOf(summary), listOf(replaced)))
    }

    @Test
    fun replacedSmsAreForgottenAfterTheRetention() {
        val old = replaced.copy(receivedAt = now - Replacement.RETENTION_MILLIS - 1)
        assertEquals(listOf(replaced), Replacement.recent(listOf(old, replaced), now))
    }

    // Lekhya's notification text.

    @Test
    fun notificationTextNamesAmountMerchantBankAndAccount() {
        val spent = txn(amountPaise = 60_000, merchant = "Neha", account = "5530", bank = "HDFCBK")
        assertEquals("Spent ₹600.00 at Neha", Replacement.title(spent))
        assertEquals("HDFCBK XX5530", Replacement.text(spent))

        val received = txn(type = "CREDIT", amountPaise = 1_250_00, merchant = "Ravi", account = null, bank = "SBIINB")
        assertEquals("Received ₹1,250.00 from Ravi", Replacement.title(received))
        assertEquals("SBIINB", Replacement.text(received))

        assertEquals("Spent ₹450.00", Replacement.title(txn(merchant = null)))
    }

    @Test
    fun notificationTextEndsWithThePaymentsCategory() {
        val spent = txn(amountPaise = 45_000, merchant = "Swiggy", account = "5530", bank = "HDFCBK")
        assertEquals("HDFCBK XX5530 · 🍽 Food & dining", Replacement.text(spent, "🍽 Food & dining"))
        assertEquals("HDFCBK XX5530", Replacement.text(spent, null))
    }
}
