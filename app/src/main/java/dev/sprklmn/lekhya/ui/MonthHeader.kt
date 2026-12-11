package dev.sprklmn.lekhya.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.sprklmn.lekhya.data.MonthGroup
import kotlin.math.roundToInt

/** The month's name in the header and in the list: "October 2026", the year greyed. */
private val MonthTitleStyle = moneyStyle(30.0, 34.0, -0.8, FontWeight.SemiBold)

/** How small the title gets once the header folds into the bar: 30sp down to 16sp. */
private const val FOLDED_SCALE = 16f / 30f

private val Start = 20.dp
private val End = 16.dp
private val Gap = 8.dp

/** The header's room above its title and around the bar's contents. */
private val Edge = 8.dp

/** The row under the title, as tall as the Filters button it holds. */
private val MetaRow = 36.dp

/**
 * How far the All list's month header has folded, worked out from [list]. Open, it is [openPx] tall with the month
 * as a large title; it folds while the list's first [openPx] − [foldedPx] pixels scroll, into a [foldedPx] bar.
 */
@Stable
class MonthHeaderState(val list: LazyListState, val openPx: Int, val foldedPx: Int) {
    /** 0 while the header is open, 1 once it is a bar. Read it in layout or drawing, not in composition. */
    val fraction: Float
        get() = if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / (openPx - foldedPx).toFloat()).coerceIn(0f, 1f)

    val heightPx: Int get() = lerp(openPx, foldedPx, fraction)

    /** Where a fold left halfway should settle once the list stops: the scroll that opens or folds it the rest of the way. */
    fun settleBy(): Float? {
        if (list.firstVisibleItemIndex > 0) return null
        val offset = list.firstVisibleItemScrollOffset
        val range = openPx - foldedPx
        if (offset <= 0 || offset >= range) return null
        return if (offset > range / 2) (range - offset).toFloat() else -offset.toFloat()
    }
}

@Composable
fun rememberMonthHeaderState(list: LazyListState): MonthHeaderState {
    val density = LocalDensity.current
    return remember(list, density) {
        with(density) {
            val title = MonthTitleStyle.lineHeight.toPx()
            val open = Edge.toPx() + title + 4.dp.toPx() + MetaRow.toPx() + 6.dp.toPx()
            val folded = maxOf(MetaRow.toPx(), title * FOLDED_SCALE) + 2 * Edge.toPx()
            MonthHeaderState(list, open.roundToInt(), folded.roundToInt())
        }
    }
}

/**
 * The All list's header, drawn over the list's top: [month]'s name with its year, how many payments it shows and what
 * they spent. As the list scrolls it folds into a bar: the title shrinks and rises into it, the spend fades, and the
 * count moves up beside the title. When another month reaches the bar, its name slides in. [action] sits at the end.
 */
