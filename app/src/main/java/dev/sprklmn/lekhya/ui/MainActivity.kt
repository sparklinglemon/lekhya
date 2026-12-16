package dev.sprklmn.lekhya.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sprklmn.lekhya.data.GroupDetail
import dev.sprklmn.lekhya.notify.SmsNotificationListener
import dev.sprklmn.lekhya.notify.TxnNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Lekhya is dark only, so the system bars always get light icons.
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // A recreated activity has already handled the notification that started it.
        if (savedInstanceState == null) openFromNotification(intent)
        setContent { LekhyaTheme { LekhyaApp(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openFromNotification(intent)
    }

    /** A tapped payment notification carries its message's hash; open that transaction. */
    private fun openFromNotification(intent: Intent?) {
        intent?.getStringExtra(TxnNotifier.EXTRA_SMS_HASH)?.let(vm::openFromNotification)
    }
}

private fun Context.granted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun LekhyaApp(vm: MainViewModel) {
    val context = LocalContext.current
    val activity = context as Activity
    val scope = rememberCoroutineScope()

    var canRead by remember { mutableStateOf(context.granted(Manifest.permission.READ_SMS)) }
    var canReceive by remember { mutableStateOf(context.granted(Manifest.permission.RECEIVE_SMS)) }
    var ask by rememberSaveable { mutableStateOf(PermissionAsk.NOT_ASKED) }
    val backStack = rememberBackStack()
    var revealPaymentsRequest by rememberSaveable { mutableStateOf(0) }
    var showNotificationSettings by rememberSaveable { mutableStateOf(false) }
    // Set while "Turn on" waits for the notification permission, to go on to Notification access after it.
    var guideToAccess by rememberSaveable { mutableStateOf(false) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        canRead = context.granted(Manifest.permission.READ_SMS)
        canReceive = context.granted(Manifest.permission.RECEIVE_SMS)
        if (!canRead) {
            // No rationale after a denial means Android will not show the dialog again (denied twice, or blocked
            // as a restricted setting), so only App info can turn it on.
            ask = if (activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_SMS)) {
                PermissionAsk.DENIED
            } else {
                PermissionAsk.BLOCKED
            }
        }
    }
    val requestSms = { permissions.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)) }

    val postPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.refreshNotificationState()
        if (guideToAccess) {
            guideToAccess = false
            if (!vm.notificationState.value.listenerAccess) openNotificationAccess(context)
        }
    }
    // Android 13+ shows the dialog until it is denied twice; after that only the app's notification settings help.
    val canAskPost = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        (!vm.postPermissionAsked || activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
    val requestPost = {
        if (canAskPost) {
            vm.postPermissionAsked = true
            postPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openAppNotificationSettings(context)
        }
    }
    val turnOnNotifications = {
        vm.answerNotificationOffer(enabled = true)
        val state = vm.notificationState.value
        when {
            !state.canPost && canAskPost -> {
                guideToAccess = true
                requestPost()
            }
            !state.canPost -> openAppNotificationSettings(context)
            !state.listenerAccess -> openNotificationAccess(context)
            else -> Unit
        }
    }

    // The permission may change in App info while the app is in the background.
    LifecycleResumeEffect(Unit) {
        canRead = context.granted(Manifest.permission.READ_SMS)
        canReceive = context.granted(Manifest.permission.RECEIVE_SMS)
        vm.refreshNotificationState()
        onPauseOrDispose { }
    }
    LaunchedEffect(canRead) { if (canRead) vm.onSmsReadable() }

    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch { saveCsv(context, uri, vm.csv()) }
    }

    if (!canRead) {
        Scaffold { padding ->
            PermissionScreen(
                state = ask,
                onAllow = requestSms,
                onOpenSettings = { openAppInfo(context) },
                modifier = Modifier.padding(padding),
            )
        }
        return
    }

    val monthState by vm.monthState.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val debugState by vm.debugState.collectAsStateWithLifecycle()
    val scanState by vm.scanState.collectAsStateWithLifecycle()
    val notificationState by vm.notificationState.collectAsStateWithLifecycle()
    val smsCheck by vm.smsCheck.collectAsStateWithLifecycle()
    val opened by vm.opened.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val deletedGroup by vm.deletedGroup.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    // A tapped notification opens its payment on the Transactions tab, wherever the user was.
    LaunchedEffect(opened) { if (opened != null) backStack.selectTab(Screen.Transactions) }

    val back = { backStack.pop(); Unit }
    ScreenHost(backStack) { screen ->
        val tabs = @Composable { MainTabs(current = screen, onSelect = backStack::selectTab) }
        when (screen) {
            Screen.Debug -> DebugScreen(
                state = debugState,
                scanState = scanState,
                onBack = back,
                onRescan = vm::rescan,
                onReparse = vm::reparse,
                onSaveCsv = { saveCsv.launch("lekhya-transactions-${LocalDate.now()}.csv") },
                onShareCsv = { scope.launch { shareCsv(context, vm.csv()) } },
                smsCheck = smsCheck,
                onRefreshSmsCheck = vm::refreshSmsCheck,
                onClearSmsCheck = vm::clearSmsCheck,
            )
            Screen.Categories -> {
                val state by vm.categoriesState.collectAsStateWithLifecycle()
                CategoriesScreen(state = state, actions = vm.categoryActions, onBack = back)
            }
            Screen.Rules -> {
                val rules by vm.ruleUses.collectAsStateWithLifecycle()
                rules?.let { RulesScreen(rules = it, onDelete = vm::deleteRule, onRestore = vm::restoreRule, onBack = back) }
                    ?: LoadingScreen("Auto-category rules", onBack = back)
            }
            Screen.Uncategorized -> {
                val state by vm.uncategorized.collectAsStateWithLifecycle()
                state?.let {
                    UncategorizedScreen(
                        state = it,
                        categories = categories,
                        onAssign = vm::assignPayee,
                        onUndo = vm::undoCategory,
                        onCreateCategory = vm::createCategoryIn,
                        onBack = back,
                    )
                } ?: LoadingScreen("Uncategorized payees", onBack = back)
            }
            Screen.Recurring -> {
                val recurring by vm.recurring.collectAsStateWithLifecycle()
                recurring?.let {
                    RecurringScreen(overview = it, onSetRecurring = vm::setRecurring, onUndo = vm::undoRecurring, onBack = back)
                } ?: LoadingScreen("Recurring payments", onBack = back)
            }
            Screen.Accounts -> {
                val accounts by vm.accountUses.collectAsStateWithLifecycle()
                accounts?.let {
                    AccountsScreen(accounts = it, onName = vm::nameAccount, onUndo = vm::undoAccountName, onBack = back)
                } ?: LoadingScreen("Accounts", onBack = back)
            }
            Screen.Settings -> {
                val categoriesState by vm.categoriesState.collectAsStateWithLifecycle()
                val rules by vm.ruleUses.collectAsStateWithLifecycle()
                val uncategorized by vm.uncategorized.collectAsStateWithLifecycle()
                val recurring by vm.recurring.collectAsStateWithLifecycle()
                val accounts by vm.accountUses.collectAsStateWithLifecycle()
                SettingsScreen(
                    notifications = notificationState,
                    counts = SettingsCounts(
                        categories = categoriesState.categories.count { !it.archived }.takeIf { categoriesState.categories.isNotEmpty() },
                        rules = rules?.size,
                        uncategorized = uncategorized?.payees?.size,
                        recurring = recurring?.active?.size,
                        accounts = accounts?.size,
                    ),
                    onNotificationsChange = { enabled ->
                        vm.setNotificationsEnabled(enabled)
                        if (enabled && !notificationState.canPost) requestPost()
                    },
                    onAllowNotifications = requestPost,
                    onOpenNotificationAccess = { openNotificationAccess(context) },
                    onOpen = backStack::push,
                    onSaveCsv = { saveCsv.launch("lekhya-transactions-${LocalDate.now()}.csv") },
                    onShareCsv = { scope.launch { shareCsv(context, vm.csv()) } },
                    onBack = back,
                )
            }
            is Screen.Group, is Screen.RefundGroup -> {
                val id = if (screen is Screen.Group) screen.id else (screen as Screen.RefundGroup).id
                val state by remember(id) { vm.groupDetail(id).map { GroupState.of(it) } }
                    .collectAsStateWithLifecycle(GroupState.Loading)
                when (val s = state) {
                    GroupState.Loading -> LoadingScreen(if (screen is Screen.Group) "Group" else "Refund group", onBack = back)
                    // Deleted here or elsewhere: nothing to show.
                    GroupState.Gone -> LaunchedEffect(screen) { if (backStack.current == screen) back() }
                    is GroupState.Shown -> if (s.detail.group.refund) {
                        RefundGroupScreen(
                            detail = s.detail,
                            allPayments = { vm.allPayments.collectAsStateWithLifecycle().value },
                            actions = vm.paymentActions,
                            groupActions = vm.groupActions,
                            categories = categories,
                            groups = groups.orEmpty(),
                            onBack = back,
                            onOpen = backStack::push,
                        )
                    } else {
                        GroupDetailScreen(
                            detail = s.detail,
                            allPayments = { vm.allPayments.collectAsStateWithLifecycle().value },
                            actions = vm.paymentActions,
                            groupActions = vm.groupActions,
                            categories = categories,
                            groups = groups.orEmpty(),
                            onBack = back,
                            onOpen = backStack::push,
                        )
                    }
                }
            }
            Screen.Home -> HomeScreen(
                state = monthState,
                recurring = vm.recurring.collectAsStateWithLifecycle().value,
                onOpenRecurring = { backStack.push(Screen.Recurring) },
                onOpenAccounts = { backStack.push(Screen.Accounts) },
                scanState = scanState,
                scanResultUnseen = vm.scanResultUnseen.collectAsStateWithLifecycle().value,
                onScanResultSeen = vm::scanResultSeen,
                onRetryScan = vm::retryScan,
                liveCaptureOff = !canReceive,
                notifications = notificationState,
                filter = filter,
                onMonthChange = vm::showMonth,
                onShowPayments = { picked ->
                    vm.setFilter(picked)
                    vm.showHistoryFrom(monthState.month)
                    revealPaymentsRequest++
                    backStack.selectTab(Screen.Transactions)
                },
                onAllowLiveCapture = requestSms,
                onTurnOnNotifications = turnOnNotifications,
                onNotNowNotifications = { vm.answerNotificationOffer(enabled = false) },
                onOpenNotificationSettings = { showNotificationSettings = true },
                onOpenSettings = { backStack.push(Screen.Settings) },
                bottomBar = tabs,
            )
            Screen.Transactions -> TransactionsScreen(
                history = history,
                allPayments = { vm.allPayments.collectAsStateWithLifecycle().value },
                onLoadOlder = vm::loadOlder,
                filter = filter,
                onFilterChange = vm::setFilter,
                opened = opened,
                onCloseOpened = vm::closeOpened,
                revealPaymentsRequest = revealPaymentsRequest,
                revealMonth = monthState.month,
                onOpen = backStack::push,
                onOpenNotificationSettings = { showNotificationSettings = true },
                onOpenSettings = { backStack.push(Screen.Settings) },
                actions = vm.paymentActions,
                categories = categories,
                groups = groups,
                onCreateGroup = { name, kind -> vm.createGroup(name, kind) },
                deletedGroup = deletedGroup,
                onUndoDeleteGroup = vm::undoDeleteGroup,
                onDeletedShown = vm::deletedGroupShown,
                bottomBar = tabs,
            )
        }
    }
    if (showNotificationSettings) {
        NotificationSettingsDialog(
            state = notificationState,
            onEnabledChange = { enabled ->
                vm.setNotificationsEnabled(enabled)
                if (enabled && !notificationState.canPost) requestPost()
            },
            onAllowNotifications = requestPost,
            onOpenNotificationAccess = { openNotificationAccess(context) },
            onDismiss = { showNotificationSettings = false },
        )
    }
}

