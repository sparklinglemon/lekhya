package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.Categorized
import dev.sprklmn.lekhya.categorize.SharedPayees
import dev.sprklmn.lekhya.parser.TxnHint
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil

/** How often a recurring payment comes, with the gaps in days that count as one period. */
enum class Cadence(val label: String, val minDays: Long, val maxDays: Long, private val graceDays: Long) {
    WEEKLY("Weekly", 6, 8, 3),
    MONTHLY("Monthly", 26, 35, 7),
    QUARTERLY("Every 3 months", 84, 98, 14),
    YEARLY("Yearly", 350, 380, 30),
    ;

    /** When the payment after one on [date] is due. */
    fun next(date: LocalDate): LocalDate = when (this) {
        WEEKLY -> date.plusWeeks(1)
        MONTHLY -> date.plusMonths(1)
        QUARTERLY -> date.plusMonths(3)
        YEARLY -> date.plusYears(1)
    }

    /** The last day a payment due on [due] may still come before the series counts as ended. */
    fun lastChance(due: LocalDate): LocalDate = due.plusDays(graceDays)

    /** What [paise] once a period comes to per month: a weekly ₹100 is ₹433.33. */
    fun perMonth(paise: Long): Long = when (this) {
        WEEKLY -> paise * 52 / 12
        MONTHLY -> paise
        QUARTERLY -> paise / 3
        YEARLY -> paise / 12
    }
}

/** Why a payee's payments are taken as recurring. */
enum class RecurringSource {
    /** The user said so. */
    USER,

    /** A bank message says a mandate (AutoPay, NACH, standing instruction) took it: an EMI, a SIP, a subscription. */
    MANDATE,

    /** Payments of about the same amount at regular gaps. */
    PATTERN,
}

/**
 * Debits to one payee that recur. [payments] are the ones in the series, oldest first. [cadence] is null when it cannot
 * be told yet (a single AutoPay, or a payee the user marked whose gaps are irregular); then there is no [nextDate].
 * [active] is false once a payment is well overdue: the subscription has likely ended.
 */
data class RecurringSeries(
    val payeeKey: String,
    val name: String,
    val payments: List<Payment>,
    val cadence: Cadence?,
    val source: RecurringSource,
    val nextDate: LocalDate?,
    val active: Boolean,
) {
    val last: Payment get() = payments.last()

    /** Tells apart two series to one payee, such as two subscriptions billed by Google Play: the first payment's message. */
    val id: String get() = "$payeeKey|${payments.first().txn.smsHash}"

    /** What the newest payment cost: a price change shows at once. */
    val amountPaise: Long get() = last.txn.amountPaise

    val category: Categorized? get() = last.category

    /** What it costs a month at the newest amount; with no cadence, as if monthly. */
    val monthlyPaise: Long get() = cadence?.perMonth(amountPaise) ?: amountPaise

    /** The kept message of each payment in the series. */
    val hashes: Set<String> get() = payments.mapTo(mutableSetOf()) { it.txn.smsHash }
}

/** A payee the user said does not recur, with the newest name Lekhya has for it. */
data class NotRecurring(val payeeKey: String, val name: String)

/** What the Recurring screen and the Home card show. */
data class RecurringOverview(
    /** Still coming, the soonest due first; those with no due date last. */
    val active: List<RecurringSeries> = emptyList(),
    /** Overdue for long enough that they have likely ended, the most recent first. */
    val ended: List<RecurringSeries> = emptyList(),
    val notRecurring: List<NotRecurring> = emptyList(),
) {
    private val byHash: Map<String, RecurringSeries> by lazy { (active + ended).flatMap { s -> s.hashes.map { it to s } }.toMap() }

    /** The series [payment] is part of; null when it is in none. */
    fun seriesOf(payment: Payment): RecurringSeries? = byHash[payment.txn.smsHash]

    /** What the active series cost a month, together. */
    val monthlyPaise: Long get() = active.sumOf { it.monthlyPaise }

    companion object {
        val EMPTY = RecurringOverview()
    }
}

