package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.sprklmn.lekhya.categorize.CategorySource
import dev.sprklmn.lekhya.categorize.Categorized
import dev.sprklmn.lekhya.categorize.PayeeKeys
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.CategoryRuleEntity
import dev.sprklmn.lekhya.data.ExclusionSource
import dev.sprklmn.lekhya.data.GroupEntity
import dev.sprklmn.lekhya.data.GroupKind
import dev.sprklmn.lekhya.data.GroupNames
import dev.sprklmn.lekhya.data.GroupSummary
import dev.sprklmn.lekhya.data.MoneyBack
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RecurringSeries
import dev.sprklmn.lekhya.data.RecurringSource
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.Repository.GroupTarget
import dev.sprklmn.lekhya.data.TextLimits
import dev.sprklmn.lekhya.data.formatRupees
import java.time.ZoneId

/**
 * One payment: amount and payee, its description, when and where, whether it counts in the totals, its category and
 * where that came from, its refund group (a debit), its money back (refunds), its group, and the original SMS.
 * [onChooseCategory] takes a category id: picking one, or confirming a guess. [groups] are the groups and refund groups
 * to pick from; [onOpenGroup] opens one of the payment's, unless it is [pageGroupId], the page the sheet is shown on,
 * where the row offers Remove instead. [refundOptions] finds the purchases a credit could refund. [onLinkToGroup] links a
 * credit, all of it, as money back for a refund group; [onSetLinkAmount] changes how much such a link takes and
 * [onTagLink] who it was from.
 * [recurring] is the recurring series the payment is in, if any; [onRecurringChange] marks its payee as recurring or not,
 * and is null for a payment that cannot recur (a credit, or one with no payee). [accountName] is the user's name for its
 * account.
 * [snackbar] is the Monthly screen's, shown here too because the sheet covers the screen's own host.
 * [refreshKey] changes whenever any payment's choice does, to look for a transfer's other side again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentSheet(
    payment: Payment,
    snackbar: SnackbarHostState,
    onDismiss: () -> Unit,
    onCountedChange: (Boolean) -> Unit,
    transferPairFor: suspend (Payment) -> Payment?,
    onExcludePair: (Payment) -> Unit,
    refreshKey: Any?,
    categories: List<CategoryEntity>,
    onChooseCategory: (Long) -> Unit,
    onCreateCategory: CategoryCreator,
    onSetDescription: (String) -> Unit,
    groups: List<GroupSummary>,
    onPickGroup: (GroupTarget, GroupKind) -> Unit,
    onRemoveFromGroup: (GroupKind) -> Unit,
    onOpenGroup: (GroupEntity) -> Unit,
    pageGroupId: Long?,
    refundOptions: suspend (Payment) -> Repository.RefundOptions?,
    onLinkRefund: (purchase: Payment) -> Unit,
    onUnlink: (MoneyBack) -> Unit,
    onDismissRefund: (purchase: Payment?) -> Unit,
    onSetLinkAmount: (MoneyBack, Long) -> Unit,
    recurring: RecurringSeries? = null,
    onRecurringChange: ((Boolean) -> Unit)? = null,
    accountName: String? = null,
) {
    val txn = payment.txn
    val credit = txn.type == "CREDIT"
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = false,
        containerColor = Lekhya.Page,
        dragHandle = null,
    ) {
        Box(Modifier.fillMaxHeight(0.94f)) {
            Column(Modifier.fillMaxWidth()) {
                LekhyaTopBar("Payment", onBack = onDismiss, navigationIcon = LekhyaIcons.Close, navigationLabel = "Close")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column {
                        Panel(Modifier.zIndex(1f), bordered = true, padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 16.dp)) {
                            Text(payment.payeeName, style = textStyle(17.0, FontWeight.SemiBold), color = Lekhya.Text)
                            Text(
                                listOfNotNull(
                                    formatDateTime(txn.date),
                                    payment.account?.let { account -> listOfNotNull(accountName, account.label).joinToString(", ") } ?: txn.bank,
                                ).joinToString(" · "),
                                Modifier.padding(top = 3.dp),
                                style = textStyle(12.5),
                                color = Lekhya.Text4,
                            )
                            Text(
                                signedRupees(txn.amountPaise, credit),
                                Modifier.padding(top = 12.dp),
                                style = moneyStyle(40.0, 44.0, -1.5).copy(textDecoration = if (payment.counted) null else TextDecoration.LineThrough),
                                color = if (payment.counted && !payment.linkedInFull) Lekhya.Text else Lekhya.Text4,
                                maxLines = 1,
                            )
                            payment.note()?.let { Text(it, Modifier.padding(top = 4.dp), style = textStyle(12.5), color = Lekhya.Text4) }
                        }
                        DescriptionEditor(payment.description, onSetDescription)
                    }

                    var picking by rememberSaveable { mutableStateOf(false) }
                    val categorized = payment.category
                    Panel(padding = PaddingValues(vertical = 6.dp)) {
                        PanelRow(
                            categorized?.category?.name ?: "None yet",
                            overline = "Category",
                            caption = categorized?.sourceLabel(),
                            leading = { CategoryTile(categorized?.category) },
                        ) {
                            // A rule or a guess is confirmed by choosing it: that makes it the user's, and teaches a guess.
                            if (categorized != null && categorized.source != CategorySource.USER) {
                                PillButton("Confirm", onClick = { onChooseCategory(categorized.category.id) }, style = PillStyle.OUTLINED)
                            }
                            PillButton(if (categorized == null) "Choose" else "Change", onClick = { picking = true })
                        }
                        PanelDivider()
                        PanelRow("Counts in totals", caption = payment.countsCaption()) {
                            // A credit linked as money back in full is not income whatever the switch says; the switch
                            // keeps its old choice for when it is unlinked.
                            if (!payment.linkedInFull) LekhyaSwitch(payment.counted, onCountedChange)
                        }
                        onRecurringChange?.let { onChange ->
                            PanelDivider()
                            PanelRow("Recurring", caption = recurringCaption(recurring)) {
                                LekhyaSwitch(recurring != null, onChange)
                            }
                        }
                    }
                    if (picking) {
                        CategoryPicker(
                            type = txn.type,
                            categories = categories,
                            selected = categorized?.category?.id,
                            onPick = { id ->
                                picking = false
                                onChooseCategory(id)
                            },
                            onCreate = onCreateCategory,
                            onDismiss = { picking = false },
                        )
                    }

                    val refundGroups = groups.filter { it.group.refund }
                    Panel(padding = PaddingValues(vertical = 6.dp)) {
                        GroupRow(payment, refundGroups, GroupKind.REFUND, onPickGroup, onRemoveFromGroup, onOpenGroup, pageGroupId)
                        PanelDivider()
                        GroupRow(payment, groups.filter { !it.group.refund }, GroupKind.GROUP, onPickGroup, onRemoveFromGroup, onOpenGroup, pageGroupId)
                    }

                    if (payment.moneyBack.isNotEmpty() || (credit && payment.linkablePaise > 0)) {
                        Panel(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MoneyBackSection(payment, refreshKey, refundOptions, onLinkRefund, onUnlink, onDismissRefund, onSetLinkAmount)
                            }
                        }
                    }

                    // Only for a debit the user left out: the matching credit of a transfer between their own accounts.
                    val pair by produceState<Payment?>(null, payment, refreshKey) {
                        value = if (!credit && payment.exclusion == ExclusionSource.USER) transferPairFor(payment) else null
                    }
                    pair?.let { other ->
                        Panel(padding = PaddingValues(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp)) {
                            Text(
                                "A ${formatRupees(other.txn.amountPaise)} credit on ${formatDateTime(other.txn.date)} has the same " +
                                    "reference. If this was a transfer between your own accounts, leave it out too.",
                                style = textStyle(12.5, lineHeight = 17.0),
                                color = Lekhya.Text3,
                            )
                            TextButton(onClick = { onExcludePair(other) }, Modifier.align(Alignment.End)) {
                                Text("Also exclude the matching ${formatRupees(other.txn.amountPaise)} credit")
                            }
                        }
                    }

                    OriginalSms(payment)
                }
            }
            LekhyaSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** What the Recurring switch says: how often and when next, and why Lekhya thinks so; or what turning it on does. */
