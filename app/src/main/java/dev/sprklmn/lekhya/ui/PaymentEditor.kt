package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.CategoryRuleEntity
import dev.sprklmn.lekhya.data.GroupEntity
import dev.sprklmn.lekhya.data.GroupKind
import dev.sprklmn.lekhya.data.GroupSummary
import dev.sprklmn.lekhya.data.MoneyBack
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RecurringMode
import dev.sprklmn.lekhya.data.RecurringOverview
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.Repository.GroupMove
import dev.sprklmn.lekhya.data.Repository.GroupTarget
import dev.sprklmn.lekhya.data.TextLimits
import dev.sprklmn.lekhya.data.formatRupees
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What the payment sheet and multi-select ask of the app, for one payment or several. Each call returns once the
 * database has the change, with what undoes it. [recurring] and [accountNames] are what the sheet shows beside the
 * payment itself.
 */
class PaymentActions(
    val setCounted: suspend (List<Payment>, Boolean) -> Repository.ExclusionUndo?,
    val undoCounted: suspend (Repository.ExclusionUndo) -> Unit,
    val transferPairFor: suspend (Payment) -> Payment?,
    val chooseCategory: suspend (Payment, Long, Repository.RuleScope) -> Repository.CategoryResult?,
    /** Several payments in one category, without teaching a rule. */
    val setCategory: suspend (List<Payment>, Long) -> Repository.CategoryResult.Applied?,
    val undoCategory: suspend (Repository.CategoryUndo) -> Unit,
    val undoCategoryRules: suspend (Repository.CategoryUndo) -> Unit,
    val createCategory: CategoryCreator,
    val addToGroup: suspend (List<Payment>, GroupTarget, GroupMove, GroupKind) -> Repository.GroupResult?,
    val removeFromGroup: suspend (List<Payment>, GroupKind) -> Repository.GroupUndo?,
    val undoGroup: suspend (Repository.GroupUndo) -> Unit,
    val refundOptions: suspend (Payment) -> Repository.RefundOptions?,
    /** Links a credit (the first payment) as a refund of a purchase (the second), as much as fits. */
    val linkRefund: suspend (Payment, Payment) -> Repository.LinkResult,
    val unlink: suspend (List<Long>) -> Repository.MoneyLinkUndo?,
    val undoMoneyLink: suspend (Repository.MoneyLinkUndo) -> Unit,
    /** Turns down a purchase as a credit's refund, or with none, says the credit is not a refund. */
    val dismissRefund: suspend (Payment, Payment?) -> Repository.DismissUndo?,
    val undoDismiss: suspend (Repository.DismissUndo) -> Unit,
    /** Changes the amount of a money link (by id). */
    val setLinkAmount: suspend (Long, Long) -> Repository.ChangeResult,
    /** Describes a payment; blank removes its description. */
    val setDescription: suspend (Payment, String) -> Repository.DescriptionUndo?,
    val undoDescription: suspend (Repository.DescriptionUndo) -> Unit,
    /** The user's call on whether debits to a payee recur; null hands it back to Lekhya. */
    val setRecurring: suspend (payeeKey: String, RecurringMode?) -> Repository.RecurringUndo,
    val undoRecurring: suspend (Repository.RecurringUndo) -> Unit,
    /** Every recurring series; null until worked out. */
    val recurring: StateFlow<RecurringOverview?>,
    /** The user's account names, by account key. */
    val accountNames: StateFlow<Map<String, String>>,
)

/**
 * Makes the changes a screen's payment sheet or multi-select asks for and tells the user in [snackbar], with an
 * undo. Holds the questions waiting for an answer ([PaymentEditorDialogs] shows them): how far a category change
 * reaches, and whether to move payments out of another group.
 */
