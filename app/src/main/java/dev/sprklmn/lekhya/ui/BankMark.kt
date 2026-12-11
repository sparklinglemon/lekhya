package dev.sprklmn.lekhya.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.sprklmn.lekhya.R
import dev.sprklmn.lekhya.parser.Bank

/** The bank's icon: a small disc drawn from a bundled vector, so it is sharp at any size and needs no network. */
@DrawableRes
private fun Bank.icon(): Int = when (this) {
    Bank.HDFC -> R.drawable.bank_hdfc
    Bank.SBI -> R.drawable.bank_sbi
    Bank.ICICI -> R.drawable.bank_icici
    Bank.KOTAK -> R.drawable.bank_kotak
    Bank.AXIS -> R.drawable.bank_axis
    Bank.PLUXEE -> R.drawable.bank_pluxee
}

/** Removes the colour, for the mark of a payment not counted. */
private val Greyscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** The bank's icon in its brand colours, or in grey and faded when [muted] (a payment not counted). */
@Composable
fun BankMark(bank: Bank, modifier: Modifier = Modifier, size: Dp = 18.dp, muted: Boolean = false) {
    Image(
        painterResource(bank.icon()),
        contentDescription = "${bank.label} account",
        modifier = modifier.size(size).alpha(if (muted) 0.45f else 1f),
        colorFilter = if (muted) Greyscale else null,
    )
}
