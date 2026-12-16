package dev.sprklmn.lekhya.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.sprklmn.lekhya.data.AccountSpend
import dev.sprklmn.lekhya.data.CategorySpend
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RecurringOverview
import dev.sprklmn.lekhya.data.formatRupees
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs

/**
 * The Home tab: the month's chips, what was spent with how it compares to the month before, money in and net, the
 * weekly cash flow, spending by category (a category opens into its subcategories), the recurring payments coming up,
 * and spending by account. Tapping a week, a category or an account opens Transactions filtered to it ([onShowPayments]
 * gets the filter). Banners for the inbox scan, live capture and the notification offer sit at the top; a finished
 * scan's result shows once, in a snackbar.
 */
@Composable
fun HomeScreen(
    state: MonthState,
    recurring: RecurringOverview?,
    onOpenRecurring: () -> Unit,
    onOpenAccounts: () -> Unit,
    scanState: ScanState,
    scanResultUnseen: Boolean,
    onScanResultSeen: () -> Unit,
    onRetryScan: () -> Unit,
    liveCaptureOff: Boolean,
    notifications: NotificationState,
    filter: TxnFilter,
    onMonthChange: (YearMonth) -> Unit,
    onShowPayments: (TxnFilter) -> Unit,
    onAllowLiveCapture: () -> Unit,
    onTurnOnNotifications: () -> Unit,
    onNotNowNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    bottomBar: @Composable () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(scanState, scanResultUnseen) {
        val result = scanResult(scanState) ?: return@LaunchedEffect
        if (!scanResultUnseen) return@LaunchedEffect
        onScanResultSeen()
        snackbar.tell(Notice(result, haptic = null))
    }
    Scaffold(
        containerColor = Lekhya.Page,
        bottomBar = bottomBar,
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 20.dp)) {
            item {
                Row(
                    Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = 20.dp, end = 8.dp, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("lekhya", Modifier.weight(1f), style = moneyStyle(18.0, 24.0, -0.3, FontWeight.SemiBold), color = Lekhya.Text)
                    IconAction(LekhyaIcons.Notifications, "Payment notifications", onOpenNotificationSettings)
                    IconAction(LekhyaIcons.Settings, "Settings", onOpenSettings)
                }
            }
            item { MonthChips(state.month, onMonthChange) }
            item { HomeBanners(scanState, onRetryScan, liveCaptureOff, notifications, onAllowLiveCapture, onTurnOnNotifications, onNotNowNotifications) }
            item { SpentHero(state, scanning = scanState.busy, onOpen = { onShowPayments(TxnFilter(direction = Direction.OUT)) }) }
            item {
                InAndNet(
                    state,
                    onMoneyIn = { onShowPayments(TxnFilter(direction = Direction.IN)) },
                    onNet = { onShowPayments(TxnFilter()) },
                )
            }
            item {
                CashFlowCard(state, onWeek = { week -> onShowPayments(filter.copy(week = MonthWeek(state.month, week), categories = emptySet())) })
            }
            if (state.breakdown.isNotEmpty()) {
                item {
                    SpendingByCategory(
                        rows = state.breakdown,
                        spentPaise = state.totals.spentPaise,
                        onCategories = { ids -> onShowPayments(filter.copy(categories = ids, week = null)) },
                    )
                }
            }
            if (!recurring?.active.isNullOrEmpty()) {
                item { RecurringCard(recurring, onOpen = onOpenRecurring) }
            }
            // One unknown account is nothing to tell apart.
            if (state.accounts.any { it.account != null }) {
                item {
                    SpendingByAccount(
                        rows = state.accounts,
                        spentPaise = state.totals.spentPaise,
                        onAccount = { key -> onShowPayments(filter.copy(accounts = setOf(key), week = null)) },
                        onManage = onOpenAccounts,
                    )
                }
            }
        }
    }
}

