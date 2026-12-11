package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.categorize.PayeeKeys
import dev.sprklmn.lekhya.data.CategoryRuleEntity
import dev.sprklmn.lekhya.data.RuleUse
import dev.sprklmn.lekhya.data.formatRupees
import kotlinx.coroutines.launch

/**
 * The rules Lekhya learned or the user set, one per payee (and amount): "swiggy@icici → 🍽 Food & dining ·
 * 24 payments". Deleting one hands its payments back to Lekhya's guesses, with an undo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(
    rules: List<RuleUse>,
    onDelete: suspend (Long) -> CategoryRuleEntity?,
    onRestore: suspend (CategoryRuleEntity) -> Unit,
    onBack: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        topBar = { LekhyaTopBar("Auto-category rules", onBack = onBack) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (rules.isEmpty()) {
                item { EmptyNote("No rules yet. Pick a category for a payment and Lekhya learns it for that payee.") }
            } else {
                item { Text("A category you pick by hand always wins.", Modifier.padding(horizontal = 4.dp), style = textStyle(12.5), color = Lekhya.Text4) }
                item {
                    Panel {
                        rules.forEachIndexed { i, use ->
                            if (i > 0) PanelDivider()
                            RuleRow(
                                use,
                                onDelete = {
                                    scope.launch {
                                        val deleted = onDelete(use.rule.id) ?: return@launch
                                        snackbar.currentSnackbarData?.dismiss()
                                        val answer = snackbar.showSnackbar(
                                            "Rule for ${PayeeKeys.display(deleted.payeeKey)} deleted",
                                            actionLabel = "Undo",
                                            withDismissAction = true,
                                            duration = SnackbarDuration.Long,
                                        )
                                        if (answer == SnackbarResult.ActionPerformed) onRestore(deleted)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A payee, and under it its category's pill and what the rule covers; delete on the right. */
@Composable
private fun RuleRow(use: RuleUse, onDelete: () -> Unit) {
    val rule = use.rule
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                PayeeKeys.display(rule.payeeKey),
                style = textStyle(14.5, FontWeight.Medium),
                color = Lekhya.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (use.category != null) {
                    CategoryPill(use.category, height = 26.dp)
                } else {
                    Text("A deleted category", style = textStyle(12.0), color = Lekhya.Text4)
                }
                Text(
                    listOfNotNull(
                        if (rule.txnType == "CREDIT") "Money in" else "Spending",
                        rule.amountPaise.takeIf { it != CategoryRuleEntity.ANY_AMOUNT }?.let { "only ${formatRupees(it)}" },
                        plural(use.payments, "payment"),
                        "archived, not applied".takeIf { use.category?.archived == true },
                    ).joinToString(" · "),
                    style = textStyle(12.0),
                    color = Lekhya.Text4,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconAction(LekhyaIcons.Delete, "Delete rule", onDelete, tint = Lekhya.Text4)
    }
}
