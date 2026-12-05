package com.solis.remote.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.solis.remote.core.KeyDirection
import com.solis.remote.ui.theme.SolisColors

private const val LONG_PRESS_MS = 450L
private const val REPEAT_DELAY_MS = 380L
private const val REPEAT_INTERVAL_MS = 110L

/**
 * A remote key with real press semantics:
 * - repeatable keys (arrows, volume, channel) send one press immediately and auto-repeat while held;
 * - other keys send SHORT on tap, or START_LONG when held and END_LONG on release.
 */
@Composable
fun RemoteKeyButton(
    label: String,
    onKey: (KeyDirection) -> Unit,
    modifier: Modifier = Modifier,
    repeatable: Boolean = false,
    autoRepeat: Boolean = true,
    haptics: Boolean = true,
    shape: Shape = CircleShape,
    container: Color = SolisColors.Raised,
    pressedContainer: Color = SolisColors.TealDeep,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    var pressed by remember { mutableStateOf(false) }
    val currentOnKey by rememberUpdatedState(onKey)
    val currentHaptics by rememberUpdatedState(haptics)
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, tween(90), label = "press")
    val bg by animateColorAsState(if (pressed) pressedContainer else container, tween(90), label = "bg")
    fun buzz(strong: Boolean = false) {
        if (currentHaptics) {
            view.performHapticFeedback(if (strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    Box(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(bg)
            .border(1.dp, if (pressed) SolisColors.Teal.copy(alpha = 0.6f) else SolisColors.Outline.copy(alpha = 0.6f), shape)
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick { currentOnKey(KeyDirection.SHORT); true }
            }
            .pointerInput(repeatable, autoRepeat, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    buzz()
                    try {
                        if (repeatable) {
                            currentOnKey(KeyDirection.SHORT)
                            if (autoRepeat) {
                                var ended = withTimeoutOrNull(REPEAT_DELAY_MS) { waitForUpOrCancellation(); true }
                                while (ended == null) {
                                    currentOnKey(KeyDirection.SHORT)
                                    ended = withTimeoutOrNull(REPEAT_INTERVAL_MS) { waitForUpOrCancellation(); true }
                                }
                            } else {
                                waitForUpOrCancellation()
                            }
                        } else {
                            // true = released, false = gesture cancelled, null = still held
                            val released = withTimeoutOrNull(LONG_PRESS_MS) { waitForUpOrCancellation() != null }
                            when (released) {
                                true -> currentOnKey(KeyDirection.SHORT)
                                false -> Unit
                                null -> {
                                    buzz(strong = true)
                                    currentOnKey(KeyDirection.START_LONG)
                                    waitForUpOrCancellation()
                                    currentOnKey(KeyDirection.END_LONG)
                                }
                            }
                        }
                    } finally {
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun KeyIcon(icon: ImageVector, label: String, tint: Color = SolisColors.Text, size: Dp = 24.dp) {
    Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(size))
}

/** Circular D-pad with OK in the centre. */
@Composable
fun DPad(
    onKey: (com.solis.remote.core.RemoteKey, KeyDirection) -> Unit,
    haptics: Boolean,
    autoRepeat: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 272.dp,
) {
    val arm = size * 0.30f
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(SolisColors.RaisedHigh, SolisColors.Surface)))
            .border(1.dp, SolisColors.Outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val dirs = listOf(
            Triple(com.solis.remote.core.RemoteKey.DPAD_UP, Alignment.TopCenter, SolisIcons.ChevronUp),
            Triple(com.solis.remote.core.RemoteKey.DPAD_DOWN, Alignment.BottomCenter, SolisIcons.ChevronDown),
            Triple(com.solis.remote.core.RemoteKey.DPAD_LEFT, Alignment.CenterStart, SolisIcons.ChevronLeft),
            Triple(com.solis.remote.core.RemoteKey.DPAD_RIGHT, Alignment.CenterEnd, SolisIcons.ChevronRight),
        )
        for ((key, align, icon) in dirs) {
            RemoteKeyButton(
                label = key.label,
                onKey = { onKey(key, it) },
                repeatable = true,
                autoRepeat = autoRepeat,
                haptics = haptics,
                container = Color.Transparent,
                modifier = Modifier.align(align).padding(6.dp).size(arm),
            ) { KeyIcon(icon, key.label, size = 34.dp) }
        }
        RemoteKeyButton(
            label = "OK",
            onKey = { onKey(com.solis.remote.core.RemoteKey.DPAD_CENTER, it) },
            haptics = haptics,
            container = SolisColors.Black,
            pressedContainer = SolisColors.TealDeep,
            modifier = Modifier
                .size(size * 0.36f)
                .border(2.dp, SolisColors.Teal.copy(alpha = 0.85f), CircleShape),
        ) {
            Text("OK", style = MaterialTheme.typography.titleLarge, color = SolisColors.TealBright)
        }
    }
}

/** Vertical rocker: + on top, label in the middle, − below (volume or channel). */
@Composable
fun Rocker(
    label: String,
    upLabel: String,
    downLabel: String,
    onUp: (KeyDirection) -> Unit,
    onDown: (KeyDirection) -> Unit,
    haptics: Boolean,
    autoRepeat: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(30.dp)
    Column(
        modifier = modifier
            .width(68.dp)
            .clip(shape)
            .background(SolisColors.Raised)
            .border(1.dp, SolisColors.Outline.copy(alpha = 0.6f), shape),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RemoteKeyButton(upLabel, onUp, repeatable = true, autoRepeat = autoRepeat, haptics = haptics,
            shape = RoundedCornerShape(30.dp), container = Color.Transparent, modifier = Modifier.size(68.dp)) {
            KeyIcon(SolisIcons.Plus, upLabel)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = SolisColors.TextDim, textAlign = TextAlign.Center)
        RemoteKeyButton(downLabel, onDown, repeatable = true, autoRepeat = autoRepeat, haptics = haptics,
            shape = RoundedCornerShape(30.dp), container = Color.Transparent, modifier = Modifier.size(68.dp)) {
            KeyIcon(SolisIcons.Minus, downLabel)
        }
    }
}

/** Small round key with an icon and a caption underneath. */
@Composable
fun CaptionedKey(
    icon: ImageVector,
    label: String,
    onKey: (KeyDirection) -> Unit,
    haptics: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    repeatable: Boolean = false,
    tint: Color = SolisColors.Text,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        RemoteKeyButton(label, onKey, repeatable = repeatable, haptics = haptics, modifier = Modifier.size(size)) {
            KeyIcon(icon, label, tint = tint)
        }
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = SolisColors.TextDim, maxLines = 1)
    }
}

@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(8.dp).clip(CircleShape).background(color))
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = SolisColors.TextDim,
        modifier = modifier.padding(start = 4.dp, bottom = 8.dp, top = 4.dp),
    )
}

@Composable
fun KeyRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { content() }
}
