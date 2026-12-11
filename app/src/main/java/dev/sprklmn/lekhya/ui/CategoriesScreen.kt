package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.CategoryUse
import dev.sprklmn.lekhya.data.Moved
import dev.sprklmn.lekhya.data.Repository.CategorySave
import kotlinx.coroutines.launch

/** Every category, archived ones too, with how many payments are in each and how many rules point at it. */
data class CategoriesState(
    val categories: List<CategoryEntity> = emptyList(),
    val uses: Map<Long, CategoryUse> = emptyMap(),
)

/** What the Categories screen asks of the app. Each call returns once the database has the change. */
class CategoryActions(
    val create: suspend (name: String, emoji: String?, kind: CategoryKind, color: Int, excludes: Boolean, parentId: Long?) -> CategoryEntity,
    val update: suspend (id: Long, name: String, emoji: String?, color: Int, kind: CategoryKind, excludes: Boolean, parentId: Long?) -> CategorySave,
    val archive: suspend (Long) -> Boolean,
    val restore: suspend (Long) -> CategorySave,
    val merge: suspend (from: Long, into: Long) -> Moved?,
)

/**
 * Add, rename, recolour and re-emoji categories, built-in ones included; put one inside another as a subcategory, or
 * take it out; mark one as not counting in the totals; archive (the default way to remove one), restore and merge one
 * into another. Each category in use is listed with its subcategories under it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(state: CategoriesState, actions: CategoryActions, onBack: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // The category being edited, NEW for a new one.
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    // The parent a new category goes in; null for the top level.
    var newIn by rememberSaveable { mutableStateOf<Long?>(null) }
    var merging by rememberSaveable { mutableStateOf<Long?>(null) }
    var mergeInto by rememberSaveable { mutableStateOf<Long?>(null) }
    val byId = state.categories.associateBy { it.id }
    fun show(message: String, haptic: HapticFeedbackType = HapticFeedbackType.Confirm) {
        scope.launch { snackbar.tell(Notice(message, haptic = haptic, duration = SnackbarDuration.Short)) }
    }
    // A subcategory of an archived parent is out of use with it, and listed under it in Archived.
    val (inUse, archived) = state.categories.partition { !it.archived && byId[it.parentId]?.archived != true }
    val children = state.categories.filter { it.parentId != null }.groupBy { it.parentId!! }

    Scaffold(
        containerColor = Lekhya.Page,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { LekhyaSnackbarHost(snackbar) },
        topBar = {
            LekhyaTopBar("Categories", onBack = onBack) {
                IconAction(LekhyaIcons.Add, "New category", onClick = { newIn = null; editing = NEW }, tint = Lekhya.Text)
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CategoryKind.entries.forEach { kind ->
                val ofKind = inUse.filter { kindOf(it.kind) == kind && (it.parentId == null || it.parentId !in byId) }
                if (ofKind.isNotEmpty()) {
                    item(key = "section-$kind") {
                        CategorySection(
                            kind.sectionLabel,
                            ofKind.map { it to children[it.id].orEmpty().filter { c -> !c.archived } },
                            state.uses,
                            onClick = { editing = it },
                        )
                    }
                }
            }
            if (archived.isNotEmpty()) {
                item(key = "section-archived") {
                    CategorySection("Archived", archived.map { it to emptyList() }, state.uses, onClick = { editing = it }, archived = true, byId = byId)
                }
            }
        }
    }

    // A category merged elsewhere meanwhile simply closes its dialog.
    editing?.takeIf { it == NEW || it in byId }?.let { id ->
        val category = byId[id]
        CategoryDialog(
            category = category,
            parentId = if (category == null) newIn else category.parentId,
            // A parent is a top-level category in use; one with subcategories cannot go inside another.
            parents = if (category != null && children[category.id].orEmpty().isNotEmpty()) {
                emptyList()
            } else {
                inUse.filter { it.parentId == null && it.id != id }
            },
            usedColors = inUse.map { it.color },
            onDismiss = { editing = null },
            onSave = { name, emoji, color, kind, excludes, parentId ->
                if (category == null) {
                    val before = state.categories.map { it.id }.toSet()
                    val created = actions.create(name, emoji, kind, color, excludes, parentId)
                    if (created.id in before) "${created.label} is already a category there." else null.also { editing = null }
                } else {
                    when (val saved = actions.update(category.id, name, emoji, color, kind, excludes, parentId)) {
                        CategorySave.Saved -> null.also { editing = null }
                        is CategorySave.NameTaken -> "${saved.taken.label} already has that name there."
                        CategorySave.Invalid -> "Give it a name."
                        CategorySave.CannotNest -> "A category with subcategories can't go inside another."
                    }
                }
            },
            onAddSubcategory = {
                newIn = id
                editing = NEW
            },
            onArchive = {
                editing = null
                scope.launch {
                    if (!actions.archive(id)) return@launch
                    snackbar.currentSnackbarData?.dismiss()
                    val answer = snackbar.showSnackbar(
                        "${category?.label} archived",
                        actionLabel = "Undo",
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                    if (answer == SnackbarResult.ActionPerformed) actions.restore(id)
                }
            },
            onRestore = {
                scope.launch {
                    when (val restored = actions.restore(id)) {
                        is CategorySave.NameTaken -> show("${restored.taken.label} has that name now. Rename one of them first.", HapticFeedbackType.Reject)
                        else -> editing = null
                    }
                }
            },
            onMerge = {
                editing = null
                merging = id
            },
        )
    }

    merging?.let { from ->
        val source = byId[from] ?: return@let
        val target = mergeInto?.let(byId::get)
        if (target == null) {
            val hasChildren = children[from].orEmpty().isNotEmpty()
            CategoryChoiceDialog(
                title = "Merge ${source.label} into…",
                // Not into one of its own subcategories; and with subcategories, only into a top-level category.
                targets = inUse.filter { it.id != from && it.parentId != from && (!hasChildren || it.parentId == null) },
                onPick = { picked -> picked?.let { mergeInto = it } },
                onDismiss = { merging = null },
            )
        } else {
            val rules = state.uses[from]?.rules ?: 0
            val subs = children[from].orEmpty().count { !it.archived }
            ConfirmDialog(
                title = "Merge into ${target.label}?",
                text = "Payments you put in ${source.label} and its ${plural(rules, "rule")} move to ${target.label}. " +
                    when (subs) {
                        0 -> ""
                        1 -> "Its subcategory moves into ${target.name}. "
                        else -> "Its $subs subcategories move into ${target.name}. "
                    } +
                    if (source.seedKey != null) {
                        "${source.name} is built in, so it is archived rather than deleted, and Lekhya stops guessing it."
                    } else {
                        "${source.name} is then deleted."
                    },
                confirm = "Merge",
                onConfirm = {
                    merging = null
                    mergeInto = null
                    scope.launch {
                        val moved = actions.merge(from, target.id)
                        if (moved != null) show("${source.name} merged into ${target.name}") else show("Could not merge ${source.name}", HapticFeedbackType.Reject)
                    }
                },
                onDismiss = {
                    merging = null
                    mergeInto = null
                },
            )
        }
    }
}

/** A heading and its categories in one panel, each followed by its subcategories, indented. */
@Composable
private fun CategorySection(
    title: String,
    categories: List<Pair<CategoryEntity, List<CategoryEntity>>>,
    uses: Map<Long, CategoryUse>,
    onClick: (Long) -> Unit,
    archived: Boolean = false,
    byId: Map<Long, CategoryEntity> = emptyMap(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title)
        Panel {
            categories.forEachIndexed { i, (category, subs) ->
                if (i > 0) PanelDivider()
                CategoryRow(category, uses[category.id], archived, subcategories = subs.size, parent = byId[category.parentId], onClick = { onClick(category.id) })
                subs.forEach { sub ->
                    CategoryRow(sub, uses[sub.id], archived, indent = true, onClick = { onClick(sub.id) })
                }
            }
        }
    }
}