/** The last twelve months as chips, scrolled to the one shown. */
@Composable
fun MonthChips(month: YearMonth, onMonthChange: (YearMonth) -> Unit) {
    val months = remember { recentMonths() }
    // A month older than the chips (opened from a notification) gets its own chip first.
    val shown = if (month in months) months else listOf(month) + months
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (shown.indexOf(month) - 3).coerceAtLeast(0))
    LaunchedEffect(month) { list.animateScrollToItem((shown.indexOf(month) - 3).coerceAtLeast(0)) }
    LazyRow(
        state = list,
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        // Each chip reserves a 48dp touch area around its 32dp pill, so the row needs 8dp less above it.
        modifier = Modifier.padding(top = 2.dp),
    ) {
        items(shown, key = { it.toString() }) { m -> MonthPill(m.chipLabel(), selected = m == month, onClick = { onMonthChange(m) }) }
    }
}

/** The month's spending, which opens the payments it adds up. A big amount shrinks to fit rather than clip. */
@Composable
private fun SpentHero(state: MonthState, scanning: Boolean, onOpen: () -> Unit) {
    val spent = formatRupees(state.totals.spentPaise)
    Column(
        Modifier
            .padding(start = 12.dp, end = 12.dp, top = 10.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClickLabel = "Show the payments", onClick = onOpen)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "Spent in ${state.month.monthName()}".uppercase(),
                style = textStyle(11.0, FontWeight.SemiBold, tracking = 1.4),
                color = Lekhya.Text4,
            )
            Icon(LekhyaIcons.ChevronRight, null, Modifier.size(16.dp), tint = Lekhya.Chevron)
        }
        Text(
            buildAnnotatedString {
                append(spent.dropLast(3))
                // In em, so the paise shrink with the amount.
                withStyle(SpanStyle(fontSize = 0.48.em, color = Lekhya.Text4, letterSpacing = (-0.5 / 24).em)) { append(spent.takeLast(3)) }
            },
            style = moneyStyle(50.0, 56.0, -2.0),
            color = Lekhya.Text,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 30.sp, maxFontSize = 50.sp, stepSize = 2.sp),
        )
        deltaLine(state, scanning)?.let { Text(it, style = textStyle(13.0), color = Lekhya.Text3) }
    }
}

/**
 * How the month compares with the one before: "₹2,340 under September, 9 days in", "₹1,200 over August". With no
 * payments yet it says why, even in the first month Lekhya has.
 */
private fun deltaLine(state: MonthState, scanning: Boolean, today: LocalDate = LocalDate.now()): String? {
    val current = state.month == YearMonth.from(today)
    if (state.payments.isEmpty()) {
        return when {
            scanning -> "Your payments appear here as Lekhya reads your messages."
            current -> "No payments read this month yet"
            else -> "No payments read for this month"
        }
    }
    val before = state.previousSpentPaise ?: return null
    val previous = state.month.minusMonths(1).monthName()
    if (before == 0L) return null
    val diff = state.totals.spentPaise - before
    return when {
        current && diff < 0 -> "${formatWholeRupees(-diff)} under $previous, ${plural(today.dayOfMonth, "day")} in"
        current -> "${formatWholeRupees(diff)} over $previous already"
        diff < 0 -> "${formatWholeRupees(-diff)} under $previous"
        diff > 0 -> "${formatWholeRupees(diff)} over $previous"
        else -> "Same as $previous"
    }
}

@Composable
private fun InAndNet(state: MonthState, onMoneyIn: () -> Unit, onNet: () -> Unit) {
    val net = state.totals.receivedPaise - state.totals.spentPaise
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SmallTotal("Money in", formatRupees(state.totals.receivedPaise), Lekhya.MoneyIn, onMoneyIn, Modifier.weight(1f))
        SmallTotal("Net", (if (net >= 0) "+" else "−") + formatRupees(abs(net)), Lekhya.Text, onNet, Modifier.weight(1f))
    }
}