@Stable
class PaymentEditor(
    private val actions: PaymentActions,
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    /** A change the payee's rule disagrees with, waiting for the user to say how far it reaches. */
    var categoryConflict by mutableStateOf<Pair<Payment, Repository.CategoryConflict>?>(null)
        private set

    /** Payments to add to a group, some of them in another group, waiting for "Move" or not. */
    var groupConflict by mutableStateOf<PendingGroupAdd?>(null)
        private set

    class PendingGroupAdd(
        val payments: List<Payment>,
        val target: GroupTarget,
        val conflict: Repository.GroupConflict,
        val onAdded: (GroupEntity) -> Unit,
        val kind: GroupKind,
    )

    /** Shows [message] in place of any earlier one, playing [haptic]; true when the user taps [action]. */
    private suspend fun tell(message: String, action: String?, haptic: HapticFeedbackType? = HapticFeedbackType.Confirm): Boolean =
        snackbar.tell(Notice(message, action, haptic))

    /** Says a change was refused, with a reject haptic. */
    private suspend fun refuse(message: String) {
        tell(message, null, HapticFeedbackType.Reject)
    }

    /** [haptic] is null when a switch made the change and has ticked already. */
    fun setCounted(payments: List<Payment>, counted: Boolean, message: String, haptic: HapticFeedbackType? = HapticFeedbackType.Confirm) {
        scope.launch {
            val undo = actions.setCounted(payments, counted) ?: return@launch
            if (tell(message, "Undo", haptic)) actions.undoCounted(undo)
        }
    }

    fun chooseCategory(payment: Payment, categoryId: Long, reach: Repository.RuleScope = Repository.RuleScope.AUTO) {
        scope.launch {
            when (val result = actions.chooseCategory(payment, categoryId, reach)) {
                is Repository.CategoryResult.Ask -> categoryConflict = payment to result.conflict
                is Repository.CategoryResult.Applied -> {
                    val payee = payment.payeeName
                    val applied = result.others.takeIf { it > 0 }?.let { " (applied to $it other${if (it > 1) "s" else ""})" }.orEmpty()
                    val to = result.category.label
                    when {
                        result.learned -> {
                            if (tell("Future and past payments to $payee → $to$applied", "Only this one")) actions.undoCategoryRules(result.undo)
                        }
                        result.canApplyToAll -> {
                            // A payment gateway collects for many shops, so Lekhya does not learn from one payment.
                            val all = tell("This payment → $to. $payee collects for many shops, so others are left as they are.", "Apply to all")
                            if (all) chooseCategory(payment, categoryId, Repository.RuleScope.ALL)
                        }
                        else -> {
                            val message = when {
                                result.rule == null -> "This payment → $to"
                                result.rule.amountPaise == CategoryRuleEntity.ANY_AMOUNT -> "All payments to $payee → $to$applied"
                                else -> "${formatRupees(result.rule.amountPaise)} payments to $payee → $to$applied"
                            }
                            if (tell(message, "Undo")) actions.undoCategory(result.undo)
                        }
                    }
                }
                null -> Unit
            }
        }
    }

    /** Answers [categoryConflict]: [reach] says how far the change goes; null cancels it. */
    fun answerCategoryConflict(reach: Repository.RuleScope?) {
        val (payment, conflict) = categoryConflict ?: return
        categoryConflict = null
        if (reach != null) chooseCategory(payment, conflict.chosen.id, reach)
    }

    /** Several payments in category [categoryId], each on its own: no rule is taught. */
    fun setCategory(payments: List<Payment>, categoryId: Long) {
        scope.launch {
            val result = actions.setCategory(payments, categoryId) ?: return@launch
            if (tell("${plural(payments.size, "payment")} → ${result.category.label}", "Undo")) actions.undoCategory(result.undo)
        }
    }

    /**
     * Adds [payments] to [target], a group of [kind]. When some are in another group of that kind, [groupConflict] asks
     * first; [onAdded] runs once they are added, with the group.
     */
    fun addToGroup(
        payments: List<Payment>,
        target: GroupTarget,
        move: GroupMove = GroupMove.ASK,
        onAdded: (GroupEntity) -> Unit = {},
        kind: GroupKind = GroupKind.GROUP,
    ) {
        scope.launch {
            when (val result = actions.addToGroup(payments, target, move, kind)) {
                is Repository.GroupResult.Ask -> groupConflict = PendingGroupAdd(payments, target, result.conflict, onAdded, kind)
                is Repository.GroupResult.Blocked -> refuse(blockedMessage(result.credits))
                is Repository.GroupResult.Added -> {
                    onAdded(result.group)
                    val message = buildString {
                        append(if (result.added == 1 && payments.size == 1) "Added to ${result.group.name}" else "${plural(result.added, "payment")} in ${result.group.name}")
                        if (result.blocked > 0) append(" · ${blockedMessage(result.blocked)}")
                        if (result.moved > 0) append(" (${result.moved} moved)")
                        if (result.kept > 0) append(" · ${result.kept} left in their ${if (kind == GroupKind.REFUND) "refund group" else "group"}")
                    }
                    if (tell(message, "Undo")) actions.undoGroup(result.undo)
                }
                null -> Unit
            }
        }
    }

    /** Answers [groupConflict]: move the payments, keep them where they are, or (null) cancel. */
    fun answerGroupConflict(move: GroupMove?) {
        val pending = groupConflict ?: return
        groupConflict = null
        if (move != null) addToGroup(pending.payments, pending.target, move, pending.onAdded, pending.kind)
    }

    /** Links [credit] as a refund of [purchase], as much as fits; a refusal (it no longer fits) is told. */
    fun linkRefund(credit: Payment, purchase: Payment) {
        scope.launch {
            when (val result = actions.linkRefund(credit, purchase)) {
                is Repository.LinkResult.Linked -> {
                    val amount = result.link.amountPaise
                    val what = if (amount < purchase.txn.amountPaise) "${formatRupees(amount)} refund" else "Refund"
                    if (tell("$what linked to ${purchase.payeeName}, ${formatDay(purchase.txn.date)}", "Undo")) actions.undoMoneyLink(result.undo)
                }
                is Repository.LinkResult.Refused -> refuse(result.reason.message(result.leftPaise))
            }
        }
    }

    fun unlink(back: MoneyBack) {
        scope.launch {
            val undo = actions.unlink(listOf(back.link.id)) ?: return@launch
            val what = when {
                back.repayment -> "Link"
                back.returned -> "Return"
                else -> "Refund"
            }
            if (tell("$what unlinked", "Undo")) actions.undoMoneyLink(undo)
        }
    }

    /** Links [amountPaise] less or more of [back]; a refusal (it no longer fits) is told. */
    fun setLinkAmount(back: MoneyBack, amountPaise: Long) {
        scope.launch {
            when (val result = actions.setLinkAmount(back.link.id, amountPaise)) {
                is Repository.ChangeResult.Changed -> {
                    if (tell("Linked ${formatRupees(amountPaise)} instead of ${formatRupees(back.link.amountPaise)}", "Undo")) actions.undoMoneyLink(result.undo)
                }
                is Repository.ChangeResult.Refused -> refuse(result.reason.message(result.leftPaise))
            }
        }
    }

    /** Turns down [purchase] as [credit]'s refund, or with none, says [credit] is not a refund. */
    fun dismissRefund(credit: Payment, purchase: Payment?) {
        scope.launch {
            val undo = actions.dismissRefund(credit, purchase) ?: return@launch
            val message = if (purchase == null) "Lekhya won't suggest a purchase for this credit" else "Lekhya won't suggest ${purchase.payeeName} again"
            if (tell(message, "Undo")) actions.undoDismiss(undo)
        }
    }

    /** Describes [payment] with [text]; a blank one removes its description. */
    fun setDescription(payment: Payment, text: String) {
        scope.launch {
            val undo = actions.setDescription(payment, text) ?: return@launch
            if (tell(if (text.isBlank()) "Description removed" else "Description saved", "Undo")) actions.undoDescription(undo)
        }
    }

    /** Marks debits to [payment]'s payee as recurring or not, past and future. */
    fun setRecurring(payment: Payment, recurring: Boolean) {
        val payeeKey = payment.payeeKey ?: return
        scope.launch {
            val undo = actions.setRecurring(payeeKey, if (recurring) RecurringMode.RECURRING else RecurringMode.NOT_RECURRING)
            val message = if (recurring) "Payments to ${payment.payeeName} are recurring" else "Payments to ${payment.payeeName} are not recurring"
            if (tell(message, "Undo", haptic = null)) actions.undoRecurring(undo)
        }
    }

    fun removeFromGroup(payments: List<Payment>, groupName: String, kind: GroupKind = GroupKind.GROUP) {
        scope.launch {
            val undo = actions.removeFromGroup(payments, kind) ?: return@launch
            val what = if (payments.size == 1) "Removed" else plural(payments.size, "payment") + " removed"
            if (tell("$what from $groupName", "Undo")) actions.undoGroup(undo)
        }
    }
}