private fun recurringCaption(series: RecurringSeries?): String {
    if (series == null) return "For a subscription, rent or an EMI: every payment to this payee"
    val due = when {
        series.cadence == null -> "how often is not known yet"
        !series.active -> "seems to have ended"
        else -> "next due ${formatDueDate(series.nextDate!!)}"
    }
    val why = when (series.source) {
        RecurringSource.USER -> "marked by you"
        RecurringSource.MANDATE -> "spotted from AutoPay"
        RecurringSource.PATTERN -> "spotted from ${series.payments.size} payments"
    }
    return listOfNotNull(series.cadence?.label, due, why).joinToString(" · ")
}

/** The SMS the payment was read from, folded away under its sender. */
@Composable
private fun OriginalSms(payment: Payment) {
    val txn = payment.txn
    var open by rememberSaveable { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, Lekhya.Border, shape)) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(LekhyaIcons.Sms, null, Modifier.size(19.dp), tint = Lekhya.Text3)
            Text("Original SMS", Modifier.weight(1f), style = textStyle(14.0, FontWeight.Medium), color = Lekhya.Text)
            Text(txn.sender, style = textStyle(12.0), color = Lekhya.Text4, maxLines = 1)
            Icon(if (open) LekhyaIcons.KeyboardArrowUp else LekhyaIcons.KeyboardArrowDown, if (open) "Hide" else "Show", Modifier.size(20.dp), tint = Lekhya.Text4)
        }
        if (open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SelectionContainer {
                    Text(
                        txn.rawBody,
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Lekhya.Field).padding(horizontal = 14.dp, vertical = 12.dp),
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 18.sp),
                        color = Lekhya.Text2,
                    )
                }
                Text(
                    listOfNotNull(
                        txn.merchant?.let { "Merchant $it" },
                        txn.refNo?.let { "Ref $it" },
                        "Status ${txn.status.lowercase()}",
                        (payment.hashes.size - 1).takeIf { it > 0 }?.let { n ->
                            "Also reported by $n other message" + if (n > 1) "s" else ""
                        },
                    ).joinToString("\n"),
                    style = textStyle(12.0, lineHeight = 17.0),
                    color = Lekhya.Text4,
                )
            }
        }
    }
}

