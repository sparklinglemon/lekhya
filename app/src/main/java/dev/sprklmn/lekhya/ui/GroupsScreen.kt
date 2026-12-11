package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.GroupDetail
import dev.sprklmn.lekhya.data.GroupEntity
import dev.sprklmn.lekhya.data.GroupSummary
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.Repository.GroupTarget
import dev.sprklmn.lekhya.data.TextLimits
import dev.sprklmn.lekhya.data.formatRupees
import dev.sprklmn.lekhya.data.isIn
import dev.sprklmn.lekhya.data.netPaise
import dev.sprklmn.lekhya.data.plainRupees
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * One group: its payments from every month, newest first; what they add up to, counting only payments that count
 * (those left out are greyed); spending per category; and the member messages no longer read as a payment. Add
 * payments from any month, rename, or delete the group, which leaves its payments as they are. [onOpen] opens a
 * payment's refund group. A refund group has its own page, [RefundGroupScreen].
 */
@Composable
fun GroupDetailScreen(
    detail: GroupDetail,
    /** Every payment, for the add-payments picker; null until read. Only read while the picker shows. */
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
    var selectedHash by rememberSaveable { mutableStateOf<String?>(null) }
    // A payment whose category is being picked from its card, by message hash.
    var categoryHash by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val shown = detail.payments.filter { CategoryFilter.shows(categoryFilter, it) }
    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        topBar = {
            LekhyaTopBar(group.name, onBack = onBack) {
                GroupMenu(onRename = { renaming = true }, onDelete = { deleting = true })
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { GroupTotals(detail, categoryFilter, onCategory = { id -> categoryFilter = id.takeUnless { it == categoryFilter } }) }
            if (detail.payments.isEmpty()) {
                item {
                    EmptyNote(
                        if (detail.summary.unread > 0) {
                            "No payments are read from these messages any more."
                        } else {
                            "No payments in this group yet. Add some from any month, or long-press payments in Transactions."
                        },
                    )
                }
            }
            items(shown, key = { it.txn.id }) { payment ->
                PaymentCard(
                    payee = payment.payeeName,
                    date = formatCardDate(payment.txn.date),
                    amount = signedRupees(payment.txn.amountPaise, payment.txn.type == "CREDIT"),
                    credit = payment.txn.type == "CREDIT",
                    category = payment.category?.category,
                    note = listOfNotNull(
                        payment.refundNote() ?: if (payment.counted) null else "left out of totals",
                        payment.moneyBackNote(),
                    ).joinToString(" · ").ifEmpty { null },
                    description = payment.description,
                    counted = payment.countedPaise > 0,
                    onClick = { selectedHash = payment.txn.smsHash },
                    onCategoryClick = { categoryHash = payment.txn.smsHash },
                )
            }
            if (detail.summary.unread > 0) item { UnreadNote(detail.summary.unread) }
            item {
                PillButton(
                    "Add payments",
                    onClick = { adding = true },
                    style = PillStyle.DASHED,
                    icon = LekhyaIcons.Add,
                    height = 44.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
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
    detail.payments.firstOrNull { categoryHash in it.hashes }?.let { payment ->
        PaymentCategoryPicker(payment, categories, editor, actions.createCategory, onDismiss = { categoryHash = null })
    }
    PaymentEditorDialogs(editor)
    if (adding) {
        AddPaymentsSheet(
            group = detail,
            payments = allPayments(),
            onAdd = { picked ->
                adding = false
                editor.addToGroup(picked, GroupTarget.Existing(group.id))
            },
            onDismiss = { adding = false },
        )
    }
    if (renaming) {
        GroupNameDialog(
            title = "Rename group",
            initial = group.name,
            confirm = "Save",
            onConfirm = { name ->
                renaming = false
                scope.launch { groupActions.rename(group.id, name) }
            },
            onDismiss = { renaming = false },
        )
    }
    if (deleting) DeleteGroupDialog(detail, groupActions, onDone = { deleting = false })
}

/** A group page's ⋮: rename or delete the group. */
@Composable
fun GroupMenu(onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(LekhyaIcons.MoreVert, "More", onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Lekhya.Raised) {
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Icon(LekhyaIcons.Edit, null, Modifier.size(20.dp)) },
                onClick = {
                    open = false
                    onRename()
                },
            )
            DropdownMenuItem(
                text = { Text("Delete") },
                leadingIcon = { Icon(LekhyaIcons.Delete, null, Modifier.size(20.dp)) },
                onClick = {
                    open = false
                    onDelete()
                },
            )
        }
    }
}

/** "1 linked message is no longer read as a payment." */
@Composable
fun UnreadNote(unread: Int) {
    Text(
        if (unread == 1) "1 linked message is no longer read as a payment." else "$unread linked messages are no longer read as payments.",
        Modifier.padding(16.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Asks before deleting [detail]'s group, saying what it puts back into the totals; [onDone] closes it. */
@Composable
fun DeleteGroupDialog(detail: GroupDetail, groupActions: GroupActions, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val group = detail.group
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Delete “${group.name}”?", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = { Text(deleteGroupMessage(detail)) },
        confirmButton = {
            TextButton(onClick = {
                onDone()
                // The page closes itself once the group is gone.
                scope.launch { groupActions.delete(group.id) }
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/**
 * The group's Spent with its dates and size, what came in when anything did, and its spending per category as one
 * segmented bar with a legend; tapping a legend entry shows only that category ([selected]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupTotals(detail: GroupDetail, selected: Long?, onCategory: (Long) -> Unit) {
    val totals = detail.totals
    Panel(bordered = true, padding = PaddingValues(18.dp)) {
        HeroAmount(
            "Spent",
            formatRupees(totals.spentPaise),
            listOfNotNull(
                plural(detail.summary.payments, "payment"),
                detail.summary.first?.let { formatShortRange(it, detail.summary.last ?: it) },
                totals.excludedCount.takeIf { it > 0 }?.let { "${formatRupees(totals.excludedPaise)} left out" },
            ).joinToString(" · "),
        )
        if (totals.receivedPaise > 0) {
            val net = totals.netPaise
            Text(
                "Received ${formatRupees(totals.receivedPaise)} · Net ${if (net > 0) "+" else if (net < 0) "−" else ""}${formatRupees(abs(net))}",
                Modifier.padding(top = 6.dp),
                style = textStyle(12.5),
                color = Lekhya.Text3,
            )
        }
        val spent = detail.breakdown.sumOf { it.paise }.coerceAtLeast(1)
        if (detail.breakdown.isNotEmpty()) {
            Row(Modifier.padding(top = 12.dp).fillMaxWidth().height(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                detail.breakdown.forEach { row ->
                    val id = row.category?.id ?: CategoryFilter.UNCATEGORIZED
                    Box(
                        Modifier
                            .weight(row.paise.coerceAtLeast(1).toFloat())
                            .height(6.dp)
                            .alpha(if (selected == null || selected == id) 1f else 0.3f)
                            .background(row.category?.let { Color(it.color) } ?: Lekhya.Text4, RoundedCornerShape(3.dp)),
                    )
                }
            }
            FlowRow(
                Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                detail.breakdown.forEach { row ->
                    val id = row.category?.id ?: CategoryFilter.UNCATEGORIZED
                    Row(
                        Modifier
                            .alpha(if (selected == null || selected == id) 1f else 0.5f)
                            .clickable { onCategory(id) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CategoryGlyph(row.category, 15.dp)
                        Text(
                            "${row.category?.shortName ?: "Uncategorized"} ${Math.round(row.paise * 100.0 / spent)}%",
                            style = textStyle(12.5),
                            color = Lekhya.Text2,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Pick payments from any month to add to [group], searching by payee, description or amount. With no search, the
 * payments nearest the group's dates come first. Payments already in it are not offered, nor those [offered] leaves
 * out (a refund group takes only payments the user made that count).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddPaymentsSheet(
    group: GroupDetail,
    payments: List<Payment>?,
    onAdd: (List<Payment>) -> Unit,
    onDismiss: () -> Unit,
    title: String = "Add payments to ${group.group.name}",
    offered: (Payment) -> Boolean = { true },
) {
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val candidates = remember(payments, group.group.id, group.summary.first, group.summary.last) {
        PaymentSearch.nearest(payments.orEmpty().filter { !it.isIn(group.group) && offered(it) }, group.summary.first, group.summary.last)
    }
    val shown = remember(candidates, query) { candidates.filter { PaymentSearch.matches(it, query) } }
    val chosen = candidates.filter { p -> picked.any { it in p.hashes } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            Text(
                title,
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
                            if (query.isBlank()) "Every payment is in this group already." else "No payment matches “${query.trim()}”.",
                            Modifier.padding(24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                items(shown, key = { it.txn.id }) { payment ->
                    val isPicked = picked.any { it in payment.hashes }
                    val toggle = {
                        picked = if (isPicked) picked.filter { it !in payment.hashes } else picked + payment.txn.smsHash
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = isPicked, onCheckedChange = { toggle() }, Modifier.padding(start = 4.dp))
                        Column(Modifier.weight(1f)) {
                            TransactionRow(
                                payment.txn,
                                onClick = toggle,
                                counted = payment.countedPaise > 0,
                                category = payment.category?.category,
                                selected = isPicked,
                                group = (if (group.group.refund) payment.refundGroup else payment.group)?.name,
                                description = payment.description,
                                bank = payment.payingBank,
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onAdd(chosen) }, enabled = chosen.isNotEmpty()) {
                    Text(if (chosen.isEmpty()) "Add" else "Add ${chosen.size}")
                }
            }
        }
    }
}

/** Finding payments to add to a group. */
object PaymentSearch {
    /**
     * Whether [payment] matches [query]: its payee (name or UPI ID) or its description contains it, ignoring case, or its amount in
     * rupees starts with it ("450" finds ₹450.00 and ₹4,500.00; "₹1,200.5" finds ₹1,200.50). A blank query
     * matches everything.
     */
    fun matches(payment: Payment, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        val names = listOfNotNull(payment.payeeName, payment.txn.merchant, payment.payeeKey?.substringAfter(':'), payment.description)
        if (names.any { it.lowercase().contains(q) }) return true
        val amount = q.removePrefix("₹").removePrefix("rs.").removePrefix("rs").replace(",", "").trim()
        return amount.isNotEmpty() && amount.all { it.isDigit() || it == '.' } && plainRupees(payment.txn.amountPaise).startsWith(amount)
    }

    /**
     * [payments] with those dated nearest the range [first]..[last] first (inside it counts as nearest), then the
     * newest. With no range (an empty group), newest first.
     */
    fun nearest(payments: List<Payment>, first: Long?, last: Long?): List<Payment> {
        if (first == null || last == null) return payments.sortedWith(compareByDescending<Payment> { it.txn.date }.thenByDescending { it.txn.id })
        fun distance(date: Long) = when {
            date < first -> first - date
            date > last -> date - last
            else -> 0L
        }
        return payments.sortedWith(compareBy<Payment> { distance(it.txn.date) }.thenByDescending { it.txn.date }.thenByDescending { it.txn.id })
    }
}
