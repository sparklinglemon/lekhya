package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.AccountUse
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.TextLimits
import kotlinx.coroutines.launch

/**
 * Every account and card Lekhya has seen in a payment, the most recently used first, by the user's name or Lekhya's
 * label ("HDFC ••4821"). Tap one to name it ("Salary", "Travel card"); the name shows on Home, in the filters and on
 * the payment.
 */
@Composable
fun AccountsScreen(
    accounts: List<AccountUse>,
    onName: suspend (key: String, name: String?) -> Repository.AccountNameUndo,
    onUndo: suspend (Repository.AccountNameUndo) -> Unit,
    onBack: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        topBar = { LekhyaTopBar("Accounts", onBack = onBack) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (accounts.isEmpty()) {
                item { EmptyNote("No accounts yet. Lekhya reads them from the bank and the last 4 digits in each message.") }
            } else {
                item {
                    Panel {
                        accounts.forEachIndexed { i, use ->
                            if (i > 0) PanelDivider()
                            val bank = use.account.listedBank
                            PanelRow(
                                use.label,
                                caption = listOfNotNull(use.name?.let { use.account.label }, plural(use.payments, "payment"), "last ${formatDay(use.lastDate)}")
                                    .joinToString(" · "),
                                leading = {
                                    IconTile {
                                        if (bank != null) BankMark(bank, size = 20.dp) else Icon(LekhyaIcons.CreditCard, null, Modifier.size(20.dp), tint = Lekhya.Text3)
                                    }
                                },
                                onClick = { editing = use.account.text },
                            ) { Icon(LekhyaIcons.Edit, "Name it", Modifier.size(18.dp), tint = Lekhya.Chevron) }
                        }
                    }
                }
                item {
                    Text(
                        "An account is a bank and the last 4 digits its messages give. A payment whose messages give neither is in no account.",
                        Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                        style = textStyle(12.5, lineHeight = 17.0),
                        color = Lekhya.Text4,
                    )
                }
            }
        }
    }

    accounts.firstOrNull { it.account.text == editing }?.let { use ->
        AccountNameDialog(
            label = use.account.label,
            initial = use.name.orEmpty(),
            onConfirm = { name ->
                editing = null
                scope.launch {
                    val undo = onName(use.account.text, name)
                    val message = if (name.isBlank()) "${use.account.label} has no name now" else "${use.account.label} is now $name"
                    if (snackbar.tellUndo(message)) onUndo(undo)
                }
            },
            onDismiss = { editing = null },
        )
    }
}

/** Names the account Lekhya calls [label]; an empty name takes the name away. */
@Composable
private fun AccountNameDialog(label: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Name $label") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LimitedTextField(
                    value = name,
                    onValueChange = { name = it },
                    max = TextLimits.CATEGORY_NAME,
                    label = { Text("Name") },
                    placeholder = { Text("Salary, Travel card") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Leave it empty to call it $label again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(name.trim()) }, enabled = fits(name, TextLimits.CATEGORY_NAME)) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