/** A total in a panel, which opens the payments it adds up. */
@Composable
private fun SmallTotal(label: String, amount: String, amountColor: Color, onOpen: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Lekhya.Panel)
            .clickable(role = Role.Button, onClickLabel = "Show the payments", onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = textStyle(12.0), color = Lekhya.Text3)
            Icon(LekhyaIcons.ChevronRight, null, Modifier.size(16.dp), tint = Lekhya.Chevron)
        }
        Text(amount, style = moneyStyle(20.0, 26.0), color = amountColor, maxLines = 1)
    }
}

/** One week's money out and in. [future] weeks of the current month have nothing yet. */
private data class WeekFlow(val week: Int, val label: String, val outPaise: Long, val inPaise: Long, val future: Boolean)

private fun weeks(state: MonthState, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): List<WeekFlow> {
    val month = state.month
    val count = (month.lengthOfMonth() + 6) / 7
    val byWeek = state.payments.groupBy { TxnFilter.weekOf(it.txn.date, zone) }
    return (0 until count).map { w ->
        val inWeek = byWeek[w].orEmpty()
        WeekFlow(
            week = w,
            label = TxnFilter.weekLabel(month, w),
            outPaise = inWeek.filter { it.txn.type == "DEBIT" }.sumOf { it.countedPaise },
            inPaise = inWeek.filter { it.txn.type == "CREDIT" }.sumOf { it.countedPaise },
            future = month == YearMonth.from(today) && w * 7 + 1 > today.dayOfMonth,
        )
    }
}

/**
 * The amount a full-height bar stands for. Bars are linear, but one week far above the usual (rent, salary) would
 * flatten every other week. So the scale stops a little above the biggest ordinary week, and a bigger one is drawn
 * full height with a break and its amount.
 */
internal fun chartScale(amounts: List<Long>): Long {
    val nonZero = amounts.filter { it > 0 }.sorted()
    if (nonZero.isEmpty()) return 1
    val median = nonZero[nonZero.size / 2]
    val ordinary = nonZero.last { it <= OUTLIER_TIMES_MEDIAN * median }
    return if (ordinary == nonZero.last()) ordinary else ordinary * 5 / 4
}

private const val OUTLIER_TIMES_MEDIAN = 3

/** How tall the tallest bar is, and the room a broken bar's amount takes above it. */
private val BarMax = 100.dp
private val BarLabel = 15.dp

@Composable
private fun CashFlowCard(state: MonthState, onWeek: (Int) -> Unit) {
    val weeks = weeks(state)
    val scale = chartScale(weeks.flatMap { listOf(it.outPaise, it.inPaise) })
    val labelLines = weeks.maxOf { w -> listOf(w.outPaise, w.inPaise).count { it > scale } }
    Column(
        Modifier
            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Lekhya.Panel)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Cash flow", style = textStyle(15.0, FontWeight.SemiBold), color = Lekhya.Text)
                Text("Tap a week to see its payments", style = textStyle(12.0), color = Lekhya.Text4)
            }
            Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LegendKey("Out", Lekhya.Text3)
                LegendKey("In", Lekhya.MoneyIn)
            }
        }
        Row(
            Modifier.padding(top = 12.dp).height(BarMax + BarLabel * labelLines),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            weeks.forEach { w ->
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !w.future, role = Role.Button) { onWeek(w.week) }
                        .clearAndSetSemantics {
                            contentDescription = "${w.label}: ${formatRupees(w.outPaise)} out, ${formatRupees(w.inPaise)} in"
                        },
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (w.outPaise > scale) BrokenBarAmount(w.outPaise, Lekhya.Text2)
                    if (w.inPaise > scale) BrokenBarAmount(w.inPaise, Lekhya.MoneyIn)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                        WeekBar(w.outPaise, scale, Lekhya.Text3)
                        WeekBar(w.inPaise, scale, Lekhya.MoneyIn)
                    }
                }
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            weeks.forEach { w ->
                Text(
                    w.label,
                    Modifier.weight(1f),
                    style = textStyle(11.0).copy(fontFeatureSettings = "tnum"),
                    color = Lekhya.Text4,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** One colour key of the chart: a small swatch and what it stands for. */
@Composable
private fun LegendKey(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, style = textStyle(12.0), color = Lekhya.Text3)
    }
}

