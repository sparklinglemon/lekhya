package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sprklmn.lekhya.data.CategoryKind
import dev.sprklmn.lekhya.data.TextLimits

/** The colours a category can have (ARGB), light enough for a bar or a dot in both themes. */
object CategoryPalette {
    val COLORS: List<Int> = listOf(
        0xFFE57373, 0xFFF06292, 0xFFBA68C8, 0xFF9575CD, 0xFF7986CB, 0xFF64B5F6,
        0xFF4FC3F7, 0xFF4DD0E1, 0xFF4DB6AC, 0xFF81C784, 0xFFAED581, 0xFFDCE775,
        0xFFFFD54F, 0xFFFFB74D, 0xFFFF8A65, 0xFFA1887F, 0xFF90A4AE, 0xFFBDBDBD,
    ).map { it.toInt() }

    /** A colour for a new category: the first no category in [used] has, else the first. */
    fun firstUnused(used: Collection<Int>): Int = COLORS.firstOrNull { it !in used } ?: COLORS.first()
}

/** A category's colour as a filled circle. */
@Composable
fun ColorDot(color: Int, size: Dp = 12.dp) {
    Box(Modifier.size(size).background(Color(color), CircleShape))
}

/**
 * The icon and name, the line icons to pick from and the colour swatches: what every new or edited category has.
 * The icon is stored as its emoji (see [CategoryIcons]); a category whose emoji has no line icon keeps it, shown
 * first.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryFields(
    emoji: String,
    onEmojiChange: (String) -> Unit,
    name: String,
    onNameChange: (String) -> Unit,
    color: Int,
    onColorChange: (Int) -> Unit,
) {
    val iconName = CategoryIcons.nameFor(emoji)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(52.dp).border(1.dp, Lekhya.Outline, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                when {
                    iconName != null -> Icon(CategoryIcons.icon(iconName), null, Modifier.size(26.dp), tint = Color(color))
                    emoji.isNotBlank() -> Text(emoji, fontSize = 22.sp)
                    else -> Icon(LekhyaIcons.Category, null, Modifier.size(26.dp), tint = Color(color))
                }
            }
            Box(
                Modifier
                    .weight(1f)
                    .height(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Lekhya.Field)
                    .border(1.dp, Lekhya.OutlineStrong, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (name.isEmpty()) Text("Name", style = textStyle(15.0, FontWeight.Medium), color = Lekhya.Dim)
                BasicTextField(
                    value = name,
                    onValueChange = { onNameChange(capped(name, it, TextLimits.CATEGORY_NAME)) },
                    singleLine = true,
                    textStyle = textStyle(15.0, FontWeight.Medium).copy(color = Lekhya.Text),
                    cursorBrush = SolidColor(Lekhya.Accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // An emoji with no line icon stays pickable, first.
            if (iconName == null && emoji.isNotBlank()) {
                IconChoice(selected = true, onClick = {}) { Text(emoji, fontSize = 17.sp) }
            }
            CategoryIcons.choices.forEach { (icon, choiceEmoji) ->
                IconChoice(selected = icon == iconName, onClick = { onEmojiChange(choiceEmoji) }) {
                    Icon(CategoryIcons.icon(icon), icon.replace('_', ' '), Modifier.size(20.dp), tint = Lekhya.Text2)
                }
            }
        }
        ColorSwatches(color, onColorChange)
    }
}

@Composable
private fun IconChoice(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .size(40.dp)
            .clip(shape)
            .background(if (selected) Lekhya.Raised2 else Lekhya.Field)
            .then(if (selected) Modifier.border(1.5.dp, Lekhya.Accent, shape) else Modifier)
            .clickable(onClick = onClick)
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSwatches(selected: Int, onPick: (Int) -> Unit) {
    // A colour the palette no longer has (a built-in's own) stays pickable, first.
    val colors = if (selected in CategoryPalette.COLORS) CategoryPalette.COLORS else listOf(selected) + CategoryPalette.COLORS
    FlowRow(Modifier.padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        colors.forEachIndexed { i, color ->
            val isSelected = color == selected
            Box(
                Modifier
                    .size(32.dp)
                    .then(if (isSelected) Modifier.border(2.dp, Color(color), CircleShape) else Modifier)
                    .padding(4.dp)
                    .background(Color(color), CircleShape)
                    .clip(CircleShape)
                    .clickable { onPick(color) }
                    .semantics {
                        contentDescription = "Colour ${i + 1}"
                        this.selected = isSelected
                    },
            )
        }
    }
}

/** Spending, money received or both, as segments. */
@Composable
fun KindChips(kind: CategoryKind, onChange: (CategoryKind) -> Unit) {
    Segmented(CategoryKind.entries.map { it to it.label }, kind, onChange, tray = Lekhya.Field)
}

val CategoryKind.label: String
    get() = when (this) {
        CategoryKind.EXPENSE -> "Spending"
        CategoryKind.INCOME -> "Money received"
        CategoryKind.BOTH -> "Both"
    }

/** A stored kind name as a [CategoryKind]; an unknown one fits both directions, as the resolver reads it. */
fun kindOf(name: String): CategoryKind = runCatching { CategoryKind.valueOf(name) }.getOrDefault(CategoryKind.BOTH)

