package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.RecurringMode
import dev.sprklmn.lekhya.data.RecurringOverview
import dev.sprklmn.lekhya.data.RecurringSeries
import dev.sprklmn.lekhya.data.RecurringSource
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.formatRupees
import kotlinx.coroutines.launch

/**
 * Every recurring payment: what the active ones cost a month, each with how often it comes and when it is next due; the
 * ones that seem to have ended; and the payees the user said do not recur, which can be handed back to Lekhya. Tap a
 * payment to see its history and change the recurring setting for its payee.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurringScreen(
    overview: RecurringOverview,
    onSetRecurring: suspend (payeeKey: String, RecurringMode?) -> Repository.RecurringUndo,
    onUndo: suspend (Repository.RecurringUndo) -> Unit,
    onBack: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    fun set(payeeKey: String, name: String, mode: RecurringMode?) {
        scope.launch {
            val undo = onSetRecurring(payeeKey, mode)
            val message = when (mode) {
                RecurringMode.NOT_RECURRING -> "$name is not recurring"
                RecurringMode.RECURRING -> "$name is recurring"
                null -> "Lekhya decides for $name again"
            }
            if (snackbar.tellUndo(message)) onUndo(undo)
        }
    }

    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        topBar = { LekhyaTopBar("Recurring payments", onBack = onBack) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                    HeroAmount(
                        "Every month",
                        formatRupees(overview.monthlyPaise),
                        "${plural(overview.active.size, "recurring payment")} · about ${formatWholeRupees(overview.monthlyPaise * 12)} a year",
                    )
                }
            }
            if (overview.active.isEmpty() && overview.ended.isEmpty()) {
                item { EmptyNote("No recurring payments found yet. Lekhya looks for AutoPay debits and payments of about the same amount at regular gaps.") }
            }
            if (overview.active.isNotEmpty()) {
                item(key = "active") { SeriesSection("Active", overview.active, onOpen = { opened = it }) }
            }
            if (overview.ended.isNotEmpty()) {
                item(key = "ended") { SeriesSection("Seems to have ended", overview.ended, onOpen = { opened = it }, faded = true) }
            }
            if (overview.notRecurring.isNotEmpty()) {
                item(key = "not-recurring") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("Not recurring")
                        Panel {
                            overview.notRecurring.forEachIndexed { i, payee ->
                                if (i > 0) PanelDivider()
                                PanelRow(payee.name, caption = "You said these payments do not recur") {
                                    PillButton("Let Lekhya decide", onClick = { set(payee.payeeKey, payee.name, null) }, style = PillStyle.OUTLINED)
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    "To mark a payment as recurring, open it and turn on Recurring. Every payment to that payee counts.",
                    Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    style = textStyle(12.5, lineHeight = 17.0),
                    color = Lekhya.Text4,
                )
            }
        }
    }

    (overview.active + overview.ended).firstOrNull { it.id == opened }?.let { series ->
        SeriesSheet(
            series = series,
            onNotRecurring = {
                opened = null
                set(series.payeeKey, series.name, RecurringMode.NOT_RECURRING)
            },
            onLetLekhyaDecide = {
                opened = null
                set(series.payeeKey, series.name, null)
            },
            onDismiss = { opened = null },
        )
    }
}

@Composable
private fun SeriesSection(title: String, series: List<RecurringSeries>, onOpen: (String) -> Unit, faded: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title)
        Panel(Modifier.alpha(if (faded) 0.7f else 1f)) {
            series.forEachIndexed { i, s ->
                if (i > 0) PanelDivider()
                PanelRow(
                    s.name,
                    caption = seriesCaption(s),
                    leading = { CategoryTile(s.category?.category) },
                    onClick = { onOpen(s.id) },
                ) {
                    Text(formatWholeRupees(s.amountPaise), style = moneyStyle(14.0, 18.0), color = Lekhya.Text)
                }
            }
        }
    }
}

/** "Monthly · due in 3 days", "Yearly · last paid 4 Mar 2026", "AutoPay · how often is not known yet". */
private fun seriesCaption(series: RecurringSeries): String = listOfNotNull(
    series.cadence?.label ?: "AutoPay",
    when {
        !series.active -> "last paid ${formatDay(series.last.txn.date)}"
        series.nextDate != null -> "due ${formatDueDate(series.nextDate)}"
        else -> "how often is not known yet"
    },
).joinToString(" · ")

/** Why Lekhya takes [series] as recurring. */
private fun sourceText(series: RecurringSeries): String = when (series.source) {
    RecurringSource.USER -> "You marked payments to this payee as recurring."
    RecurringSource.MANDATE -> "A bank message says an AutoPay, NACH or standing instruction made this payment."
    RecurringSource.PATTERN -> "Lekhya found ${series.payments.size} payments of about the same amount at regular gaps."
}

/** One recurring payment: what it costs, why it counts as recurring, and every payment in it, newest first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeriesSheet(series: RecurringSeries, onNotRecurring: () -> Unit, onLetLekhyaDecide: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Lekhya.Panel) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(series.name, style = textStyle(18.0, FontWeight.SemiBold), color = Lekhya.Text)
                Text(seriesCaption(series), style = textStyle(12.5), color = Lekhya.Text4)
            }
            HeroAmount(
                "Last paid",
                formatRupees(series.amountPaise),
                series.cadence?.let { "${formatRupees(series.monthlyPaise)} a month" },
            )
            Text(sourceText(series), Modifier.padding(horizontal = 4.dp), style = textStyle(13.0, lineHeight = 18.0), color = Lekhya.Text3)
            Panel(radius = 16.dp) {
                series.payments.asReversed().forEachIndexed { i, payment ->
                    if (i > 0) PanelDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(formatCardDate(payment.txn.date), Modifier.weight(1f), style = textStyle(13.0), color = Lekhya.Text3)
                        Text(formatRupees(payment.txn.amountPaise), style = moneyStyle(13.0, 18.0), color = Lekhya.Text)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("These settings apply to all payments to this payee.", style = textStyle(12.5), color = Lekhya.Text3)
                if (series.source == RecurringSource.USER) {
                    PillButton("Let Lekhya decide", onClick = onLetLekhyaDecide, style = PillStyle.OUTLINED, height = 48.dp, modifier = Modifier.fillMaxWidth())
                }
                PillButton("Mark payee as not recurring", onClick = onNotRecurring, style = PillStyle.OUTLINED, height = 48.dp, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
