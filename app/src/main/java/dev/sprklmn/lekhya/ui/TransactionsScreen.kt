package dev.sprklmn.lekhya.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sprklmn.lekhya.data.AccountKey
import dev.sprklmn.lekhya.data.AccountSpend
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.DayGroup
import dev.sprklmn.lekhya.data.ExclusionSource
import dev.sprklmn.lekhya.data.GroupEntity
import dev.sprklmn.lekhya.data.GroupKind
import dev.sprklmn.lekhya.data.GroupNames
import dev.sprklmn.lekhya.data.GroupSummary
import dev.sprklmn.lekhya.data.MonthGroup
import dev.sprklmn.lekhya.data.MonthGroups
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RefundStatus
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.TransactionEntity
import dev.sprklmn.lekhya.data.TxnStatus
import dev.sprklmn.lekhya.data.formatRupees
import dev.sprklmn.lekhya.parser.Bank
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.YearMonth
import java.time.ZoneId

/**
 * A category picked by its id: spending in it, or in none for [UNCATEGORIZED]. Kept as the id, so it survives the
 * activity being recreated.
 */
object CategoryFilter {
    /** Category ids start at 1, so 0 stands for the uncategorized payments. */
    const val UNCATEGORIZED = 0L

    fun shows(filter: Long?, payment: Payment): Boolean = when (filter) {
        null -> true
        else -> payment.txn.type == "DEBIT" && matches(setOf(filter), payment)
    }

    /** Whether [payment]'s category, or its parent, is one of [ids]: a category takes in its subcategories. */
    fun matches(ids: Set<Long>, payment: Payment): Boolean {
        val categorized = payment.category ?: return UNCATEGORIZED in ids
        return categorized.category.id in ids || categorized.top.id in ids
    }
}

/** The Transactions tab's three lists. */
enum class TxnTab(val label: String) {
    ALL("All"),
    GROUPS("Groups"),
    REFUNDS("Refund groups"),
}

/**
 * The Transactions tab: every payment as cards in one list, newest first, filtered by [filter] and read further back
 * ([onLoadOlder]) as it scrolls; then the groups and refund groups. Tap a card to open the payment; long-press cards
 * to act on several at once. [opened] is the message hash of a payment a tapped notification opened. A new
 * [revealPaymentsRequest] shows the list at [revealMonth], the month Home showed.
 */
