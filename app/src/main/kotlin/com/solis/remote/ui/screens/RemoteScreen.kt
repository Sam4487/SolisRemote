package com.solis.remote.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solis.remote.Tab
import com.solis.remote.core.ConnectionState
import com.solis.remote.core.Features
import com.solis.remote.core.KeyDirection
import com.solis.remote.core.RemoteKey
import com.solis.remote.ui.MainViewModel
import com.solis.remote.ui.components.Banner
import com.solis.remote.ui.components.CaptionedKey
import com.solis.remote.ui.components.ChannelKeypad
import com.solis.remote.ui.components.ChipButton
import com.solis.remote.ui.components.DPad
import com.solis.remote.ui.components.KeyIcon
import com.solis.remote.ui.components.RemoteHeader
import com.solis.remote.ui.components.RemoteKeyButton
import com.solis.remote.ui.components.Rocker
import com.solis.remote.ui.components.SolisIcons
import com.solis.remote.ui.theme.SolisColors

@Composable
fun RemoteScreen(vm: MainViewModel, onNavigate: (Tab) -> Unit) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val remote by vm.remote.collectAsStateWithLifecycle()
    val device by vm.currentDevice.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val voiceActive by vm.voiceActive.collectAsStateWithLifecycle()
    val haptics = settings.haptics
    val repeat = settings.keyRepeat
    val press: (RemoteKey, KeyDirection) -> Unit = { k, d -> vm.key(k, d) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        RemoteHeader(device?.name, connection, onReconnect = vm::reconnect)

        ConnectionBanner(connection, onDevices = { onNavigate(Tab.Devices) }, onRetry = vm::reconnect)

        val volume = remote.volume
        if (connection is ConnectionState.Connected && volume != null && volume.max > 0) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (volume.muted) "Muted" else "Volume ${volume.level}", style = MaterialTheme.typography.labelSmall, color = SolisColors.TextDim)
                Spacer(Modifier.width(10.dp))
                LinearProgressIndicator(
                    progress = { if (volume.muted) 0f else volume.level.toFloat() / volume.max },
                    modifier = Modifier.weight(1f).height(4.dp).clip(CircleShape),
                    color = SolisColors.Teal,
                    trackColor = SolisColors.Raised,
                )
            }
        }

        // Power / input / settings row
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val powerTint = when (remote.isOn) {
                true -> SolisColors.Error
                false -> SolisColors.TextDim
                null -> SolisColors.Text
            }
            CaptionedKey(SolisIcons.Power, "Power", { press(RemoteKey.POWER, it) }, haptics, size = 52.dp, tint = powerTint)
            CaptionedKey(SolisIcons.Input, "Input", { press(RemoteKey.TV_INPUT, it) }, haptics, size = 52.dp)
            CaptionedKey(SolisIcons.Guide, "Guide", { press(RemoteKey.GUIDE, it) }, haptics, size = 52.dp)
            CaptionedKey(SolisIcons.Settings, "Settings", { press(RemoteKey.SETTINGS, it) }, haptics, size = 52.dp)
        }

        val channelDigits by vm.channel.digits.collectAsStateWithLifecycle()
        val channelStatus by vm.channelStatus.collectAsStateWithLifecycle()
        // D-pad on the left, channel keypad on the right; stacked only on very narrow screens.
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            val keypad = @Composable { w: Dp ->
                ChannelKeypad(
                    digits = channelDigits,
                    onDigit = vm::channelDigit,
                    onBackspace = vm::channelBackspace,
                    onClear = vm::channelClear,
                    onEnter = vm::channelEnter,
                    haptics = haptics,
                    width = w,
                )
            }
            if (maxWidth >= 320.dp) {
                val gap = 10.dp
                val half = ((maxWidth - gap) / 2).coerceAtMost(210.dp)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DPad(onKey = press, haptics = haptics, autoRepeat = repeat, size = half)
                    keypad(half)
                }
            } else {
                val stacked = maxWidth.coerceAtMost(260.dp)
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DPad(onKey = press, haptics = haptics, autoRepeat = repeat, size = stacked)
                    keypad(stacked)
                }
            }
        }
        channelStatus?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = SolisColors.TextDim,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            CaptionedKey(SolisIcons.Back, "Back", { press(RemoteKey.BACK, it) }, haptics)
            CaptionedKey(SolisIcons.Home, "Home", { press(RemoteKey.HOME, it) }, haptics)
            CaptionedKey(SolisIcons.Menu, "Menu", { press(RemoteKey.MENU, it) }, haptics)
        }

        // Volume | media | channel
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Rocker("VOL", "Volume up", "Volume down", { press(RemoteKey.VOLUME_UP, it) }, { press(RemoteKey.VOLUME_DOWN, it) }, haptics, repeat)
                Spacer(Modifier.height(8.dp))
                RemoteKeyButton("Mute", { press(RemoteKey.VOLUME_MUTE, it) }, haptics = haptics, modifier = Modifier.size(48.dp)) {
                    KeyIcon(SolisIcons.Mute, "Mute", size = 20.dp)
                }
            }
            MediaCluster(press, haptics)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Rocker("CH", "Channel up", "Channel down", { press(RemoteKey.CHANNEL_UP, it) }, { press(RemoteKey.CHANNEL_DOWN, it) }, haptics, repeat)
                Spacer(Modifier.height(8.dp))
                RemoteKeyButton("Info", { press(RemoteKey.INFO, it) }, haptics = haptics, modifier = Modifier.size(48.dp)) {
                    KeyIcon(SolisIcons.Info, "Info", size = 20.dp)
                }
            }
        }

        // Shortcuts
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { ChipButton("Keyboard", SolisIcons.Keyboard, { onNavigate(Tab.Keyboard) }, accent = true) }
            item { ChipButton("Touchpad", SolisIcons.Touchpad, { onNavigate(Tab.Touchpad) }) }
            if (remote.supports(Features.VOICE)) item { VoiceChip(vm, voiceActive) }
            item { ChipButton("Search", SolisIcons.Search, { vm.key(RemoteKey.SEARCH) }) }
            item { ChipButton("Subtitles", SolisIcons.Captions, { vm.key(RemoteKey.CAPTIONS) }) }
            item { ChipButton("Live TV", SolisIcons.Tv, { vm.key(RemoteKey.TV) }) }
            item { ChipButton("All apps", SolisIcons.Apps, { onNavigate(Tab.Apps) }) }
        }

        val apps = vm.shortcutsFor(device)
        LazyRow(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(apps, key = { it.id }) { app -> ChipButton(app.title, SolisIcons.Link, { vm.launch(app) }) }
        }
    }
}