/**
 * A week's bar, linear up to [scale]. Above it the bar stops at full height with a break near its top. An empty or
 * future week is a short neutral stub, so it never reads as a small amount.
 */
@Composable
private fun WeekBar(paise: Long, scale: Long, color: Color) {
    val shape = RoundedCornerShape(5.dp)
    when {
        paise <= 0 -> Box(Modifier.width(14.dp).height(2.dp).background(Lekhya.OutlineStrong, shape))
        paise > scale -> Box(Modifier.width(14.dp).height(BarMax).background(color, shape)) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = 12.dp).fillMaxWidth().height(2.dp).background(Lekhya.Panel))
        }
        else -> Box(Modifier.width(14.dp).height((BarMax * (paise.toFloat() / scale)).coerceAtLeast(4.dp)).background(color, shape))
    }
}

/** The amount over a broken bar, since its height no longer shows it. */
@Composable
private fun BrokenBarAmount(paise: Long, color: Color) {
    Text(
        formatShortRupees(paise),
        Modifier.height(BarLabel),
        style = moneyStyle(11.0, 15.0),
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun SpendingByCategory(rows: List<CategorySpend>, spentPaise: Long, onCategories: (Set<Long>) -> Unit) {
    val sorted = rows.sortedByDescending { it.paise }
    // The rest gather in one row, so the rows always add up to Spent. One left over shows as itself.
    val top = if (sorted.size <= SHOWN_CATEGORIES + 1) sorted else sorted.take(SHOWN_CATEGORIES)
    val rest = sorted.drop(top.size)
    fun idOf(row: CategorySpend) = row.category?.id ?: CategoryFilter.UNCATEGORIZED
    val onCategory = { id: Long -> onCategories(setOf(id)) }
    // The categories opened into their subcategories, by id.
    var open by rememberSaveable { mutableStateOf(listOf<Long>()) }
    HomeCard {
        CardHeader("Spending by category", if (rows.size == 1) "1 category" else "${rows.size} categories")
        top.forEach { row ->
            val category = row.category
            val id = idOf(row)
            val opened = id in open
            BreakdownRow(
                glyph = { CategoryGlyph(category, 19.dp) },
                name = category?.shortName ?: "Uncategorized",
                paise = row.paise,
                share = shareOf(row.paise, spentPaise),
                percent = percentOf(row.paise, spentPaise),
                // A category with subcategories opens into them; one without shows its payments.
                trailing = if (row.children.isEmpty()) LekhyaIcons.ChevronRight else if (opened) LekhyaIcons.KeyboardArrowUp else LekhyaIcons.KeyboardArrowDown,
                trailingLabel = if (row.children.isEmpty()) null else if (opened) "Hide subcategories" else "Show subcategories",
                onClick = { if (row.children.isEmpty()) onCategory(id) else open = if (opened) open - id else open + id },
            )
            if (opened) {
                row.children.forEach { child ->
                    val sub = child.category
                    BreakdownRow(
                        glyph = { CategoryGlyph(sub, 16.dp) },
                        name = if (child.direct) "Not in a subcategory" else sub?.shortName.orEmpty(),
                        paise = child.paise,
                        share = shareOf(child.paise, row.paise),
                        percent = percentOf(child.paise, row.paise),
                        indent = true,
                        // The list a category opens holds its subcategories too, so the payments in none of them
                        // have no list of their own: "All … payments" below shows them with the rest.
                        onClick = if (child.direct) null else sub?.let { { onCategory(it.id) } },
                    )
                }
                AllPaymentsLink("All ${category?.shortName} payments", onClick = { onCategory(id) })
            }
        }
        if (rest.isNotEmpty()) {
            val restPaise = rest.sumOf { it.paise }
            BreakdownRow(
                glyph = { Icon(LekhyaIcons.Category, null, Modifier.size(19.dp), tint = Lekhya.Text3) },
                name = "${rest.size} more categories",
                caption = rest.joinToString(", ") { it.category?.shortName ?: "Uncategorized" },
                paise = restPaise,
                share = shareOf(restPaise, spentPaise),
                percent = percentOf(restPaise, spentPaise),
                onClick = { onCategories(rest.map(::idOf).toSet()) },
            )
        }
    }
}

/** How many categories Home lists before it gathers the rest in one row. */
private const val SHOWN_CATEGORIES = 6

/** Spending per account this month, the most spent first, with the account's money in beside it when any. */
@Composable
private fun SpendingByAccount(rows: List<AccountSpend>, spentPaise: Long, onAccount: (String) -> Unit, onManage: () -> Unit) {
    HomeCard {
        // The Names button's 48dp touch area sets this header's height.
        Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Spending by account", Modifier.weight(1f), style = textStyle(15.0, FontWeight.SemiBold), color = Lekhya.Text)
            PillButton("Names", onClick = onManage, style = PillStyle.OUTLINED, icon = LekhyaIcons.Edit)
        }
        rows.forEach { row ->
            val bank = row.account?.listedBank
            BreakdownRow(
                glyph = {
                    if (bank != null) BankMark(bank, size = 19.dp) else Icon(LekhyaIcons.CreditCard, null, Modifier.size(19.dp), tint = Lekhya.Text3)
                },
                name = row.label,
                caption = listOfNotNull(
                    row.name?.let { row.account?.label },
                    row.receivedPaise.takeIf { it > 0 }?.let { "${formatWholeRupees(it)} in" },
                ).joinToString(" · ").ifEmpty { null },
                paise = row.spentPaise,
                share = shareOf(row.spentPaise, spentPaise),
                percent = percentOf(row.spentPaise, spentPaise),
                onClick = { onAccount(row.account?.text ?: TxnFilter.UNKNOWN_ACCOUNT) },
            )
        }
    }
}

/** What the recurring payments cost a month, and the next few due. */
@Composable
private fun RecurringCard(overview: RecurringOverview, onOpen: () -> Unit) {
    HomeCard(Modifier.clickable(onClick = onOpen)) {
        Row(Modifier.padding(start = 8.dp, end = 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Recurring", style = textStyle(15.0, FontWeight.SemiBold), color = Lekhya.Text)
                Text(
                    "${formatWholeRupees(overview.monthlyPaise)} a month · ${plural(overview.active.size, "payment")}",
                    style = textStyle(12.0),
                    color = Lekhya.Text4,
                )
            }
            Icon(LekhyaIcons.ChevronRight, "See all recurring payments", Modifier.size(18.dp), tint = Lekhya.Chevron)
        }
        overview.active.filter { it.nextDate != null }.take(3).forEach { series ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(38.dp).border(1.dp, Lekhya.Outline, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    CategoryGlyph(series.category?.category, 19.dp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(series.name, style = textStyle(14.0, FontWeight.Medium), color = Lekhya.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Due ${formatDueDate(series.nextDate!!)}", style = textStyle(12.0), color = Lekhya.Text4)
                }
                Text(formatWholeRupees(series.amountPaise), style = moneyStyle(14.0, 18.0), color = Lekhya.Text)
            }
        }
    }
}

/** A card on Home: a panel with rounded corners. */
@Composable
private fun HomeCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        Modifier
            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Lekhya.Panel)
            .then(modifier)
            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
    ) { content() }
}

