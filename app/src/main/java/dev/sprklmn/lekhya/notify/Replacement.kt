package dev.sprklmn.lekhya.notify

import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.TransactionEntity
import dev.sprklmn.lekhya.data.TxnStatus
import dev.sprklmn.lekhya.data.formatRupees

/**
 * A live SMS whose payment Lekhya's own notification now shows, so the SMS app's notification for it may be
 * dismissed. Kept only for [Replacement.RETENTION_MILLIS].
 */
data class ReplacedSms(val sender: String, val body: String, val receivedAt: Long, val sentAt: Long)

/** One message inside another app's notification. [time] is null when the notification gives none. */
data class NotifiedMessage(val text: String, val time: Long?)

/** What [Replacement.toCancel] needs to know about one of the SMS app's active notifications. */
data class SmsNotification(
    val key: String,
    /** Children of one group and their summary share this key. */
    val groupKey: String,
    val isGroupSummary: Boolean,
    val clearable: Boolean,
    val postTime: Long,
    /** Every message the notification shows; empty when it shows none Lekhya can read. */
    val messages: List<NotifiedMessage>,
    /** Android replaced the content with a placeholder (sensitive-content protection), so it cannot be read. */
    val hiddenBySystem: Boolean = false,
)

/** What the live receiver does after storing one SMS. */
sealed interface LiveAction {
    /** A new counted payment: post Lekhya's notification for it and replace the SMS app's. */
    data class Notify(val transaction: TransactionEntity) : LiveAction

    /** Another SMS about a payment whose Lekhya notification is still showing: replace the SMS app's only. */
    data object Covered : LiveAction

    /** Leave the SMS app's notification alone. */
    data object None : LiveAction
}

/**
 * Which SMS Lekhya replaces with its own notification, and which of the SMS app's notifications that lets it
 * dismiss. Pure Kotlin, so the rules run in plain JVM tests.
 */
object Replacement {
    /** How far a notified message's time may be from when the SMS was received or sent. */
    const val TIME_WINDOW_MILLIS: Long = 10 * 60_000L

    /** How long a replaced SMS is remembered, so a late or re-posted notification can still be matched. */
    const val RETENTION_MILLIS: Long = 60 * 60_000L

    /** A notification that cuts the body short must still show this much of it to match. */
    private const val MIN_PREFIX = 40
    private const val RESEMBLANCE = 20

    /** The longest "Sender: " label allowed before a notified message's text. */
    private const val MAX_LABEL = 40

    /**
     * Decides for one live SMS. Only a newly stored counted payment gets a Lekhya notification. A duplicate SMS
     * about a payment whose Lekhya notification is in [activeTxnIds] is covered by it, so it gets no second one.
     * Excluded (card bill) payments, rejections and messages stored before keep their normal notification.
     */
    fun decide(ingested: Repository.Ingested, activeTxnIds: Set<Long>): LiveAction {
        val counted = ingested.paymentStatus == TxnStatus.COUNTED
        return when {
            ingested.outcome == Repository.Outcome.STORED && counted && ingested.transaction != null ->
                LiveAction.Notify(ingested.transaction)
            ingested.outcome == Repository.Outcome.DUPLICATE && counted && ingested.mergedWith in activeTxnIds ->
                LiveAction.Covered
            else -> LiveAction.None
        }
    }

    /**
     * The keys of the SMS app's [notifications] to dismiss. A notification is dismissed only when every message
     * it shows is one of [replaced]; one that bundles any other message, shows nothing readable, is hidden by
     * Android, or cannot be cleared is left alone. A group summary is never matched itself: it goes only once
     * every child in its group is being dismissed, so it does not linger empty.
     */
    fun toCancel(notifications: List<SmsNotification>, replaced: List<ReplacedSms>): List<String> {
        if (replaced.isEmpty()) return emptyList()
        val children = notifications.filter { !it.isGroupSummary }
        val cancelled = children.filter { showsOnlyReplaced(it, replaced) }
        if (cancelled.isEmpty()) return emptyList()
        val cancelledKeys = cancelled.mapTo(HashSet()) { it.key }
        val emptiedGroups = cancelled.map { it.groupKey }.toSet().filter { group ->
            children.none { it.groupKey == group && it.key !in cancelledKeys }
        }
        val summaries = notifications.filter { it.isGroupSummary && it.clearable && it.groupKey in emptiedGroups }
        return cancelled.map { it.key } + summaries.map { it.key }
    }

