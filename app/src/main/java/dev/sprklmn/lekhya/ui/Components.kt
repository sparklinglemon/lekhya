package dev.sprklmn.lekhya.ui

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.sprklmn.lekhya.data.CategoryEntity
import dev.sprklmn.lekhya.parser.Bank
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.floor

/** A panel on the page: the design's #16161b card, 20dp corners. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    radius: Dp = 20.dp,
    bordered: Boolean = false,
    padding: PaddingValues = PaddingValues(vertical = 4.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Lekhya.Panel)
            .then(if (bordered) Modifier.border(1.dp, Lekhya.Border, shape) else Modifier)
            .padding(padding),
        content = content,
    )
}

/** A small capitalised heading over a panel: "ORGANIZE", "MONTH". */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier.padding(start = 4.dp, top = 8.dp),
        style = textStyle(11.0, FontWeight.SemiBold, tracking = 1.2),
        color = Lekhya.Text4,
    )
}

/** A thin line between rows of a panel, inset like the rows. */
@Composable
fun PanelDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Lekhya.Divider))
}

/** The page's top bar: an optional back (or close) button, the title, then [actions]. Sits under the status bar. */
@Composable
fun LekhyaTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    navigationIcon: ImageVector = LekhyaIcons.ArrowBack,
    navigationLabel: String = "Back",
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Lekhya.Page)
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconAction(navigationIcon, navigationLabel, onBack, tint = Lekhya.Text)
        Text(
            title,
            Modifier.weight(1f).padding(start = if (onBack != null) 4.dp else 12.dp),
            style = textStyle(16.0, FontWeight.SemiBold),
            color = Lekhya.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

/** A 48dp round icon button, Android's smallest comfortable touch target. */
@Composable
fun IconAction(icon: ImageVector, contentDescription: String?, onClick: () -> Unit, tint: Color = Lekhya.Text3, enabled: Boolean = true) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, Modifier.size(22.dp), tint = if (enabled) tint else Lekhya.Chevron)
    }
}

/** The design's switch: lavender when on, an outlined track with a grey knob when off, with a tick as it flips. */
@Composable
fun LekhyaSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { change ->
            { on: Boolean ->
                haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                change(on)
            }
        },
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Lekhya.OnAccent,
            checkedTrackColor = Lekhya.Accent,
            checkedBorderColor = Lekhya.Accent,
            uncheckedThumbColor = Lekhya.Text4,
            uncheckedTrackColor = Color.Transparent,
            uncheckedBorderColor = Lekhya.Dim,
        ),
    )
}

/** A rounded square with a thin outline holding an icon or a glyph: a row's leading tile. */
@Composable
fun IconTile(size: Dp = 40.dp, radius: Dp = 12.dp, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).border(1.dp, Lekhya.Outline, RoundedCornerShape(radius)),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** [icon] in an [IconTile], in [tint]. */
@Composable
fun LineIconTile(icon: ImageVector, tint: Color = Lekhya.Text3, size: Dp = 40.dp) {
    IconTile(size) { Icon(icon, null, Modifier.size(size / 2), tint = tint) }
}

/** A category's line icon in its colour, or its emoji when no line icon stands for it. */
@Composable
fun CategoryGlyph(category: CategoryEntity?, size: Dp = 20.dp, tint: Color? = null) {
    val icon = CategoryIcons.of(category)
    when {
        icon != null -> Icon(icon, category?.name, Modifier.size(size), tint = tint ?: category?.let { Color(it.color) } ?: Lekhya.Text4)
        else -> Text(category?.emoji.orEmpty(), fontSize = (size.value * 0.8f).sp, lineHeight = size.value.sp)
    }
}

/** A category's tile: its glyph in an outlined square. */
@Composable
fun CategoryTile(category: CategoryEntity?, size: Dp = 40.dp) {
    IconTile(size) { CategoryGlyph(category, size / 2) }
}