private val CategoryKind.sectionLabel: String
    get() = when (this) {
        CategoryKind.EXPENSE -> "Spending"
        CategoryKind.INCOME -> "Money in"
        CategoryKind.BOTH -> "Both"
    }

@Composable
private fun CategoryRow(
    category: CategoryEntity,
    use: CategoryUse?,
    archived: Boolean,
    onClick: () -> Unit,
    subcategories: Int = 0,
    indent: Boolean = false,
    parent: CategoryEntity? = null,
) {
    val details = listOfNotNull(
        parent?.let { "in ${it.shortName}" },
        plural(use?.payments ?: 0, "payment"),
        subcategories.takeIf { it > 0 }?.let { if (it == 1) "1 subcategory" else "$it subcategories" },
        use?.rules?.takeIf { it > 0 }?.let { plural(it, "rule") },
        "not in totals".takeIf { category.excludes },
        "not in the picker".takeIf { archived },
    ).joinToString(" · ")
    PanelRow(
        category.name,
        Modifier.alpha(if (archived) 0.6f else 1f).then(if (indent) Modifier.padding(start = 28.dp) else Modifier),
        caption = details,
        leading = { CategoryTile(category, if (indent) 32.dp else 40.dp) },
        onClick = onClick,
    ) { Chevron() }
}

