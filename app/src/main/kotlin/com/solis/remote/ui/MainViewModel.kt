package com.solis.remote.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.solis.remote.AppContainer
import com.solis.remote.core.AppLinks
import com.solis.remote.core.AppShortcut
import com.solis.remote.core.ChannelInput
import com.solis.remote.core.ChannelResult
import com.solis.remote.core.ConnectionState
import com.solis.remote.core.DeviceRecord
import com.solis.remote.core.Features
import com.solis.remote.core.KeyDirection
import com.solis.remote.core.KeySink
import com.solis.remote.core.RemoteKey
import com.solis.remote.core.RemoteLink
import com.solis.remote.core.RemoteState
import com.solis.remote.core.TextDiff
import com.solis.remote.core.UnsupportedFeatureException
import com.solis.remote.data.Settings
import com.solis.remote.net.VoiceCapture
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainViewModel(private val c: AppContainer) : ViewModel() {
    val connection: StateFlow<ConnectionState> = c.controller.state
    val remote: StateFlow<RemoteState> = c.remoteState
    val settings: StateFlow<Settings> = c.settings.settings
    val devices: StateFlow<List<DeviceRecord>> = c.devices.devices
    val credentialsReset: StateFlow<Boolean> = c.credentialsReset

    val currentDevice: StateFlow<DeviceRecord?> = combine(c.devices.devices, c.settings.settings) { list, s ->
        list.firstOrNull { it.id == s.selectedDeviceId }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages
    private var lastNotConnected = 0L

    private val _voiceActive = MutableStateFlow(false)
    val voiceActive: StateFlow<Boolean> = _voiceActive.asStateFlow()

    // ---- keys ----

    fun key(key: RemoteKey, direction: KeyDirection = KeyDirection.SHORT) {
        val link = c.controller.link.value
        if (link == null || !link.sendKey(key.code, direction)) notConnected()
    }

    private fun linkOrNotify(): RemoteLink? = c.controller.link.value ?: run { notConnected(); null }

    private fun notConnected() {
        val now = System.currentTimeMillis()
        if (now - lastNotConnected < 2_500) return
        lastNotConnected = now
        val msg = when (val s = connection.value) {
            is ConnectionState.NoDevice -> "No set-top box yet. Pair one in Devices."
            is ConnectionState.NeedsPairing -> "Pair again in Devices: ${s.reason}"
            is ConnectionState.WaitingForNetwork -> "Waiting for Wi-Fi."
            is ConnectionState.Connecting, is ConnectionState.Reconnecting -> "Still connecting to the set-top box…"
            else -> "Not connected. Tap reconnect."
        }
        say(msg)
    }

    fun say(text: String) {
        _messages.tryEmit(text)
    }

    fun reconnect() {
        val device = currentDevice.value ?: return say("Pair a set-top box first (Devices tab).")
        if (connection.value is ConnectionState.Failed || connection.value is ConnectionState.Reconnecting) {
            c.controller.retry()
        } else {
            c.connect(device)
        }
    }

    fun disconnect() = c.controller.disconnect()

    // ---- keyboard ----

    private var sentText = ""
    private var pendingText = ""
    private var flushJob: Job? = null

    /** Called on every change of the phone's text box; synced to the TV after a short pause. */
    fun onTypedTextChanged(text: String) {
        pendingText = text
        flushJob?.cancel()
        flushJob = viewModelScope.launch {
            delay(120)
            flushText()
        }
    }

    private fun flushText(): Boolean {
        val edit = TextDiff.between(sentText, pendingText)
        if (edit.isEmpty) return true
        val link = linkOrNotify() ?: return false
        repeat(edit.deleteCodePoints) { link.sendKey(RemoteKey.DEL.code) }
        if (edit.insert.isNotEmpty() && !link.sendText(edit.insert)) {
            notConnected()
            return false
        }
        sentText = pendingText
        return true
    }

    /** Sends what is typed, then Enter. The phone's box is cleared by the caller. */
    fun submitTyped() {
        flushJob?.cancel()
        if (flushText()) key(RemoteKey.ENTER)
        sentText = ""
        pendingText = ""
    }

    /** Deletes everything this phone typed into the TV field. */
    fun clearTyped() {
        flushJob?.cancel()
        val link = linkOrNotify() ?: return
        repeat(sentText.codePointCount(0, sentText.length)) { link.sendKey(RemoteKey.DEL.code) }
        sentText = ""
        pendingText = ""
    }

    /** Start fresh (e.g. after the user moved to another TV field): nothing typed yet. */
    fun resetTyped(current: String = "") {
        flushJob?.cancel()
        sentText = current
        pendingText = current
    }

    // ---- apps ----

    fun shortcutsFor(device: DeviceRecord?): List<AppShortcut> {
        val pinned = device?.pinnedApps.orEmpty().map { pkg ->
            AppShortcut("pkg:$pkg", appTitle(pkg), AppLinks.launchLinkForPackage(pkg), expectedPackage = pkg)
        }
        return AppLinks.builtIns + pinned
    }

    fun launch(app: AppShortcut) {
        val link = linkOrNotify() ?: return
        val before = remote.value.currentApp
        if (!link.launchApp(app.link)) return notConnected()
        viewModelScope.launch {
            val opened = withTimeoutOrNull(6_000) {
                remote.first { s ->
                    val now = s.currentApp ?: return@first false
                    now != before && (app.expectedPackage?.let { now.contains(it, ignoreCase = true) } ?: true)
                }
            } != null
            say(
                if (opened) "Opened ${app.title}"
                else "Sent to the box, but it didn't report ${app.title} opening. It may not be installed.",
            )
        }
    }

    fun pinApp(pkg: String, pinned: Boolean) {
        val id = currentDevice.value?.id ?: return
        viewModelScope.launch {
            c.devices.update(id) { d ->
                d.copy(pinnedApps = if (pinned) (d.pinnedApps + pkg).distinct() else d.pinnedApps - pkg)
            }
        }
    }

    // ---- voice ----

    private val voiceHeld = AtomicBoolean(false)
    private var voiceJob: Job? = null

    val voiceSupported: Boolean get() = remote.value.supports(Features.VOICE)

    /** Hold-to-talk start. Caller has already obtained RECORD_AUDIO. */
    fun voiceStart() {
        val link = linkOrNotify() ?: return
        if (voiceJob?.isActive == true) return
        voiceHeld.set(true)
        voiceJob = viewModelScope.launch {
            var session: Int? = null
            try {
                session = link.startVoice()
                _voiceActive.value = true
                val id = session
                VoiceCapture.record(keepGoing = { voiceHeld.get() }) { chunk -> link.sendVoice(id, chunk) }
            } catch (e: UnsupportedFeatureException) {
                say(e.message ?: "Voice is not supported by this box.")
            } catch (e: Exception) {
                say("Voice search stopped: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                session?.let { link.endVoice(it) }
                _voiceActive.value = false
            }
        }
    }

    fun voiceStop() {
        voiceHeld.set(false)
    }

    // ---- channel keypad ----

    private val _channelStatus = MutableStateFlow<String?>(null)
    /** What happened to the last channel number, in plain words. */
    val channelStatus: StateFlow<String?> = _channelStatus.asStateFlow()

    val channel = ChannelInput(
        scope = viewModelScope,
        sink = { c.controller.link.value?.let { link -> KeySink { code, dir -> link.sendKey(code, dir) } } },
        settings = { settings.value.channel() },
        onResult = ::onChannelResult,
    )

    fun channelDigit(d: Char) {
        _channelStatus.value = null
        channel.press(d)
    }

    fun channelBackspace() = channel.backspace()

    fun channelClear() {
        channel.clear()
        _channelStatus.value = null
    }

    fun channelEnter() {
        if (channel.submit() == null) {
            // Nothing typed: behave like a plain Enter key.
            key(settings.value.channelConfirmKey.key ?: return)
        }
    }

    private fun onChannelResult(result: ChannelResult) {
        _channelStatus.value = when (result) {
            is ChannelResult.Delivered -> {
                val app = remote.value.currentApp
                // The protocol reports the foreground app but never the channel.
                if (app != null && !looksLikeLiveTv(app)) {
                    "Sent ${result.number}. The box is showing ${appTitle(app)}, which may ignore number keys."
                } else {
                    "Sent ${result.number} to the box. Check the TV: the box doesn't report channel changes."
                }
            }
            is ChannelResult.Partial ->
                "Connection dropped: only ${result.sentDigits} of ${result.number.length} digits of ${result.number} reached the box. Press Enter to send again."
            is ChannelResult.NotConnected -> {
                notConnected()
                "Not sent: ${result.number} is kept. Press Enter once connected."
            }
        }
    }

    // ---- settings ----

    fun updateSettings(transform: (Settings) -> Settings) = c.settings.update(transform)

    companion object {
        private val KNOWN_TITLES = mapOf(
            "youtube" to "YouTube", "netflix" to "Netflix", "amazon" to "Prime Video",
            "airtel" to "Airtel", "hotstar" to "Hotstar", "sonyliv" to "SonyLIV", "zee5" to "ZEE5",
            "jio" to "JioCinema", "spotify" to "Spotify", "settings" to "Settings",
        )

        /** Live-TV style apps where number keys normally tune channels. */
        fun looksLikeLiveTv(pkg: String): Boolean =
            listOf("airtel", "xstream", "livetv", "tv.input", "tvlauncher", "dth").any { pkg.contains(it, ignoreCase = true) }

        /** Readable name from a package name, without any network lookup. */
        fun appTitle(pkg: String): String {
            KNOWN_TITLES.entries.firstOrNull { pkg.contains(it.key, ignoreCase = true) }?.let {
                val tail = pkg.substringAfterLast('.')
                return if (it.value.equals(tail, ignoreCase = true)) it.value else "${it.value} · $tail"
            }
            return pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}
