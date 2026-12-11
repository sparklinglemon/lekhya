package dev.sprklmn.lekhya.notify

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** One of the SMS app's notifications as a sweep saw it, with what [Replacement] does not need. */
data class SeenNotification(
    val notification: SmsNotification,
    val category: String?,
    /** Where its messages were read from, such as "MessagingStyle" or "text". */
    val source: String,
    /** The message texts were replaced by [NotificationCheck.redactUnrelated]; only metadata is kept. */
    val textRedacted: Boolean = false,
)

/** What one sweep of the SMS app's notifications saw and did, for the Debug screen's SMS notification check. */
data class Sweep(
    val time: Long,
    /** What started it, such as "SMS app posted a notification" or "payment stored, +5 s". */
    val trigger: String,
    val listenerConnected: Boolean,
    val smsPackage: String?,
    val notifications: List<SeenNotification>,
    val replaced: List<ReplacedSms>,
    val cancelled: List<String>,
    /** Why the sweep stopped short or what went wrong, if anything. */
    val problem: String? = null,
)

/**
 * Writes a [Sweep] as plain text: every notification the SMS app showed, every message in it with invisible
 * characters spelled out, and against each replaced SMS why it matched or not. Only notifications that
 * resemble a replaced SMS keep their text ([redactUnrelated]); the rest show metadata alone. Pure Kotlin, so it runs in
 * plain JVM tests. The text stays on the phone; the user may copy it.
 */
object NotificationCheck {
    /** How much of a message's text is kept. Bank SMS are shorter. */
    private const val MAX_TEXT = 500

    /**
     * Keeps the message text only of notifications with a message that resembles a replaced SMS
     * ([Replacement.resembles]). The others, such as OTPs and chats, keep their metadata and times, with each
     * text replaced by a placeholder, so nothing unrelated is stored.
     */
    fun redactUnrelated(seen: List<SeenNotification>, replaced: List<ReplacedSms>): List<SeenNotification> = seen.map { s ->
        val related = !s.notification.hiddenBySystem &&
            s.notification.messages.any { m -> replaced.any { Replacement.resembles(m.text, it.body) } }
        if (related) s else s.copy(
            notification = s.notification.copy(
                messages = s.notification.messages.map { it.copy(text = "<not a replaced payment: ${it.text.length} chars>") },
            ),
            textRedacted = true,
        )
    }

    fun render(sweep: Sweep, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        val clock = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(zone)
        fun at(millis: Long) = clock.format(Instant.ofEpochMilli(millis))

        appendLine("— ${DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(zone).format(Instant.ofEpochMilli(sweep.time))} ${at(sweep.time)} · ${sweep.trigger}")
        appendLine("listener connected: ${yesNo(sweep.listenerConnected)} · SMS app: ${sweep.smsPackage ?: "none"}")
        sweep.problem?.let { appendLine("problem: $it") }

        appendLine("replaced SMS (last hour): ${sweep.replaced.size}")
        sweep.replaced.forEachIndexed { i, sms ->
            appendLine("  R${i + 1} ${sms.sender} · received ${at(sms.receivedAt)} · sent ${at(sms.sentAt)}")
            appendLine("     ${quote(sms.body)}")
        }

        appendLine("SMS app notifications: ${sweep.notifications.size}")
        sweep.notifications.forEachIndexed { i, seen ->
            val n = seen.notification
            appendLine("  N${i + 1} key=${n.key}")
            appendLine(
                "     group summary: ${yesNo(n.isGroupSummary)} · clearable: ${yesNo(n.clearable)} · " +
                    "category: ${seen.category ?: "none"} · read from: ${seen.source} · posted ${at(n.postTime)}",
            )
            if (n.hiddenBySystem) appendLine("     content hidden by Android (sensitive notification content)")
            n.messages.forEachIndexed { j, m ->
                val shown = if (seen.textRedacted) m.text else quote(m.text)
                appendLine("     m${j + 1} at ${m.time?.let(::at) ?: "no time (uses posted)"}: $shown")
                if (seen.textRedacted) return@forEachIndexed
                sweep.replaced.forEachIndexed { r, sms ->
                    appendLine("        R${r + 1}: ${verdict(m, n.postTime, sms)}")
                }
            }
            val outcome = when {
                n.key in sweep.cancelled -> "dismissed"
                else -> "kept: ${whyKept(n, sweep.replaced)}"
            }
            appendLine("     → $outcome")
        }
        if (sweep.cancelled.isNotEmpty()) appendLine("dismissed: ${sweep.cancelled.size}")
    }

