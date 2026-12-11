package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.categorize.PayeeKeys
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.Uncategorized
import dev.sprklmn.lekhya.data.UncategorizedPayee
import dev.sprklmn.lekhya.data.formatRupees
import kotlinx.coroutines.launch

/**
 * Triage for the payments no rule or guess categorizes, years of them after the first scan: their payees, the
 * most payments first. Picking a category for a payee puts all of its payments there, past and future, by
 * writing the payee's rule, so a few taps clear hundreds of rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UncategorizedScreen(
    state: Uncategorized,
    /** The categories to pick from, the most recently used first. */
    categories: List<CategoryEntity>,
    onAssign: suspend (UncategorizedPayee, Long) -> Repository.PayeeAssigned?,
    onUndo: suspend (Repository.CategoryUndo) -> Unit,
    onCreateCategory: CategoryCreator,
    onBack: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // The payee being categorized, as "type|payee key", which survives the activity being recreated.
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        topBar = { LekhyaTopBar("Uncategorized payees", onBack = onBack) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.payees.isEmpty()) {
                item { EmptyNote("Every payee has a category") }
            } else {
                item { Text("One pick covers all of a payee's payments.", Modifier.padding(horizontal = 4.dp), style = textStyle(12.5), color = Lekhya.Text4) }
            }
            items(state.payees, key = { it.id }) { payee ->
                PayeeCard(payee, onClick = { picking = payee.id })
            }
            if (state.withoutPayee > 0) {
                item {
                    Text(
                        "${plural(state.withoutPayee, "payment")} ${if (state.withoutPayee == 1) "has" else "have"} no payee. Categorize those from Transactions.",
                        Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp),
                        style = textStyle(12.0),
                        color = Lekhya.Text4,
                    )
                }
            }
        }
    }
    state.payees.firstOrNull { it.id == picking }?.let { payee ->
        CategoryPicker(
            type = payee.type,
            categories = categories,
            selected = null,
            onPick = { categoryId ->
                picking = null
                scope.launch {
                    val assigned = onAssign(payee, categoryId) ?: return@launch
                    val to = categories.firstOrNull { it.id == categoryId }?.name ?: "the category"
                    snackbar.currentSnackbarData?.dismiss()
                    val answer = snackbar.showSnackbar(
                        "${plural(assigned.payments, "payment")} to ${payee.title} → $to",
                        actionLabel = "Undo",
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                    if (answer == SnackbarResult.ActionPerformed) onUndo(assigned.undo)
                }
            },
            onCreate = onCreateCategory,
            onDismiss = { picking = null },
        )
    }
}

private val UncategorizedPayee.id: String get() = "$type|$payeeKey"

/** The merchant's name when the parser found one, else the UPI ID or name the rule keys on. */
private val UncategorizedPayee.title: String get() = name ?: PayeeKeys.display(payeeKey)

/** A payee as a card: its name and number of payments, what they add up to, and Categorize. */
@Composable
private fun PayeeCard(payee: UncategorizedPayee, onClick: () -> Unit) {
    val credit = payee.type == "CREDIT"
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Lekhya.Panel)
            .border(1.dp, Lekhya.Border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(payee.title, Modifier.weight(1f), style = textStyle(14.5, FontWeight.Medium), color = Lekhya.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(plural(payee.payments, "payment"), style = textStyle(12.0), color = Lekhya.Text4)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(formatRupees(payee.paise), style = moneyStyle(20.0, 24.0, -0.3), color = Lekhya.Text)
                val sub = listOfNotNull(
                    PayeeKeys.display(payee.payeeKey).takeIf { payee.name != null && it != payee.name },
                    "Collects for many shops".takeIf { payee.shared },
                    "Received".takeIf { credit },
                ).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = textStyle(11.5), color = Lekhya.Text4, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PillButton("Categorize", onClick = onClick)
        }
    }
}
