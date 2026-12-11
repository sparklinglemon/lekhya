package dev.sprklmn.lekhya.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sprklmn.lekhya.data.RejectionEntity
import dev.sprklmn.lekhya.data.TransactionEntity
import dev.sprklmn.lekhya.data.formatRupees

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugScreen(
    state: DebugState,
    scanState: ScanState,
    onBack: () -> Unit,
    onRescan: () -> Unit,
    onReparse: () -> Unit,
    onSaveCsv: () -> Unit,
    onShareCsv: () -> Unit,
    smsCheck: SmsCheckState,
    onRefreshSmsCheck: () -> Unit,
    onClearSmsCheck: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var rejection by rememberSaveable { mutableStateOf<Long?>(null) }
    var duplicate by rememberSaveable { mutableStateOf<Long?>(null) }
    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            LekhyaTopBar("Diagnostics", onBack = onBack) {
                TextButton(onClick = onRescan, enabled = !scanState.busy) { Text("Rescan") }
                TextButton(onClick = onReparse, enabled = !scanState.busy) { Text("Re-parse") }
                TextButton(onClick = onSaveCsv) { Text("Save") }
                TextButton(onClick = onShareCsv) { Text("Share") }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScanBanner(scanState)
            val tabs = listOf(
                "Rejected (${state.rejected.size})",
                "Unparsed (${state.unparsed.size})",
                "Merged (${state.duplicates.size})",
                "SMS check",
            )
            LaunchedEffect(tab) { if (tab == SMS_CHECK_TAB) onRefreshSmsCheck() }
            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                tabs.forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title, maxLines = 1) })
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                when (tab) {
                    0, 1 -> {
                        val list = if (tab == 0) state.rejected else state.unparsed
                        if (list.isEmpty()) item { Empty(if (tab == 0) "No rejected messages." else "Nothing failed to parse.") }
                        items(list, key = { it.id }) { r ->
                            RejectionRow(r, onClick = { rejection = r.id })
                            HorizontalDivider()
                        }
                    }
                    SMS_CHECK_TAB -> smsCheckItems(smsCheck, onRefreshSmsCheck, onClearSmsCheck)
                    else -> {
                        if (state.duplicates.isEmpty()) item { Empty("No merged duplicates.") }
                        items(state.duplicates, key = { it.first.id }) { (dup, kept) ->
                            TransactionRow(dup, onClick = { duplicate = dup.id }, subtitle = mergeSummary(dup, kept))
                        }
                    }
                }
            }
        }
    }
    (state.rejected + state.unparsed).firstOrNull { it.id == rejection }?.let { r ->
        AlertDialog(
            onDismissRequest = { rejection = null },
            confirmButton = { TextButton(onClick = { rejection = null }) { Text("Close") } },
            title = { Text("${r.sender} · ${r.reason}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(formatDateTime(r.date), style = MaterialTheme.typography.bodySmall)
                    SelectionContainer { Text(r.body, Modifier.padding(top = 8.dp)) }
                }
            },
        )
    }
    state.duplicates.firstOrNull { it.first.id == duplicate }?.let { (dup, _) ->
        SmsDetailDialog(dup, onDismiss = { duplicate = null })
    }
}

private const val SMS_CHECK_TAB = 3

/**
 * The SMS notification check: why Lekhya did or did not dismiss the SMS app's notification after each payment,
 * as the listener saw it. Stays on the phone; Copy puts it on the clipboard for the user to paste.
 */
private fun LazyListScope.smsCheckItems(check: SmsCheckState, onRefresh: () -> Unit, onClear: () -> Unit) {
    item {
        val context = LocalContext.current
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("SMS notification check", style = MaterialTheme.typography.titleSmall)
            Text(
                "What Lekhya saw each time it looked for the SMS app's notification of a payment, and why it " +
                    "dismissed it or not. Kept on this phone only.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row {
                TextButton(onClick = { copySmsCheck(context, check.text) }) { Text("Copy") }
                TextButton(onClick = onRefresh) { Text("Refresh") }
                TextButton(onClick = onClear, enabled = check.sweeps.isNotEmpty()) { Text("Clear") }
            }
            SelectionContainer { Text(check.status, style = monospace) }
        }
        HorizontalDivider()
    }
    if (check.sweeps.isEmpty()) {
        item { Empty("Nothing recorded yet. A record appears after a payment SMS arrives while payment notifications are on.") }
    }
    items(check.sweeps) { sweep ->
        SelectionContainer { Text(sweep, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = monospace) }
        HorizontalDivider()
    }
}

private val monospace = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)

/** Copies the check as plain text, marked sensitive so the clipboard preview does not show the SMS. */
private fun copySmsCheck(context: Context, text: String) {
    val clip = ClipData.newPlainText("Lekhya SMS notification check", text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    // Android 13+ confirms a copy itself.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
}

private fun mergeSummary(dup: TransactionEntity, kept: TransactionEntity?): String {
    val rule = when (dup.duplicateRule) {
        "SAME_REF" -> "same ref & amount"
        "SAME_AMOUNT_ACCOUNT_TIME" -> "same amount & account within 5 min"
        "BANK_AND_APP" -> "bank's & UPI app's message within 5 min"
        else -> dup.duplicateRule ?: "merged"
    }
    val target = kept?.let { "#${it.id} ${it.merchant ?: it.bank ?: it.sender}, ${formatRupees(it.amountPaise)}" }
        ?: "#${dup.duplicateOf}"
    return "${formatDateTime(dup.date)} · $rule → $target"
}

@Composable
private fun RejectionRow(r: RejectionEntity, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text("${r.reason} · ${r.sender} · ${formatDateTime(r.date)}", style = MaterialTheme.typography.labelMedium)
        Text(r.body, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Empty(text: String) {
    Text(text, Modifier.padding(24.dp), style = MaterialTheme.typography.bodyMedium)
}