    /** Why [message] does or does not show [sms]. */
    fun verdict(message: NotifiedMessage, postTime: Long, sms: ReplacedSms): String {
        val time = Replacement.nearInTime(message, postTime, sms)
        val text = Replacement.sameText(message.text, sms.body)
        val clock = timing(message, postTime, sms)
        return when {
            time && text -> "MATCH ($clock)"
            !text && !time -> "no match: ${textDifference(message.text, sms.body)}; and time too far ($clock)"
            !text -> "no match: ${textDifference(message.text, sms.body)} ($clock)"
            else -> "no match: same text but time too far ($clock, window ${Replacement.TIME_WINDOW_MILLIS / 60_000} min)"
        }
    }

    /** Why [n] is not dismissed, in the order [Replacement.toCancel] checks. */
    fun whyKept(n: SmsNotification, replaced: List<ReplacedSms>): String = when {
        replaced.isEmpty() -> "no replaced SMS to match"
        n.isGroupSummary -> "group summary; never matched itself, goes only when every child in its group is dismissed"
        n.hiddenBySystem -> "Android hid its content from Lekhya, so it cannot be matched"
        !n.clearable -> "cannot be cleared (ongoing or no-clear)"
        n.messages.isEmpty() -> "shows no message Lekhya can read"
        else -> {
            val unmatched = n.messages.indices.filter { j -> replaced.none { Replacement.matches(n.messages[j], n.postTime, it) } }
            when {
                unmatched.isEmpty() -> "every message matches"
                unmatched.size == n.messages.size -> "no message matches a replaced SMS"
                else -> "also shows ${unmatched.joinToString { "m${it + 1}" }}, which match no replaced SMS (bundled other messages)"
            }
        }
    }

    /** Where the two texts first differ once normalised, or what else keeps them apart. */
    fun textDifference(shown: String, body: String): String {
        if (shown.isBlank()) return "shows no text (a picture, or unreadable)"
        val a = Replacement.normalize(shown)
        val b = Replacement.normalize(body)
        val at = a.zip(b).indexOfFirst { (x, y) -> x != y }.takeIf { it >= 0 } ?: minOf(a.length, b.length)
        val tail = a.substring(at)
        if (at == b.length) return "shown text goes on after the SMS ends, at $at: ${quote(tail.take(30))}"
        if (at == a.length) return "shown text stops at $at of ${b.length} without an ellipsis"
        if (tail.startsWith("…") || tail.startsWith("...")) return "cut short at $at; at least 40 characters must show"
        return "text differs at $at (after spacing is evened out): shown ${quote(a.substring(at).take(12))}, " +
            "SMS ${quote(b.substring(at).take(12))}"
    }

    private fun timing(message: NotifiedMessage, postTime: Long, sms: ReplacedSms): String {
        val time = message.time?.let { "message ${seconds(it - sms.receivedAt)} from received, ${seconds(it - sms.sentAt)} from sent; " }
        return (time ?: "") + "posted ${seconds(postTime - sms.receivedAt)} from received"
    }

    private fun seconds(delta: Long): String {
        val sign = if (delta < 0) "-" else "+"
        val s = abs(delta) / 1000.0
        return if (s < 120) "$sign${"%.1f".format(Locale.ROOT, s)} s" else "$sign${"%.1f".format(Locale.ROOT, s / 60)} min"
    }

    /** [text] in quotes, with every character a reader cannot see written out as ⟨U+XXXX⟩. */
    fun quote(text: String): String {
        val cut = text.length > MAX_TEXT
        val visible = buildString {
            text.take(MAX_TEXT).forEach { c ->
                if (c == ' ' || !(Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.getType(c) == Character.FORMAT.toInt() || Character.isISOControl(c))) {
                    append(c)
                } else {
                    append("⟨U+%04X⟩".format(c.code))
                }
            }
        }
        return "\"$visible\" [${text.length}]" + if (cut) " (first $MAX_TEXT shown)" else ""
    }

    private fun yesNo(value: Boolean) = if (value) "yes" else "no"
}