/** An outlined pill naming a category with its line icon, at the bottom right of a payment card. */
@Composable
fun CategoryPill(category: CategoryEntity?, modifier: Modifier = Modifier, height: Dp = 28.dp, tint: Color? = null) {
    Row(
        modifier
            .height(height)
            .border(1.dp, Lekhya.Outline, RoundedCornerShape(height / 2))
            .padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CategoryGlyph(category, if (height < 28.dp) 15.dp else 16.dp, tint)
        Text(
            category?.shortName ?: "Uncategorized",
            style = textStyle(12.0, FontWeight.Medium),
            color = tint ?: Lekhya.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An outlined pill with a line icon and a label, like a group's payment count. */
@Composable
fun IconPill(icon: ImageVector, label: String, modifier: Modifier = Modifier) {
    Row(
        modifier.height(28.dp).border(1.dp, Lekhya.Outline, RoundedCornerShape(14.dp)).padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = Lekhya.Text2)
        Text(label, style = textStyle(12.0, FontWeight.Medium), color = Lekhya.Text2, maxLines = 1)
    }
}

/** A category's name without the long tails: "Entertainment", "Bills", "Cash". */
val CategoryEntity.shortName: String
    get() = name.removeSuffix(" & subscriptions").removeSuffix(" & utilities").removeSuffix(" withdrawal")

/** How a pill-shaped button looks. */
enum class PillStyle { ACCENT, RAISED, OUTLINED, DASHED }

/** When the last tap tick played, so the Confirm of the change it made stays still: one action, one haptic. */
private var lastTapTick = 0L

/** How long a tab's scroll to the page tapped takes, at most; the pick changes it makes in that time do not tick. */
private const val TAP_SCROLL_MS = 600L

/** How long after a tap tick a Confirm still counts as felt. */
private const val TICK_COVERS_CONFIRM_MS = 1_500L

/**
 * The faintest tick Android has, for a tap that does something: a button press, or picking a chip, tab or segment.
 * Opening a row, card or page plays none. Compose's types start at a full tick, so this goes through the view:
 * [HapticFeedbackConstants.CLOCK_TICK] plays the texture tick on every version Lekhya runs on, needs no permission,
 * and follows the phone's Touch feedback setting.
 */
@Composable
fun rememberTapTick(): () -> Unit {
    val view = LocalView.current
    return remember(view) {
        {
            lastTapTick = SystemClock.uptimeMillis()
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
}

/** A pill-shaped button: lavender for the main action, raised grey, outlined, or dashed for "add". */
@Composable
fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PillStyle = PillStyle.RAISED,
    icon: ImageVector? = null,
    height: Dp = 32.dp,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(height / 2)
    val tick = rememberTapTick()
    val fg = when (style) {
        PillStyle.ACCENT -> Lekhya.OnAccent
        PillStyle.RAISED -> Lekhya.Text
        PillStyle.OUTLINED -> Lekhya.Text2
        PillStyle.DASHED -> Lekhya.Accent
    }
    Row(
        modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .then(
                when (style) {
                    PillStyle.ACCENT -> Modifier.background(Lekhya.Accent)
                    PillStyle.RAISED -> Modifier.background(Lekhya.Raised2)
                    PillStyle.OUTLINED -> Modifier.border(1.dp, Lekhya.OutlineStrong, shape)
                    PillStyle.DASHED -> Modifier.dashedOutline(height / 2)
                },
            )
            .clickable(enabled = enabled, role = Role.Button) {
                tick()
                onClick()
            }
            .padding(horizontal = if (height > 40.dp) 18.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        icon?.let { Icon(it, null, Modifier.size(18.dp), tint = fg) }
        Text(
            label,
            style = textStyle(if (height > 40.dp) 14.0 else 13.0, FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A filter chip: lavender when on, outlined when off. */
@Composable
fun FilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable (tint: Color) -> Unit)? = null,
) {
    val background by animateColorAsState(if (selected) Lekhya.Accent else Color.Transparent, label = "Filter background")
    val border by animateColorAsState(if (selected) Lekhya.Accent else Lekhya.OutlineStrong, label = "Filter border")
    val foreground by animateColorAsState(if (selected) Lekhya.OnAccent else Lekhya.Text2, label = "Filter text")
    val shape = RoundedCornerShape(17.dp)
    val tick = rememberTapTick()
    Row(
        modifier
            .height(34.dp)
            .clip(shape)
            .background(background)
            .border(1.dp, border, shape)
            .clickable(role = Role.Checkbox) {
                tick()
                onClick()
            }
            .semantics { this.selected = selected }
            .padding(start = if (leading != null) 10.dp else 14.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading?.invoke(foreground)
        Text(label, style = textStyle(13.0, FontWeight.Medium), color = foreground, maxLines = 1)
    }
}

/** A month chip: white when picked, grey otherwise. */
@Composable
fun MonthPill(label: String, selected: Boolean, onClick: () -> Unit, height: Dp = 32.dp) {
    val background by animateColorAsState(if (selected) Lekhya.Text else Lekhya.Raised, label = "Month background")
    val foreground by animateColorAsState(if (selected) Lekhya.Page else Lekhya.Text3, label = "Month text")
    val tick = rememberTapTick()
    Box(
        Modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(background)
            .clickable(role = Role.RadioButton) {
                if (!selected) tick()
                onClick()
            }
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = textStyle(13.0, FontWeight.Medium), color = foreground, maxLines = 1)
    }
}

/** A segmented control in a tray: the picked segment is raised. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, tray: Color = Lekhya.Panel) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tray).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val tick = rememberTapTick()
        options.forEach { (value, label) ->
            val on = value == selected
            val foreground by animateColorAsState(if (on) Lekhya.Text else Lekhya.Text4, label = "Tab text")
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(animateColorAsState(if (on) Lekhya.Raised2 else Color.Transparent, label = "Segment background").value)
                    .clickable(role = Role.RadioButton) {
                        if (!on) tick()
                        onSelect(value)
                    }
                    .semantics { this.selected = on },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = textStyle(13.0, FontWeight.SemiBold), color = foreground, maxLines = 1)
            }
        }
    }
}

/**
 * Text tabs with a line under the row; the picked one is white with a lavender underline. [position], a fractional
 * tab index, puts the underline part way between two tabs, so it can follow a pager mid-swipe; without it the
 * underline glides to [selected].
 */
@Composable
fun <T> UnderlineTabs(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    position: (() -> Float)? = null,
) {
    val glide by animateFloatAsState(options.indexOfFirst { it.first == selected }.coerceAtLeast(0).toFloat(), label = "Tab underline")
    // Each tab's bounds in the row, for the underline to span; read only when drawing, so a swipe only redraws.
    val bounds = remember(options.size) { mutableStateListOf(*Array(options.size) { Rect.Zero }) }
    Box(modifier.fillMaxWidth()) {
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.dp).background(Lekhya.Border))
        Row(
            Modifier.drawBehind {
                val at = (position?.invoke() ?: glide).coerceIn(0f, options.lastIndex.toFloat())
                val from = bounds[floor(at).toInt()]
                val to = bounds[ceil(at).toInt()]
                val f = at - floor(at)
                val thickness = 2.dp.toPx()
                drawRect(
                    Lekhya.Accent,
                    topLeft = Offset(from.left + (to.left - from.left) * f, size.height - thickness),
                    size = Size(from.width + (to.width - from.width) * f, thickness),
                )
            },
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            val tick = rememberTapTick()
            // A swipe moves the pick with no tap, so it ticks as the pick changes, halfway across, like a detent.
            // A tap has ticked already; the pages its scroll passes on the way stay still.
            var shown by remember { mutableStateOf(selected) }
            LaunchedEffect(selected) {
                if (selected != shown && SystemClock.uptimeMillis() - lastTapTick > TAP_SCROLL_MS) tick()
                shown = selected
            }
            options.forEachIndexed { index, (value, label) ->
                val on = value == selected
                val foreground by animateColorAsState(if (on) Lekhya.Text else Lekhya.Text4, label = "Tab text")
                // As wide as its label, so the underline is too.
                Box(
                    Modifier
                        .height(40.dp)
                        .onPlaced { bounds[index] = it.boundsInParent() }
                        .clickable(role = Role.Tab) {
                            if (!on) tick()
                            onSelect(value)
                        }
                        .semantics { this.selected = on },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, Modifier.padding(bottom = 2.dp), style = textStyle(14.0, FontWeight.SemiBold), color = foreground, maxLines = 1)
                }
            }
        }
    }
}

/** A row of a settings-style panel: a leading tile, a label with an optional caption, then [trailing]. */
@Composable
fun PanelRow(
    label: String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    overline: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            overline?.let { Text(it, style = textStyle(11.5), color = Lekhya.Text4) }
            Text(label, style = textStyle(15.0, FontWeight.Medium), color = Lekhya.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            caption?.let { Text(it, style = textStyle(12.0, lineHeight = 16.0), color = Lekhya.Text4) }
        }
        trailing()
    }
}

/** The grey chevron at the end of a row that opens something. */
@Composable
fun Chevron() {
    Icon(LekhyaIcons.ChevronRight, null, Modifier.size(20.dp), tint = Lekhya.Chevron)
}

/**
 * A snackbar message with the [haptic] its host plays as it appears: Confirm for a change made, Reject for one refused,
 * null for none, as when a switch has already ticked for the change. A plain [SnackbarHostState.showSnackbar] confirms.
 */
class Notice(
    override val message: String,
    override val actionLabel: String? = null,
    val haptic: HapticFeedbackType? = HapticFeedbackType.Confirm,
    override val duration: SnackbarDuration = SnackbarDuration.Long,
) : SnackbarVisuals {
    override val withDismissAction = true
}

/** Shows [notice] in place of any earlier snackbar; true when the user taps its action. */
suspend fun SnackbarHostState.tell(notice: Notice): Boolean {
    currentSnackbarData?.dismiss()
    return showSnackbar(notice) == SnackbarResult.ActionPerformed
}

// Snackbars that have played their haptic, so a second host showing the same one (the payment sheet's) stays still.
private val feltSnackbars: MutableSet<SnackbarData> = Collections.newSetFromMap(WeakHashMap())

/** The design's snackbar: light on the dark page, with a dark indigo action. Each one plays its [Notice.haptic] once. */
@Composable
fun LekhyaSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    SnackbarHost(state, modifier) { data ->
        LaunchedEffect(data) {
            val haptic = when (val visuals = data.visuals) {
                is Notice -> visuals.haptic
                else -> HapticFeedbackType.Confirm
            }
            // A Confirm right after a tap tick is already felt; a Reject always plays, since it says something new.
            val felt = SystemClock.uptimeMillis() - lastTapTick < TICK_COVERS_CONFIRM_MS
            if (feltSnackbars.add(data) && haptic != null && !(haptic == HapticFeedbackType.Confirm && felt)) {
                haptics.performHapticFeedback(haptic)
            }
        }
        Snackbar(
            data,
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(14.dp),
            containerColor = Lekhya.Snack,
            contentColor = Lekhya.OnSnack,
            actionColor = Lekhya.SnackAction,
            dismissActionContentColor = Lekhya.OnSnack,
        )
    }
}

/** Centered grey text for an empty list. */
@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.fillMaxWidth().padding(32.dp),
        style = textStyle(14.0),
        color = Lekhya.Text4,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

/** A dashed outline all round, [radius] at the corners. */
fun Modifier.dashedOutline(radius: Dp, color: Color = Lekhya.Dashed, width: Dp = 1.5.dp): Modifier = drawBehind {
    val stroke = width.toPx()
    val inset = stroke / 2
    val r = radius.toPx()
    val path = Path().apply {
        addRoundRect(
            androidx.compose.ui.geometry.RoundRect(
                inset, inset, size.width - inset, size.height - inset,
                androidx.compose.ui.geometry.CornerRadius(r, r),
            ),
        )
    }
    drawPath(path, color, style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke * 3, stroke * 2))))
}