@Composable
fun MonthHeader(state: MonthHeaderState, month: MonthGroup, action: @Composable () -> Unit, modifier: Modifier = Modifier) {
    Layout(
        content = {
            AnimatedMonth(
                month,
                Modifier.layoutId(Part.TITLE).semantics { heading() }.graphicsLayer {
                    val scale = lerp(1f, FOLDED_SCALE, state.fraction)
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                },
            ) { Text(monthTitle(it), style = MonthTitleStyle, maxLines = 1, softWrap = false) }
            AnimatedMonth(month, Modifier.layoutId(Part.META).graphicsLayer { alpha = (1f - state.fraction * 2f).coerceIn(0f, 1f) }) {
                MonthMeta(it)
            }
            // The spend line says the count already, so the count is not read out twice.
            AnimatedMonth(month, Modifier.layoutId(Part.COUNT).clearAndSetSemantics {}.graphicsLayer { alpha = ((state.fraction - 0.5f) * 2f).coerceIn(0f, 1f) }) {
                Text(plural(it.count, "payment"), style = textStyle(13.0), color = Lekhya.Text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.layoutId(Part.ACTION)) { action() }
        },
        modifier = modifier
            .fillMaxWidth()
            // A drag on the header scrolls the list under it, the way a drag on the list does.
            .scrollable(state.list, Orientation.Vertical, reverseDirection = true)
            .background(Lekhya.Page)
            .drawBehind {
                // A hairline under the bar, once the list runs beneath it.
                val y = size.height - 1.dp.toPx()
                drawLine(Lekhya.Divider.copy(alpha = state.fraction), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            },
    ) { measurables, constraints ->
        val f = state.fraction
        val width = constraints.maxWidth
        val start = Start.roundToPx()
        val end = End.roundToPx()
        val gap = Gap.roundToPx()
        fun part(id: Part) = measurables.first { it.layoutId == id }
        val action = part(Part.ACTION).measure(Constraints())
        val title = part(Part.TITLE).measure(Constraints(maxWidth = (width - start - end).coerceAtLeast(0)))
        val meta = part(Part.META).measure(Constraints(maxWidth = (width - start - end - gap - action.width).coerceAtLeast(0)))
        val scale = lerp(1f, FOLDED_SCALE, f)
        val countX = start + (title.width * scale).roundToInt() + gap
        val count = part(Part.COUNT).measure(Constraints(maxWidth = (width - end - gap - action.width - countX).coerceAtLeast(0)))

        val folded = state.foldedPx
        val metaTop = Edge.roundToPx() + MonthTitleStyle.lineHeight.roundToPx() + 4.dp.roundToPx()
        val metaHeight = MetaRow.roundToPx()
        layout(width, state.heightPx) {
            // The title rises from the top of the open header to the middle of the bar.
            title.place(start, lerp(Edge.roundToPx().toFloat(), (folded - title.height * scale) / 2f, f).roundToInt())
            // The spend line scrolls away with the list while it fades.
            meta.place(start, metaTop + (metaHeight - meta.height) / 2 - ((state.openPx - folded) * f).roundToInt())
            // The count settles beside the folded title from a little below.
            count.place(countX, (folded - count.height) / 2 + ((1f - f) * gap).roundToInt())
            action.place(
                width - end - action.width,
                lerp((metaTop + (metaHeight - action.height) / 2).toFloat(), (folded - action.height) / 2f, f).roundToInt(),
            )
        }
    }
}

/** A month's heading in the list, where it starts: the open header's title and line, which the bar takes over. */
@Composable
fun MonthHeading(month: MonthGroup, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(start = Start, end = End, top = 32.dp)) {
        Text(monthTitle(month), Modifier.semantics { heading() }, style = MonthTitleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        MonthMeta(month, Modifier.padding(top = 4.dp))
    }
}

/** "42 payments · ₹12,340 spent", the spend left out when there is none. */
@Composable
private fun MonthMeta(month: MonthGroup, modifier: Modifier = Modifier) {
    val spent = month.spentPaise.takeIf { it > 0 }?.let { " · ${formatWholeRupees(it)} spent" }.orEmpty()
    Text(plural(month.count, "payment") + spent, modifier, style = textStyle(13.0), color = Lekhya.Text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

private fun monthTitle(month: MonthGroup): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = Lekhya.Text)) { append(month.month.monthName()) }
    withStyle(SpanStyle(color = Lekhya.Text4)) { append(" ${month.month.year}") }
}

private enum class Part { TITLE, META, COUNT, ACTION }

/**
 * [content] for [month], slid and faded to the next month when it changes: an older month comes up from below as the
 * list scrolls down, a newer one down from above. A new count or spend for the same month just shows.
 */
@Composable
private fun AnimatedMonth(month: MonthGroup, modifier: Modifier, content: @Composable (MonthGroup) -> Unit) {
    AnimatedContent(
        targetState = month,
        modifier = modifier,
        contentKey = { it.month },
        contentAlignment = Alignment.CenterStart,
        transitionSpec = {
            val down = if (targetState.month < initialState.month) 1 else -1
            (slideInVertically(tween(280, easing = LinearOutSlowInEasing)) { down * it * 3 / 4 } + fadeIn(tween(220, delayMillis = 60))) togetherWith
                (slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { -down * it * 3 / 4 } + fadeOut(tween(140))) using
                SizeTransform(clip = false)
        },
        label = "Month",
    ) { content(it) }
}