private fun blockedMessage(credits: Int) =
    if (credits == 1) "A credit is still linked to a refund group: unlink it first." else "$credits credits are still linked to a refund group: unlink them first."

private fun Repository.LinkRefusal.message(leftPaise: Long): String = when (this) {
    Repository.LinkRefusal.NOT_FOUND -> "That payment is no longer read from its message."
    Repository.LinkRefusal.WRONG_DIRECTION -> "Only a credit can be linked as the refund of a purchase."
    Repository.LinkRefusal.NO_AMOUNT -> "Enter an amount."
    Repository.LinkRefusal.MORE_THAN_CREDIT -> "Only ${formatRupees(leftPaise)} of this credit is left to link."
    Repository.LinkRefusal.MORE_THAN_PURCHASE -> "Only ${formatRupees(leftPaise)} of that purchase is left to refund."
    Repository.LinkRefusal.MORE_THAN_PAYMENT -> "Only ${formatRupees(leftPaise)} of this payment is left to link."
}

@Composable
fun rememberPaymentEditor(actions: PaymentActions, snackbar: SnackbarHostState): PaymentEditor {
    val scope = rememberCoroutineScope()
    return remember(actions, snackbar, scope) { PaymentEditor(actions, snackbar, scope) }
}

/** The questions [editor] is waiting on an answer to. */
@Composable
fun PaymentEditorDialogs(editor: PaymentEditor) {
    editor.categoryConflict?.let { (payment, conflict) ->
        CategoryConflictDialog(
            conflict = conflict,
            payee = payment.payeeName,
            onPick = { editor.answerCategoryConflict(it) },
            onDismiss = { editor.answerCategoryConflict(null) },
        )
    }
    editor.groupConflict?.let { pending ->
        GroupMoveDialog(
            conflict = pending.conflict,
            refund = pending.kind == GroupKind.REFUND,
            onMove = { editor.answerGroupConflict(GroupMove.MOVE) },
            onKeep = { editor.answerGroupConflict(GroupMove.KEEP) },
            onDismiss = { editor.answerGroupConflict(null) },
        )
    }
}

