package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.MoneyBack
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.RefundMatch
import dev.sprklmn.lekhya.data.RefundSignal
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.TextLimits
import dev.sprklmn.lekhya.data.formatRupees
import dev.sprklmn.lekhya.data.parseRupees
import dev.sprklmn.lekhya.data.plainRupees

/** How many purchases the refund picker lists at once; searching finds the rest. */
private const val PICKER_ROWS = 50

/**
 * A payment's money back on its sheet. For a purchase: each refund linked to it (and version 7's money returned from
 * it), with Unlink, and what it costs now. For a credit: the purchases it refunds and the refund groups it pays back
 * into, with Unlink (and Edit for the amount or who it was from), and while some of it is not linked, Lekhya's refund
 * suggestion (when one purchase clearly fits) and **Link**: one list of [groups] (refund groups), then "Refund of a
 * purchase…". Linking never asks for an amount. Nothing is linked without a tap. [refreshKey] changes whenever any
 * payment does, to look for purchases again.
 */
@Composable
fun MoneyBackSection(
    payment: Payment,
    refreshKey: Any?,
    refundOptions: suspend (Payment) -> Repository.RefundOptions?,
    onLinkRefund: (purchase: Payment) -> Unit,
    onUnlink: (MoneyBack) -> Unit,
    onDismissRefund: (purchase: Payment?) -> Unit,
    onSetAmount: (MoneyBack, Long) -> Unit,
) {
    val credit = payment.txn.type == "CREDIT"
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    payment.moneyBack.forEach { back ->
        MoneyBackLine(back, credit, onUnlink = { onUnlink(back) }, onEdit = { editing = back.link.id }.takeIf { back.returned && back.live })
    }
    payment.moneyBack.firstOrNull { it.link.id == editing }?.let { back ->
        LinkEditDialog(
            back = back,
            mostPaise = payment.linkablePaise + back.link.amountPaise,
            onSave = { amount ->
                editing = null
                if (amount != back.link.amountPaise) onSetAmount(back, amount)
            },
            onUnlink = {
                editing = null
                onUnlink(back)
            },
            onDismiss = { editing = null },
        )
    }
    if (!credit) {
        if (payment.moneyBackPaise > 0) {
            Text(
                "Costs you ${formatRupees(payment.txn.amountPaise - payment.moneyBackPaise)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val left = payment.linkablePaise
    if (left <= 0) return
    val options by produceState<Repository.RefundOptions?>(null, payment, refreshKey) { value = refundOptions(payment) }
    options?.suggestion?.let { match ->
        RefundSuggestionCard(
            match = match,
            onLink = { onLinkRefund(match.purchase) },
            onNotThis = { onDismissRefund(match.purchase) },
            onNotARefund = { onDismissRefund(null) },
        )
    }
    var picking by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Money back", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (payment.moneyBack.isEmpty()) "None" else "${formatRupees(left)} not linked",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        TextButton(onClick = { picking = true }) { Text("Link a refund") }
    }
    if (picking) {
        RefundPicker(
            options = options,
            onPick = { purchase ->
                picking = false
                onLinkRefund(purchase)
            },
            onDismiss = { picking = false },
        )
    }
}

/** What is left on a credit to link, or on a purchase to refund: its amount less what its links hold, counted or kept. */
val Payment.linkablePaise: Long get() = txn.amountPaise - moneyBack.sumOf { it.paise + it.keptPaise }

/** Version 7's money returned to a friend, opened to change: how much of its payment it returns, up to [mostPaise]. **Unlink** removes it. */
@Composable
fun LinkEditDialog(
    back: MoneyBack,
    mostPaise: Long,
    onSave: (Long) -> Unit,
    onUnlink: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(plainRupees(back.link.amountPaise)) }
    val amount = parseRupees(text)
    val problem = when {
        amount == null || amount <= 0 -> "Enter an amount, or unlink it."
        amount > mostPaise -> "Only ${formatRupees(mostPaise)} of this payment is left to link."
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Returned to a friend in ${back.group?.name ?: "a refund group"}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LimitedTextField(
                value = text,
                onValueChange = { text = it },
                max = TextLimits.AMOUNT,
                label = { Text("Linked") },
                prefix = { Text("₹") },
                singleLine = true,
                isError = problem != null,
                supportingText = { Text(problem ?: "The rest of the payment counts in Spent.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Row {
                TextButton(onClick = onUnlink) { Text("Unlink") }
                TextButton(onClick = { amount?.let(onSave) }, enabled = problem == null) { Text("Save") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * One money link on a payment's sheet, from the side of [credit] or of the purchase, with Unlink, and for a link with a
 * friend, [onEdit] to change its amount.
 */
@Composable
private fun MoneyBackLine(back: MoneyBack, credit: Boolean, onUnlink: () -> Unit, onEdit: (() -> Unit)? = null) {
    val other = back.other
    if (back.withFriend) {
        val group = back.group?.name ?: "a group that is gone"
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (back.returned) "Returned" else "Linked to a refund group", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (back.returned) "Returned to a friend in $group" else "For $group",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        back.returned -> "${formatRupees(back.paise)} not counted in Spent"
                        back.keptPaise > 0 && back.paise == 0L -> "Nothing more was needed there, so all of it stays in Received"
                        back.keptPaise > 0 -> "${formatRupees(back.paise)} not counted in Received; ${formatRupees(back.keptPaise)} more than was needed stays in it"
                        back.capped -> "Only ${formatRupees(back.paise)} of the ${formatRupees(back.link.amountPaise)} linked counts: links can't add up to more than the credit."
                        else -> "${formatRupees(back.paise)} not counted in Received"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            onEdit?.let { TextButton(onClick = it) { Text("Edit") } }
            TextButton(onClick = onUnlink) { Text("Unlink") }
        }
        return
    }
    val title = when {
        other == null && credit -> "Linked as a refund of a purchase no longer read as a payment"
        other == null -> "A ${formatRupees(back.link.amountPaise)} refund linked here is no longer read as a payment"
        credit -> "Refund for ${other.payeeName} −${formatRupees(other.amountPaise)}, ${formatDay(other.date)}"
        else -> "Refunded ${formatRupees(back.paise)} on ${formatDay(other.date)}"
    }
    val detail = when {
        other == null -> "It counts again if Lekhya reads that message again."
        back.capped -> "Only ${formatRupees(back.paise)} of the ${formatRupees(back.link.amountPaise)} linked counts: refunds can't add up to " +
            "more than the purchase, or links to more than the credit."
        credit -> "${formatRupees(back.paise)} not counted in Received"
        else -> null
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (credit) "Money back" else "Refund", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        TextButton(onClick = onUnlink) { Text("Unlink") }
    }
}

/** "Refund for Amazon −₹2,000.00 on 26 Sep?" with why it looks like it, and Not a refund, Not this or Link. */
@Composable
private fun RefundSuggestionCard(match: RefundMatch, onLink: () -> Unit, onNotThis: () -> Unit, onNotARefund: () -> Unit) {
    val purchase = match.purchase
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp)) {
            Text(
                "Refund for ${purchase.payeeName} −${formatRupees(purchase.txn.amountPaise)} on ${formatDay(purchase.txn.date)}?",
                style = MaterialTheme.typography.bodyMedium,
            )
            match.reasons().takeIf { it.isNotEmpty() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onNotARefund) { Text("Not a refund") }
                TextButton(onClick = onNotThis) { Text("Not this") }
                TextButton(onClick = onLink) { Text("Link") }
            }
        }
    }
}

/** "Same card ••5678 · same amount · its name is in the message". */
private fun RefundMatch.reasons(): String = signals.mapNotNull { signal ->
    when (signal) {
        RefundSignal.SAME_REF -> "same UPI reference, reversed"
        RefundSignal.SAME_ACCOUNT -> "same card or account ••${purchase.txn.accountLast4}"
        RefundSignal.SAME_AMOUNT -> "same amount"
        RefundSignal.MERCHANT_WORD -> "its name is in the message"
        RefundSignal.SAME_PAYEE -> "same payee"
        RefundSignal.REFUND_WORD, RefundSignal.SHOPPING -> null
    }
}.joinToString(" · ").replaceFirstChar { it.uppercase() }

/**
 * Pick the purchase a credit refunds: purchases before it, best match first ([options], null while read), searched by
 * payee, description or amount. Picking one links as much of the credit as fits, with no amount to type.
 */
@Composable
private fun RefundPicker(options: Repository.RefundOptions?, onPick: (Payment) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = options?.matches.orEmpty()
    val shown = matches.filter { PaymentSearch.matches(it.purchase, query) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Refund of which purchase?") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                LimitedTextField(
                    value = query,
                    onValueChange = { query = it },
                    max = TextLimits.SEARCH,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Payee or amount") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
                when {
                    options == null -> Text("Reading payments…", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyMedium)
                    shown.isEmpty() -> Text(
                        if (query.isBlank()) "No purchase before this credit is left to refund." else "No purchase matches “${query.trim()}”.",
                        Modifier.padding(vertical = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                shown.take(PICKER_ROWS).forEach { match ->
                    val purchase = match.purchase
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(purchase) }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            "${purchase.payeeName}  −${formatRupees(purchase.txn.amountPaise)}",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOfNotNull(
                                purchase.category?.category?.label,
                                formatDateTime(purchase.txn.date),
                                purchase.txn.accountLast4?.let { "••$it" },
                                match.refundablePaise.takeIf { it < purchase.txn.amountPaise }?.let { "${formatRupees(it)} left to refund" },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                }
                if (shown.size > PICKER_ROWS) {
                    Text(
                        "${shown.size - PICKER_ROWS} more: search to find them.",
                        Modifier.padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The money back on a payment's row, or null: "refund for Amazon, 26 Sep" or "paid back · Goa trip" on a credit,
 * "refunded 3 Oct" or "₹1,200.00 refunded · costs you ₹2,300.00" on a purchase, "returned to Kiran · Goa trip" on a
 * payment that sent money back to a friend.
 */
fun Payment.moneyBackNote(): String? {
    val live = moneyBack.filter { it.paise > 0 && it.live }
    if (live.isEmpty()) return null
    val full = moneyBackPaise >= txn.amountPaise
    val returned = live.filter { it.returned }
    if (returned.isNotEmpty() && txn.type == "DEBIT") {
        val what = "returned to a friend · " + returned.mapNotNull { it.group?.name }.distinct().joinToString(", ") + if (returned.size < live.size) " · refund" else ""
        return if (full) what else "${formatRupees(returned.sumOf { it.paise })} $what"
    }
    val repaid = live.filter { it.repayment }.mapNotNull { it.group?.name }.distinct()
    if (repaid.isNotEmpty() && txn.type == "CREDIT") {
        val what = "money back · " + repaid.joinToString(", ") + if (live.any { !it.repayment }) " · refund" else ""
        return if (full) what else "${formatRupees(moneyBackPaise)} $what"
    }
    return if (txn.type == "CREDIT") {
        val purchases = live.mapNotNull { it.other }.distinctBy { it.kept }
        val what = purchases.singleOrNull()?.let { "refund for ${it.payeeName}, ${formatDay(it.date)}" } ?: "refund for ${purchases.size} purchases"
        if (full) what else "${formatRupees(moneyBackPaise)} $what"
    } else if (full) {
        "refunded ${formatDay(live.maxOf { it.other!!.date })}"
    } else {
        "${formatRupees(moneyBackPaise)} refunded · costs you ${formatRupees(txn.amountPaise - moneyBackPaise)}"
    }
}