/**
 * The payment's group of [kind] (its plain group, or its refund group) and how many other payments are in it, or
 * none, and a way to change it. [groups] are the groups of that kind.
 */
@Composable
private fun GroupRow(
    payment: Payment,
    groups: List<GroupSummary>,
    kind: GroupKind,
    onPick: (GroupTarget, GroupKind) -> Unit,
    onRemove: (GroupKind) -> Unit,
    onOpen: (GroupEntity) -> Unit,
    pageGroupId: Long?,
) {
    val refund = kind == GroupKind.REFUND
    var picking by rememberSaveable(kind) { mutableStateOf(false) }
    val group = if (refund) payment.refundGroup else payment.group
    val others = group?.let { g -> groups.firstOrNull { it.group.id == g.id }?.payments?.minus(1) }
    val caption = listOfNotNull(
        if (refund && group != null) payment.refundNote() else null,
        others?.takeIf { it > 0 }?.let { (if (refund) "With " else "Linked with ") + plural(it, "other payment") },
    ).joinToString(" · ").ifEmpty { null }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LineIconTile(if (refund) LekhyaIcons.Group else LekhyaIcons.Folder)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(if (refund) "Refund group" else "Group", style = textStyle(11.5), color = Lekhya.Text4)
            Text(
                group?.name ?: "None",
                style = textStyle(15.0, FontWeight.Medium),
                color = if (group != null) Lekhya.Text else Lekhya.Text3,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            caption?.let { Text(it, style = textStyle(12.0, lineHeight = 16.0), color = Lekhya.Text4) }
        }
        // On the group's own page, where there is nothing to open, removing is one tap; elsewhere it is in the picker.
        if (group != null) {
            if (group.id != pageGroupId) {
                PillButton("Open", onClick = { onOpen(group) }, style = PillStyle.OUTLINED)
            } else {
                PillButton("Remove", onClick = { onRemove(kind) }, style = PillStyle.OUTLINED)
            }
        }
        PillButton(if (group == null) "Add" else "Change", onClick = { picking = true })
    }
    if (picking) {
        GroupPicker(
            groups = groups,
            current = group?.id,
            suggestedName = GroupNames.suggest(listOf(payment), ZoneId.systemDefault()),
            onPick = { target ->
                picking = false
                onPick(target, kind)
            },
            onRemove = group?.let {
                {
                    picking = false
                    onRemove(kind)
                }
            },
            onDismiss = { picking = false },
            refund = refund,
        )
    }
}

/**
 * The payment's description in the dashed tab under its card: tap to edit it there, with a counter and Remove,
 * Cancel and Save; "Add a description" when it has none.
 */
