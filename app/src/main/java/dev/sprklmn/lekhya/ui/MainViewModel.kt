package dev.sprklmn.lekhya.ui

import android.app.Application
import android.content.Context
import android.os.Build
import android.provider.Telephony
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.sprklmn.lekhya.data.AccountBreakdown
import dev.sprklmn.lekhya.data.AccountSpend
import dev.sprklmn.lekhya.data.AccountUse
import dev.sprklmn.lekhya.data.CategoryBreakdown
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.CategoryRuleEntity
import dev.sprklmn.lekhya.data.CategorySpend
import dev.sprklmn.lekhya.data.GroupDetail
import dev.sprklmn.lekhya.data.GroupEntity
import dev.sprklmn.lekhya.data.GroupKind
import dev.sprklmn.lekhya.data.GroupSummary
import dev.sprklmn.lekhya.data.MonthRange
import dev.sprklmn.lekhya.data.MonthTotals
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RecurringMode
import dev.sprklmn.lekhya.data.RecurringOverview
import dev.sprklmn.lekhya.data.RejectionEntity
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.RuleUse
import dev.sprklmn.lekhya.data.TransactionEntity
import dev.sprklmn.lekhya.data.Uncategorized
import dev.sprklmn.lekhya.data.UncategorizedPayee
import dev.sprklmn.lekhya.notify.NotificationCheckStore
import dev.sprklmn.lekhya.notify.NotificationSettings
import dev.sprklmn.lekhya.notify.ReplacedSmsStore
import dev.sprklmn.lekhya.notify.SmsNotificationListener
import dev.sprklmn.lekhya.notify.TxnNotifier
import dev.sprklmn.lekhya.parser.RejectReason
import dev.sprklmn.lekhya.parser.SmsParser
import dev.sprklmn.lekhya.sms.InboxScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class MonthState(
    val month: YearMonth,
    val totals: MonthTotals,
    /** Counted and excluded payments, newest first. */
    val payments: List<Payment>,
    /** Counted spending per category, the uncategorized last. */
    val breakdown: List<CategorySpend> = emptyList(),
    /** Spent in the month before, to compare with; null until read. */
    val previousSpentPaise: Long? = null,
    /** Counted spending and money in per account, the unknown account last. */
    val accounts: List<AccountSpend> = emptyList(),
    /** The user's account names, by account key. */
    val accountNames: Map<String, String> = emptyMap(),
)

/**
 * What the Transactions list has read: every payment dated from [from] on, newest first. It reads further back as the
 * list scrolls; [complete] once [from] reaches the oldest payment. [loaded] is false until the first read.
 */
data class HistoryState(
    val from: YearMonth,
    val payments: List<Payment> = emptyList(),
    val complete: Boolean = false,
    val loaded: Boolean = false,
)

data class DebugState(
    /** Recognised non-transactions (OTP, future debits, reminders, failures, offers) and bank chatter. */
    val rejected: List<RejectionEntity> = emptyList(),
    /** Financial-looking messages the parser could not read. */
    val unparsed: List<RejectionEntity> = emptyList(),
    /** Duplicates paired with the transaction each was merged into. */
    val duplicates: List<Pair<TransactionEntity, TransactionEntity?>> = emptyList(),
)

/** The Debug screen's SMS notification check: the current state, then the recorded sweeps, newest first. */
data class SmsCheckState(val status: String = "", val sweeps: List<String> = emptyList()) {
    /** Everything, as copied to the clipboard. */
    val text: String get() = (listOf(status) + sweeps).joinToString("\n")
}

/** Payment notifications: the in-app switch and the two optional permissions behind it. */
data class NotificationState(
    /** The in-app switch. */
    val enabled: Boolean = false,
    /** The one-time offer on the Monthly screen has not been answered yet. */
    val offer: Boolean = false,
    /** Lekhya's notifications can show (POST_NOTIFICATIONS on Android 13+, not blocked in settings). */
    val canPost: Boolean = false,
    /** Notification access is granted, so the SMS app's notification can be dismissed. */
    val listenerAccess: Boolean = false,
)

sealed interface ScanState {
    data object Idle : ScanState
    data object Running : ScanState
    data class Done(val summary: Repository.ScanSummary) : ScanState
    /**
     * [message] is for the user; [detail] is the technical cause, shown on Diagnostics. [reparse] says which of the
     * two runs failed, so it can be tried again.
     */
    data class Failed(val message: String, val detail: String? = null, val reparse: Boolean = false) : ScanState