/**
 * A new category ([category] null) or an edit of one, inside [parentId] to start with, which may be changed to any of
 * [parents] or to the top level. [onSave] returns an error to show, or null once saved. An edit also offers archive or
 * restore, merge, and, for a top-level category, a new subcategory in it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryDialog(
    category: CategoryEntity?,
    parentId: Long?,
    parents: List<CategoryEntity>,
    usedColors: List<Int>,
    onDismiss: () -> Unit,
    onSave: suspend (name: String, emoji: String?, color: Int, kind: CategoryKind, excludes: Boolean, parentId: Long?) -> String?,
    onAddSubcategory: () -> Unit,
    onArchive: () -> Unit,
    onRestore: () -> Unit,
    onMerge: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val startParent = parents.firstOrNull { it.id == parentId }
    var name by rememberSaveable { mutableStateOf(category?.name.orEmpty()) }
    var emoji by rememberSaveable { mutableStateOf(category?.emoji ?: startParent?.emoji.orEmpty()) }
    var color by rememberSaveable { mutableIntStateOf(category?.color ?: startParent?.color ?: CategoryPalette.firstUnused(usedColors)) }
    var kind by rememberSaveable { mutableStateOf(category?.let { kindOf(it.kind) } ?: startParent?.let { kindOf(it.kind) } ?: CategoryKind.EXPENSE) }
    var excludes by rememberSaveable { mutableStateOf(category?.excludes ?: startParent?.excludes ?: false) }
    var parent by rememberSaveable { mutableStateOf(startParent?.id) }
    var choosingParent by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val inside = parents.firstOrNull { it.id == parent }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Lekhya.Panel) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                when {
                    category != null -> "Edit category"
                    inside != null -> "New subcategory"
                    else -> "New category"
                },
                Modifier.padding(horizontal = 4.dp),
                style = textStyle(18.0, FontWeight.SemiBold),
                color = Lekhya.Text,
            )
            CategoryFields(
                emoji = emoji,
                onEmojiChange = { emoji = it },
                name = name,
                onNameChange = {
                    name = it
                    error = null
                },
                color = color,
                onColorChange = { color = it },
            )
            if (parents.isNotEmpty() || inside != null) {
                Row(
                    Modifier.fillMaxWidth().clickable { choosingParent = true }.padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("Inside", style = textStyle(15.0, FontWeight.Medium), color = Lekhya.Text)
                        Text(inside?.name ?: "Nothing: a top-level category", style = textStyle(12.0), color = Lekhya.Text4)
                    }
                    Chevron()
                }
            }
            // A subcategory has its parent's kind.
            if (inside == null) KindChips(kind, onChange = { kind = it })
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("Don't count in totals", style = textStyle(15.0, FontWeight.Medium), color = Lekhya.Text)
                    Text("Like Self transfer", style = textStyle(12.0), color = Lekhya.Text4)
                }
                LekhyaSwitch(excludes, onCheckedChange = { excludes = it })
            }
            error?.let { Text(it, style = textStyle(12.5), color = MaterialTheme.colorScheme.error) }
            if (category != null) {
                Column {
                    HorizontalDivider(color = Lekhya.Border)
                    if (category.parentId == null && !category.archived) SheetAction(LekhyaIcons.Add, "Add a subcategory", onAddSubcategory)
                    if (category.archived) {
                        SheetAction(LekhyaIcons.Undo, "Restore", onRestore)
                    } else {
                        SheetAction(LekhyaIcons.Archive, "Archive", onArchive)
                    }
                    SheetAction(LekhyaIcons.Merge, "Merge into another…", onMerge)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Cancel", onClick = onDismiss, style = PillStyle.OUTLINED, height = 48.dp, modifier = Modifier.weight(1f))
                PillButton(
                    if (category == null) "Create" else "Save",
                    onClick = { scope.launch { error = onSave(name, emoji.ifBlank { null }, color, inside?.let { kindOf(it.kind) } ?: kind, excludes, inside?.id) } },
                    style = PillStyle.ACCENT,
                    height = 48.dp,
                    enabled = name.isNotBlank(),
                    modifier = Modifier.weight(2f),
                )
            }
        }
    }
    if (choosingParent) {
        CategoryChoiceDialog(
            title = "Put ${name.ifBlank { "it" }} inside…",
            targets = parents,
            none = "Nothing: a top-level category",
            onPick = { picked ->
                parent = picked
                choosingParent = false
                error = null
            },
            onDismiss = { choosingParent = false },
        )
    }
}

/** A plain action row in a sheet: a line icon and a label. */
@Composable
private fun SheetAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(44.dp).clickable(onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(19.dp), tint = Lekhya.Text3)
        Text(label, style = textStyle(14.0, FontWeight.Medium), color = Lekhya.Text2)
    }
}

/** A list of [targets] to pick one from, after a [none] choice when given (it picks null). */
@Composable
private fun CategoryChoiceDialog(title: String, targets: List<CategoryEntity>, onPick: (Long?) -> Unit, onDismiss: () -> Unit, none: String? = null) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                none?.let {
                    Row(Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconTile(36.dp) {}
                        Spacer(Modifier.width(12.dp))
                        Text(it, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                targets.forEach { target ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(target.id) }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CategoryTile(target, 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(target.name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A screen whose content is still being worked out from every stored payment. */
@Composable
fun LoadingScreen(title: String, onBack: () -> Unit) {
    Scaffold(containerColor = Lekhya.Page, contentWindowInsets = WindowInsets(0), topBar = { LekhyaTopBar(title, onBack = onBack) }) { padding ->
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(padding), color = Lekhya.Accent, trackColor = Lekhya.Border)
    }
}

/** "1 payment", "3 payments". */
fun plural(n: Int, noun: String): String = "$n $noun" + if (n == 1) "" else "s"

private const val NEW = -1L