/**
 * Finds recurring payments among every stored payment. Only debits with a payee count, and of those only the ones
 * counted in the totals: a card bill or a self transfer every month is not spending. The user's [RecurringMode] for a
 * payee beats everything here.
 *
 * For each payee, its payments are split into groups of about the same amount (within [AMOUNT_SPREAD] of the
 * smallest), so rent and the odd small transfer to a landlord are told apart, and a group recurs when most of its gaps
 * ([HIT_SHARE]) fit one [Cadence]:
 * - weekly with at least 4 payments, monthly or every 3 months with at least 3, yearly with 2 of nearly the same
 *   amount;
 * - with a mandate behind it, 2 payments at any cadence are enough, and a single one recurs with no cadence yet.
 * Payments on the same day count as one. Whether a mandate is behind it is told per group, so a one-off purchase from a
 * payee that also takes an AutoPay is not a series. A shared payment gateway (Razorpay) collects for many shops, so it
 * only recurs by mandate or by the user's say. Every group that recurs is a series of its own: one payee can bill two
 * subscriptions, as Google Play does for YouTube Premium and Google One. If a group has no cadence, look for separate
 * schedules at each exact price.
 */
object RecurringDetector {
    const val AMOUNT_SPREAD = 1.25
    const val HIT_SHARE = 0.75

    /** A yearly pair without a mandate must be this close in amount. */
    private const val YEARLY_SPREAD = 1.05

    /** How long a series with no cadence counts as active after its last payment. */
    private const val NO_CADENCE_DAYS = 45L

    private val MANDATE_HINTS = setOf(TxnHint.MANDATE.name, TxnHint.LOAN.name, TxnHint.SIP.name)

    fun detect(
        payments: List<Payment>,
        choices: Map<String, RecurringChoiceEntity>,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): RecurringOverview {
        val byPayee = payments.filter { it.txn.type == "DEBIT" && it.payeeKey != null }.groupBy { it.payeeKey!! }
        val series = mutableListOf<RecurringSeries>()
        val notRecurring = mutableListOf<NotRecurring>()
        for ((payeeKey, all) in byPayee) {
            val name = all.maxBy { it.txn.date }.payeeName
            when (choices[payeeKey]?.mode) {
                RecurringMode.NOT_RECURRING.name -> notRecurring += NotRecurring(payeeKey, name)
                RecurringMode.RECURRING.name -> series += marked(payeeKey, name, all, today, zone)
                else -> series += spotted(payeeKey, name, all.filter { it.counted }, today, zone)
            }
        }
        val (active, ended) = series.partition { it.active }
        return RecurringOverview(
            active = active.sortedWith(compareBy<RecurringSeries> { it.nextDate == null }.thenBy { it.nextDate }.thenBy { it.name.lowercase() }),
            ended = ended.sortedByDescending { it.last.txn.date },
            notRecurring = notRecurring.sortedBy { it.name.lowercase() },
        )
    }

    /** A payee the user marked: its spotted series if it has any, else all its payments, counted ones when there are any. */
    private fun marked(payeeKey: String, name: String, all: List<Payment>, today: LocalDate, zone: ZoneId): List<RecurringSeries> {
        val counted = all.filter { it.counted }
        val spotted = spotted(payeeKey, name, counted, today, zone, shared = false)
        if (spotted.isNotEmpty()) return spotted.map { it.copy(source = RecurringSource.USER) }
        val payments = oncePerDay(counted.ifEmpty { all }, zone)
        if (payments.isEmpty()) return emptyList()
        return listOf(series(payeeKey, name, payments, closest(gaps(payments, zone)), RecurringSource.USER, today, zone))
    }