/** A dashed outline on the sides and bottom only, for the tab tucked under a card. */
private fun Modifier.dashedTab(radius: Dp, color: Color, width: Dp = 1.5.dp): Modifier = drawBehind {
    val stroke = width.toPx()
    val inset = stroke / 2
    val r = radius.toPx()
    val w = size.width - inset
    val h = size.height - inset
    val path = Path().apply {
        moveTo(inset, 0f)
        lineTo(inset, h - r)
        arcTo(Rect(inset, h - 2 * r, inset + 2 * r, h), 180f, -90f, false)
        lineTo(w - r, h)
        arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 90f, -90f, false)
        lineTo(w, 0f)
    }
    drawPath(path, color, style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke * 3, stroke * 2))))
}

/** Draws the content [by] higher and takes that much less room, so it tucks under what is above. */
private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = by.roundToPx()
    layout(placeable.width, (placeable.height - shift).coerceAtLeast(0)) { placeable.place(0, -shift) }
}

/**
 * The dashed tab tucked under a card, holding its description or another action. [inset] is how far in from the
 * card's sides it starts, [overlap] how far it reaches under the card.
 */
@Composable
fun DashedTab(
    modifier: Modifier = Modifier,
    inset: Dp = 10.dp,
    overlap: Dp = 10.dp,
    radius: Dp = 14.dp,
    color: Color = Lekhya.Dashed,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .pullUp(overlap)
            .padding(horizontal = inset)
            .clip(RoundedCornerShape(bottomStart = radius, bottomEnd = radius))
            .dashedTab(radius, color)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 12.dp, end = 12.dp, top = overlap + 6.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top,
    ) { content() }
}

