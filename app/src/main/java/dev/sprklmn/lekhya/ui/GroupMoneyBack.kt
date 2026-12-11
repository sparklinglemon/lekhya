package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.GroupDetail
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RefundLedger
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.SettleKind
import dev.sprklmn.lekhya.data.TextLimits
import dev.sprklmn.lekhya.data.formatRupees
import dev.sprklmn.lekhya.data.parseRupees
import dev.sprklmn.lekhya.data.plainRupees
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** What a group's page asks of the app besides the payment changes. Each call returns once the database has the change. */
class GroupActions(
    val rename: suspend (Long, String) -> Boolean,
    /** Deletes the group with its money back and the money added by hand; returns what puts it back. */
    val delete: suspend (Long) -> Repository.GroupDeleted?,
    /** Sets what the others owe the user in a refund group (0 for none). */
    val setOwed: suspend (Long, Long) -> Repository.OwedUndo?,
    val undoOwed: suspend (Repository.OwedUndo) -> Unit,
    /** Refund group, amount and note of money paid back with no SMS. */
    val addByHand: suspend (Long, Long, String?) -> Repository.SettleUndo?,
    /** Settles a refund group: gives up what is pending, so it becomes the user's cost. */
    val settle: suspend (Long) -> Repository.SettleUndo?,
    val deleteSettlement: suspend (Long) -> Repository.SettleUndo?,
    val undoSettlement: suspend (Repository.SettleUndo) -> Unit,
)

