package com.solis.remote.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Sends one key over the authenticated remote link; false if it could not be queued. */
fun interface KeySink {
    fun send(code: Int, direction: KeyDirection): Boolean
}

/** Key sent after the digits to confirm a channel number. */
enum class ChannelConfirmKey(val key: RemoteKey?, val label: String) {
    ENTER(RemoteKey.ENTER, "Enter"),
    OK(RemoteKey.DPAD_CENTER, "OK"),
    NONE(null, "Nothing (box tunes by itself)"),
}

data class ChannelSettings(
    /** 0 disables automatic submission. */
    val autoSubmitMs: Long = 2_000,
    val confirmKey: ChannelConfirmKey = ChannelConfirmKey.ENTER,
    /** Send each digit as it is pressed, like a physical remote, instead of on Enter. */
    val sendImmediately: Boolean = false,
    val maxDigits: Int = 4,
)

/**
 * Outcome of a channel entry. The protocol never reports the current channel, so the best
 * possible confirmation is that the box's command channel accepted the keys.
 */
sealed interface ChannelResult {
    /** Every digit (and the confirm key, if any) reached the box's command channel. */
    data class Delivered(val number: String) : ChannelResult
    /** The connection dropped part-way: only [sentDigits] of [number] reached the box. */
    data class Partial(val number: String, val sentDigits: Int) : ChannelResult
    data class NotConnected(val number: String) : ChannelResult
}

/** Number keys 0–9 map to KEYCODE_0 (7) … KEYCODE_9 (16). */
object ChannelKeys {
    fun keyFor(digit: Char): RemoteKey {
        require(digit in '0'..'9') { "Not a digit: $digit" }
        return RemoteKey.digit(digit - '0')
    }

    /**
     * One press per digit with direction SHORT. On Android TV a SHORT inject is delivered to the
     * focused app as a key-down immediately followed by a key-up; START_LONG/END_LONG would make
     * it a long press with auto-repeat, which number keys must not do.
     * Returns how many keys were accepted, stopping at the first failure.
     */
    fun send(sink: KeySink, number: String, confirm: RemoteKey?): Int {
        var sent = 0
        for (c in number) {
            if (!sink.send(keyFor(c).code, KeyDirection.SHORT)) return sent
            sent++
        }
        if (confirm != null && !sink.send(confirm.code, KeyDirection.SHORT)) return sent
        return sent + if (confirm != null) 1 else 0
    }
}

/**
 * The digits typed on the channel keypad. Main-thread confined. In the default mode digits are
 * collected on the phone and sent together on Enter or after [ChannelSettings.autoSubmitMs] of
 * inactivity; with [ChannelSettings.sendImmediately] each digit goes to the box as it is pressed.
 */
class ChannelInput(
    private val scope: CoroutineScope,
    private val sink: () -> KeySink?,
    private val settings: () -> ChannelSettings,
    private val onResult: (ChannelResult) -> Unit,
) {
    private val _digits = MutableStateFlow("")
    val digits: StateFlow<String> = _digits.asStateFlow()

    private var timer: Job? = null
    /** Digits already sent in immediate mode (they can't be taken back). */
    private var sentLive = 0

    fun press(digit: Char) {
        require(digit in '0'..'9')
        val s = settings()
        if (_digits.value.length >= s.maxDigits) return
        if (s.sendImmediately) {
            val target = sink()
            if (target == null || !target.send(ChannelKeys.keyFor(digit).code, KeyDirection.SHORT)) {
                onResult(ChannelResult.NotConnected(_digits.value + digit))
                return
            }
            sentLive++
        }
        _digits.value += digit
        restartTimer(s)
    }

    fun backspace() {
        if (_digits.value.isEmpty()) return
        _digits.value = _digits.value.dropLast(1)
        if (sentLive > _digits.value.length) sentLive = _digits.value.length
        if (_digits.value.isEmpty()) cancelTimer() else restartTimer(settings())
    }

    fun clear() {
        cancelTimer()
        _digits.value = ""
        sentLive = 0
    }

    /** Sends the number. Returns null when there is nothing to send. */
    fun submit(): ChannelResult? {
        cancelTimer()
        val number = _digits.value
        if (number.isEmpty()) return null
        val s = settings()
        val target = sink()
        val pending = if (s.sendImmediately) number.drop(sentLive) else number
        val result = if (target == null) {
            if (sentLive > 0) ChannelResult.Partial(number, sentLive) else ChannelResult.NotConnected(number)
        } else {
            val confirm = s.confirmKey.key
            val accepted = ChannelKeys.send(target, pending, confirm)
            val expected = pending.length + if (confirm != null) 1 else 0
            when {
                accepted == expected -> ChannelResult.Delivered(number)
                accepted == 0 && sentLive == 0 -> ChannelResult.NotConnected(number)
                else -> ChannelResult.Partial(number, sentLive + minOf(accepted, pending.length))
            }
        }
        // Keep the digits after a failure so the user can retry; clear them once delivered.
        if (result is ChannelResult.Delivered) {
            _digits.value = ""
            sentLive = 0
        }
        onResult(result)
        return result
    }

    private fun restartTimer(s: ChannelSettings) {
        cancelTimer()
        if (s.autoSubmitMs <= 0) return
        timer = scope.launch {
            delay(s.autoSubmitMs)
            timer = null
            submit()
        }
    }

    private fun cancelTimer() {
        timer?.cancel()
        timer = null
    }
}
