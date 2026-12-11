package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.data.TextLimits

/**
 * An [OutlinedTextField] that holds at most [max] chars: typing or pasting stops there. Once the text is
 * [counterFrom] chars or more, a counter ("128/150") shows; free text shows it 20 chars before the limit, a name only at
 * the limit. Text stored longer before the limit (see [TextLimits]) is shown whole, with the counter in red, and can
 * only get shorter; [fits] says when it is short enough to save.
 */
@Composable
fun LimitedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    max: Int,
    modifier: Modifier = Modifier,
    counterFrom: Int = max,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val over = !fits(value, max)
    val counter = value.length >= counterFrom
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(capped(value, it, max)) },
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        prefix = prefix,
        suffix = suffix,
        supportingText = if (supportingText == null && !counter) {
            null
        } else {
            {
                Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f)) { supportingText?.invoke() }
                    if (counter) Text("${value.length}/$max")
                }
            }
        },
        isError = isError || over,
        singleLine = singleLine,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
    )
}

/** Whether [text] can be saved in a field of [max] chars. */
fun fits(text: String, max: Int): Boolean = text.length <= max

/**
 * What a field of [max] chars holding [old] takes when an edit makes it [new]: all of it while it fits or gets no
 * longer (text stored longer before the limit can be shortened), else as much as fits, never half an emoji.
 */
fun capped(old: String, new: String, max: Int): String = when {
    new.length <= max || new.length <= old.length -> new
    old.length >= max -> old
    Character.isHighSurrogate(new[max - 1]) -> new.take(max - 1)
    else -> new.take(max)
}

/** A person's name in a chip: one line, at most 160dp wide, cut short with "…". */
@Composable
fun ChipName(name: String) {
    Text(name, Modifier.widthIn(max = 160.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}