    /** Every message [notification] shows is one of [replaced], and nothing keeps it from being dismissed. */
    fun showsOnlyReplaced(notification: SmsNotification, replaced: List<ReplacedSms>): Boolean =
        notification.clearable && !notification.hiddenBySystem && notification.messages.isNotEmpty() &&
            notification.messages.all { m -> replaced.any { matches(m, notification.postTime, it) } }

    /**
     * True when [message] shows [sms]: the same text ([sameText]), and a time near when the SMS was received or
     * sent ([nearInTime]).
     */
    fun matches(message: NotifiedMessage, postTime: Long, sms: ReplacedSms): Boolean =
        nearInTime(message, postTime, sms) && sameText(message.text, sms.body)

    /**
     * The message's time is within [TIME_WINDOW_MILLIS] of when the SMS was received or sent. A message with no
     * time of its own uses its notification's [postTime].
     */
    fun nearInTime(message: NotifiedMessage, postTime: Long, sms: ReplacedSms): Boolean {
        val time = message.time ?: postTime
        return kotlin.math.abs(time - sms.receivedAt) <= TIME_WINDOW_MILLIS ||
            kotlin.math.abs(time - sms.sentAt) <= TIME_WINDOW_MILLIS
    }

    /**
     * The notification shows [body]: equal once spacing and invisible characters are ignored ([normalize]), or
     * when it ends in an ellipsis, a long enough start of it. A short "Sender: " label before the text, as an
     * inbox-style line shows it, is allowed.
     */
    fun sameText(shown: String, body: String): Boolean {
        val full = normalize(body)
        val text = normalize(shown)
        return showsBody(text, full) || withoutLabel(text)?.let { showsBody(it, full) } == true
    }

    private fun showsBody(text: String, full: String): Boolean {
        if (text == full) return true
        val cut = text.removeSuffix("…").removeSuffix("...").trimEnd()
        return cut.length < text.length && cut.length >= MIN_PREFIX && full.startsWith(cut)
    }

    /** [shown] starts like [body] (label allowed) for at least [RESEMBLANCE] characters: it is that SMS or nearly. */
    fun resembles(shown: String, body: String): Boolean {
        val full = normalize(body)
        val text = normalize(shown)
        val need = minOf(RESEMBLANCE, full.length)
        fun share(a: String) = need > 0 && a.commonPrefixWith(full).length >= need
        return share(text) || withoutLabel(text)?.let(::share) == true
    }

    /** [text] without a leading "Name: " label of at most [MAX_LABEL] characters; null when it has none. */
    private fun withoutLabel(text: String): String? {
        val end = text.indexOf(": ")
        return if (end in 1..MAX_LABEL) text.substring(end + 2) else null
    }

    /** Drops records older than [RETENTION_MILLIS]. */
    fun recent(replaced: List<ReplacedSms>, now: Long): List<ReplacedSms> =
        replaced.filter { now - it.receivedAt <= RETENTION_MILLIS }

    // Unicode format characters: zero-width spaces and joiners, direction marks and isolates, byte order marks,
    // soft hyphens. Text views draw nothing for them, and apps add them when they wrap text for display.
    private val invisible = Regex("\\p{Cf}")

    // Every kind of space and line break, including no-break and narrow spaces, which \s alone does not match.
    private val spaces = Regex("[\\s\\p{Z}]+")

    /** [text] as compared: invisible characters dropped, every run of spacing one space, trimmed. */
    fun normalize(text: String) = text.replace(invisible, "").replace(spaces, " ").trim()

    /** Lekhya's notification for [txn]: "Spent ₹600.00 at Neha" over "HDFCBK XX5530". */
    fun title(txn: TransactionEntity): String {
        val credit = txn.type == "CREDIT"
        val amount = formatRupees(txn.amountPaise)
        val verb = if (credit) "Received $amount" else "Spent $amount"
        return txn.merchant?.let { "$verb ${if (credit) "from" else "at"} $it" } ?: verb
    }

    /** "HDFCBK XX5530", then the payment's [category] when it has one: "HDFCBK XX5530 · 🍽 Food & dining". */
    fun text(txn: TransactionEntity, category: String? = null): String =
        listOfNotNull(listOfNotNull(txn.bank ?: txn.sender, txn.accountLast4?.let { "XX$it" }).joinToString(" "), category)
            .joinToString(" · ")
}
