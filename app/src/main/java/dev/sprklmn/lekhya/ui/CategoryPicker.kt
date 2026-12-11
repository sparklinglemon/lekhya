package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.categorize.PayeeKeys
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.Payment
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.formatRupees
import kotlinx.coroutines.launch

/** Makes a category, or finds the one in use with that name beside it; [parentId] makes it a subcategory. */
typealias CategoryCreator = suspend (name: String, emoji: String?, kind: CategoryKind, color: Int, parentId: Long?) -> CategoryEntity

/**
 * The categories that fit a payment of [type] (expense or income, plus those for both), in [categories]' order
 * (the most recently used first), and "New category", which makes one of the payment's kind, in the colour the user
 * picks, and picks it. A null [type] is for debits and credits picked together: every category shows, and a new one
 * is for both.
 *
 * One scrolling list: each top-level category is a row, and a tap on it picks it. Its subcategories sit under it in a
 * strip that scrolls sideways, each an icon over its name, and a tap picks one. The strip ends in "New", which makes a
 * subcategory there. The list opens at the [selected] one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryPicker(
    type: String?,
    categories: List<CategoryEntity>,
    selected: Long?,
    onPick: (Long) -> Unit,
    onCreate: CategoryCreator,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val fitting = if (type == null) categories else categories.filter { kindOf(it.kind).fits(type) }
    val byId = fitting.associateBy { it.id }
    val children = fitting.filter { it.parentId != null && it.parentId in byId }.groupBy { it.parentId!! }
    val tops = fitting.filter { it.parentId == null || it.parentId !in byId }
    val selectedTop = byId[selected]?.let { if (it.parentId in byId) it.parentId else it.id }
    var creating by rememberSaveable { mutableStateOf(false) }
    // The category a new one goes inside; null for a new top-level category.
    var creatingIn by rememberSaveable { mutableStateOf<Long?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var emoji by rememberSaveable { mutableStateOf("") }
    var color by rememberSaveable { mutableIntStateOf(CategoryPalette.firstUnused(categories.map { it.color })) }
    val parent = creatingIn?.let(byId::get)
    val startCreating = { inside: CategoryEntity? ->
        creatingIn = inside?.id
        // A subcategory starts with its parent's look.
        emoji = inside?.emoji.orEmpty()
        color = inside?.color ?: CategoryPalette.firstUnused(categories.map { it.color })
        name = ""
        creating = true
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Lekhya.Panel) {
        Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    creating && parent != null -> "New in ${parent.shortName}"
                    creating -> "New category"
                    else -> "Category"
                },
                Modifier.weight(1f),
                style = textStyle(18.0, FontWeight.SemiBold),
                color = Lekhya.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when (type) {
                    null -> "spending and money in"
                    "DEBIT" -> "spending"
                    else -> "money in"
                },
                style = textStyle(12.0),
                color = Lekhya.Text4,
            )
        }
        if (creating) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                CategoryFields(
                    emoji = emoji,
                    onEmojiChange = { emoji = it },
                    name = name,
                    onNameChange = { name = it },
                    color = color,
                    onColorChange = { color = it },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Back", onClick = { creating = false }, style = PillStyle.OUTLINED, height = 48.dp, modifier = Modifier.weight(1f))
                    PillButton(
                        "Create",
                        onClick = {
                            scope.launch {
                                val kind = parent?.let { kindOf(it.kind) } ?: type?.let(CategoryKind::of) ?: CategoryKind.BOTH
                                onPick(onCreate(name, emoji.ifBlank { null }, kind, color, parent?.id).id)
                            }
                        },
                        style = PillStyle.ACCENT,
                        height = 48.dp,
                        enabled = name.isNotBlank(),
                        modifier = Modifier.weight(2f),
                    )
                }
            }
        } else {
            val list = rememberLazyListState(initialFirstVisibleItemIndex = tops.indexOfFirst { it.id == selectedTop }.coerceAtLeast(1) - 1)
            LazyColumn(state = list, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp)) {
                items(tops, key = { it.id }) { top ->
                    val subs = children[top.id].orEmpty()
                    val holdsPick = selected != top.id && selectedTop == top.id
                    Column(
                        Modifier
                            .padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (holdsPick) Lekhya.Raised else Color.Transparent),
                    ) {
                        TopCategoryRow(top, selected == top.id, onClick = { onPick(top.id) })
                        if (subs.isNotEmpty()) {
                            LazyRow(
                                contentPadding = PaddingValues(start = 62.dp, end = 10.dp, top = 2.dp, bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                items(subs, key = { it.id }) { sub ->
                                    SubcategoryTile(sub, selected == sub.id, onClick = { onPick(sub.id) })
                                }
                                item { NewSubcategoryTile(onClick = { startCreating(top) }) }
                            }
                        }
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { startCreating(null) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(40.dp).dashedOutline(12.dp), contentAlignment = Alignment.Center) {
                            Icon(LekhyaIcons.Add, null, Modifier.size(20.dp), tint = Lekhya.Accent)
                        }
                        Text("New category", style = textStyle(15.0, FontWeight.SemiBold), color = Lekhya.Accent)
                    }
                }
            }
        }
    }
}

/**
 * The picker for [payment], opened by tapping its category on a card. The pick goes through [editor] as the payment
 * sheet's does, so a change its payee's rule disagrees with asks the same question.
 */
