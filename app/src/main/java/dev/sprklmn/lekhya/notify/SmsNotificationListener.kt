package dev.sprklmn.lekhya.notify

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** What a notification shows: its [messages], where they were read from, and whether Android [hidden] them. */
data class NotificationContent(val messages: List<NotifiedMessage>, val source: String, val hidden: Boolean)

/**
 * Dismisses the SMS app's notification for a message Lekhya replaced with its own (see [TxnNotifier]). Runs
 * only while the user has granted Notification access. It looks at the default SMS app's notifications
 * alone, and dismisses one only when [Replacement.toCancel] says every message in it was replaced. The SMS
 * itself stays in the inbox. Each sweep made while a replaced SMS is remembered is written to
 * [NotificationCheckStore] for the Debug screen, on the phone only; the text of notifications that do not
 * resemble a replaced SMS is not kept ([NotificationCheck.redactUnrelated]).
 *
 * The SMS app may post its notification before or after Lekhya stores the message, and Android may connect
 * the listener only after the SMS woke the app, so a new notification, the listener connecting, and a newly
 * replaced SMS ([sweepSoon], again a few seconds later) each check all of the SMS app's active notifications.
 */
class SmsNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        connected = this
        NotificationCheckStore(this).lastConnected = System.currentTimeMillis()
        sweep("listener connected")
    }

    override fun onListenerDisconnected() {
        if (connected === this) connected = null
        NotificationCheckStore(this).lastDisconnected = System.currentTimeMillis()
    }

    override fun onDestroy() {
        if (connected === this) connected = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != Telephony.Sms.getDefaultSmsPackage(this)) return
        NotificationCheckStore(this).lastSmsAppPost = System.currentTimeMillis()
        sweep(POSTED)
    }

    private fun sweep(trigger: String) {
        if (!NotificationSettings(this).enabled) return
        val replaced = ReplacedSmsStore(this).recent()
        if (replaced.isEmpty()) return
        val smsPackage = Telephony.Sms.getDefaultSmsPackage(this)
        fun record(seen: List<SeenNotification>, cancelled: List<String>, problem: String?) = NotificationCheckStore(this)
            .add(Sweep(System.currentTimeMillis(), trigger, true, smsPackage, seen, replaced, cancelled, problem))
        if (smsPackage == null) return record(emptyList(), emptyList(), "no default SMS app")
        val active = try {
            activeNotifications
        } catch (e: SecurityException) {
            // Access was revoked, or the listener is not connected yet.
            return record(emptyList(), emptyList(), "could not read notifications: ${e.message}")
        } ?: return record(emptyList(), emptyList(), "Android gave no list of notifications")
        val hidden = hiddenTexts()
        val seen = active.filter { it.packageName == smsPackage }.map { see(it, hidden) }
        val failed = mutableListOf<String>()
        val cancelled = Replacement.toCancel(seen.map { it.notification }, replaced).filter { key ->
            runCatching { cancelNotification(key) }.onFailure { failed += "$key: $it" }.isSuccess
        }
        val problem = failed.takeIf { it.isNotEmpty() }?.joinToString(prefix = "could not dismiss ")
        // The SMS app posts for every message; keep only the sweeps that could be about a replaced SMS.
        val aboutPayment = trigger != POSTED || cancelled.isNotEmpty() || problem != null || seen.any { (n) ->
            n.messages.any { m -> replaced.any { Replacement.nearInTime(m, n.postTime, it) } }
        }
        if (aboutPayment) record(NotificationCheck.redactUnrelated(seen, replaced), cancelled, problem)
    }

    companion object {
        @Volatile private var connected: SmsNotificationListener? = null
        private const val POSTED = "SMS app posted a notification"
        private val main = Handler(Looper.getMainLooper())

        /** After a payment is stored: sweep now, and again in case the SMS app posts late or the listener connects late. */
        private val RESWEEP_DELAYS = listOf(0L, 5_000L, 30_000L)

        /**
         * Checks the SMS app's notifications again now and a few seconds from now, on the main thread. When
         * the listener is not connected, records that instead; it sweeps once Android connects it.
         */
        fun sweepSoon(context: Context) {
            val app = context.applicationContext
            RESWEEP_DELAYS.forEach { delay ->
                main.postDelayed({
                    val trigger = if (delay == 0L) "payment stored" else "payment stored, +${delay / 1000} s"
                    val listener = connected
                    when {
                        listener != null -> listener.sweep(trigger)
                        delay == 0L || delay == RESWEEP_DELAYS.last() -> recordNotConnected(app, trigger)
                    }
                }, delay)
            }
        }

        private fun recordNotConnected(context: Context, trigger: String) {
            val problem = if (hasAccess(context)) {
                "Notification access is on, but Android has not connected Lekhya's listener; it checks again when it connects"
            } else {
                "Notification access is off"
            }
            NotificationCheckStore(context).add(
                Sweep(
                    time = System.currentTimeMillis(),
                    trigger = trigger,
                    listenerConnected = false,
                    smsPackage = Telephony.Sms.getDefaultSmsPackage(context),
                    notifications = emptyList(),
                    replaced = ReplacedSmsStore(context).recent(),
                    cancelled = emptyList(),
                    problem = problem,
                ),
            )
        }

        /** Whether Android has the listener connected right now. */
        val isConnected: Boolean get() = connected != null

        fun hasAccess(context: Context): Boolean =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        fun component(context: Context) = ComponentName(context, SmsNotificationListener::class.java)

        /**
         * The placeholders Android shows instead of a notification's content: "Sensitive notification content
         * hidden" (Android 15+ hides notifications it judges sensitive, such as OTPs, from listeners like Lekhya's)
         * and the App Lock texts. Read from the system's own strings, so they are in the phone's language.
         */
        private fun hiddenTexts(): Set<String> {
            val system = Resources.getSystem()
            return HIDDEN_TEXT_NAMES.mapNotNullTo(HashSet()) { name ->
                val id = system.getIdentifier(name, "string", "android")
                if (id == 0) null else runCatching { system.getString(id) }.getOrNull()?.takeIf { it.isNotBlank() }
            }
        }

        private val HIDDEN_TEXT_NAMES = listOf(
            "redacted_notification_message",
            "app_locked_notification_message",
            "app_locked_new_notification",
        )

        private fun see(sbn: StatusBarNotification, hiddenTexts: Set<String>): SeenNotification {
            val content = read(sbn.notification, hiddenTexts)
            return SeenNotification(
                notification = SmsNotification(
                    key = sbn.key,
                    groupKey = sbn.groupKey,
                    isGroupSummary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
                    clearable = sbn.isClearable,
                    postTime = sbn.postTime,
                    messages = content.messages,
                    hiddenBySystem = content.hidden,
                ),
                category = sbn.notification.category,
                source = content.source,
            )
        }

        /**
         * Reads [notification] with [messagesOf]. It counts as [NotificationContent.hidden] when its text or any message is
         * one of [hiddenTexts], Android's placeholders for content it keeps from listeners.
         */
        fun read(notification: Notification, hiddenTexts: Set<String>): NotificationContent {
            val (messages, source) = messagesWithSource(notification)
            val hidden = hiddenTexts.map(Replacement::normalize).toSet()
            val shown = messages.map { it.text } + listOfNotNull(notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
            return NotificationContent(messages, source, shown.any { Replacement.normalize(it) in hidden })
        }

        /**
         * Every message [notification] shows: the messages of a conversation (MessagingStyle), the lines of an
         * inbox-style list, or its one text. A message without text (a picture) is kept as "", which matches
         * nothing, so a notification holding one is never dismissed.
         */
        fun messagesOf(notification: Notification): List<NotifiedMessage> = messagesWithSource(notification).first

        private fun messagesWithSource(notification: Notification): Pair<List<NotifiedMessage>, String> {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)?.let { style ->
                val messages = style.messages.map { NotifiedMessage(it.text?.toString().orEmpty(), it.timestamp.takeIf { t -> t > 0 }) }
                return messages to "MessagingStyle"
            }
            val extras = notification.extras
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.takeIf { it.isNotEmpty() }?.let { lines ->
                return lines.map { NotifiedMessage(it?.toString().orEmpty(), null) } to "InboxStyle lines"
            }
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let {
                return listOf(NotifiedMessage(it, null)) to "big text"
            }
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let {
                return listOf(NotifiedMessage(it, null)) to "text"
            }
            return emptyList<NotifiedMessage>() to "nothing readable"
        }
    }
}