@Composable
private fun DescriptionEditor(description: String?, onSave: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf(description.orEmpty()) }
    when {
        editing -> DashedTab(inset = 12.dp, overlap = 12.dp, radius = 16.dp, color = Lekhya.Accent) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    if (draft.isEmpty()) Text("Dinner with Asha's parents", style = textStyle(13.5, lineHeight = 19.0), color = Lekhya.Dim)
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = capped(draft, it, TextLimits.TEXT) },
                        textStyle = textStyle(13.5, lineHeight = 19.0).copy(color = Lekhya.Text),
                        cursorBrush = SolidColor(Lekhya.Accent),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("${draft.length} / ${TextLimits.TEXT}", Modifier.weight(1f), style = textStyle(11.5), color = Lekhya.Text4)
                    if (description != null) {
                        TabAction("Remove", Lekhya.Text3) {
                            editing = false
                            onSave("")
                        }
                    }
                    TabAction("Cancel", Lekhya.Text3) { editing = false }
                    TabAction("Save", Lekhya.Accent, enabled = fits(draft, TextLimits.TEXT) && (draft.isNotBlank() || description != null)) {
                        editing = false
                        onSave(draft)
                    }
                }
            }
        }
        description != null -> DashedTab(
            inset = 12.dp,
            overlap = 12.dp,
            radius = 16.dp,
            onClick = {
                draft = description
                editing = true
            },
        ) {
            Icon(LekhyaIcons.Notes, null, Modifier.padding(top = 2.dp).size(16.dp), tint = Lekhya.Text4)
            Text(description, Modifier.weight(1f), style = textStyle(13.5, lineHeight = 19.0), color = Lekhya.Text2)
            Icon(LekhyaIcons.Edit, "Edit description", Modifier.padding(top = 2.dp).size(16.dp), tint = Lekhya.Text4)
        }
        else -> DashedTab(
            inset = 12.dp,
            overlap = 12.dp,
            radius = 16.dp,
            onClick = {
                draft = ""
                editing = true
            },
        ) {
            Icon(LekhyaIcons.Add, null, Modifier.size(17.dp), tint = Lekhya.Accent)
            Text("Add a description", style = textStyle(13.5, FontWeight.Medium), color = Lekhya.Accent)
        }
    }
}

@Composable
private fun TabAction(label: String, color: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        style = textStyle(13.0, FontWeight.SemiBold),
        color = if (enabled) color else Lekhya.Dim,
    )
}

/** A credit all of which is linked as money back. */
val Payment.linkedInFull: Boolean get() = txn.type == "CREDIT" && moneyBack.isNotEmpty() && moneyBackPaise >= txn.amountPaise

private fun Payment.countsCaption(): String {
    val credit = txn.type == "CREDIT"
    val total = if (credit) "Received" else "Spent"
    val back = moneyBackPaise
    val what = if (moneyBack.any { it.repayment }) "money back" else "a refund"
    val inGroup = refundGroup?.takeIf { credit && sharedOutPaise > 0 }
    return when {
        linkedInFull -> "Not counted in Received: it is linked as $what. Unlink it to count it again."
        inGroup != null && countedPaise == 0L -> "Not counted in Received: it is money back for ${inGroup.name}. Leaving it out of totals also takes it out of the group."
        inGroup != null -> "Counts ${formatRupees(countedPaise)} in Received; ${formatRupees(sharedOutPaise)} is money back for ${inGroup.name}."
        // Exclude beats the refund group: leaving it out also takes it out of what the group shares out.
        sharedOutPaise > 0 -> "Counts ${formatRupees(countedPaise)} in Spent; ${refundGroup?.name} takes off ${formatRupees(sharedOutPaise)}. " +
            "Leaving it out also takes it out of ${refundGroup?.name}."
        exclusion == ExclusionSource.CARD_BILL -> "Card bill payments are left out because the card purchases already count."
        exclusion == ExclusionSource.USER -> "Left out of $total by you."
        exclusion == ExclusionSource.CATEGORY -> "Left out of $total: ${category?.category?.name} doesn't count in the totals."
        back > 0 && credit -> "Counts ${formatRupees(countedPaise)} in Received; the other ${formatRupees(back)} is $what."
        back > 0 && moneyBack.any { it.returned } && countedPaise == 0L -> "Returned to a friend who paid more than their share, so it adds nothing to Spent."
        back > 0 && moneyBack.any { it.returned } -> "Counts ${formatRupees(countedPaise)} in Spent; ${formatRupees(back)} of it is money back to friends or refunded."
        back > 0 && countedPaise == 0L -> "Refunded in full, so it adds nothing to Spent."
        back > 0 -> "Counts ${formatRupees(countedPaise)} in Spent, after ${formatRupees(back)} refunded."
        cardBill -> "A card bill payment, counted in $total because you turned this on."
        else -> "Counts in $total."
    }
}

/** Where a category came from: "You chose this", "From your rule: swiggy@icici → Food & dining", "Guessed: Salary". */
private fun Categorized.sourceLabel(): String = when (source) {
    CategorySource.USER -> "You chose this" + if (category.archived) " · archived category" else ""
    CategorySource.RULE -> "From your rule: " + rule?.let { r ->
        val amount = if (r.amountPaise == CategoryRuleEntity.ANY_AMOUNT) "" else "${formatRupees(r.amountPaise)} to "
        "$amount${PayeeKeys.display(r.payeeKey)} → ${category.name}"
    }.orEmpty()
    CategorySource.HINT -> "Guessed: $guessedFrom"
    CategorySource.DICTIONARY -> "Guessed from \u201c$guessedFrom\u201d"
}
