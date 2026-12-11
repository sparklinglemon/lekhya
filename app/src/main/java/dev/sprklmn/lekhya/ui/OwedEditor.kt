package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RefundLedger
import dev.sprklmn.lekhya.data.RefundStatus
import dev.sprklmn.lekhya.data.TextLimits
import dev.sprklmn.lekhya.data.formatRupees
import dev.sprklmn.lekhya.data.parseRupees
import dev.sprklmn.lekhya.data.plainRupees

/** "Active · ₹2,000.00 pending", "Settled", "Surplus ₹500.00". */
fun RefundLedger.statusLabel(): String = when (status) {
    RefundStatus.ACTIVE -> "Active · ${formatRupees(pendingPaise)} pending"
    RefundStatus.SETTLED -> "Settled"
    RefundStatus.SURPLUS -> "Surplus ${formatRupees(surplusPaise)}"
}

/**
 * What a payment's refund group takes off it, for its row and sheet: "₹500.00 back · costs you ₹2,000.00" or "yours
 * ₹1,800.00" for a debit; "₹2,000.00 back for Dinner" or "stays in Received" for a credit; "not in Dinner: left out of
 * totals" when left out; null when nothing is taken off.
 */
fun Payment.refundNote(): String? {
    val group = refundGroup ?: return null
    if (!counted) return "not in ${group.name}: left out of totals"
    if (txn.type == "CREDIT") {
        return when {
            sharedOutPaise == 0L -> "more than needed: stays in Received"
            countedPaise > 0 -> "${formatRupees(sharedOutPaise)} money back · ${formatRupees(countedPaise)} stays in Received"
            else -> "money back for ${group.name}"
        }
    }
    if (sharedOutPaise == 0L) return null
    return if (group.owedPaise > 0) "yours ${formatRupees(countedPaise)}" else "${formatRupees(sharedOutPaise)} back · costs you ${formatRupees(countedPaise)}"
}

/**
 * **Others owe me**: the one amount of a refund group the user is to receive from others, e.g. paid ₹3,000 and others owe
 * ₹2,000, so only ₹1,000 is theirs. It starts at [currentPaise] (0 for none); [paidPaise] is what the payments cost. An
 * empty or zero amount clears it. The group is Active until that much arrives.
 */
@Composable
fun OwedDialog(currentPaise: Long, paidPaise: Long, onSave: (Long) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(currentPaise.takeIf { it > 0 }?.let(::plainRupees).orEmpty()) }
    val amount = if (text.isBlank()) 0L else parseRupees(text)
    val problem = when {
        amount == null -> "Enter an amount, or leave it empty for none."
        paidPaise > 0 && amount > paidPaise -> "Your payments here cost ${formatRupees(paidPaise)}, so it counts as that at most."
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Others owe me") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LimitedTextField(
                    value = text,
                    onValueChange = { text = it },
                    max = TextLimits.AMOUNT,
                    label = { Text("Amount others owe") },
                    prefix = { Text("₹") },
                    singleLine = true,
                    isError = amount == null,
                    supportingText = { Text(problem ?: "The rest of what you paid is your own spend. Settle to give up what has not arrived.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { amount?.let(onSave) }, enabled = amount != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
