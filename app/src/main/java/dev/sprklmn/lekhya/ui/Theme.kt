package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.sprklmn.lekhya.R

/**
 * Lekhya's palette. The app is dark only: near-black pages, slightly lighter panels, white and three greys of text,
 * and the lavender accent. Amounts stay neutral in lists; green only marks Money in on Home.
 */
object Lekhya {
    val Page = Color(0xFF0C0C0F)
    val Panel = Color(0xFF16161B)
    val Raised = Color(0xFF1B1B21)
    val Raised2 = Color(0xFF26262E)
    val Field = Color(0xFF111114)
    val Divider = Color(0xFF1F1F26)
    val Border = Color(0xFF24242C)
    val Outline = Color(0xFF2C2C35)
    val OutlineStrong = Color(0xFF33333D)
    val Dashed = Color(0xFF3A3A46)
    val Chevron = Color(0xFF4A4A55)
    val Dim = Color(0xFF5C5C68)

    val Text = Color(0xFFF4F4F6)
    val Text2 = Color(0xFFC9C9D3)
    val Text3 = Color(0xFFA4A4B0)
    val Text4 = Color(0xFF858591)
    val TextOff = Color(0xFF6C6C78)

    val Accent = Color(0xFFBCC2FF)
    val OnAccent = Color(0xFF12142E)
    val AccentWash = Color(0xFF1D1E2B)
    val OnAccentWash = Color(0xFFD6D9FF)
    val AccentTile = Color(0xFF1F2033)
    val MoneyIn = Color(0xFF81C784)
    val Error = Color(0xFFFFB4AB)

    val Snack = Color(0xFFE9E9F0)
    val OnSnack = Color(0xFF16161B)
    val SnackAction = Color(0xFF3F4AA8)
}

val DmSans = FontFamily(
    Font(R.font.dm_sans_regular, FontWeight.Normal),
    Font(R.font.dm_sans_medium, FontWeight.Medium),
    Font(R.font.dm_sans_semibold, FontWeight.SemiBold),
    Font(R.font.dm_sans_semibold, FontWeight.Bold),
)

/** Amounts, and the headings that sit with them. */
val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk_regular, FontWeight.Normal),
    Font(R.font.space_grotesk_medium, FontWeight.Medium),
    Font(R.font.space_grotesk_semibold, FontWeight.SemiBold),
    Font(R.font.space_grotesk_semibold, FontWeight.Bold),
)

/** An amount in Space Grotesk with tabular figures, so amounts line up; [tracking] is in sp, like the design's px. */
fun moneyStyle(size: Double, lineHeight: Double = size + 4, tracking: Double = 0.0, weight: FontWeight = FontWeight.Medium) = TextStyle(
    fontFamily = SpaceGrotesk,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = (tracking / size).em,
    fontFeatureSettings = "tnum",
)

/** Text in DM Sans; [tracking] is in sp. */
fun textStyle(size: Double, weight: FontWeight = FontWeight.Normal, lineHeight: Double = size * 1.35, tracking: Double = 0.0) = TextStyle(
    fontFamily = DmSans,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = (tracking / size).em,
)

private val LekhyaTypography = Typography(
    displayLarge = moneyStyle(50.0, 56.0, -2.0),
    displayMedium = moneyStyle(40.0, 44.0, -1.5),
    displaySmall = moneyStyle(32.0, 38.0, -1.0),
    headlineLarge = textStyle(26.0, FontWeight.SemiBold),
    headlineMedium = textStyle(22.0, FontWeight.SemiBold),
    headlineSmall = textStyle(18.0, FontWeight.SemiBold),
    titleLarge = textStyle(18.0, FontWeight.SemiBold),
    titleMedium = textStyle(16.0, FontWeight.SemiBold),
    titleSmall = textStyle(15.0, FontWeight.SemiBold),
    bodyLarge = textStyle(15.0, FontWeight.Medium, 20.0),
    bodyMedium = textStyle(13.5, lineHeight = 19.0),
    bodySmall = textStyle(12.0, lineHeight = 16.0),
    labelLarge = textStyle(14.0, FontWeight.SemiBold),
    labelMedium = textStyle(12.5, FontWeight.Medium),
    labelSmall = textStyle(11.0, FontWeight.SemiBold, tracking = 1.2),
)

private val LekhyaColors = darkColorScheme(
    primary = Lekhya.Accent,
    onPrimary = Lekhya.OnAccent,
    primaryContainer = Lekhya.AccentWash,
    onPrimaryContainer = Lekhya.OnAccentWash,
    inversePrimary = Lekhya.SnackAction,
    secondary = Lekhya.Text2,
    onSecondary = Lekhya.OnAccent,
    secondaryContainer = Lekhya.Raised2,
    onSecondaryContainer = Lekhya.Text,
    tertiary = Lekhya.MoneyIn,
    onTertiary = Lekhya.OnAccent,
    tertiaryContainer = Lekhya.AccentTile,
    error = Lekhya.Error,
    onTertiaryContainer = Lekhya.OnAccentWash,
    background = Lekhya.Page,
    onBackground = Lekhya.Text,
    surface = Lekhya.Page,
    onSurface = Lekhya.Text,
    surfaceVariant = Lekhya.Panel,
    onSurfaceVariant = Lekhya.Text4,
    surfaceTint = Color.Transparent,
    inverseSurface = Lekhya.Snack,
    inverseOnSurface = Lekhya.OnSnack,
    outline = Lekhya.Dim,
    outlineVariant = Lekhya.Border,
    scrim = Color.Black,
    surfaceBright = Lekhya.Raised,
    surfaceDim = Lekhya.Page,
    surfaceContainerLowest = Lekhya.Page,
    surfaceContainerLow = Lekhya.Panel,
    surfaceContainer = Lekhya.Panel,
    surfaceContainerHigh = Lekhya.Panel,
    surfaceContainerHighest = Lekhya.Raised,
)

private val LekhyaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun LekhyaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LekhyaColors, typography = LekhyaTypography, shapes = LekhyaShapes, content = content)
}
