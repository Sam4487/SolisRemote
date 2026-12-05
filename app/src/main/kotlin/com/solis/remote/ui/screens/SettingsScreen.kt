package com.solis.remote.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solis.remote.AppContainer
import com.solis.remote.BuildConfig
import com.solis.remote.core.ChannelConfirmKey
import com.solis.remote.core.ConnectionState
import com.solis.remote.core.Features
import com.solis.remote.core.KeyPin
import com.solis.remote.ui.MainViewModel
import com.solis.remote.ui.components.ChipButton
import com.solis.remote.ui.components.ScreenTitle
import com.solis.remote.ui.components.SectionLabel
import com.solis.remote.ui.components.SolisCard
import com.solis.remote.ui.components.info
import com.solis.remote.ui.theme.SolisColors
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(vm: MainViewModel, container: AppContainer) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val remote by vm.remote.collectAsStateWithLifecycle()
    val identity by container.identity.collectAsStateWithLifecycle()
    val credentialsReset by vm.credentialsReset.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenTitle("Settings")

        SectionLabel("Controls", Modifier.padding(horizontal = 16.dp))
        SolisCard(Modifier.padding(horizontal = 16.dp)) {
            Toggle("Vibrate on key press", settings.haptics) { v -> vm.updateSettings { it.copy(haptics = v) } }
            Toggle("Repeat arrows, volume and channel while held", settings.keyRepeat) { v -> vm.updateSettings { it.copy(keyRepeat = v) } }
            Toggle("Keep screen on while the app is open", settings.keepScreenOn) { v -> vm.updateSettings { it.copy(keepScreenOn = v) } }
            Text("Touchpad sensitivity: ${"%.1f".format(settings.touchpadSensitivity)}×", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = settings.touchpadSensitivity,
                onValueChange = { v -> vm.updateSettings { it.copy(touchpadSensitivity = (v * 10).toInt() / 10f) } },
                valueRange = 0.5f..2.0f,
                steps = 14,
                colors = SliderDefaults.colors(thumbColor = SolisColors.Teal, activeTrackColor = SolisColors.Teal),
            )
        }

        SectionLabel("Channel keypad", Modifier.padding(horizontal = 16.dp))
        SolisCard(Modifier.padding(horizontal = 16.dp)) {
            Text("Send automatically after", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((ms, label) in listOf(0L to "Off", 1_500L to "1.5 s", 2_000L to "2 s", 3_000L to "3 s")) {
                    ChipButton(label, null, { vm.updateSettings { it.copy(channelAutoSubmitMs = ms) } }, accent = settings.channelAutoSubmitMs == ms)
                }
            }
            Text("Key sent after the digits", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (k in ChannelConfirmKey.entries) {
                    ChipButton(if (k == ChannelConfirmKey.NONE) "None" else k.label, null,
                        { vm.updateSettings { it.copy(channelConfirmKey = k) } }, accent = settings.channelConfirmKey == k)
                }
            }
            Toggle("Send each digit as it is pressed (like the original remote)", settings.channelSendImmediately) { v ->
                vm.updateSettings { it.copy(channelSendImmediately = v) }
            }
            Text(
                "Digits are sent as KEYCODE_0–9 over the paired connection. Some Airtel screens tune on the digits alone; " +
                    "if Enter opens something unexpected choose None, and if digits are ignored try sending each digit as pressed. " +
                    "The box does not report the current channel, so check the TV to confirm.",
                style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim,
            )
        }

        SectionLabel("Connection", Modifier.padding(horizontal = 16.dp))
        SolisCard(Modifier.padding(horizontal = 16.dp)) {
            val connected = connection is ConnectionState.Connected
            Info("Status", when (val c = connection) {
                is ConnectionState.Reconnecting -> "Retrying: ${c.reason}"
                is ConnectionState.Failed -> "Failed: ${c.reason}"
                is ConnectionState.NeedsPairing -> "Needs pairing: ${c.reason}"
                else -> c.info().text
            })
            if (connected) {
                Info("Box", listOf(remote.vendor, remote.model).filter { it.isNotBlank() }.joinToString(" ").ifEmpty { "Android TV" })
                Info("Supported by the box", Features.describe(remote.features).joinToString(", "))
                remote.isOn?.let { Info("Screen", if (it) "On" else "Standby") }
            }
            Text(
                "Solis retries a dropped connection up to 5 times with increasing waits, waits for Wi-Fi to return, " +
                    "and disconnects 30 seconds after you leave the app to save battery.",
                style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim,
            )
        }

        SectionLabel("Security & privacy", Modifier.padding(horizontal = 16.dp))
        SolisCard(Modifier.padding(horizontal = 16.dp)) {
            if (credentialsReset) {
                Text(
                    "Saved pairings could not be unlocked on this phone and were removed. Pair your box again.",
                    color = SolisColors.Warning, style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "• Talks only to devices on your local network, over TLS with mutual authentication.\n" +
                    "• Each paired box's key is pinned; if it changes, Solis stops and asks you to pair again.\n" +
                    "• The phone's pairing key is encrypted with an Android Keystore key and excluded from backups.\n" +
                    "• No account, cloud, ads, analytics or internet access are used.\n" +
                    "• Permissions: network state (to follow Wi-Fi) and, only if you use voice, the microphone. " +
                    "Android 13 needs no separate local-network permission.",
                style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim,
            )
            identity?.let {
                Info("This phone's key", KeyPin.display(KeyPin.of(it.certificate)), mono = true)
            }
            OutlinedButton(onClick = { confirmReset = true }) { Text("Reset pairing key…", color = SolisColors.Error) }
        }

        SectionLabel("About", Modifier.padding(horizontal = 16.dp))
        SolisCard(Modifier.padding(horizontal = 16.dp)) {
            Info("Version", BuildConfig.VERSION_NAME)
            Info("Protocol", "Android TV Remote v2 (ports 6466 / 6467)")
            Info("Made for", "Airtel Xstream XstreamIPTV1-VT · Android TV 14")
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset pairing key?") },
            text = { Text("A new key is created and every saved box is removed. You will need to pair each box again with a code from the TV.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    scope.launch { container.resetIdentity() }
                }) { Text("Reset", color = SolisColors.Error) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = SolisColors.Teal, checkedThumbColor = SolisColors.Black),
        )
    }
}

@Composable
private fun Info(label: String, value: String, mono: Boolean = false) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = SolisColors.TextDim)
        Text(value, style = MaterialTheme.typography.bodyMedium.let { if (mono) it.copy(fontFamily = FontFamily.Monospace) else it })
        Spacer(Modifier.height(2.dp))
    }
}