    private fun spotted(
        payeeKey: String,
        name: String,
        payments: List<Payment>,
        today: LocalDate,
        zone: ZoneId,
        shared: Boolean = SharedPayees.isShared(payeeKey),
    ): List<RecurringSeries> {
        fun detectGroup(group: List<Payment>): RecurringSeries? {
            val daily = oncePerDay(group, zone)
            val mandate = group.any { it.hint in MANDATE_HINTS }
            if (shared && !mandate) return null
            val cadence = cadenceOf(daily, mandate, zone)
            if (cadence == null && (daily.size != 1 || !mandate)) return null
            val source = if (mandate) RecurringSource.MANDATE else RecurringSource.PATTERN
            return series(payeeKey, name, daily, cadence, source, today, zone)
        }

        return amountGroups(payments).flatMap { group ->
            val combined = detectGroup(group)
            if (combined != null) {
                listOf(combined)
            } else {
                group.groupBy { it.txn.amountPaise }.values.mapNotNull { samePrice ->
                    detectGroup(samePrice)?.takeIf { it.cadence != null }
                }
            }
        }
    }

    private fun series(
        payeeKey: String,
        name: String,
        payments: List<Payment>,
        cadence: Cadence?,
        source: RecurringSource,
        today: LocalDate,
        zone: ZoneId,
    ): RecurringSeries {
        val lastDay = dayOf(payments.last(), zone)
        val next = cadence?.next(lastDay)
        val active = if (cadence != null) !today.isAfter(cadence.lastChance(next!!)) else ChronoUnit.DAYS.between(lastDay, today) <= NO_CADENCE_DAYS
        return RecurringSeries(payeeKey, name, payments, cadence, source, next, active)
    }

    /** Payments of about the same amount, each group oldest first. */
    private fun amountGroups(payments: List<Payment>): List<List<Payment>> {
        val groups = mutableListOf<MutableList<Payment>>()
        for (payment in payments.sortedBy { it.txn.amountPaise }) {
            val group = groups.lastOrNull()
            if (group != null && payment.txn.amountPaise <= group.first().txn.amountPaise * AMOUNT_SPREAD) group += payment else groups += mutableListOf(payment)
        }
        return groups.map { group -> group.sortedWith(compareBy<Payment> { it.txn.date }.thenBy { it.txn.id }) }
    }

    /** Oldest first, keeping the first payment of each day. */
    private fun oncePerDay(payments: List<Payment>, zone: ZoneId): List<Payment> =
        payments.sortedWith(compareBy<Payment> { it.txn.date }.thenBy { it.txn.id }).distinctBy { dayOf(it, zone) }

    /** The cadence most of [payments]' gaps fit, if it has enough payments for it; null when none does. */
    private fun cadenceOf(payments: List<Payment>, mandate: Boolean, zone: ZoneId): Cadence? {
        val gaps = gaps(payments, zone)
        if (gaps.isEmpty()) return null
        val needed = ceil(gaps.size * HIT_SHARE).toInt()
        return Cadence.entries
            .map { cadence -> cadence to gaps.count { it in cadence.minDays..cadence.maxDays } }
            .filter { (cadence, hits) -> hits >= needed && enough(cadence, payments, mandate) }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun enough(cadence: Cadence, payments: List<Payment>, mandate: Boolean): Boolean {
        if (mandate) return payments.size >= 2
        return when (cadence) {
            Cadence.WEEKLY -> payments.size >= 4
            Cadence.MONTHLY, Cadence.QUARTERLY -> payments.size >= 3
            Cadence.YEARLY -> payments.size >= 3 ||
                payments.maxOf { it.txn.amountPaise } <= payments.minOf { it.txn.amountPaise } * YEARLY_SPREAD
        }
    }

    /** The cadence whose period is nearest the middle gap; null with fewer than two payments. */
    private fun closest(gaps: List<Long>): Cadence? {
        val middle = gaps.sorted().getOrNull(gaps.size / 2) ?: return null
        return Cadence.entries.minBy { minOf(abs(middle - it.minDays), abs(middle - it.maxDays)) }
    }

    private fun gaps(payments: List<Payment>, zone: ZoneId): List<Long> =
        payments.zipWithNext { a, b -> ChronoUnit.DAYS.between(dayOf(a, zone), dayOf(b, zone)) }

    private fun dayOf(payment: Payment, zone: ZoneId): LocalDate = Instant.ofEpochMilli(payment.txn.date).atZone(zone).toLocalDate()
}