/**
 * Payments being added to a group are in another one, and a payment is in one group at a time: move them, or add
 * only the others (offered when there are others).
 */
@Composable
private fun GroupMoveDialog(conflict: Repository.GroupConflict, refund: Boolean, onMove: () -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit) {
    val from = conflict.from.joinToString(", ") { (group, n) -> if (conflict.from.size == 1 && n == conflict.elsewhere) "“${group.name}”" else "“${group.name}” ($n)" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (conflict.from.size == 1) "Move from “${conflict.from.single().first.name}”?" else "Move from other groups?",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Text(
                (if (conflict.payments == 1) "This payment is in $from." else "${conflict.elsewhere} of these payments are in $from.") +
                    " A payment is in one ${if (refund) "refund group" else "group"} at a time, so moving it takes it out of there and into “${conflict.target}”.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            Row {
                if (conflict.elsewhere < conflict.payments) {
                    TextButton(onClick = onKeep) { Text("Add only the other ${conflict.payments - conflict.elsewhere}") }
                }
                TextButton(onClick = onMove) { Text("Move") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Pick a group for one payment or several: an existing one, or "+ New group" named [suggestedName] to start with
 * (it opens on that when there are no groups yet). [current] is the group the payment is in, if any; [onRemove],
 * when set, takes it out. With [refund], [groups] are refund groups and it says so.
 */
@Composable
fun GroupPicker(
    groups: List<GroupSummary>,
    current: Long?,
    suggestedName: String,
    onPick: (GroupTarget) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
    refund: Boolean = false,
) {
    var creating by rememberSaveable { mutableStateOf(groups.isEmpty()) }
    var name by rememberSaveable { mutableStateOf(TextLimits.clip(suggestedName, TextLimits.NAME)) }
    val noun = if (refund) "refund group" else "group"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (creating) "New $noun" else noun.replaceFirstChar { it.uppercase() }) },
        text = {
            if (creating) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GroupNameField(name, onChange = { name = it }, refund = refund)
                }
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    groups.forEach { summary ->
                        val selected = summary.group.id == current
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { if (selected) onDismiss() else onPick(GroupTarget.Existing(summary.group.id)) }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(
                                summary.group.name + if (selected) "  ✓" else "",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else null,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                groupFacts(summary) + summary.money?.pendingPaise?.takeIf { it > 0 }?.let { " · ${formatRupees(it)} to receive" }.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider()
                    }
                    TextButton(onClick = { creating = true }) { Text("+ New $noun") }
                    onRemove?.let { TextButton(onClick = it) { Text("Remove from $noun") } }
                }
            }
        },
        confirmButton = {
            if (creating) {
                TextButton(
                    onClick = { onPick(GroupTarget.New(name)) },
                    enabled = name.isNotBlank() && fits(name, TextLimits.NAME),
                ) { Text("Create") }
            }
        },
        dismissButton = {
            TextButton(onClick = { if (creating && groups.isNotEmpty()) creating = false else onDismiss() }) {
                Text(if (creating && groups.isNotEmpty()) "Back" else "Cancel")
            }
        },
    )
}

/** Name a group or, with [refund], a refund group: a new one, or a rename. */
@Composable
fun GroupNameDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit, refund: Boolean = false) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { GroupNameField(name, onChange = { name = it }, refund = refund) },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank() && fits(name, TextLimits.NAME)) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun GroupNameField(name: String, onChange: (String) -> Unit, refund: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LimitedTextField(
            value = name,
            onValueChange = onChange,
            max = TextLimits.NAME,
            label = { Text("Name") },
            placeholder = { Text(if (refund) "Dinner, 3 Oct" else "Goa trip") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            if (refund) {
                "A refund group holds payments and the money that comes back for them, from friends or a shop. That money " +
                    "lowers what the payments cost you."
            } else {
                "A group collects payments from any month. It adds no money to the monthly totals."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "₹12,400.00 spent · 2 Oct – 8 Oct 2026 · 12 payments". */
fun groupFacts(summary: GroupSummary): String = listOfNotNull(
    "${formatRupees(summary.totals.spentPaise)} spent",
    summary.first?.let { first -> formatDateRange(first, summary.last ?: first) },
    plural(summary.payments, "payment"),
).joinToString(" · ")