/** A payment's description in its dashed tab. */
@Composable
fun DescriptionTab(text: String) {
    DashedTab {
        Icon(LekhyaIcons.Notes, null, Modifier.padding(top = 1.dp).size(15.dp), tint = Lekhya.Text3)
        Text(text, style = textStyle(12.5, lineHeight = 17.0), color = Lekhya.Text3)
    }
}

/**
 * A payment as a card: [payee] and [date] on top; the [amount] large below, with a grey [note] under it; the
 * [category] pill at the bottom right; and [description] in a dashed tab under the card. A payment that is not
 * [counted] is grey throughout with a crossed-circle mark by the amount, struck through when it is [struck] (left out);
 * [faded] dims the whole card. The payee is a lighter grey than the amount so the amount leads; a counted [credit]'s
 * amount is green. A [recurring] payment has
 * a repeat mark by its date. A tap on the category is [onCategoryClick] when given, and otherwise the card's tap; a
 * long-press on it is the card's long-press.
 */
@Composable
fun PaymentCard(
    payee: String,
    date: String,
    amount: String,
    category: CategoryEntity?,
    modifier: Modifier = Modifier,
    note: String? = null,
    description: String? = null,
    credit: Boolean = false,
    counted: Boolean = true,
    struck: Boolean = false,
    faded: Boolean = false,
    selected: Boolean = false,
    showCategory: Boolean = true,
    bank: Bank? = null,
    recurring: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onCategoryClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    val background by animateColorAsState(if (selected) Lekhya.AccentWash else Lekhya.Panel, label = "Card selection")
    val border by animateColorAsState(if (selected) Lekhya.Accent else Lekhya.Border, label = "Card outline")
    val opacity by animateFloatAsState(if (faded) 0.75f else 1f, label = "Card opacity")
    Column(modifier.fillMaxWidth().alpha(opacity)) {
        Column(
            Modifier
                .zIndex(1f)
                .fillMaxWidth()
                .clip(shape)
                .background(background)
                .border(if (selected) 1.5.dp else 1.dp, border, shape)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .semantics { this.selected = selected }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // A payment with no known bank shows no mark, rather than a guessed one.
                bank?.let { BankMark(it, muted = !counted) }
                Text(
                    payee,
                    Modifier.weight(1f),
                    style = textStyle(14.5, FontWeight.Medium),
                    color = if (counted) Lekhya.Text3 else Lekhya.Text4,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (recurring) Icon(LekhyaIcons.Autorenew, "Recurring", Modifier.size(14.dp), tint = Lekhya.Text4)
                Text(date, style = textStyle(12.0).copy(fontFeatureSettings = "tnum"), color = Lekhya.Text4, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            amount,
                            style = moneyStyle(22.0, 26.0, -0.4).copy(textDecoration = if (struck) TextDecoration.LineThrough else null),
                            color = when {
                                !counted -> Lekhya.Text4
                                credit -> Lekhya.MoneyIn
                                else -> Lekhya.Text
                            },
                            maxLines = 1,
                        )
                        if (!counted) Icon(LekhyaIcons.Cancel, "Not counted in cash flow", Modifier.size(16.dp), tint = Lekhya.Text4)
                    }
                    note?.let {
                        Text(it, style = textStyle(11.5), color = Lekhya.Text4, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (showCategory) {
                    // Its own tap target: a tap on the pill does not reach the card, so it opens the picker instead of the payment.
                    val pillTap = if (onCategoryClick == null) Modifier else Modifier
                        .clip(RoundedCornerShape(50))
                        .combinedClickable(onClick = onCategoryClick, onLongClick = onLongClick)
                    CategoryPill(category, pillTap, tint = if (counted) null else Lekhya.Text4)
                }
            }
        }
        description?.let { DescriptionTab(it) }
    }
}

/** A summary card for a group or refund group: name and dates, the amount with a note, and a pill. */
@Composable
fun GroupCard(
    name: String,
    range: String,
    amount: String,
    note: String?,
    pillIcon: ImageVector,
    pill: String,
    onClick: () -> Unit,
) {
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
            Text(name, Modifier.weight(1f), style = textStyle(14.5, FontWeight.Medium), color = Lekhya.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(range, style = textStyle(12.0), color = Lekhya.Text4, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(amount, style = moneyStyle(22.0, 26.0, -0.4), color = Lekhya.Text, maxLines = 1)
                note?.let { Text(it, style = textStyle(11.5), color = Lekhya.Text4, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            IconPill(pillIcon, pill)
        }
    }
}

/** A big total with its label above and a caption below, as on a group's page. */
@Composable
fun HeroAmount(label: String, amount: String, caption: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = textStyle(12.5), color = Lekhya.Text4)
        Text(amount, style = moneyStyle(40.0, 44.0, -1.5), color = Lekhya.Text, maxLines = 1)
        caption?.let { Text(it, style = textStyle(12.5), color = Lekhya.Text4) }
    }
}

/** Space for content under the last item, so a list can scroll clear of a floating button. */
@Composable
fun BottomSpace(height: Dp = 24.dp) {
    Box(Modifier.heightIn(min = height).width(1.dp))
}
