package com.solis.remote.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solis.remote.core.ConnectionState
import com.solis.remote.ui.theme.SolisColors

data class StatusInfo(val text: String, val color: Color, val busy: Boolean)

fun ConnectionState.info(): StatusInfo = when (this) {
    is ConnectionState.NoDevice -> StatusInfo("No box paired", SolisColors.TextDim, false)
    is ConnectionState.Disconnected -> StatusInfo("Disconnected", SolisColors.TextDim, false)
    is ConnectionState.Connecting -> StatusInfo(
        if (attempt > 1) "Connecting ($attempt/$maxAttempts)…" else "Connecting…", SolisColors.Warning, true,
    )
    is ConnectionState.Connected -> StatusInfo("Connected", SolisColors.Success, false)
    is ConnectionState.Reconnecting -> StatusInfo("Retrying ($nextAttempt/$maxAttempts)…", SolisColors.Warning, true)
    is ConnectionState.WaitingForNetwork -> StatusInfo("Waiting for Wi-Fi", SolisColors.Warning, true)
    is ConnectionState.Paused -> StatusInfo("Paused", SolisColors.TextDim, false)
    is ConnectionState.NeedsPairing -> StatusInfo("Pair again", SolisColors.Error, false)
    is ConnectionState.Failed -> StatusInfo("Can't connect", SolisColors.Error, false)
}

@Composable
fun StatusPill(state: ConnectionState, modifier: Modifier = Modifier) {
    val info = state.info()
    val pulse = rememberInfiniteTransition(label = "pulse")
    val a by pulse.animateFloat(0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = info.color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, info.color.copy(alpha = 0.35f)),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(info.color, Modifier.alpha(if (info.busy) a else 1f))
            Spacer(Modifier.width(6.dp))
            Text(info.text, style = MaterialTheme.typography.labelMedium, color = info.color, maxLines = 1)
        }
    }
}

/** Top bar: brand, connected box, status and reconnect. */
@Composable
fun RemoteHeader(
    deviceName: String?,
    state: ConnectionState,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Solis", style = MaterialTheme.typography.headlineSmall, color = SolisColors.Teal, fontWeight = FontWeight.Bold)
                Text(" Remote", style = MaterialTheme.typography.headlineSmall, color = SolisColors.Text)
            }
            Text(
                deviceName ?: "No set-top box selected",
                style = MaterialTheme.typography.bodySmall,
                color = SolisColors.TextDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StatusPill(state)
        IconButton(onClick = onReconnect) {
            Icon(SolisIcons.Refresh, contentDescription = "Reconnect", tint = SolisColors.TextDim)
        }
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = SolisColors.Text)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SolisColors.TextDim)
        }
        trailing()
    }
}

@Composable
fun SolisCard(modifier: Modifier = Modifier, highlighted: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = SolisColors.Surface,
        border = BorderStroke(1.dp, if (highlighted) SolisColors.Teal.copy(alpha = 0.6f) else SolisColors.Outline.copy(alpha = 0.7f)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/** Notice with an optional action, used for connection problems. */
@Composable
fun Banner(text: String, color: Color, actionLabel: String?, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = color.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(SolisIcons.Info, null, tint = color, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = SolisColors.Text, modifier = Modifier.weight(1f))
            if (actionLabel != null) TextButton(onClick = onAction) { Text(actionLabel, color = color) }
        }
    }
}

/** Pill-shaped shortcut button. */
@Composable
fun ChipButton(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, accent: Boolean = false) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = if (accent) SolisColors.TealDeep else SolisColors.Raised,
        border = BorderStroke(1.dp, if (accent) SolisColors.Teal.copy(alpha = 0.5f) else SolisColors.Outline.copy(alpha = 0.6f)),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, tint = if (accent) SolisColors.TealBright else SolisColors.Text, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge, color = if (accent) SolisColors.TealBright else SolisColors.Text, maxLines = 1)
        }
    }
}
