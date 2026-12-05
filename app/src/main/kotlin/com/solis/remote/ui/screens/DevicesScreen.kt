package com.solis.remote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solis.remote.core.ConnectionState
import com.solis.remote.core.DeviceRecord
import com.solis.remote.core.KeyPin
import com.solis.remote.core.PairingSecret
import com.solis.remote.ui.DevicesViewModel
import com.solis.remote.ui.DiscoveredRow
import com.solis.remote.ui.MainViewModel
import com.solis.remote.ui.PairingUi
import com.solis.remote.ui.components.Banner
import com.solis.remote.ui.components.ScreenTitle
import com.solis.remote.ui.components.SectionLabel
import com.solis.remote.ui.components.SolisCard
import com.solis.remote.ui.components.StatusPill
import com.solis.remote.ui.theme.SolisColors
import java.text.DateFormat
import java.util.Date

@Composable
fun DevicesScreen(vm: DevicesViewModel, main: MainViewModel) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val discovered by vm.discovered.collectAsStateWithLifecycle()
    val discovery by vm.discoveryState.collectAsStateWithLifecycle()
    val pairing by vm.pairing.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val connection by main.connection.collectAsStateWithLifecycle()
    val testResult by vm.testResult.collectAsStateWithLifecycle()
    var manualIp by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf<DeviceRecord?>(null) }
    var forgetting by remember { mutableStateOf<DeviceRecord?>(null) }

    DisposableEffect(Unit) {
        vm.startDiscovery()
        onDispose { vm.stopDiscovery() }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ScreenTitle("Devices", "Set-top boxes on your home Wi-Fi") { StatusPill(connection) } }

        val needsPairing = connection as? ConnectionState.NeedsPairing
        if (needsPairing != null) {
            val d = devices.firstOrNull { it.id == needsPairing.deviceId }
            if (d != null) item {
                Banner(
                    "${d.name}: ${needsPairing.reason}", SolisColors.Error, "Pair again",
                    { vm.pair(d.host, d.name, d.serviceName, replaceId = d.id) },
                    Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        item { SectionLabel("Paired", Modifier.padding(horizontal = 16.dp)) }
        if (devices.isEmpty()) {
            item {
                Text(
                    "No paired box yet. Pick yours below, or enter its IP address.",
                    style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        items(devices, key = { it.id }) { d ->
            val selected = d.id == settings.selectedDeviceId
            PairedDeviceCard(
                device = d,
                selected = selected,
                state = if (selected) connection else null,
                onConnect = { vm.connect(d) },
                onDisconnect = main::disconnect,
                onRename = { renaming = d },
                onForget = { forgetting = d },
                onRepair = { vm.pair(d.host, d.name, d.serviceName, replaceId = d.id) },
            )
        }

        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("On this network", Modifier.weight(1f))
                if (discovery.running) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = SolisColors.Teal)
            }
        }
        discovery.error?.let { err -> item { Banner(err, SolisColors.Warning, null, {}, Modifier.padding(horizontal = 16.dp)) } }
        if (discovered.isEmpty()) {
            item {
                Text(
                    if (discovery.running) "Searching for Android TV devices…" else "Discovery stopped.",
                    style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        items(discovered, key = { "found:" + it.tv.serviceName }) { row -> DiscoveredCard(row) { vm.pair(row.tv.host, row.tv.serviceName, row.tv.serviceName) } }

        item {
            SolisCard(Modifier.padding(horizontal = 16.dp)) {
                Text("Add by IP address", style = MaterialTheme.typography.titleSmall)
                Text(
                    "On the box: Settings → Network & Internet → your Wi-Fi network shows the IP address (e.g. 192.168.1.25).",
                    style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim,
                )
                OutlinedTextField(
                    value = manualIp,
                    onValueChange = { manualIp = it.filter { c -> c.isLetterOrDigit() || c == '.' || c == ':' }; vm.clearTestResult() },
                    singleLine = true,
                    placeholder = { Text("192.168.1.25") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.testConnection(manualIp) }, enabled = manualIp.isNotBlank()) { Text("Test connection") }
                    Button(onClick = { vm.pair(manualIp, null) }, enabled = manualIp.isNotBlank()) { Text("Pair") }
                }
                testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim) }
            }
        }

        item { PairingHelpCard() }
    }

    PairingDialog(pairing, onSubmit = vm::submitCode, onCancel = vm::cancelPairing, onDismiss = vm::dismissPairing,
        onRetry = vm::retryPairing)

    renaming?.let { d ->
        var name by remember(d.id) { mutableStateOf(d.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename") },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(d.id, name); renaming = null }, enabled = name.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    forgetting?.let { d ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("Forget ${d.name}?") },
            text = {
                Text(
                    "This deletes the saved pairing for this box from your phone. To use it again you will pair with a new code. " +
                        "The box may still list this phone; that entry is harmless.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.forget(d.id); forgetting = null }) { Text("Forget", color = SolisColors.Error) } },
            dismissButton = { TextButton(onClick = { forgetting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PairedDeviceCard(
    device: DeviceRecord,
    selected: Boolean,
    state: ConnectionState?,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRename: () -> Unit,
    onForget: () -> Unit,
    onRepair: () -> Unit,
) {
    SolisCard(Modifier.padding(horizontal = 16.dp), highlighted = selected) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(device.host, device.certificateName?.takeIf { it != device.name }, device.model).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim,
                )
            }
            if (state != null) StatusPill(state)
        }
        Text(
            "Key ${KeyPin.display(device.keyPin)}" +
                (if (device.lastConnectedAt > 0) " · last used ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(device.lastConnectedAt))}" else ""),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
            color = SolisColors.TextDim,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (selected && state is ConnectionState.Connected) {
                FilledTonalButton(onClick = onDisconnect) { Text("Disconnect") }
            } else if (selected && state is ConnectionState.NeedsPairing) {
                Button(onClick = onRepair) { Text("Pair again") }
            } else {
                Button(onClick = onConnect) { Text(if (selected) "Reconnect" else "Use this box") }
            }
            TextButton(onClick = onRename) { Text("Rename") }
            TextButton(onClick = onForget) { Text("Forget", color = SolisColors.Error) }
        }
    }
}

@Composable
private fun DiscoveredCard(row: DiscoveredRow, onPair: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(18.dp),
        color = SolisColors.Surface,
        border = BorderStroke(1.dp, if (row.tv.looksLikeAirtel) SolisColors.Teal.copy(alpha = 0.5f) else SolisColors.Outline.copy(alpha = 0.6f)),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.tv.serviceName, style = MaterialTheme.typography.titleSmall)
                    if (row.tv.looksLikeAirtel) {
                        Spacer(Modifier.width(8.dp))
                        Surface(shape = CircleShape, color = SolisColors.TealDeep) {
                            Text("Airtel Xstream", style = MaterialTheme.typography.labelSmall, color = SolisColors.TealBright,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                    }
                }
                Text("${row.tv.host}:${row.tv.port}", style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim)
            }
            if (row.pairedDeviceId != null) {
                Text("Paired", style = MaterialTheme.typography.labelMedium, color = SolisColors.Success)
            } else {
                Button(onClick = onPair) { Text("Pair") }
            }
        }
    }
}

@Composable
private fun PairingHelpCard() {
    SolisCard(Modifier.padding(horizontal = 16.dp)) {
        Text("Pairing, once per box", style = MaterialTheme.typography.titleSmall)
        val steps = listOf(
            "Turn on the TV and the Airtel Xstream box. Phone and box must be on the same Wi-Fi (not a guest network).",
            "Tap Pair next to your box, or enter its IP address above.",
            "A 6-character code (digits and letters A–F) appears on the TV. Type it here within 3 minutes.",
            "Done. Solis remembers the box and reconnects automatically. No internet, account or app on the box is needed.",
        )
        steps.forEachIndexed { i, s ->
            Row {
                Text("${i + 1}.", color = SolisColors.Teal, modifier = Modifier.width(20.dp), style = MaterialTheme.typography.bodySmall)
                Text(s, style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim)
            }
        }
        Text(
            "No code on the TV? On the box open Settings → Apps → See all apps → Show system apps → Android TV Remote Service → " +
                "Clear data, then pair again. Local network access needs no extra Android permission on Android 13.",
            style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim,
        )
    }
}

@Composable
private fun PairingDialog(
    state: PairingUi,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    when (state) {
        PairingUi.Idle -> Unit
        is PairingUi.Connecting -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Pairing with ${state.name}") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = SolisColors.Teal)
                    Spacer(Modifier.width(14.dp))
                    Text("Connecting securely to ${state.host}… A code will appear on the TV.")
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
        )
        is PairingUi.AwaitingCode -> {
            var code by remember(state.host) { mutableStateOf("") }
            val ready = PairingSecret.isWellFormed(code)
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Enter the code on your TV") },
                text = {
                    Column {
                        Text("${state.name} is showing a 6-character code.", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = code,
                            onValueChange = { v -> code = v.uppercase().filter { it.isDigit() || it in 'A'..'F' }.take(6) },
                            singleLine = true,
                            enabled = !state.submitting,
                            textStyle = MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = FontFamily.Monospace, letterSpacing = 6.sp, textAlign = TextAlign.Center,
                            ),
                            placeholder = { Text("A1B2C3", fontFamily = FontFamily.Monospace) },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                keyboardType = KeyboardType.Ascii,
                                autoCorrectEnabled = false,
                            ),
                            keyboardActions = KeyboardActions(onDone = { if (ready) onSubmit(code) }),
                            isError = state.error != null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        state.error?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, color = SolisColors.Error, style = MaterialTheme.typography.bodySmall)
                        }
                        if (state.submitting) {
                            Spacer(Modifier.height(8.dp))
                            Text("Checking…", color = SolisColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = { Button(onClick = { onSubmit(code) }, enabled = ready && !state.submitting) { Text("Pair") } },
                dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
            )
        }
        is PairingUi.Paired -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Paired") },
            text = { Text("${state.name} is paired. Solis will reconnect to it automatically.") },
            confirmButton = { Button(onClick = onDismiss) { Text("Start using it") } },
        )
        is PairingUi.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Pairing didn't finish") },
            text = { Text(state.message) },
            confirmButton = { Button(onClick = onRetry) { Text("Try again") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
    }
}
