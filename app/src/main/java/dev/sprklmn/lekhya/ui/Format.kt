package dev.sprklmn.lekhya.ui

import dev.sprklmn.lekhya.data.formatRupees
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
private val dateTimeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.getDefault())

fun YearMonth.label(): String = format(monthFormat)

fun formatDateTime(epochMillis: Long): String =
    dateTimeFormat.format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))

private val dayMonthFormat = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

private val dayHeaderFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

/** A day's header in the Transactions list: "Mon 12 Oct". */
fun formatDayHeader(day: LocalDate): String = dayHeaderFormat.format(day)

/** "2 Oct". */
fun formatDay(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    dayMonthFormat.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

/** "2 Oct – 8 Oct 2026", "28 Dec 2025 – 3 Jan 2026", or "2 Oct 2026" when both are on one day. */
fun formatDateRange(firstMillis: Long, lastMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val first = Instant.ofEpochMilli(firstMillis).atZone(zone).toLocalDate()
    val last = Instant.ofEpochMilli(lastMillis).atZone(zone).toLocalDate()
    return when {
        first == last -> dateFormat.format(first)
        first.year == last.year -> "${dayMonthFormat.format(first)} – ${dateFormat.format(last)}"
        else -> "${dateFormat.format(first)} – ${dateFormat.format(last)}"
    }
}

/** When a recurring payment is next due: "today", "tomorrow", "in 3 days" within a week, else "6 Nov", or "6 Nov 2027". */
fun formatDueDate(due: LocalDate, today: LocalDate = LocalDate.now()): String {
    val days = ChronoUnit.DAYS.between(today, due)
    return when {
        days < 0 -> "${dayMonthFormat.format(due)}, overdue"
        days == 0L -> "today"
        days == 1L -> "tomorrow"
        days < 7 -> "in $days days"
        due.year == today.year -> dayMonthFormat.format(due)
        else -> dateFormat.format(due)
    }
}

/** Rupees rounded to the rupee: "₹4,860". */
fun formatWholeRupees(paise: Long): String = formatRupees(Math.round(paise / 100.0) * 100).dropLast(3)

/** Rupees in a few characters, for a chart label: "₹840", "₹8.4k", "₹42k", "₹1.2L", "₹3.5Cr". */
fun formatShortRupees(paise: Long): String {
    val rupees = paise / 100.0
    val units = listOf("" to 1.0, "k" to 1_000.0, "L" to 1_00_000.0, "Cr" to 1_00_00_000.0)
    // The smallest unit that keeps the amount under the next one once rounded: ₹99,950 is "₹1L", not "₹100k".
    for ((index, unit) in units.withIndex()) {
        val (name, size) = unit
        val value = rupees / size
        val rounded = if (size > 1 && value < 10) Math.round(value * 10) / 10.0 else Math.round(value).toDouble()
        val next = units.getOrNull(index + 1)?.second
        if (next == null || rounded * size < next) {
            return "₹" + (if (rounded % 1.0 == 0.0) rounded.toLong().toString() else rounded.toString()) + name
        }
    }
    error("unreachable")
}

/** An amount with the direction it went: "− ₹486.00" out, "+ ₹85,000.00" in. */
fun signedRupees(paise: Long, credit: Boolean): String = (if (credit) "+ " else "− ") + formatRupees(paise)

private val cardDateFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.getDefault())
private val cardDateYearFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

/** A payment card's date: "9 Oct, 13:42" this year, "9 Oct 2025" before. */
fun formatCardDate(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val at = Instant.ofEpochMilli(epochMillis).atZone(zone)
    return if (at.year == java.time.LocalDate.now(zone).year) cardDateFormat.format(at) else cardDateYearFormat.format(at)
}

private val monthShortFormat = DateTimeFormatter.ofPattern("MMM", Locale.getDefault())
private val monthShortYearFormat = DateTimeFormatter.ofPattern("MMM yy", Locale.getDefault())
private val monthNameFormat = DateTimeFormatter.ofPattern("MMMM", Locale.getDefault())

/** A month chip's label: "Oct" this year, "Oct 25" before. */
fun YearMonth.chipLabel(): String = format(if (year == YearMonth.now().year) monthShortFormat else monthShortYearFormat)

/** "October". */
fun YearMonth.monthName(): String = format(monthNameFormat)

/** The months the month chips offer: the last twelve, the current one last. */
fun recentMonths(now: YearMonth = YearMonth.now()): List<YearMonth> = (11 downTo 0).map { now.minusMonths(it.toLong()) }
