package com.solis.remote.ui.screens

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solis.remote.core.KeyDirection
import com.solis.remote.core.RemoteKey
import com.solis.remote.ui.MainViewModel
import com.solis.remote.ui.components.CaptionedKey
import com.solis.remote.ui.components.ScreenTitle
import com.solis.remote.ui.components.SolisIcons
import com.solis.remote.ui.components.StatusPill
import com.solis.remote.ui.theme.SolisColors
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Base swipe distance per D-pad step at sensitivity 1.0. */
private const val STEP_DP = 56f

@Composable
fun TouchpadScreen(vm: MainViewModel) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val glow = remember { Animatable(0f) }
    var lastDir by remember { mutableStateOf<RemoteKey?>(null) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val sensitivity by rememberUpdatedState(settings.touchpadSensitivity)
    val haptics by rememberUpdatedState(settings.haptics)

    fun feedback() {
        if (haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        scope.launch {
            glow.snapTo(1f)
            glow.animateTo(0f, tween(260))
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Touchpad", "Swipe to move, tap to select, hold for long press") { StatusPill(connection) }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Brush.verticalGradient(listOf(SolisColors.Raised, SolisColors.Surface)))
                .border(1.dp, SolisColors.Teal.copy(alpha = 0.15f + 0.6f * glow.value), RoundedCornerShape(28.dp))
                .pointerInput(Unit) {
                    var acc = Offset.Zero
                    detectDragGestures(
                        onDragStart = { acc = Offset.Zero; touch = it },
                        onDragEnd = { touch = null },
                        onDragCancel = { touch = null },
                    ) { change, drag ->
                        change.consume()
                        touch = change.position
                        acc += drag
                        val step = STEP_DP.dp.toPx() / sensitivity.coerceIn(0.4f, 2.5f)
                        while (abs(acc.x) >= step || abs(acc.y) >= step) {
                            val key = if (abs(acc.x) >= abs(acc.y)) {
                                val k = if (acc.x > 0) RemoteKey.DPAD_RIGHT else RemoteKey.DPAD_LEFT
                                acc = acc.copy(x = acc.x - sign(acc.x) * step)
                                k
                            } else {
                                val k = if (acc.y > 0) RemoteKey.DPAD_DOWN else RemoteKey.DPAD_UP
                                acc = acc.copy(y = acc.y - sign(acc.y) * step)
                                k
                            }
                            vm.key(key)
                            lastDir = key
                            feedback()
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onPress = { pos ->
                        coroutineScope {
                            var long = false
                            val timer = launch {
                                delay(450)
                                long = true
                                if (haptics) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                vm.key(RemoteKey.DPAD_CENTER, KeyDirection.START_LONG)
                            }
                            val released = tryAwaitRelease()
                            timer.cancel()
                            when {
                                long -> vm.key(RemoteKey.DPAD_CENTER, KeyDirection.END_LONG)
                                released -> {
                                    touch = pos
                                    vm.key(RemoteKey.DPAD_CENTER)
                                    lastDir = RemoteKey.DPAD_CENTER
                                    feedback()
                                }
                            }
                        }
                    })
                },
            contentAlignment = Alignment.Center,
        ) {
            val t = touch
            Canvas(Modifier.fillMaxSize()) {
                if (t != null) {
                    drawCircle(SolisColors.Teal.copy(alpha = 0.18f), radius = 60.dp.toPx(), center = t)
                    drawCircle(SolisColors.Teal.copy(alpha = 0.5f), radius = 10.dp.toPx(), center = t)
                }
            }
            Text(
                when (lastDir) {
                    null -> "Swipe here"
                    RemoteKey.DPAD_CENTER -> "OK"
                    else -> lastDir!!.label
                },
                style = MaterialTheme.typography.titleMedium,
                color = SolisColors.TextDim.copy(alpha = 0.6f),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            CaptionedKey(SolisIcons.Back, "Back", { vm.key(RemoteKey.BACK, it) }, settings.haptics)
            CaptionedKey(SolisIcons.Home, "Home", { vm.key(RemoteKey.HOME, it) }, settings.haptics)
            CaptionedKey(SolisIcons.PlayPause, "Play/Pause", { vm.key(RemoteKey.MEDIA_PLAY_PAUSE, it) }, settings.haptics)
            CaptionedKey(SolisIcons.VolumeDown, "Vol −", { vm.key(RemoteKey.VOLUME_DOWN, it) }, settings.haptics, repeatable = true)
            CaptionedKey(SolisIcons.VolumeUp, "Vol +", { vm.key(RemoteKey.VOLUME_UP, it) }, settings.haptics, repeatable = true)
        }
        Text(
            "Sensitivity can be changed in Settings.",
            style = MaterialTheme.typography.bodySmall,
            color = SolisColors.TextDim,
            modifier = Modifier.padding(start = 24.dp, bottom = 12.dp),
        )
    }
}