/** Shows [message] in place of any earlier one, with Undo; true when the user taps it. */
suspend fun SnackbarHostState.tellUndo(message: String): Boolean {
    currentSnackbarData?.dismiss()
    return showSnackbar(message, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed
}

/** Offers Undo once for a group the user just deleted, on whichever screen they went back to. */
@Composable
fun DeletedGroupSnackbar(deleted: Repository.GroupDeleted?, snackbar: SnackbarHostState, onUndo: (Repository.GroupDeleted) -> Unit, onShown: () -> Unit) {
    LaunchedEffect(deleted) {
        deleted ?: return@LaunchedEffect
        // Cleared only once shown: clearing it first would change this effect's key and cancel the snackbar.
        try {
            if (snackbar.tellUndo("Deleted “${deleted.group.name}”")) onUndo(deleted)
        } finally {
            onShown()
        }
    }
}

/**
 * **Add by hand**: money paid back with no SMS to add (cash, say). The amount starts at what is pending ([startPaise]),
 * with a note. It counts as money back, and never touches Received.
 */
@Composable
fun AddByHandDialog(startPaise: Long, onSave: (Long, String?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(startPaise.takeIf { it > 0 }?.let(::plainRupees).orEmpty()) }
    var note by rememberSaveable { mutableStateOf("") }
    val amount = parseRupees(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add by hand") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LimitedTextField(
                    value = text,
                    onValueChange = { text = it },
                    max = TextLimits.AMOUNT,
                    label = { Text("Amount") },
                    prefix = { Text("₹") },
                    singleLine = true,
                    isError = amount == null || amount <= 0,
                    supportingText = { Text("Paid in cash or another way. Spent and Received don't change.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                LimitedTextField(
                    value = note,
                    onValueChange = { note = it },
                    max = TextLimits.TEXT,
                    counterFrom = TextLimits.TEXT - 20,
                    label = { Text("Note (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { amount?.let { onSave(it, note.takeIf { n -> n.isNotBlank() }) } },
                enabled = amount != null && amount > 0 && fits(note, TextLimits.TEXT),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * **Add credit** from [group]'s page: credits in no refund group yet and not linked to one the old way, nearest the group's
 * dates first, searched by payee, description or amount. Tapping one adds all of it; there is no amount to type, and it
 * counts as money back by itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickCreditSheet(group: GroupDetail, payments: List<Payment>?, onPick: (Payment) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val candidates = remember(payments, group.summary.first, group.summary.last) {
        PaymentSearch.nearest(payments.orEmpty().filter { it.addableToRefundGroup }, group.summary.first, group.summary.last)
    }
    val shown = remember(candidates, query) { candidates.filter { PaymentSearch.matches(it, query) } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            Text(
                "Add credit to ${group.group.name}",
                Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LimitedTextField(
                value = query,
                onValueChange = { query = it },
                max = TextLimits.SEARCH,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text("Payee or amount") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            LazyColumn(Modifier.weight(1f)) {
                when {
                    payments == null -> item { Text("Reading payments…", Modifier.padding(24.dp), style = MaterialTheme.typography.bodyMedium) }
                    shown.isEmpty() -> item {
                        Text(
                            if (query.isNotBlank()) "No credit matches “${query.trim()}”." else "No credit is left to add. Money with no SMS can be added by hand.",
                            Modifier.padding(24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                items(shown, key = { it.txn.id }) { payment ->
                    TransactionRow(
                        payment.txn,
                        onClick = { onPick(payment) },
                        counted = payment.countedPaise > 0,
                        note = payment.moneyBackNote(),
                        category = payment.category?.category,
                        description = payment.description,
                        bank = payment.payingBank,
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp)) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    }
}

/** A credit that can join a refund group: it is in none, and no version 10 link already counts it in one. */
val Payment.addableToRefundGroup: Boolean
    get() = txn.type == "CREDIT" && refundGroup == null && moneyBack.none { it.repayment } && linkablePaise > 0

/**
 * What deleting a group does to the money: "It has ₹10,200.00 of money back linked. Deleting it puts ₹15,000.00 back
 * into Spent (September 2026) and ₹10,200.00 back into Received (September and October 2026)." Its payments stay.
 */
fun deleteGroupMessage(detail: GroupDetail, zone: ZoneId = ZoneId.systemDefault()): String {
    val stay = if (detail.summary.payments == 0) "The group is empty." else "Its ${plural(detail.summary.payments, "payment")} stay as they are; they just leave the group."
    val money = detail.summary.money ?: return stay
    fun months(dates: List<Long>) = dates.map { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) }.distinct().sorted().joinToString(", ") { it.label() }
    val links = money.links.filter { it.live && it.paise > 0 }
    val repaid = links.filter { it.repayment }
    val returned = links.filter { it.returned }
    // What the group takes off its payments, and version 7's money returned from payments, count in Spent again.
    val spentBack = money.cuts.values.sum() + returned.sumOf { it.paise }
    val credits = detail.payments.filter { it.txn.type == "CREDIT" && it.sharedOutPaise > 0 }
    val receivedBack = repaid.sumOf { it.paise } + credits.sumOf { it.sharedOutPaise }
    val parts = listOfNotNull(
        spentBack.takeIf { it > 0 }?.let {
            val dates = detail.payments.filter { p -> p.sharedOutPaise > 0 }.map { p -> p.txn.date } + returned.mapNotNull { r -> r.other?.date }
            "${formatRupees(it)} back into Spent (${months(dates)})"
        },
        receivedBack.takeIf { it > 0 }?.let { "${formatRupees(it)} back into Received (${months(repaid.mapNotNull { r -> r.other?.date } + credits.map { c -> c.txn.date })})" },
    )
    val linked = if (receivedBack > 0) "It has ${formatRupees(receivedBack)} of money back. " else ""
    val effect = if (parts.isEmpty()) "" else "Deleting it puts ${parts.joinToString(" and ")}. "
    val byHand = money.entries.count { it.kind != SettleKind.FORGET.name }
    val settled = if (byHand > 0) "Its ${plural(byHand, "amount")} added by hand go too. " else ""
    return "$linked$effect$settled$stay"
}

/** "Paid ₹3,000.00 · costs you ₹1,000.00 · received ₹2,000.00 · Active · ₹1,000.00 pending", or "… · Settled". */
fun refundSummaryLine(ledger: RefundLedger): String = listOf(
    "paid ${formatRupees(ledger.paidPaise)}",
    "costs you ${formatRupees(ledger.yourCostPaise)}",
    "received ${formatRupees(ledger.backPaise)}",
    ledger.statusLabel(),
).joinToString(" · ").replaceFirstChar { it.uppercase() }