@Composable
private fun CardHeader(title: String, detail: String) {
    Row(Modifier.padding(start = 8.dp, end = 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = textStyle(15.0, FontWeight.SemiBold), color = Lekhya.Text)
        Text(detail, style = textStyle(12.0), color = Lekhya.Text4)
    }
}

/**
 * One row of a breakdown: a glyph, the name (with a [caption] under it), the amount, and a neutral bar of [share] of
 * the whole with the same share as [percent] beside it. An [indent]ed row is a subcategory under its parent. A row
 * with no [onClick] opens nothing and shows no chevron.
 */
@Composable
private fun BreakdownRow(
    glyph: @Composable () -> Unit,
    name: String,
    paise: Long,
    share: Float,
    percent: String,
    onClick: (() -> Unit)?,
    caption: String? = null,
    trailing: ImageVector = LekhyaIcons.ChevronRight,
    trailingLabel: String? = null,
    indent: Boolean = false,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = if (indent) 24.dp else 0.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val tile = if (indent) 32.dp else 38.dp
        Box(Modifier.size(tile).border(1.dp, Lekhya.Outline, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { glyph() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        name,
                        style = textStyle(if (indent) 13.0 else 14.0, FontWeight.Medium),
                        color = Lekhya.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    caption?.let { Text(it, style = textStyle(11.5), color = Lekhya.Text4, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                Text(formatWholeRupees(paise), style = moneyStyle(if (indent) 13.0 else 14.0, 18.0), color = Lekhya.Text)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f).height(4.dp).background(Lekhya.Border, RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(4.dp).background(Lekhya.Text3, RoundedCornerShape(2.dp)))
                }
                Text(percent, Modifier.width(30.dp), style = textStyle(11.0), color = Lekhya.Text4, textAlign = TextAlign.End)
            }
        }
        if (onClick != null) Icon(trailing, trailingLabel, Modifier.size(18.dp), tint = Lekhya.Chevron) else Spacer(Modifier.width(18.dp))
    }
}

