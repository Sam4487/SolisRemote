package com.solis.remote.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solis.remote.core.KeyDirection
import com.solis.remote.ui.theme.SolisColors

/**
 * Traditional TV number pad (1–9, Clear 0 Enter) with a channel display and backspace.
 * Sized from [width] so it fits beside the D-pad on narrow phones.
 */
@Composable
fun ChannelKeypad(
    digits: String,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onEnter: () -> Unit,
    haptics: Boolean,
    width: Dp,
    modifier: Modifier = Modifier,
) {
    val gap = 6.dp
    val keyW = (width - gap * 2) / 3
    val keyH = (keyW * 0.82f).coerceIn(40.dp, 60.dp)
    val shape = RoundedCornerShape(16.dp)
    val digitSize = if (keyW < 52.dp) 20.sp else 24.sp

    Column(modifier.width(width), verticalArrangement = Arrangement.spacedBy(gap)) {
        // Channel display
        Row(
            Modifier
                .fillMaxWidth()
                .height(keyH)
                .clip(shape)
                .background(SolisColors.Black)
                .border(1.dp, if (digits.isEmpty()) SolisColors.Outline else SolisColors.Teal.copy(alpha = 0.7f), shape)
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("CH", style = MaterialTheme.typography.labelSmall, color = SolisColors.TextDim)
            AnimatedContent(
                targetState = digits,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                modifier = Modifier.weight(1f),
                label = "channel",
            ) { shown ->
                Text(
                    shown.ifEmpty { "– – –" },
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp),
                    color = if (shown.isEmpty()) SolisColors.TextDim.copy(alpha = 0.5f) else SolisColors.TealBright,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 1,
                )
            }
            RemoteKeyButton(
                "Backspace",
                onKey = { if (it == KeyDirection.SHORT) onBackspace() },
                repeatable = true,
                haptics = haptics,
                shape = RoundedCornerShape(12.dp),
                container = SolisColors.Black,
                modifier = Modifier.size(keyH),
            ) { KeyIcon(SolisIcons.Backspace, "Backspace", tint = SolisColors.TextDim, size = 20.dp) }
        }

        val rows = listOf("123", "456", "789")
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (d in row) DigitKey(d, onDigit, haptics, keyW, keyH, digitSize)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            RemoteKeyButton(
                "Clear channel number",
                onKey = { if (it == KeyDirection.SHORT) onClear() },
                repeatable = true, autoRepeat = false, haptics = haptics,
                shape = shape, modifier = Modifier.size(keyW, keyH),
            ) { Text("Clear", style = MaterialTheme.typography.labelLarge, color = SolisColors.TextDim) }
            DigitKey('0', onDigit, haptics, keyW, keyH, digitSize)
            RemoteKeyButton(
                "Enter channel number",
                onKey = { if (it == KeyDirection.SHORT) onEnter() },
                repeatable = true, autoRepeat = false, haptics = haptics,
                shape = shape, container = SolisColors.TealDeep, pressedContainer = SolisColors.Teal.copy(alpha = 0.45f),
                modifier = Modifier.size(keyW, keyH),
            ) { Text("Enter", style = MaterialTheme.typography.labelLarge, color = SolisColors.TealBright, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun DigitKey(d: Char, onDigit: (Char) -> Unit, haptics: Boolean, w: Dp, h: Dp, size: androidx.compose.ui.unit.TextUnit) {
    // repeatable + no auto-repeat: reacts on touch-down, one press per tap.
    RemoteKeyButton(
        "Number $d",
        onKey = { if (it == KeyDirection.SHORT) onDigit(d) },
        repeatable = true, autoRepeat = false, haptics = haptics,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.size(w, h),
    ) {
        Text(d.toString(), fontSize = size, fontWeight = FontWeight.Medium, color = SolisColors.Text)
    }
}
