package com.solis.remote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solis.remote.core.AppLinks
import com.solis.remote.core.AppShortcut
import com.solis.remote.ui.MainViewModel
import com.solis.remote.ui.components.ChipButton
import com.solis.remote.ui.components.ScreenTitle
import com.solis.remote.ui.components.SectionLabel
import com.solis.remote.ui.components.SolisCard
import com.solis.remote.ui.components.SolisIcons
import com.solis.remote.ui.components.StatusPill
import com.solis.remote.ui.theme.SolisColors

@Composable
fun AppsScreen(vm: MainViewModel) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val device by vm.currentDevice.collectAsStateWithLifecycle()
    val remote by vm.remote.collectAsStateWithLifecycle()
    var addDialog by remember { mutableStateOf(false) }
    val pinned = device?.pinnedApps.orEmpty()
    val seen = device?.seenApps.orEmpty()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
        item { ScreenTitle("Apps", remote.currentApp?.let { "On screen now: ${MainViewModel.appTitle(it)}" }) { StatusPill(connection) } }

        item { SectionLabel("Quick launch", Modifier.padding(horizontal = 16.dp)) }
        items(vm.shortcutsFor(device), key = { it.id }) { app ->
            AppRow(
                app = app,
                subtitle = when {
                    app.link.startsWith("market://launch?id=") -> "Opens app ${app.link.substringAfter("id=")}"
                    app.builtIn -> "Opens via ${app.link.removePrefix("https://")}"
                    else -> app.expectedPackage.orEmpty()
                },
                onLaunch = { vm.launch(app) },
                trailing = app.expectedPackage?.takeIf { !app.builtIn }?.let { pkg ->
                    @Composable {
                        IconButton(onClick = { vm.pinApp(pkg, false) }) { Icon(SolisIcons.Close, "Unpin", tint = SolisColors.TextDim) }
                    }
                },
            )
        }

        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Seen on this box", Modifier.weight(1f))
                ChipButton("Add by package", SolisIcons.Plus, { addDialog = true })
            }
        }
        if (seen.isEmpty()) {
            item {
                Text(
                    "Nothing yet. Open apps on the TV (for example Airtel Xstream Play) while Solis Remote is connected and they will appear here for one-tap launching.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SolisColors.TextDim,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        items(seen, key = { "seen:$it" }) { pkg ->
            val shortcut = AppShortcut("pkg:$pkg", MainViewModel.appTitle(pkg), AppLinks.launchLinkForPackage(pkg), expectedPackage = pkg)
            val isPinned = pkg in pinned
            AppRow(
                app = shortcut,
                subtitle = pkg,
                onLaunch = { vm.launch(shortcut) },
                trailing = {
                    TextButton(onClick = { vm.pinApp(pkg, !isPinned) }) { Text(if (isPinned) "Pinned" else "Pin") }
                },
            )
        }

        item {
            SolisCard(Modifier.padding(16.dp)) {
                Text("How app launching works", style = MaterialTheme.typography.titleSmall)
                Text(
                    "The Android TV remote protocol can open apps but cannot list what is installed. Built-in shortcuts use each " +
                        "service's public app link; other apps are opened by their package name, which Solis learns only from apps " +
                        "the box reports on screen. After each launch Solis checks which app the box reports and tells you if it " +
                        "couldn't confirm it opened.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SolisColors.TextDim,
                )
            }
        }
    }

    if (addDialog) AddPackageDialog(onDismiss = { addDialog = false }, onAdd = { vm.pinApp(it, true); addDialog = false })
}

@Composable
private fun AppRow(app: AppShortcut, subtitle: String, onLaunch: () -> Unit, trailing: (@Composable () -> Unit)?) {
    Surface(
        onClick = onLaunch,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(18.dp),
        color = SolisColors.Surface,
        border = BorderStroke(1.dp, SolisColors.Outline.copy(alpha = 0.6f)),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(shape = CircleShape, color = SolisColors.TealDeep, modifier = Modifier.size(40.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(app.title.take(1), color = SolisColors.TealBright, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(app.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            trailing?.invoke()
        }
    }
}

@Composable
private fun AddPackageDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var pkg by remember { mutableStateOf("") }
    val valid = AppLinks.isValidPackage(pkg.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add app by package name") },
        text = {
            Column {
                OutlinedTextField(pkg, { pkg = it }, singleLine = true, placeholder = { Text("com.example.tvapp") })
                Spacer(Modifier.height(8.dp))
                Text(
                    "Only add a package you know is installed on the box. If it isn't, the box ignores the request and Solis reports that the launch wasn't confirmed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SolisColors.TextDim,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(pkg.trim()) }, enabled = valid) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