/** A group's page while it is read, once it is gone, or shown. */
private sealed interface GroupState {
    data object Loading : GroupState
    data object Gone : GroupState
    data class Shown(val detail: GroupDetail) : GroupState

    companion object {
        fun of(detail: GroupDetail?): GroupState = detail?.let(::Shown) ?: Gone
    }
}

/** Notification access for Lekhya's listener: its own page on Android 11+, else the list of listeners. */
private fun openNotificationAccess(context: Context) {
    val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, SmsNotificationListener.component(context).flattenToString())
    } else {
        list
    }
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        try {
            context.startActivity(list)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "Open Settings → Notifications → Notification access", Toast.LENGTH_LONG).show()
        }
    }
}

private fun openAppNotificationSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    } catch (e: ActivityNotFoundException) {
        openAppInfo(context)
    }
}

private fun openAppInfo(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
    )
}

private suspend fun saveCsv(context: Context, uri: Uri, csv: String) {
    val saved = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray()) } ?: error("no stream")
        }.isSuccess
    }
    Toast.makeText(context, if (saved) "CSV saved" else "Could not save the CSV", Toast.LENGTH_SHORT).show()
}

/** Where a CSV for the share sheet is written (see res/xml/file_paths.xml). Emptied at each launch. */
internal fun exportsDir(context: Context) = File(context.cacheDir, "exports")

/** Shares the CSV through the system share sheet, from a file in the app's cache. */
private suspend fun shareCsv(context: Context, csv: String) {
    val file = withContext(Dispatchers.IO) {
        exportsDir(context).apply { mkdirs() }
            .resolve("lekhya-transactions-${LocalDate.now()}.csv")
            .apply { writeText(csv) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(send, "Share transactions CSV"))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app can receive the CSV", Toast.LENGTH_SHORT).show()
    }
}
