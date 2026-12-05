package com.solis.remote.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object SolisColors {
    val Black = Color(0xFF000000)
    val Surface = Color(0xFF0C0D0F)
    val Raised = Color(0xFF15171A)
    val RaisedHigh = Color(0xFF1D2024)
    val Outline = Color(0xFF2A2E33)
    val Teal = Color(0xFF2DD4BF)
    val TealBright = Color(0xFF5EEAD4)
    val TealDeep = Color(0xFF0D3B36)
    val Text = Color(0xFFECEFF1)
    val TextDim = Color(0xFF9AA3AB)
    val Warning = Color(0xFFFBBF24)
    val Error = Color(0xFFF87171)
    val Success = Color(0xFF34D399)
}

private val scheme = darkColorScheme(
    primary = SolisColors.Teal,
    onPrimary = Color(0xFF00201C),
    primaryContainer = SolisColors.TealDeep,
    onPrimaryContainer = SolisColors.TealBright,
    secondary = SolisColors.TealBright,
    onSecondary = Color(0xFF00201C),
    secondaryContainer = SolisColors.RaisedHigh,
    onSecondaryContainer = SolisColors.Text,
    background = SolisColors.Black,
    onBackground = SolisColors.Text,
    surface = SolisColors.Black,
    onSurface = SolisColors.Text,
    surfaceVariant = SolisColors.Raised,
    onSurfaceVariant = SolisColors.TextDim,
    surfaceContainerLowest = SolisColors.Black,
    surfaceContainerLow = SolisColors.Surface,
    surfaceContainer = SolisColors.Surface,
    surfaceContainerHigh = SolisColors.Raised,
    surfaceContainerHighest = SolisColors.RaisedHigh,
    outline = SolisColors.Outline,
    outlineVariant = SolisColors.Outline,
    error = SolisColors.Error,
    onError = Color.Black,
)

private val typography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.15.sp),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp),
)

private val shapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
)

@Composable
fun SolisTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
}