/** A quiet link at the end of an opened category: all its payments, subcategories included. */
@Composable
private fun AllPaymentsLink(label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, Modifier.weight(1f), style = textStyle(13.0, FontWeight.Medium), color = Lekhya.Accent)
        Icon(LekhyaIcons.ChevronRight, null, Modifier.size(16.dp), tint = Lekhya.Accent)
    }
}

/** [part] as a share of [whole], for a bar; nothing when there is no whole. */
private fun shareOf(part: Long, whole: Long): Float = if (whole > 0) part.toFloat() / whole else 0f

/** [part] as a whole percent of [whole]: "12%"; empty when there is no whole. */
private fun percentOf(part: Long, whole: Long): String = if (whole > 0) "${Math.round(part * 100.0 / whole)}%" else ""

/**
 * One banner at most, the most pressing first: the inbox scan's progress or failure, then the live capture warning,
 * then the one-time notification offer. So there is never more than one lavender action above the month.
 */
@Composable
private fun HomeBanners(
    scanState: ScanState,
    onRetryScan: () -> Unit,
    liveCaptureOff: Boolean,
    notifications: NotificationState,
    onAllowLiveCapture: () -> Unit,
    onTurnOnNotifications: () -> Unit,
    onNotNowNotifications: () -> Unit,
) {
    Box(Modifier.padding(horizontal = 16.dp)) {
        when {
            scanState.busy -> Panel(Modifier.padding(top = 12.dp), radius = 16.dp, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                Text(
                    if (scanState == ScanState.Running) "Reading your bank messages…" else "Updating your payments…",
                    style = textStyle(12.5, lineHeight = 17.0),
                    color = Lekhya.Text3,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = Lekhya.Accent, trackColor = Lekhya.Border)
            }
            scanState is ScanState.Failed -> BannerWithAction(scanState.message, Lekhya.Error) {
                PillButton("Try again", onRetryScan, style = PillStyle.RAISED)
            }
            liveCaptureOff -> BannerWithAction("Allow SMS access so new payments are added as they arrive.", Lekhya.Text3) {
                PillButton("Allow", onAllowLiveCapture, style = PillStyle.ACCENT)
            }
            notifications.offer -> NotificationOffer(onTurnOn = onTurnOnNotifications, onNotNow = onNotNowNotifications)
        }
    }
}