@Composable
private fun MediaCluster(press: (RemoteKey, KeyDirection) -> Unit, haptics: Boolean) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        Modifier.clip(shape).background(SolisColors.Surface).border(1.dp, SolisColors.Outline.copy(alpha = 0.6f), shape).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RemoteKeyButton("Rewind", { press(RemoteKey.MEDIA_REWIND, it) }, haptics = haptics, modifier = Modifier.size(48.dp)) {
                KeyIcon(SolisIcons.Rewind, "Rewind", size = 20.dp)
            }
            RemoteKeyButton(
                "Play/Pause", { press(RemoteKey.MEDIA_PLAY_PAUSE, it) }, haptics = haptics,
                container = SolisColors.TealDeep, modifier = Modifier.size(60.dp),
            ) { KeyIcon(SolisIcons.PlayPause, "Play/Pause", tint = SolisColors.TealBright, size = 26.dp) }
            RemoteKeyButton("Fast forward", { press(RemoteKey.MEDIA_FAST_FORWARD, it) }, haptics = haptics, modifier = Modifier.size(48.dp)) {
                KeyIcon(SolisIcons.FastForward, "Fast forward", size = 20.dp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key, icon) in listOf(
                RemoteKey.MEDIA_PLAY to SolisIcons.Play,
                RemoteKey.MEDIA_PAUSE to SolisIcons.Pause,
                RemoteKey.MEDIA_STOP to SolisIcons.Stop,
            )) {
                RemoteKeyButton(key.label, { press(key, it) }, haptics = haptics, modifier = Modifier.size(40.dp)) {
                    KeyIcon(icon, key.label, size = 16.dp)
                }
            }
        }
    }
}

@Composable
private fun ConnectionBanner(state: ConnectionState, onDevices: () -> Unit, onRetry: () -> Unit) {
    val modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
    when (state) {
        is ConnectionState.NoDevice -> Banner("Pair your Airtel Xstream box to start.", SolisColors.Teal, "Pair", onDevices, modifier)
        is ConnectionState.NeedsPairing -> Banner(state.reason, SolisColors.Error, "Pair again", onDevices, modifier)
        is ConnectionState.Failed -> Banner(state.reason, SolisColors.Error, "Retry", onRetry, modifier)
        is ConnectionState.WaitingForNetwork -> Banner("Connect the phone to the same Wi-Fi as the set-top box.", SolisColors.Warning, null, {}, modifier)
        is ConnectionState.Disconnected -> Banner("Disconnected.", SolisColors.TextDim, "Connect", onRetry, modifier)
        is ConnectionState.Paused -> Banner("Paused while the app was in the background.", SolisColors.TextDim, "Resume", onRetry, modifier)
        else -> Unit
    }
}

/** Hold to talk. Audio goes only to the paired box. */
@Composable
private fun VoiceChip(vm: MainViewModel, active: Boolean) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.say(if (granted) "Microphone allowed. Hold the Voice button and speak." else "Voice search needs the microphone permission.")
    }
    Surface(
        shape = CircleShape,
        color = if (active) SolisColors.Teal else SolisColors.Raised,
        border = BorderStroke(1.dp, SolisColors.Teal.copy(alpha = 0.5f)),
        modifier = Modifier
            .semantics { contentDescription = "Hold to talk" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                        waitForUpOrCancellation()
                    } else {
                        vm.voiceStart()
                        waitForUpOrCancellation()
                        vm.voiceStop()
                    }
                }
            },
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(SolisIcons.Mic, null, tint = if (active) SolisColors.Black else SolisColors.TealBright, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (active) "Listening…" else "Hold to talk",
                style = MaterialTheme.typography.labelLarge,
                color = if (active) SolisColors.Black else SolisColors.Text,
            )
        }
    }
}
