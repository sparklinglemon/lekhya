package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.GroupDetail
import dev.sprklmn.lekhya.data.GroupKind
import dev.sprklmn.lekhya.data.GroupSummary
import dev.sprklmn.lekhya.data.MoneyBack
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RefundLedger
import dev.sprklmn.lekhya.data.Repository.GroupTarget
import dev.sprklmn.lekhya.data.SettleEntity
import dev.sprklmn.lekhya.data.SettleKind
import dev.sprklmn.lekhya.data.formatRupees
import kotlinx.coroutines.launch

/** One step of a refund group's chain: a payment out, money linked in, or money added by hand (or forgotten). */
private sealed interface Step {
    val date: Long
    val key: String

    data class Out(val payment: Payment) : Step {
        override val date get() = payment.txn.date
        override val key get() = "out-${payment.txn.id}"
    }

    data class In(val back: MoneyBack) : Step {
        override val date get() = back.other?.date ?: back.link.createdAt
        override val key get() = "link-${back.link.id}"
    }

    data class ByHand(val entry: SettleEntity) : Step {
        override val date get() = entry.date
        override val key get() = "hand-${entry.id}"
    }
}

/**
 * A refund group as one chain, oldest first: the payments the user made for it (out) and the money that came back
 * (credits added to it, older links, and money added by hand), with what it all comes to: paid, what it costs the user,
 * received, and its status (Active with what is pending, Settled, or Surplus). **Add expense** picks payments already
 * made, whole; **Add credit** picks a credit, which counts as money back by itself (only what is needed counts; the rest
 * stays in Received); **Add by hand** records money with no SMS. **Others owe me** is the one amount the user is to
 * receive. **Settle** gives up what is pending.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefundGroupScreen(
    detail: GroupDetail,
    /** Every payment, for the pickers; null until read. Only read while a picker shows. */
    allPayments: @Composable () -> List<Payment>?,
    actions: PaymentActions,
    groupActions: GroupActions,
    categories: List<CategoryEntity>,
    groups: List<GroupSummary>,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val editor = rememberPaymentEditor(actions, snackbar)
    val group = detail.group
    val ledger = detail.summary.money ?: return
    fun undoable(message: String, undo: suspend () -> Unit) {
        scope.launch { if (snackbar.tellUndo(message)) undo() }
    }
    var selectedHash by rememberSaveable { mutableStateOf<String?>(null) }
    var editingLink by rememberSaveable { mutableStateOf<Long?>(null) }
    var pick by rememberSaveable { mutableStateOf<RefundPick?>(null) }
    val steps = (detail.payments.map { Step.Out(it) } + ledger.links.map { Step.In(it) } + ledger.entries.map { Step.ByHand(it) })
        .sortedWith(compareBy<Step> { it.date }.thenBy { it.key })
    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        topBar = {
            LekhyaTopBar(group.name, onBack = onBack) {
                GroupMenu(onRename = { pick = RefundPick.RENAME }, onDelete = { pick = RefundPick.DELETE })
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SummaryCard(ledger, onSettle = { pick = RefundPick.SETTLE }) }
            item { SectionLabel("Others owe me") }
            item { OwedPanel(ledger, onEdit = { pick = RefundPick.OWED }) }
            item { SectionLabel("Payments") }
            item {
                Panel {
                    if (steps.isEmpty()) {
                        Text(
                            "Nothing here yet. Add the payments you made, then add the credits that come back.",
                            Modifier.padding(16.dp),
                            style = textStyle(13.0),
                            color = Lekhya.Text4,
                        )
                    }
                    steps.forEachIndexed { i, step ->
                        if (i > 0) PanelDivider()
                        when (step) {
                            is Step.Out -> {
                                val payment = step.payment
                                StepLine(
                                    title = payment.payeeName,
                                    detail = listOfNotNull(
                                        formatDay(payment.txn.date),
                                        payment.txn.accountLast4?.let { "••$it" },
                                        payment.refundNote() ?: if (payment.counted) null else "left out of totals",
                                        payment.moneyBackNote(),
                                    ).joinToString(" · "),
                                    amount = signedRupees(payment.txn.amountPaise, payment.txn.type == "CREDIT"),
                                    onClick = { selectedHash = payment.txn.smsHash },
                                )
                            }
                            is Step.In -> StepLine(
                                title = step.back.title(),
                                detail = step.back.detail(),
                                amount = step.back.amountLabel(),
                                onClick = { editingLink = step.back.link.id }.takeIf { step.back.live },
                            )
                            is Step.ByHand -> StepLine(
                                title = step.entry.title(),
                                detail = step.entry.detail(),
                                amount = if (step.entry.kind == SettleKind.FORGET.name) null else "+ ${formatRupees(step.entry.amountPaise)}",
                                action = if (step.entry.kind == SettleKind.FORGET.name) "Undo" else "Delete",
                                onAction = {
                                    scope.launch {
                                        groupActions.deleteSettlement(step.entry.id)?.let { undo -> if (snackbar.tellUndo("Removed")) groupActions.undoSettlement(undo) }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            if (detail.summary.unread > 0) item { UnreadNote(detail.summary.unread) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Add expense", onClick = { pick = RefundPick.EXPENSE }, style = PillStyle.OUTLINED, icon = LekhyaIcons.Add, height = 44.dp, modifier = Modifier.weight(1f))
                    PillButton("Add credit", onClick = { pick = RefundPick.CREDIT }, style = PillStyle.DASHED, icon = LekhyaIcons.Add, height = 44.dp, modifier = Modifier.weight(1f))
                }
            }
            item {
                PillButton("Add money by hand", onClick = { pick = RefundPick.BY_HAND }, style = PillStyle.OUTLINED, icon = LekhyaIcons.Payments, height = 44.dp, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    detail.payments.firstOrNull { selectedHash in it.hashes }?.let { payment ->
        EditablePaymentSheet(
            payment = payment,
            editor = editor,
            actions = actions,
            snackbar = snackbar,
            refreshKey = detail.payments,
            categories = categories,
            groups = groups,
            onDismiss = { selectedHash = null },
            onOpenGroup = { other ->
                selectedHash = null
                onOpen(Screen.of(other))
            },
            pageGroupId = group.id,
        )
    }
    PaymentEditorDialogs(editor)
    ledger.links.firstOrNull { it.link.id == editingLink }?.let { back ->
        if (back.returned) {
            LinkEditDialog(
                back = back,
                mostPaise = back.other?.amountPaise ?: back.link.amountPaise,
                onSave = { amount ->
                    editingLink = null
                    if (amount != back.link.amountPaise) editor.setLinkAmount(back, amount)
                },
                onUnlink = {
                    editingLink = null
                    editor.unlink(back)
                },
                onDismiss = { editingLink = null },
            )
        } else {
            AlertDialog(
                onDismissRequest = { editingLink = null },
                title = { Text("Remove this link?") },
                text = {
                    Text(
                        "An older version of Lekhya linked ${formatRupees(back.link.amountPaise)} of this credit to the group. It still counts, " +
                            "but links like this can't be made any more. Remove it, then add the whole credit to the group instead.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        editingLink = null
                        editor.unlink(back)
                    }) { Text("Remove link") }
                },
                dismissButton = { TextButton(onClick = { editingLink = null }) { Text("Cancel") } },
            )
        }
    }
    val done = { pick = null }
    when (pick) {
        RefundPick.EXPENSE -> AddPaymentsSheet(
            group = detail,
            payments = allPayments(),
            onAdd = { picked ->
                pick = null
                editor.addToGroup(picked, GroupTarget.Existing(group.id), kind = GroupKind.REFUND)
            },
            onDismiss = done,
            title = "Add expenses to ${group.name}",
            offered = { it.txn.type == "DEBIT" && it.counted },
        )
        RefundPick.CREDIT -> PickCreditSheet(
            group = detail,
            payments = allPayments(),
            onPick = { credit ->
                pick = null
                editor.addToGroup(listOf(credit), GroupTarget.Existing(group.id), kind = GroupKind.REFUND)
            },
            onDismiss = done,
        )
        RefundPick.BY_HAND -> AddByHandDialog(
            startPaise = ledger.pendingPaise,
            onSave = { amount, note ->
                pick = null
                scope.launch {
                    val undo = groupActions.addByHand(group.id, amount, note) ?: return@launch
                    if (snackbar.tellUndo("${formatRupees(amount)} added by hand")) groupActions.undoSettlement(undo)
                }
            },
            onDismiss = done,
        )
        RefundPick.OWED -> OwedDialog(
            currentPaise = group.owedPaise,
            paidPaise = ledger.paidPaise,
            onSave = { amount ->
                pick = null
                scope.launch {
                    val undo = groupActions.setOwed(group.id, amount) ?: return@launch
                    undoable(if (amount > 0) "Others owe ${formatRupees(amount)}" else "Nothing owed by others") { groupActions.undoOwed(undo) }
                }
            },
            onDismiss = done,
        )
        RefundPick.SETTLE -> AlertDialog(
            onDismissRequest = done,
            title = { Text("Settle ${formatRupees(ledger.pendingPaise)}?") },
            text = {
                Text(
                    if (ledger.owedPaise > 0) {
                        "What is still pending becomes your cost: Spent goes up in the months of these payments. Money that arrives later takes it back."
                    } else {
                        "Stop waiting for the rest: what is pending stays your cost. Money that arrives later still counts."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pick = null
                    scope.launch {
                        val undo = groupActions.settle(group.id) ?: return@launch
                        if (snackbar.tellUndo("Settled")) groupActions.undoSettlement(undo)
                    }
                }) { Text("Settle") }
            },
            dismissButton = { TextButton(onClick = done) { Text("Cancel") } },
        )
        RefundPick.RENAME -> GroupNameDialog(
            title = "Rename refund group",
            initial = group.name,
            confirm = "Save",
            onConfirm = { name ->
                pick = null
                scope.launch { groupActions.rename(group.id, name) }
            },
            onDismiss = done,
            refund = true,
        )
        RefundPick.DELETE -> DeleteGroupDialog(detail, groupActions, onDone = done)
        null -> Unit
    }
}

private enum class RefundPick { EXPENSE, CREDIT, BY_HAND, OWED, SETTLE, RENAME, DELETE }

/**
 * What the group costs the user, out of what they paid and what the others owe; a bar of the money back against what the
 * others owe, then what came back and the status (Active with what is pending, Settled, Surplus), and Settle while
 * something is pending.
 */
@Composable
private fun SummaryCard(ledger: RefundLedger, onSettle: () -> Unit) {
    Panel(bordered = true, padding = PaddingValues(18.dp)) {
        HeroAmount(
            "Costs you",
            formatRupees(ledger.yourCostPaise),
            "of ${formatRupees(ledger.paidPaise)} paid" + if (ledger.owedPaise > 0) " · others owe ${formatRupees(ledger.owedPaise)}" else "",
        )
        if (ledger.owedPaise > 0) {
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Lekhya.Border)) {
                Box(
                    Modifier
                        .fillMaxWidth(((ledger.backPaise + ledger.forgottenPaise).toFloat() / ledger.owedPaise).coerceIn(0f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Lekhya.Accent),
                )
            }
        }
        Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${formatRupees(ledger.backPaise)} back", Modifier.weight(1f), style = textStyle(12.5), color = Lekhya.Text2)
            Text(ledger.statusLabel(), style = textStyle(12.5, FontWeight.SemiBold), color = Lekhya.Text3)
        }
        if (ledger.owedTooHigh) {
            Text(
                "Others owe more than the payments cost, so it counts as ${formatRupees(ledger.owedPaise)}. Check the amount.",
                Modifier.padding(top = 8.dp),
                style = textStyle(12.0),
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (ledger.surplusPaise > 0) {
            Text(
                "${formatRupees(ledger.surplusPaise)} came beyond what counts; credits' part stays in Received.",
                Modifier.padding(top = 6.dp),
                style = textStyle(12.0),
                color = Lekhya.Text4,
            )
        }
        if (ledger.forgottenPaise > 0) {
            Text("${formatRupees(ledger.forgottenPaise)} settled: your cost now", Modifier.padding(top = 6.dp), style = textStyle(12.0), color = Lekhya.Text4)
        }
        if (ledger.pendingPaise > 0) {
            Text(
                "Settle",
                Modifier.padding(top = 10.dp).clickable(onClick = onSettle),
                style = textStyle(13.0, FontWeight.SemiBold),
                color = Lekhya.Accent,
            )
        }
    }
}

/** What the others owe the user: the amount, or a prompt to add it; Add or Edit changes it. */
@Composable
private fun OwedPanel(ledger: RefundLedger, onEdit: () -> Unit) {
    Panel {
        PanelRow(
            if (ledger.group.owedPaise > 0) "Others owe ${formatRupees(ledger.owedPaise)}" else "Nothing owed by others",
            caption = if (ledger.group.owedPaise > 0) "Costs you ${formatRupees(ledger.yourCostPaise)}" else "Credits you add count against what you paid until it is covered or settled",
            leading = { LineIconTile(LekhyaIcons.Payments) },
        ) { PillButton(if (ledger.group.owedPaise > 0) "Edit" else "Add", onClick = onEdit, style = PillStyle.OUTLINED) }
    }
}

/** One step of the chain: what, when, and its amount; tap to change it, or an [action] pill. */
@Composable
private fun StepLine(title: String, detail: String, amount: String?, onClick: (() -> Unit)? = null, action: String? = null, onAction: () -> Unit = {}) {
    PanelRow(title, caption = detail.ifEmpty { null }, onClick = onClick) {
        amount?.let { Text(it, style = moneyStyle(15.0, 20.0), color = Lekhya.Text, maxLines = 1) }
        action?.let { PillButton(it, onClick = onAction) }
    }
}

/** A linked credit's amount, or the money a friend was returned. */
private fun MoneyBack.amountLabel(): String =
    if (returned) "− ${formatRupees(link.amountPaise)}" else "+ ${formatRupees(other?.amountPaise ?: link.amountPaise)}"

/** "Asha K" for a linked credit; "Returned to a friend" for version 7's money returned. */
private fun MoneyBack.title(): String {
    val payee = other?.payeeName ?: "No longer read as a payment"
    return if (returned) "Returned to a friend" else payee
}

/** "4 Oct · from Asha · ₹1,000.00 counts · ₹500.00 stays in Received". */
private fun MoneyBack.detail(): String {
    if (other == null) return "It counts again if Lekhya reads it again."
    val whole = other.amountPaise
    return listOfNotNull(
        formatDay(other.date),
        when {
            returned -> null
            paise == whole -> "linked, can be removed"
            else -> "${formatRupees(paise)} counts"
        },
        keptPaise.takeIf { it > 0 }?.let { "${formatRupees(it)} stays in Received" },
        (whole - link.amountPaise).takeIf { it > 0 && !returned && keptPaise == 0L }?.let { "${formatRupees(it)} not linked" },
    ).joinToString(" · ")
}

/** "By hand", or "Settled ₹500.00". */
private fun SettleEntity.title(): String =
    if (kind == SettleKind.FORGET.name) "Settled ${formatRupees(amountPaise)}" else "By hand"

private fun SettleEntity.detail(): String = listOfNotNull(
    formatDay(date),
    if (kind == SettleKind.FORGET.name) "your cost now" else null,
    note,
).joinToString(" · ")