/** A banner: a sentence and the one button that acts on it. */
@Composable
private fun BannerWithAction(text: String, color: Color, action: @Composable () -> Unit) {
    // The button reserves a 48dp touch area, so the panel needs less padding of its own.
    Panel(Modifier.padding(top = 12.dp), radius = 16.dp, padding = PaddingValues(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text, Modifier.weight(1f).padding(vertical = 8.dp), style = textStyle(12.5, lineHeight = 17.0), color = color)
            action()
        }
    }
}

/** What a finished scan or re-parse found, in a sentence for the snackbar; null when nothing has finished. */
private fun scanResult(scanState: ScanState): String? = when (scanState) {
    is ScanState.Done -> with(scanState.summary) {
        if (stored == 0) "No new payments in your messages." else "Found ${plural(stored, "new payment")} in your messages."
    }
    is ScanState.Reparsed -> with(scanState.summary) {
        val updated = removed + added + changed
        if (updated == 0) "Payments checked again. Nothing changed." else "Payments checked again. ${plural(updated, "payment")} updated."
    }
    else -> null
}

/** The inbox scan's progress or result in full, on Diagnostics. */
@Composable
fun ScanBanner(scanState: ScanState) {
    scanDetail(scanState)?.let { (text, busy) ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(text, style = textStyle(12.5, lineHeight = 17.0), color = if (scanState is ScanState.Failed) Lekhya.Error else Lekhya.Text3)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp), color = Lekhya.Accent, trackColor = Lekhya.Border)
        }
    }
}

/** What the Diagnostics scan banner says, and whether it is still working; null when there is nothing to say. */
private fun scanDetail(scanState: ScanState): Pair<String, Boolean>? = when (scanState) {
    ScanState.Idle -> null
    ScanState.Running -> "Scanning all SMS in the inbox…" to true
    ScanState.Reparsing -> "Re-parsing stored messages…" to true
    is ScanState.Done -> with(scanState.summary) {
        "Scan done: $stored new, $duplicates duplicates, $rejected rejected, $alreadyStored already stored."
    } to false
    is ScanState.Reparsed -> with(scanState.summary) {
        "Re-parsed $messages messages: $removed no longer counted, $added newly counted, $changed changed." +
            (if (rulesMoved > 0) " $rulesMoved category rules moved to their payee's new key." else "") +
            (if (rulesUnclear > 0) " $rulesUnclear category rules no longer match a single payee and were left as they were." else "")
    } to false
    is ScanState.Failed -> "Failed: ${scanState.detail ?: scanState.message}" to false
}

/** The bottom bar: Home and Transactions in a floating pill on a solid footer. */
@Composable
fun MainTabs(current: Screen, onSelect: (Screen) -> Unit) {
    val tick = rememberTapTick()
    Column(Modifier.fillMaxWidth().background(Lekhya.Page)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Lekhya.Raised))
        Box(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).height(76.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(28.dp))
                    .background(Lekhya.Raised)
                    .border(1.dp, Lekhya.Raised2, RoundedCornerShape(28.dp))
                    .padding(5.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                listOf(
                    Triple(Screen.Home, "Home", LekhyaIcons.Home),
                    Triple(Screen.Transactions, "Transactions", LekhyaIcons.ReceiptLong),
                ).forEach { (screen, label, icon) ->
                    val on = current == screen
                    val background = animateColorAsState(if (on) Lekhya.Accent else Color.Transparent, label = "Navigation pill").value
                    val foreground = animateColorAsState(if (on) Lekhya.OnAccent else Lekhya.Text3, label = "Navigation text").value
                    Row(
                        Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(background)
                            .clickable(role = Role.Tab) {
                                if (!on) {
                                    tick()
                                    onSelect(screen)
                                }
                            }
                            .semantics { selected = on }
                            .padding(start = 14.dp, end = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(icon, null, Modifier.size(20.dp), tint = foreground)
                        Text(label, style = textStyle(14.0, FontWeight.SemiBold), color = foreground)
                    }
                }
            }
        }
    }
}