@Composable
fun TransactionsScreen(
    history: HistoryState,
    allPayments: @Composable () -> List<Payment>?,
    onLoadOlder: () -> Unit,
    filter: TxnFilter,
    onFilterChange: (TxnFilter) -> Unit,
    opened: String?,
    onCloseOpened: () -> Unit,
    revealPaymentsRequest: Int = 0,
    revealMonth: YearMonth = YearMonth.now(),
    onOpen: (Screen) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    actions: PaymentActions,
    /** The categories to pick from, the most recently used first. */
    categories: List<CategoryEntity>,
    /** Every group and refund group; null until read. */
    groups: List<GroupSummary>?,
    onCreateGroup: suspend (String, GroupKind) -> GroupEntity?,
    /** A group just deleted, to offer Undo for once; [onDeletedShown] says it was offered. */
    deletedGroup: Repository.GroupDeleted?,
    onUndoDeleteGroup: (Repository.GroupDeleted) -> Unit,
    onDeletedShown: () -> Unit,
    bottomBar: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // A payment is picked by a message hash: unlike the row id, it survives a re-parse.
    var selectedHash by rememberSaveable { mutableStateOf<String?>(null) }
    // A payment whose category is being picked from its card, by message hash as well.
    var categoryHash by rememberSaveable { mutableStateOf<String?>(null) }
    // Long-pressed payments, one message hash each.
    var selection by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // The three lists sit side by side: swipe between them, or tap a tab.
    val pager = rememberPagerState { TxnTab.entries.size }
    // One tick per change of list, as it lands. A tapped tab has ticked already, so landing on it plays none.
    val tick = rememberTapTick()
    var tappedPage by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.drop(1).collect { page ->
            if (page != tappedPage) tick()
            tappedPage = null
        }
    }
    // Each list has its own position; switching to Groups must not inherit All's offset.
    val allScroll = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val groupsScroll = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val refundsScroll = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val header = rememberMonthHeaderState(allScroll)

    val accountNames by actions.accountNames.collectAsStateWithLifecycle()
    val zone = ZoneId.systemDefault()
    val sections = remember(history.payments, filter) { MonthGroups.of(history.payments.filter { filter.shows(it, zone) }, zone) }
    val rows = remember(sections, history, filter, categories, accountNames) {
        txnRows(sections, filterNote(filter, categories, history.payments, accountNames), history)
    }
    val shownNow by rememberUpdatedState(history to rows)
    // The month the bar names: the one whose rows reach its lower edge.
    val month by remember {
        derivedStateOf {
            val list = shownNow.second
            val edge = header.heightPx
            val row = allScroll.layoutInfo.visibleItemsInfo.firstOrNull { it.offset + it.size > edge }
            row?.let { list.getOrNull(it.index)?.section } ?: list.firstOrNull()?.section
        }
    }
    // A fold left halfway when the list stops settles open or folded.
    LaunchedEffect(allScroll) {
        snapshotFlow { allScroll.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) header.settleBy()?.let { allScroll.animateScrollBy(it, tween(220, easing = FastOutSlowInEasing)) }
        }
    }
    // Read further back once the end of what is read comes near, until the oldest payment.
    LaunchedEffect(history.from, history.loaded, history.complete) {
        if (!history.loaded || history.complete) return@LaunchedEffect
        snapshotFlow {
            val info = allScroll.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - LOAD_AHEAD_ROWS
        }.first { it }
        onLoadOlder()
    }
    /** Scrolls the All list so [list]'s row at [index] sits under the bar; the newest month's rows open the header instead. */
    suspend fun reveal(list: List<TxnRow>, index: Int) {
        val first = list.firstOrNull { it is TxnRow.Day }?.section
        if (index < 0 || list[index].section == first) allScroll.scrollToItem(0) else allScroll.scrollToItem(index, -header.foldedPx)
    }
    var handledReveal by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(revealPaymentsRequest) {
        if (handledReveal != revealPaymentsRequest) {
            handledReveal = revealPaymentsRequest
            pager.scrollToPage(TxnTab.ALL.ordinal)
            // Home's month may not be read yet; it is asked for along with the request.
            val list = snapshotFlow { shownNow }.first { (read, _) -> read.loaded && (read.from <= revealMonth || read.complete) }.second
            reveal(list, list.indexOfFirst { it is TxnRow.Day && it.section.month <= revealMonth })
        }
    }
    // The payment a notification opened, scrolled to once it is read.
    var revealHash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(revealHash) {
        val hash = revealHash ?: return@LaunchedEffect
        withTimeoutOrNull(5_000) {
            val list = snapshotFlow { shownNow.second }.first { list -> list.any { it is TxnRow.Card && hash in it.payment.hashes } }
            reveal(list, list.indexOfFirst { it is TxnRow.Card && hash in it.payment.hashes })
        }
        revealHash = null
    }
    var filtering by rememberSaveable { mutableStateOf(false) }
    // Which refund groups show, by status name; Settled ones start folded into one row at the bottom.
    var refundStatuses by rememberSaveable { mutableStateOf(listOf(RefundStatus.ACTIVE.name, RefundStatus.SURPLUS.name)) }
    fun toggleStatus(status: RefundStatus) {
        refundStatuses = if (status.name in refundStatuses) refundStatuses - status.name else refundStatuses + status.name
    }
    var creating by rememberSaveable { mutableStateOf<GroupKind?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val editor = rememberPaymentEditor(actions, snackbar)
    val recurring by actions.recurring.collectAsStateWithLifecycle()
    DeletedGroupSnackbar(deletedGroup, snackbar, onUndoDeleteGroup, onDeletedShown)
    LaunchedEffect(opened) {
        if (opened != null) {
            pager.scrollToPage(TxnTab.ALL.ordinal)
            selectedHash = opened
            revealHash = opened
            onCloseOpened()
        }
    }
    val selected = history.payments.filter { p -> selection.any { it in p.hashes } }
    val selecting = selection.isNotEmpty()
    fun toggle(payment: Payment) {
        selection = if (selection.any { it in payment.hashes }) selection.filter { it !in payment.hashes } else selection + payment.txn.smsHash
    }
    BackHandler(enabled = selecting) { selection = emptyList() }

    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                LekhyaTopBar("${selected.size} selected", onBack = { selection = emptyList() }, navigationIcon = LekhyaIcons.Close, navigationLabel = "Clear selection")
            } else {
                Row(
                    Modifier.fillMaxWidth().background(Lekhya.Page).windowInsetsPadding(WindowInsets.statusBars).padding(start = 20.dp, end = 8.dp, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Transactions", Modifier.weight(1f), style = moneyStyle(18.0, 24.0, -0.3, FontWeight.SemiBold), color = Lekhya.Text)
                    IconAction(LekhyaIcons.Notifications, "Payment notifications", onOpenNotificationSettings)
                    IconAction(LekhyaIcons.Settings, "Settings", onOpenSettings)
                }
            }
        },
        bottomBar = {
            if (selecting) {
                SelectionActions(
                    selected = selected,
                    editor = editor,
                    categories = categories,
                    groups = groups.orEmpty(),
                    onCreateCategory = actions.createCategory,
                    onDone = { selection = emptyList() },
                )
            } else {
                bottomBar()
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            UnderlineTabs(
                TxnTab.entries.map { it to it.label },
                selected = TxnTab.entries[pager.currentPage],
                onSelect = { tab ->
                    if (tab.ordinal != pager.currentPage) {
                        selection = emptyList()
                        tappedPage = tab.ordinal
                    }
                    scope.launch { pager.animateScrollToPage(tab.ordinal) }
                },
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
                position = { pager.currentPage + pager.currentPageOffsetFraction },
            )
            // No swiping while payments are picked, so they stay in view with their actions.
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !selecting, key = { TxnTab.entries[it] }) { page ->
                when (TxnTab.entries[page]) {
                    TxnTab.ALL -> Box(Modifier.fillMaxSize()) {
                        TxnList(allScroll) {
                            items(rows, key = { it.key }, contentType = { it.contentType }) { row ->
                                when (row) {
                                    is TxnRow.Top -> Box(Modifier.height(with(LocalDensity.current) { header.openPx.toDp() }))
                                    is TxnRow.Note -> FilterNote(row.text, onClear = { onFilterChange(TxnFilter()) })
                                    is TxnRow.Month -> MonthHeading(row.section, Modifier.animateItem())
                                    is TxnRow.Day -> DayHeader(row.day)
                                    is TxnRow.Reading -> EmptyNote("Reading earlier months…")
                                    is TxnRow.Empty -> EmptyNote(row.text)
                                    is TxnRow.Card -> {
                                        val payment = row.payment
                                        PaymentCard(
                                            payee = payment.payeeName,
                                            date = formatCardDate(payment.txn.date),
                                            amount = signedRupees(payment.txn.amountPaise, payment.txn.type == "CREDIT"),
                                            credit = payment.txn.type == "CREDIT",
                                            category = payment.category?.category,
                                            note = payment.cardNote(),
                                            description = payment.description,
                                            counted = payment.countedPaise > 0 || payment.moneyBackPaise > 0,
                                            struck = payment.leftOutPaise > 0,
                                            faded = payment.leftOutPaise > 0,
                                            selected = selection.any { it in payment.hashes },
                                            bank = payment.payingBank,
                                            recurring = recurring?.seriesOf(payment) != null,
                                            onClick = { if (selecting) toggle(payment) else selectedHash = payment.txn.smsHash },
                                            onLongClick = { toggle(payment) },
                                            onCategoryClick = { if (selecting) toggle(payment) else categoryHash = payment.txn.smsHash },
                                            modifier = Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                                        )
                                    }
                                }
                            }
                        }
                        MonthHeader(
                            header,
                            month ?: MonthGroup(YearMonth.now(zone), emptyList()),
                            action = { FiltersButton(filter.count, onClick = { filtering = true }) },
                        )
                    }
                    TxnTab.GROUPS -> TxnList(groupsScroll) {
                        val list = groups?.filter { !it.group.refund }
                        if (list != null && list.isEmpty()) item { EmptyNote("No groups yet. Long-press payments to group them, or make one here.") }
                        items(list.orEmpty(), key = { "group-${it.group.id}" }) { summary ->
                            Box(Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                                GroupCard(
                                    name = summary.group.name,
                                    range = summary.first?.let { formatShortRange(it, summary.last ?: it) } ?: "Empty",
                                    amount = formatRupees(summary.totals.spentPaise),
                                    note = groupNote(summary),
                                    pillIcon = LekhyaIcons.Folder,
                                    pill = plural(summary.payments, "payment"),
                                    onClick = { onOpen(Screen.of(summary.group)) },
                                )
                            }
                        }
                        item {
                            PillButton(
                                "New group",
                                onClick = { creating = GroupKind.GROUP },
                                style = PillStyle.DASHED,
                                icon = LekhyaIcons.Add,
                                height = 44.dp,
                                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                            )
                        }
                    }
                    TxnTab.REFUNDS -> TxnList(refundsScroll) {
                        val list = groups?.filter { it.group.refund }
                        if (list != null && list.isEmpty()) {
                            item { EmptyNote("No refund groups yet. They hold a payment and the money that comes back for it.") }
                        }
                        val byStatus = list.orEmpty().groupBy { it.refundStatus() }
                        val settled = byStatus[RefundStatus.SETTLED].orEmpty()
                        val settledOpen = RefundStatus.SETTLED.name in refundStatuses
                        if (!list.isNullOrEmpty()) {
                            item(key = "refund-statuses") {
                                Row(
                                    Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    RefundStatus.entries.forEach { status ->
                                        FilterPill(
                                            "${status.label} ${byStatus[status].orEmpty().size}",
                                            selected = status.name in refundStatuses,
                                            onClick = { toggleStatus(status) },
                                        )
                                    }
                                }
                            }
                        }
                        val open = list.orEmpty().filter { it.refundStatus() != RefundStatus.SETTLED && it.refundStatus().name in refundStatuses }
                        items(open, key = { "group-${it.group.id}" }) { summary ->
                            RefundGroupCard(summary, onOpen, Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp))
                        }
                        if (!list.isNullOrEmpty() && open.isEmpty() && settled.isEmpty()) item { EmptyNote("No refund groups with these statuses.") }
                        if (settled.isNotEmpty()) {
                            item(key = "settled-fold") {
                                SettledFold(settled.size, open = settledOpen, onClick = { toggleStatus(RefundStatus.SETTLED) }, modifier = Modifier.animateItem())
                            }
                            if (settledOpen) {
                                items(settled, key = { "group-${it.group.id}" }) { summary ->
                                    RefundGroupCard(summary, onOpen, Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp))
                                }
                            }
                        }
                        item {
                            PillButton(
                                "New refund group",
                                onClick = { creating = GroupKind.REFUND },
                                style = PillStyle.DASHED,
                                icon = LekhyaIcons.Add,
                                height = 44.dp,
                                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    if (filtering) {
        val filterPayments = allPayments()
        FiltersSheet(
            payments = filterPayments ?: history.payments,
            complete = filterPayments != null || history.complete,
            filter = filter,
            categories = categories,
            accountNames = accountNames,
            onFilterChange = onFilterChange,
            onDismiss = { filtering = false },
        )
    }
    creating?.let { kind ->
        val refund = kind == GroupKind.REFUND
        GroupNameDialog(
            title = if (refund) "New refund group" else "New group",
            initial = "",
            confirm = "Create",
            onConfirm = { name ->
                creating = null
                scope.launch { onCreateGroup(name, kind)?.let { onOpen(Screen.of(it)) } }
            },
            onDismiss = { creating = null },
            refund = refund,
        )
    }
    // Looked up in everything read, not the filtered list, so the sheet stays open when its payment leaves the filter.
    history.payments.firstOrNull { selectedHash in it.hashes }?.let { payment ->
        EditablePaymentSheet(
            payment = payment,
            editor = editor,
            actions = actions,
            snackbar = snackbar,
            refreshKey = history.payments,
            categories = categories,
            groups = groups.orEmpty(),
            onDismiss = { selectedHash = null },
            onOpenGroup = { group ->
                selectedHash = null
                onOpen(Screen.of(group))
            },
        )
    }
    history.payments.firstOrNull { categoryHash in it.hashes }?.let { payment ->
        PaymentCategoryPicker(payment, categories, editor, actions.createCategory, onDismiss = { categoryHash = null })
    }
    PaymentEditorDialogs(editor)
}

/** How many rows before the end of the All list reading further back starts. */
private const val LOAD_AHEAD_ROWS = 30

/** A row of the All list. [section] is the month it belongs to, which the bar names while the row is at its edge. */
private sealed interface TxnRow {
    val key: String
    val contentType: String
    val section: MonthGroup?

    /** Room for the open header, which is drawn over it. */
    class Top(override val section: MonthGroup?) : TxnRow {
        override val key get() = "top"
        override val contentType get() = "top"
    }

    class Note(val text: String, override val section: MonthGroup?) : TxnRow {
        override val key get() = "note"
        override val contentType get() = "note"
    }

    /** A month's heading; the newest month has the header instead. */
    class Month(override val section: MonthGroup) : TxnRow {
        override val key get() = "month-${section.month}"
        override val contentType get() = "month"
    }

    class Day(val day: DayGroup, override val section: MonthGroup) : TxnRow {
        override val key get() = "day-${day.day}"
        override val contentType get() = "day"
    }

    class Card(val payment: Payment, override val section: MonthGroup) : TxnRow {
        override val key get() = "payment-${payment.txn.smsHash}"
        override val contentType get() = "payment"
    }

    /** At the end while older months are still to be read. */
    class Reading(override val section: MonthGroup?) : TxnRow {
        override val key get() = "reading"
        override val contentType get() = "note"
    }

    class Empty(val text: String) : TxnRow {
        override val key get() = "empty"
        override val contentType get() = "note"
        override val section: MonthGroup? get() = null
    }
}

/** The All list's rows: the header's room, [note], then each month of [sections] by day, and how reading stands. */
private fun txnRows(sections: List<MonthGroup>, note: String?, history: HistoryState): List<TxnRow> = buildList {
    val first = sections.firstOrNull()
    add(TxnRow.Top(first))
    note?.let { add(TxnRow.Note(it, first)) }
    sections.forEachIndexed { i, section ->
        if (i > 0) add(TxnRow.Month(section))
        section.days.forEach { day ->
            add(TxnRow.Day(day, section))
            day.payments.forEach { add(TxnRow.Card(it, section)) }
        }
    }
    when {
        !history.loaded -> Unit
        !history.complete -> add(TxnRow.Reading(sections.lastOrNull()))
        sections.isEmpty() -> add(TxnRow.Empty(if (history.payments.isEmpty()) "No bank transactions yet." else "Nothing matches this filter."))
    }
}

/** One of the Transactions tab's lists, a page of its pager. */
@Composable
private fun TxnList(state: LazyListState, content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 20.dp), content = content)
}

/** A day's header in the All list: "Mon 12 Oct · ₹1,240 spent", or only the day when it has no spend. */
@Composable
private fun DayHeader(group: DayGroup) {
    val spent = group.spentPaise.takeIf { it > 0 }?.let { " · ${formatWholeRupees(it)} spent" }.orEmpty()
    Text(
        formatDayHeader(group.day) + spent,
        Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp),
        style = textStyle(13.0, FontWeight.SemiBold),
        color = Lekhya.Text3,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The Filters button: outlined, or lavender with the number of filters on. */
@Composable
private fun FiltersButton(count: Int, onClick: () -> Unit) {
    val on = count > 0
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .height(36.dp)
            .clip(shape)
            .background(if (on) Lekhya.Accent else Color.Transparent)
            .border(1.dp, if (on) Lekhya.Accent else Lekhya.OutlineStrong, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(LekhyaIcons.Tune, null, Modifier.size(18.dp), tint = if (on) Lekhya.OnAccent else Lekhya.Text2)
        Text(if (on) "Filters · $count" else "Filters", style = textStyle(13.0, FontWeight.SemiBold), color = if (on) Lekhya.OnAccent else Lekhya.Text2)
    }
}

/** What the list is filtered to, in a lavender strip with Clear. */
@Composable
private fun FilterNote(text: String, onClear: () -> Unit) {
    Row(
        Modifier
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Lekhya.AccentWash)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(LekhyaIcons.FilterList, null, Modifier.size(18.dp), tint = Lekhya.OnAccentWash)
        Text(text, Modifier.weight(1f), style = textStyle(13.0), color = Lekhya.OnAccentWash, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("Clear", Modifier.clickable(role = Role.Button, onClick = onClear), style = textStyle(13.0, FontWeight.SemiBold), color = Lekhya.Accent)
    }
}

/** The filter's name for payments whose bank is unknown. */
private const val OTHER_BANK = "Other"

/** What an account filter is called: the user's name, else Lekhya's label, else "Unknown account". */
fun accountLabel(key: String, names: Map<String, String>): String =
    names[key] ?: AccountKey.parse(key)?.label ?: AccountSpend.UNKNOWN

/** "Week of 8–14 Oct · Food & dining · Money out"; null when no filter is on. */
private fun filterNote(filter: TxnFilter, categories: List<CategoryEntity>, payments: List<Payment>, accountNames: Map<String, String>): String? {
    if (filter.count == 0) return null
    val byId = (categories + payments.mapNotNull { it.category }.flatMap { listOfNotNull(it.parent, it.category) }).associateBy { it.id }
    return listOfNotNull(
        filter.week?.let { "Week of ${it.label}" },
        filter.categories.takeIf { it.isNotEmpty() }?.joinToString(", ") { id ->
            if (id == CategoryFilter.UNCATEGORIZED) "Uncategorized" else byId[id]?.shortName ?: "A category"
        },
        filter.direction.takeIf { it != Direction.ALL }?.label,
        filter.accounts.takeIf { it.isNotEmpty() }?.joinToString(", ") { accountLabel(it, accountNames) },
        filter.banks.takeIf { it.isNotEmpty() }?.joinToString(", ") { it?.label ?: OTHER_BANK },
        filter.only.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.label },
        amountNote(filter),
    ).joinToString(" · ")
}

private fun amountNote(filter: TxnFilter): String? = when {
    filter.minRupees != null && filter.maxRupees != null -> "₹${filter.minRupees}–₹${filter.maxRupees}"
    filter.minRupees != null -> "₹${filter.minRupees} or more"
    filter.maxRupees != null -> "Up to ₹${filter.maxRupees}"
    else -> null
}

/** A group card's grey line: what came in, and what is left out. */
private fun groupNote(summary: GroupSummary): String? = listOfNotNull(
    summary.totals.receivedPaise.takeIf { it > 0 }?.let { "${formatRupees(it)} in" },
    summary.totals.excludedCount.takeIf { it > 0 }?.let { "${plural(it, "payment")} left out" },
).joinToString(" · ").ifEmpty { null }

/** A refund group card's grey line: "Yours ₹1,080.00 of ₹3,000.00 paid", or "Costs you ₹800.00". */
private fun refundCardNote(summary: GroupSummary): String? {
    val money = summary.money ?: return null
    if (summary.payments == 0) return null
    return if (money.owedPaise > 0) {
        "Others owe ${formatRupees(money.owedPaise)} · costs you ${formatRupees(money.yourCostPaise)}"
    } else {
        "Costs you ${formatRupees(money.yourCostPaise)}"
    }
}

private val RefundStatus.label: String
    get() = when (this) {
        RefundStatus.ACTIVE -> "Active"
        RefundStatus.SURPLUS -> "Surplus"
        RefundStatus.SETTLED -> "Settled"
    }

/** Which status filter a refund group falls under: an empty one waits for payments, so it is Active. */
private fun GroupSummary.refundStatus(): RefundStatus = money?.takeIf { payments > 0 }?.status ?: RefundStatus.ACTIVE

/** A refund group's card on the Refund groups tab; it opens the group's page. */
@Composable
private fun RefundGroupCard(summary: GroupSummary, onOpen: (Screen) -> Unit, modifier: Modifier) {
    val (icon, status) = refundStatus(summary)
    Box(modifier) {
        GroupCard(
            name = summary.group.name,
            range = summary.first?.let { formatShortRange(it, summary.last ?: it) } ?: "Empty",
            amount = formatRupees(summary.money?.paidPaise ?: summary.totals.spentPaise),
            note = refundCardNote(summary),
            pillIcon = icon,
            pill = status,
            onClick = { onOpen(Screen.of(summary.group)) },
        )
    }
}

/** "Settled (4)" under the open refund groups, with a chevron; tapping it shows or folds the settled ones. */
@Composable
private fun SettledFold(count: Int, open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val turn by animateFloatAsState(if (open) 90f else 0f, label = "Settled chevron")
    Row(
        modifier
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = if (open) "Fold settled groups" else "Show settled groups", onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(LekhyaIcons.ChevronRight, null, Modifier.size(20.dp).rotate(turn), tint = Lekhya.Text3)
        Text("Settled ($count)", style = textStyle(13.0, FontWeight.SemiBold), color = Lekhya.Text3)
    }
}

/** A refund group card's pill: Active with what is pending, Settled, or Surplus with what came beyond. */
private fun refundStatus(summary: GroupSummary): Pair<ImageVector, String> {
    val money = summary.money
    return when {
        summary.payments == 0 || money == null -> LekhyaIcons.Folder to "Empty"
        money.status == RefundStatus.SURPLUS -> LekhyaIcons.Add to "Surplus ${formatWholeRupees(money.surplusPaise)}"
        money.status == RefundStatus.ACTIVE -> LekhyaIcons.Schedule to "Active · ${formatWholeRupees(money.pendingPaise)} pending"
        else -> LekhyaIcons.Check to "Settled"
    }
}

/** "28 Sep – 7 Oct", or "2 Sep" for one day. */
fun formatShortRange(first: Long, last: Long): String {
    val a = formatDay(first)
    val b = formatDay(last)
    return if (a == b) a else "$a – $b"
}

/**
 * The full Filters sheet: direction, category, account, bank, "only show" and an amount range, over every month of the
 * list. Choices apply as they are made; the button at the bottom says how many payments match and closes the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FiltersSheet(
    payments: List<Payment>,
    complete: Boolean,
    filter: TxnFilter,
    categories: List<CategoryEntity>,
    accountNames: Map<String, String>,
    onFilterChange: (TxnFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    // Only a count of everything is worth showing; while older months are unread it would come up short.
    val matching = payments.count { filter.shows(it) }.takeIf { complete }
    // The categories of the payments read, each followed by its subcategories, and any picked before.
    val inMonth = payments.mapNotNull { it.category }.flatMap { listOfNotNull(it.parent, it.category) }
    val offered = (inMonth + categories.filter { it.id in filter.categories }).distinctBy { it.id }.let { all ->
        val ids = all.map { it.id }.toSet()
        val subs = all.filter { it.parentId in ids }.groupBy { it.parentId }
        all.filter { it.parentId !in ids }.flatMap { listOf(it) + subs[it.id].orEmpty() }
    }
    val anyUncategorized = payments.any { it.category == null } || CategoryFilter.UNCATEGORIZED in filter.categories
    // Known accounts by name, then the payments whose account is unknown.
    val accounts = (payments.map { TxnFilter.accountOf(it) } + filter.accounts).distinct()
        .sortedWith(compareBy<String> { it == TxnFilter.UNKNOWN_ACCOUNT }.thenBy { accountLabel(it, accountNames) })
    // Listed banks in their order, then "Other" for payments whose bank is unknown.
    val banks = (payments.map { it.payingBank } + filter.banks).distinct().sortedBy { it?.ordinal ?: Int.MAX_VALUE }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Lekhya.Page,
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.94f)) {
            LekhyaTopBar("Filters", onBack = onDismiss, navigationIcon = LekhyaIcons.Close, navigationLabel = "Close") {
                Text(
                    "Reset",
                    Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .clickable(role = Role.Button) { onFilterChange(TxnFilter()) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    style = textStyle(14.0, FontWeight.SemiBold),
                    color = Lekhya.Accent,
                )
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SectionLabel("Direction")
                Segmented(Direction.entries.map { it to it.label }, filter.direction, { onFilterChange(filter.copy(direction = it)) })
                if (offered.isNotEmpty() || anyUncategorized) {
                    SectionLabel("Category")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        offered.forEach { category ->
                            val on = category.id in filter.categories
                            FilterPill(
                                category.shortName,
                                selected = on,
                                onClick = { onFilterChange(filter.copy(categories = filter.categories.toggle(category.id))) },
                                leading = { tint -> CategoryGlyph(category, 17.dp, tint = if (on) tint else null) },
                            )
                        }
                        if (anyUncategorized) {
                            val on = CategoryFilter.UNCATEGORIZED in filter.categories
                            FilterPill(
                                "Uncategorized",
                                selected = on,
                                onClick = { onFilterChange(filter.copy(categories = filter.categories.toggle(CategoryFilter.UNCATEGORIZED))) },
                                leading = { tint -> Icon(LekhyaIcons.Category, null, Modifier.size(17.dp), tint = if (on) tint else Lekhya.Text4) },
                            )
                        }
                    }
                }
                // Only unknown accounts are nothing to tell apart.
                if (accounts.any { it != TxnFilter.UNKNOWN_ACCOUNT }) {
                    SectionLabel("Account")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { account ->
                            val bank = AccountKey.parse(account)?.listedBank
                            FilterPill(
                                accountLabel(account, accountNames),
                                selected = account in filter.accounts,
                                onClick = { onFilterChange(filter.copy(accounts = filter.accounts.toggle(account))) },
                                leading = bank?.let { { _ -> BankMark(it, size = 17.dp) } },
                            )
                        }
                    }
                }
                // One bank, or only unknown ones, is nothing to tell apart.
                if (banks.size > 1 || filter.banks.isNotEmpty()) {
                    SectionLabel("Bank")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        banks.forEach { bank ->
                            FilterPill(
                                bank?.label ?: OTHER_BANK,
                                selected = bank in filter.banks,
                                onClick = { onFilterChange(filter.copy(banks = filter.banks.toggle(bank))) },
                                leading = if (bank == null) null else { _ -> BankMark(bank, size = 17.dp) },
                            )
                        }
                    }
                }
                SectionLabel("Only show")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OnlyShow.entries.forEach { only ->
                        FilterPill(only.label, selected = only in filter.only, onClick = { onFilterChange(filter.copy(only = filter.only.toggle(only))) })
                    }
                }
                filter.week?.let { week ->
                    SectionLabel("Week")
                    FilterPill(week.label, selected = true, onClick = { onFilterChange(filter.copy(week = null)) })
                }
                SectionLabel("Amount")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AmountField("Min ₹", "0", filter.minRupees, { onFilterChange(filter.copy(minRupees = it)) }, Modifier.weight(1f))
                    AmountField("Max ₹", "Any", filter.maxRupees, { onFilterChange(filter.copy(maxRupees = it)) }, Modifier.weight(1f))
                }
            }
            Column {
                HorizontalDivider(color = Lekhya.Raised)
                PillButton(
                    matching?.let { "Show ${plural(it, "payment")}" } ?: "Show payments",
                    onClick = onDismiss,
                    style = PillStyle.ACCENT,
                    height = 52.dp,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp),
                )
            }
        }
    }
}

private fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value

/** A whole-rupee amount field for the range: [label] before it, [hint] when empty. */
@Composable
private fun AmountField(label: String, hint: String, value: Long?, onChange: (Long?) -> Unit, modifier: Modifier) {
    Row(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Lekhya.Panel)
            .border(1.dp, Lekhya.Outline, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, style = textStyle(13.0), color = Lekhya.Text4)
        Box(Modifier.weight(1f)) {
            if (value == null) Text(hint, style = moneyStyle(15.0, 20.0), color = Lekhya.Dim)
            BasicTextField(
                value = value?.toString().orEmpty(),
                onValueChange = { text -> onChange(text.filter(Char::isDigit).take(9).toLongOrNull()) },
                singleLine = true,
                textStyle = moneyStyle(15.0, 20.0).copy(color = Lekhya.Text),
                cursorBrush = SolidColor(Lekhya.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * [PaymentSheet] for [payment], its changes made through [editor]. [onOpenGroup] opens one of the payment's groups;
 * on a group's own page, [pageGroupId], its row offers Remove instead.
 */
@Composable
fun EditablePaymentSheet(
    payment: Payment,
    editor: PaymentEditor,
    actions: PaymentActions,
    snackbar: SnackbarHostState,
    refreshKey: Any?,
    categories: List<CategoryEntity>,
    groups: List<GroupSummary>,
    onDismiss: () -> Unit,
    onOpenGroup: (GroupEntity) -> Unit,
    pageGroupId: Long? = null,
) {
    val recurring by actions.recurring.collectAsStateWithLifecycle()
    val accountNames by actions.accountNames.collectAsStateWithLifecycle()
    PaymentSheet(
        payment = payment,
        snackbar = snackbar,
        onDismiss = onDismiss,
        onCountedChange = { counted ->
            editor.setCounted(listOf(payment), counted, if (counted) "Counted in totals" else "Left out of totals", haptic = null)
        },
        transferPairFor = actions.transferPairFor,
        onExcludePair = { pair -> editor.setCounted(listOf(pair), false, "Credit left out of totals too") },
        refreshKey = refreshKey,
        categories = categories,
        onChooseCategory = { id -> editor.chooseCategory(payment, id) },
        onCreateCategory = actions.createCategory,
        onSetDescription = { text -> editor.setDescription(payment, text) },
        groups = groups,
        onPickGroup = { target, kind -> editor.addToGroup(listOf(payment), target, kind = kind) },
        onRemoveFromGroup = { kind ->
            (if (kind == GroupKind.REFUND) payment.refundGroup else payment.group)?.let { editor.removeFromGroup(listOf(payment), it.name, kind) }
        },
        onOpenGroup = onOpenGroup,
        pageGroupId = pageGroupId,
        refundOptions = actions.refundOptions,
        onLinkRefund = { purchase -> editor.linkRefund(payment, purchase) },
        onUnlink = editor::unlink,
        onDismissRefund = { purchase -> editor.dismissRefund(payment, purchase) },
        onSetLinkAmount = editor::setLinkAmount,
        recurring = recurring?.seriesOf(payment),
        onRecurringChange = if (payment.txn.type == "DEBIT" && payment.payeeKey != null) { on -> editor.setRecurring(payment, on) } else null,
        accountName = payment.account?.let { accountNames[it.text] },
    )
}

/**
 * What multi-select does with the [selected] payments: put them in a group (linking two is a group of two), in a
 * refund group, in a category, or out of the totals (back in, when all of them are out already). [onDone] ends the
 * selection.
 */
@Composable
private fun SelectionActions(
    selected: List<Payment>,
    editor: PaymentEditor,
    categories: List<CategoryEntity>,
    groups: List<GroupSummary>,
    onCreateCategory: CategoryCreator,
    onDone: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf<SelectionPick?>(null) }
    val allLeftOut = selected.isNotEmpty() && selected.none { it.counted }
    BottomAppBar(containerColor = Lekhya.Panel) {
        TextButton(onClick = { picking = SelectionPick.GROUP }, Modifier.weight(1f), enabled = selected.isNotEmpty()) {
            Text(if (selected.size == 2) "Link" else "Group")
        }
        TextButton(onClick = { picking = SelectionPick.REFUND }, Modifier.weight(1f), enabled = selected.isNotEmpty()) {
            Text("Refund group", textAlign = TextAlign.Center)
        }
        TextButton(onClick = { picking = SelectionPick.CATEGORY }, Modifier.weight(1f), enabled = selected.isNotEmpty()) { Text("Category") }
        TextButton(
            onClick = {
                val n = plural(selected.size, "payment")
                editor.setCounted(selected, allLeftOut, if (allLeftOut) "$n counted in totals" else "$n left out of totals")
                onDone()
            },
            Modifier.weight(1f),
            enabled = selected.isNotEmpty(),
        ) { Text(if (allLeftOut) "Count" else "Exclude") }
    }
    when (picking) {
        SelectionPick.GROUP -> GroupPicker(
            groups = groups.filter { !it.group.refund },
            current = selected.map { it.group?.id }.distinct().singleOrNull(),
            suggestedName = GroupNames.suggest(selected, ZoneId.systemDefault()),
            onPick = { target ->
                picking = null
                editor.addToGroup(selected, target, onAdded = { onDone() })
            },
            onRemove = null,
            onDismiss = { picking = null },
        )
        SelectionPick.REFUND -> GroupPicker(
            groups = groups.filter { it.group.refund },
            current = selected.map { it.refundGroup?.id }.distinct().singleOrNull(),
            suggestedName = GroupNames.suggest(selected, ZoneId.systemDefault()),
            onPick = { target ->
                picking = null
                editor.addToGroup(selected, target, onAdded = { onDone() }, kind = GroupKind.REFUND)
            },
            onRemove = null,
            onDismiss = { picking = null },
            refund = true,
        )
        SelectionPick.CATEGORY -> CategoryPicker(
            type = selected.map { it.txn.type }.distinct().singleOrNull(),
            categories = categories,
            selected = selected.map { it.category?.category?.id }.distinct().singleOrNull(),
            onPick = { id ->
                picking = null
                editor.setCategory(selected, id)
                onDone()
            },
            onCreate = onCreateCategory,
            onDismiss = { picking = null },
        )
        null -> Unit
    }
}

private enum class SelectionPick { GROUP, REFUND, CATEGORY }

/** The reason a payment is left out, or that the user counted a card bill payment, and its money back. */
fun Payment.note(): String? = listOfNotNull(
    when {
        exclusion == ExclusionSource.USER -> "excluded by you"
        exclusion == ExclusionSource.CARD_BILL -> "Left out · card bill payment"
        exclusion == ExclusionSource.CATEGORY -> "excluded by its category"
        cardBill -> "card bill payment · counted by you"
        else -> null
    },
    // The reason it is left out says enough; a counted split payment says "split 3 ways · yours ₹1,000.00".
    refundNote()?.takeIf { counted },
    moneyBackNote(),
).joinToString(" · ").ifEmpty { null }

/** A card's grey line: the payment's group, then [note]. A group is a label, not a category, so it is plain text. */
fun Payment.cardNote(): String? = listOfNotNull(group?.let { "In ${it.name}" }, note()).joinToString(" · ").ifEmpty { null }

/**
 * One transaction as a card in a list, with room around it. A payment that is not [counted] is greyed; [note] says
 * why. [subtitle] replaces the note and hides the category, for lists that are not about payments (Debug).
 * [onLongClick] starts multi-select, and a [selected] card is highlighted.
 */
@Composable
fun TransactionRow(
    txn: TransactionEntity,
    onClick: () -> Unit,
    subtitle: String? = null,
    counted: Boolean = txn.status == TxnStatus.COUNTED.name,
    note: String? = null,
    category: CategoryEntity? = null,
    group: String? = null,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    description: String? = null,
    bank: Bank? = Bank.named(txn.payingBank),
) {
    PaymentCard(
        payee = txn.merchant ?: txn.bank ?: txn.sender,
        date = formatCardDate(txn.date),
        amount = signedRupees(txn.amountPaise, txn.type == "CREDIT"),
        credit = txn.type == "CREDIT",
        category = category,
        note = subtitle ?: listOfNotNull(group?.let { "In $it" }, note).joinToString(" · ").ifEmpty { null },
        description = description,
        counted = counted,
        selected = selected,
        showCategory = subtitle == null,
        bank = bank,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
fun SmsDetailDialog(txn: TransactionEntity, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text(txn.sender) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer { Text(txn.rawBody, style = MaterialTheme.typography.bodyMedium) }
                HorizontalDivider()
                Text(
                    listOfNotNull(
                        "${txn.type.lowercase()} ${formatRupees(txn.amountPaise)}",
                        formatDateTime(txn.date),
                        txn.accountLast4?.let { "Account ••$it" },
                        txn.merchant?.let { "Merchant $it" },
                        txn.refNo?.let { "Ref $it" },
                        "Status ${txn.status.lowercase()}" +
                            (txn.duplicateRule?.let { " ($it, merged into #${txn.duplicateOf})" } ?: ""),
                    ).joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    )
}