    /** Re-parsing the stored messages with the current parser. */
    data object Reparsing : ScanState
    data class Reparsed(val summary: Repository.ReparseSummary) : ScanState
}

/** True while a scan or re-parse runs, so neither starts twice. */
val ScanState.busy: Boolean get() = this == ScanState.Running || this == ScanState.Reparsing

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = Repository.get(app)
    private val scanner = InboxScanner(app, repository)
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val notificationSettings = NotificationSettings(app)

    private val month = MutableStateFlow(YearMonth.now())

    val monthState: StateFlow<MonthState> = month
        .flatMapLatest { m ->
            val zone = ZoneId.systemDefault()
            val range = MonthRange.of(m, zone)
            val previous = MonthRange.of(m.minusMonths(1), zone)
            combine(repository.paymentsIn(range), repository.paymentsIn(previous), repository.accountNames()) { payments, before, names ->
                MonthState(
                    month = m,
                    totals = MonthTotals.of(payments, range),
                    payments = payments,
                    breakdown = CategoryBreakdown.of(payments, range),
                    previousSpentPaise = MonthTotals.of(before, previous).spentPaise,
                    accounts = AccountBreakdown.of(payments, range, names),
                    accountNames = names,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonthState(month.value, MonthTotals(0, 0, 0), emptyList()))

    /** The oldest month the Transactions list reads; [loadOlder] moves it back. */
    private val historyFrom = MutableStateFlow(YearMonth.now().minusMonths(HISTORY_FIRST_MONTHS - 1))

    val history: StateFlow<HistoryState> = historyFrom
        .flatMapLatest { from ->
            val start = MonthRange.of(from, ZoneId.systemDefault()).start
            combine(repository.paymentsSince(start), repository.oldestPaymentDate()) { payments, oldest ->
                HistoryState(from, payments, complete = oldest == null || oldest >= start, loaded = true)
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryState(historyFrom.value))

    /** Reads [HISTORY_STEP_MONTHS] more months back, once the last read is in and there is more. */
    fun loadOlder() {
        val shown = history.value
        if (!shown.loaded || shown.complete || shown.from != historyFrom.value) return
        historyFrom.value = shown.from.minusMonths(HISTORY_STEP_MONTHS)
    }

    /** Makes the Transactions list read back to [month] at least. */
    fun showHistoryFrom(month: YearMonth) {
        if (month < historyFrom.value) historyFrom.value = month
    }

    /** The categories to pick from, the most recently used first. */
    val categories: StateFlow<List<CategoryEntity>> =
        repository.categoryOptions().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Every payment resolved, shared by the Categories, rules and uncategorized payees screens while one is shown. */
    private val overview = repository.categoryOverview()
        .flowOn(Dispatchers.Default)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    val categoriesState: StateFlow<CategoriesState> = overview
        .map { CategoriesState(it.categories, it.uses()) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CategoriesState())

    /** The rules with how many payments each categorizes; null until worked out. */
    val ruleUses: StateFlow<List<RuleUse>?> = overview
        .map { it.ruleUses() }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The payees of uncategorized payments; null until worked out. */
    val uncategorized: StateFlow<Uncategorized?> = overview
        .map { it.uncategorized() }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Every group with its totals, the one with the latest payment first; null until read. */
    val groups: StateFlow<List<GroupSummary>?> = repository.groupSummaries()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Every payment resolved, for the add-payments picker while it shows; null until read. */
    val allPayments: StateFlow<List<Payment>?> = repository.allPayments()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Every recurring payment Lekhya spotted or the user marked; null until worked out. */
    val recurring: StateFlow<RecurringOverview?> = repository.recurring()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The user's account names, by account key. */
    val accountNames: StateFlow<Map<String, String>> =
        repository.accountNames().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Every account seen in a payment, with the user's names; null until worked out. */
    val accountUses: StateFlow<List<AccountUse>?> = repository.accountUses()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun nameAccount(key: String, name: String?): Repository.AccountNameUndo = repository.nameAccount(key, name)

    suspend fun undoAccountName(undo: Repository.AccountNameUndo) = repository.undo(undo)

    suspend fun setRecurring(payeeKey: String, mode: RecurringMode?): Repository.RecurringUndo = repository.setRecurring(payeeKey, mode)

    suspend fun undoRecurring(undo: Repository.RecurringUndo) = repository.undo(undo)

    /** Group [id]'s page; null once the group is gone. */
    fun groupDetail(id: Long): Flow<GroupDetail?> = repository.groupDetail(id).flowOn(Dispatchers.Default)

    val debugState: StateFlow<DebugState> = combine(
        repository.rejections(),
        repository.duplicates(),
        repository.mergeTargets(),
    ) { rejections, duplicates, targets ->
        val (unparsed, rejected) = rejections.partition {
            it.looksFinancial && runCatching { RejectReason.valueOf(it.reason).isParseFailure }.getOrDefault(true)
        }
        val byId = targets.associateBy { it.id }
        DebugState(rejected, unparsed, duplicates.map { it to it.duplicateOf?.let(byId::get) })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DebugState())

    private val _scanState = MutableStateFlow<ScanState>(ScanState.Idle)
    val scanState: StateFlow<ScanState> = _scanState.asStateFlow()

    /** True from a finished scan or re-parse until Home has told the user its result. */
    private val _scanResultUnseen = MutableStateFlow(false)
    val scanResultUnseen: StateFlow<Boolean> = _scanResultUnseen.asStateFlow()

    fun scanResultSeen() {
        _scanResultUnseen.value = false
    }

    /** Runs the failed scan or re-parse again. */
    fun retryScan() {
        if ((_scanState.value as? ScanState.Failed)?.reparse == true) reparse() else rescan()
    }

    private val _notificationState = MutableStateFlow(readNotificationState())
    val notificationState: StateFlow<NotificationState> = _notificationState.asStateFlow()

    private val _smsCheck = MutableStateFlow(SmsCheckState())
    val smsCheck: StateFlow<SmsCheckState> = _smsCheck.asStateFlow()

    /** The message hash of the payment a tapped notification opened, shown over the Monthly screen. */
    private val _opened = MutableStateFlow<String?>(null)
    val opened: StateFlow<String?> = _opened.asStateFlow()

    init {
        // After an update that changed the parsing rules, re-parse what is already stored once. Before the
        // first scan there is next to nothing stored, and a re-parse would hold up that scan.
        if (!prefs.getBoolean(KEY_INITIAL_SCAN_DONE, false)) {
            prefs.edit().putInt(KEY_RULES_VERSION, SmsParser.RULES_VERSION).apply()
        } else if (prefs.getInt(KEY_RULES_VERSION, 1) < SmsParser.RULES_VERSION) {
            reparse()
        }
        // What is no longer needed goes at each launch: the CSV files shared last time, Debug sweeps older than a
        // day, and the digits of OTPs stored before Lekhya masked them on arrival.
        viewModelScope.launch(Dispatchers.IO) {
            exportsDir(app).listFiles()?.forEach { it.delete() }
            NotificationCheckStore(app).prune()
            repository.maskStoredOtps()
        }
    }

    fun showMonth(newMonth: YearMonth) {
        month.value = newMonth
    }

    private val _filter = MutableStateFlow(TxnFilter())

    /** What the Transactions list shows; Home's week and category rows set it too. */
    val filter: StateFlow<TxnFilter> = _filter.asStateFlow()

    fun setFilter(filter: TxnFilter) {
        _filter.value = filter
    }

    /**
     * Runs the first-launch scan of the whole inbox once READ_SMS is granted. Installs that only ever scanned
     * the last 90 days run it once more after updating, to import the older history.
     */
    fun onSmsReadable() {
        if (!prefs.getBoolean(KEY_FULL_HISTORY_SCANNED, false)) rescan()
    }

    fun rescan() {
        if (_scanState.value.busy) return
        _scanState.value = ScanState.Running
        viewModelScope.launch {
            _scanState.value = try {
                val summary = scanner.scan()
                prefs.edit().putBoolean(KEY_INITIAL_SCAN_DONE, true).putBoolean(KEY_FULL_HISTORY_SCANNED, true).apply()
                ScanState.Done(summary)
            } catch (e: SecurityException) {
                ScanState.Failed("SMS permission is off. Allow it to scan the inbox.")
            } catch (e: Exception) {
                ScanState.Failed("Lekhya could not finish reading your messages.", e.message ?: e.javaClass.simpleName)
            }
            _scanResultUnseen.value = _scanState.value is ScanState.Done
        }
    }

    /** Re-parses every stored message with the current parser (Debug → Re-parse, and once after an update). */
    fun reparse() {
        if (_scanState.value.busy) return
        _scanState.value = ScanState.Reparsing
        viewModelScope.launch {
            _scanState.value = try {
                val summary = repository.reparseStored()
                prefs.edit().putInt(KEY_RULES_VERSION, SmsParser.RULES_VERSION).apply()
                ScanState.Reparsed(summary)
            } catch (e: Exception) {
                ScanState.Failed("Lekhya could not finish updating your payments.", e.message ?: e.javaClass.simpleName, reparse = true)
            }
            _scanResultUnseen.value = _scanState.value is ScanState.Reparsed
        }
    }

    /** Opens the payment a tapped notification is about, in its month. */
    fun openFromNotification(smsHash: String) {
        viewModelScope.launch {
            val txn = repository.forNotification(smsHash) ?: return@launch
            val at = YearMonth.from(Instant.ofEpochMilli(txn.date).atZone(ZoneId.systemDefault()))
            month.value = at
            showHistoryFrom(at)
            _opened.value = txn.smsHash
        }
    }

    fun closeOpened() {
        _opened.value = null
    }

    /** Re-reads the permissions, which can change in system settings while Lekhya is in the background. */
    fun refreshNotificationState() {
        _notificationState.value = readNotificationState()
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        notificationSettings.enabled = enabled
        // Switched off, Lekhya dismisses nothing, so it need not remember which SMS it replaced.
        if (!enabled) ReplacedSmsStore(getApplication()).clear()
        refreshNotificationState()
    }

    /** Answers the one-time offer: [enabled] for "Turn on", false for "Not now". */
    fun answerNotificationOffer(enabled: Boolean) {
        notificationSettings.offerAnswered = true
        setNotificationsEnabled(enabled)
    }

    var postPermissionAsked: Boolean
        get() = notificationSettings.postPermissionAsked
        set(value) {
            notificationSettings.postPermissionAsked = value
        }

    private fun readNotificationState(): NotificationState {
        val app = getApplication<Application>()
        return NotificationState(
            enabled = notificationSettings.enabled,
            offer = !notificationSettings.offerAnswered,
            canPost = TxnNotifier.canPost(app),
            listenerAccess = SmsNotificationListener.hasAccess(app),
        )
    }

    /** Re-reads the SMS notification check for the Debug screen. */
    fun refreshSmsCheck() {
        viewModelScope.launch { _smsCheck.value = withContext(Dispatchers.IO) { readSmsCheck() } }
    }

    fun clearSmsCheck() {
        viewModelScope.launch {
            _smsCheck.value = withContext(Dispatchers.IO) {
                NotificationCheckStore(getApplication()).clear()
                readSmsCheck()
            }
        }
    }

    private fun readSmsCheck(): SmsCheckState {
        val app = getApplication<Application>()
        val check = NotificationCheckStore(app)
        val clock = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
        fun at(millis: Long) = if (millis == 0L) "never" else clock.format(Instant.ofEpochMilli(millis))
        fun onOff(on: Boolean) = if (on) "on" else "off"
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        val sweeps = check.sweeps()
        val status = buildString {
            appendLine("SMS notification check · Lekhya $version · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine(
                "payment notifications: ${onOff(notificationSettings.enabled)} · Lekhya's can show: ${onOff(TxnNotifier.canPost(app))} · " +
                    "Notification access: ${onOff(SmsNotificationListener.hasAccess(app))} · listener connected now: ${if (SmsNotificationListener.isConnected) "yes" else "no"}",
            )
            appendLine("default SMS app: ${Telephony.Sms.getDefaultSmsPackage(app) ?: "none"}")
            appendLine(
                "listener last connected: ${at(check.lastConnected)} · last disconnected: ${at(check.lastDisconnected)} · " +
                    "last SMS app notification seen: ${at(check.lastSmsAppPost)}",
            )
            appendLine("replaced SMS remembered now: ${ReplacedSmsStore(app).recent().size}")
            append("sweeps recorded: ${sweeps.size} (newest first, kept on this phone only, for a day)")
        }
        return SmsCheckState(status, sweeps)
    }

    suspend fun undoCategory(undo: Repository.CategoryUndo) = repository.undo(undo)

    /** What the payment sheet and multi-select change; a payment is picked by its kept message's hash. */
    val paymentActions = PaymentActions(
        setCounted = { payments, counted -> repository.setCounted(payments.map { it.txn.smsHash }, counted) },
        undoCounted = repository::undo,
        transferPairFor = { repository.transferPairFor(it.txn.smsHash) },
        chooseCategory = { payment, categoryId, scope -> repository.chooseCategory(payment.txn.smsHash, categoryId, scope) },
        setCategory = { payments, categoryId -> repository.setCategory(payments.map { it.txn.smsHash }, categoryId) },
        undoCategory = ::undoCategory,
        undoCategoryRules = repository::undoRules,
        createCategory = ::createCategoryIn,
        addToGroup = { payments, target, move, kind -> repository.addToGroup(payments.map { it.txn.smsHash }, target, move, kind) },
        removeFromGroup = { payments, kind -> repository.removeFromGroup(payments.map { it.txn.smsHash }, kind) },
        undoGroup = repository::undo,
        refundOptions = { repository.refundOptions(it.txn.smsHash) },
        linkRefund = { credit, purchase -> repository.linkRefund(credit.txn.smsHash, purchase.txn.smsHash) },
        unlink = repository::unlink,
        undoMoneyLink = repository::undo,
        dismissRefund = { credit, purchase -> repository.dismissRefund(credit.txn.smsHash, purchase?.txn?.smsHash) },
        undoDismiss = repository::undo,
        setLinkAmount = repository::setLinkAmount,
        setDescription = { payment, text -> repository.setDescription(payment.txn.smsHash, text) },
        undoDescription = repository::undo,
        setRecurring = repository::setRecurring,
        undoRecurring = repository::undo,
        recurring = recurring,
        accountNames = accountNames,
    )

    /** The group just deleted, until a screen offers Undo for it. */
    private val _deletedGroup = MutableStateFlow<Repository.GroupDeleted?>(null)
    val deletedGroup: StateFlow<Repository.GroupDeleted?> = _deletedGroup.asStateFlow()

    fun deletedGroupShown() {
        _deletedGroup.value = null
    }

    fun undoDeleteGroup(deleted: Repository.GroupDeleted) {
        viewModelScope.launch { repository.undo(deleted) }
    }

    val groupActions = GroupActions(
        rename = repository::renameGroup,
        delete = { id -> repository.deleteGroup(id)?.also { _deletedGroup.value = it } },
        setOwed = repository::setOwed,
        undoOwed = repository::undo,
        addByHand = { groupId, amount, note -> repository.addByHand(groupId, amount, System.currentTimeMillis(), note) },
        settle = repository::settle,
        deleteSettlement = repository::deleteSettlement,
        undoSettlement = repository::undo,
    )

    suspend fun createGroup(name: String, kind: GroupKind = GroupKind.GROUP): GroupEntity? = repository.createGroup(name, kind)

    suspend fun createCategory(name: String, emoji: String?, kind: CategoryKind, color: Int, excludes: Boolean, parentId: Long?): CategoryEntity =
        repository.createCategory(name, emoji, kind, color, excludes, parentId)

    /** A category made from a picker: it counts in the totals. */
    suspend fun createCategoryIn(name: String, emoji: String?, kind: CategoryKind, color: Int, parentId: Long?): CategoryEntity =
        repository.createCategory(name, emoji, kind, color, parentId = parentId)

    val categoryActions = CategoryActions(
        create = ::createCategory,
        update = repository::updateCategory,
        archive = repository::archiveCategory,
        restore = repository::restoreCategory,
        merge = repository::mergeCategory,
    )

    suspend fun deleteRule(id: Long): CategoryRuleEntity? = repository.deleteRule(id)

    suspend fun restoreRule(rule: CategoryRuleEntity) = repository.restoreRule(rule)

    suspend fun assignPayee(payee: UncategorizedPayee, categoryId: Long): Repository.PayeeAssigned? =
        repository.assignPayee(payee.type, payee.payeeKey, categoryId)

    suspend fun csv(): String = repository.exportCsv(ZoneId.systemDefault())

    private companion object {
        /** The months the Transactions list reads at first, this one included, and how many more each step reads. */
        const val HISTORY_FIRST_MONTHS = 3L
        const val HISTORY_STEP_MONTHS = 6L

        const val PREFS = "lekhya"
        const val KEY_INITIAL_SCAN_DONE = "initial_scan_done"
        const val KEY_RULES_VERSION = "parser_rules_version"

        /** Set by the first scan of the whole inbox; earlier versions scanned only the last 90 days. */
        const val KEY_FULL_HISTORY_SCANNED = "full_history_scanned"
    }
}
