package com.solis.remote.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solis.remote.core.ConnectionState
import com.solis.remote.core.Features
import com.solis.remote.core.KeyDirection
import com.solis.remote.core.RemoteKey
import com.solis.remote.ui.MainViewModel
import com.solis.remote.ui.components.ChipButton
import com.solis.remote.ui.components.KeyIcon
import com.solis.remote.ui.components.RemoteKeyButton
import com.solis.remote.ui.components.ScreenTitle
import com.solis.remote.ui.components.SolisCard
import com.solis.remote.ui.components.SolisIcons
import com.solis.remote.ui.components.StatusPill
import com.solis.remote.ui.theme.SolisColors

@Composable
fun KeyboardScreen(vm: MainViewModel) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val remote by vm.remote.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val imeSupported = connection !is ConnectionState.Connected || remote.supports(Features.IME)

    LaunchedEffect(Unit) {
        vm.resetTyped()
        runCatching { focus.requestFocus() }
    }

    fun moveFocusOnTv(key: RemoteKey, dir: KeyDirection) {
        vm.key(key, dir)
        if (key != RemoteKey.DPAD_CENTER) {
            // Focus moved to another field on the TV: start a fresh text.
            text = ""
            vm.resetTyped()
        }
    }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())) {
        ScreenTitle("Keyboard", "Type on your phone, text appears on the TV") { StatusPill(connection) }

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val label = remote.ime.label?.takeIf { it.isNotBlank() }
            val tvText = remote.ime.text?.takeIf { it.isNotBlank() }
            if (label != null || tvText != null) {
                SolisCard {
                    Text("TV text field${label?.let { ": $it" } ?: ""}", style = MaterialTheme.typography.labelMedium, color = SolisColors.TextDim)
                    if (tvText != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tvText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2)
                            TextButton(onClick = { text = tvText; vm.resetTyped(tvText) }) { Text("Edit this") }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = text,
                onValueChange = { text = it; vm.onTypedTextChanged(it) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text("Type here…") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { vm.submitTyped(); text = "" }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SolisColors.Teal,
                    unfocusedBorderColor = SolisColors.Outline,
                    cursorColor = SolisColors.Teal,
                ),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                RemoteKeyButton(
                    "Backspace",
                    onKey = { dir ->
                        if (dir == KeyDirection.END_LONG) return@RemoteKeyButton
                        if (text.isNotEmpty()) {
                            val cut = text.offsetByCodePoints(text.length, -1)
                            text = text.substring(0, cut)
                            vm.onTypedTextChanged(text)
                        } else {
                            vm.key(RemoteKey.DEL) // delete text that was already in the TV field
                        }
                    },
                    repeatable = true,
                    haptics = settings.haptics,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.size(width = 64.dp, height = 52.dp),
                ) { KeyIcon(SolisIcons.Backspace, "Backspace") }
                ChipButton("Clear", SolisIcons.Close, { vm.clearTyped(); text = "" })
                Spacer(Modifier.weight(1f))
                ChipButton("Send", SolisIcons.Enter, { vm.submitTyped(); text = "" }, accent = true)
            }

            SolisCard {
                Text("Move on the TV", style = MaterialTheme.typography.labelMedium, color = SolisColors.TextDim)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for ((key, icon) in listOf(
                        RemoteKey.DPAD_LEFT to SolisIcons.ChevronLeft,
                        RemoteKey.DPAD_UP to SolisIcons.ChevronUp,
                        RemoteKey.DPAD_DOWN to SolisIcons.ChevronDown,
                        RemoteKey.DPAD_RIGHT to SolisIcons.ChevronRight,
                    )) {
                        RemoteKeyButton(key.label, { moveFocusOnTv(key, it) }, repeatable = true, haptics = settings.haptics, modifier = Modifier.size(48.dp)) {
                            KeyIcon(icon, key.label)
                        }
                    }
                    RemoteKeyButton("OK", { vm.key(RemoteKey.DPAD_CENTER, it) }, haptics = settings.haptics, modifier = Modifier.size(48.dp)) {
                        Text("OK", color = SolisColors.TealBright)
                    }
                    RemoteKeyButton("Back", { moveFocusOnTv(RemoteKey.BACK, it) }, haptics = settings.haptics, modifier = Modifier.size(48.dp)) {
                        KeyIcon(SolisIcons.Back, "Back")
                    }
                }
            }

            Text(
                if (imeSupported) {
                    "Select a text box on the TV (for example a search field), then type here. Text goes only to your " +
                        "set-top box over Wi-Fi. Indian-language characters are sent as typed; whether they appear " +
                        "depends on the app on the TV."
                } else {
                    "This set-top box did not enable remote text input. You can still use the arrows and OK to " +
                        "type with the on-screen keyboard."
                },
                style = MaterialTheme.typography.bodySmall,
                color = SolisColors.TextDim,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