@Composable
fun PaymentCategoryPicker(
    payment: Payment,
    categories: List<CategoryEntity>,
    editor: PaymentEditor,
    onCreate: CategoryCreator,
    onDismiss: () -> Unit,
) {
    CategoryPicker(
        type = payment.txn.type,
        categories = categories,
        selected = payment.category?.category?.id,
        onPick = { id ->
            onDismiss()
            editor.chooseCategory(payment, id)
        },
        onCreate = onCreate,
        onDismiss = onDismiss,
    )
}

/** A top-level category to pick: its icon in an outlined square and its name, ringed in lavender when it is the current one. */
@Composable
private fun TopCategoryRow(category: CategoryEntity, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .then(if (selected) Modifier.background(Lekhya.AccentTile).border(1.5.dp, Lekhya.Accent, shape) else Modifier)
            .clickable(onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryTile(category)
        Text(category.name, Modifier.weight(1f), style = textStyle(15.0, FontWeight.Medium), color = Lekhya.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (selected) Icon(LekhyaIcons.Check, null, Modifier.size(20.dp), tint = Lekhya.Accent)
    }
}

/** A subcategory to pick: its icon in a square over its name, ringed in lavender when it is the current one. */
@Composable
private fun SubcategoryTile(category: CategoryEntity, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    PickerTile(
        label = category.shortName,
        labelColor = if (selected) Lekhya.Text else Lekhya.Text3,
        onClick = onClick,
        modifier = Modifier.semantics { this.selected = selected },
        square = Modifier
            .clip(shape)
            .background(if (selected) Lekhya.AccentTile else Lekhya.Raised)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) Lekhya.Accent else Lekhya.Outline, shape),
    ) { CategoryGlyph(category, 26.dp) }
}

@Composable
private fun NewSubcategoryTile(onClick: () -> Unit) {
    PickerTile(label = "New", labelColor = Lekhya.Accent, onClick = onClick, square = Modifier.dashedOutline(16.dp)) {
        Icon(LekhyaIcons.Add, null, Modifier.size(24.dp), tint = Lekhya.Accent)
    }
}

/** A 52dp [square] holding [icon], over [label] in up to two lines. */
@Composable
private fun PickerTile(label: String, labelColor: Color, onClick: () -> Unit, square: Modifier, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    Column(
        modifier.width(72.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(square.size(52.dp), contentAlignment = Alignment.Center) { icon() }
        Text(
            label,
            style = textStyle(12.0, FontWeight.Medium, lineHeight = 15.0),
            color = labelColor,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A payment changed to another category than its payee's rule gives: only this payment, every payment to the
 * payee (overwriting the rule), or only those of this exact amount (rent and small transfers to one person).
 */
@Composable
fun CategoryConflictDialog(
    conflict: Repository.CategoryConflict,
    payee: String,
    onPick: (Repository.RuleScope) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${conflict.chosen.label} for…") },
        text = {
            Column {
                Text(
                    "Your rule puts payments to ${PayeeKeys.display(conflict.payeeKey)} in ${conflict.current.label}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                val all = if (conflict.payments > 1) "All ${conflict.payments} payments" else "All payments"
                listOf(
                    Repository.RuleScope.ONLY_THIS to "Only this payment",
                    Repository.RuleScope.ALL to "$all to $payee, past and future",
                    Repository.RuleScope.THIS_AMOUNT to "Only ${formatRupees(conflict.amountPaise)} payments to $payee " +
                        "(${conflict.paymentsOfAmount} so far)",
                ).forEach { (scope, label) ->
                    TextButton(onClick = { onPick(scope) }, Modifier.fillMaxWidth()) {
                        Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
