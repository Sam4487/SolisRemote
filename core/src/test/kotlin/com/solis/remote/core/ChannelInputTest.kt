package com.solis.remote.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelInputTest {

    /** Records every key; can be told to start failing after N keys (connection drop). */
    private class RecordingSink(var failAfter: Int = Int.MAX_VALUE) : KeySink {
        val keys = ArrayList<Pair<Int, KeyDirection>>()
        override fun send(code: Int, direction: KeyDirection): Boolean {
            if (keys.size >= failAfter) return false
            keys.add(code to direction)
            return true
        }
        val codes get() = keys.map { it.first }
    }

    private class Harness(
        scope: CoroutineScope,
        var settings: ChannelSettings = ChannelSettings(autoSubmitMs = 0),
        var sink: KeySink? = RecordingSink(),
    ) {
        val results = ArrayList<ChannelResult>()
        val input = ChannelInput(scope, { sink }, { settings }, { results.add(it) })
        val rec get() = sink as RecordingSink
        fun type(s: String) = s.forEach { input.press(it) }
    }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        try { scope.block() } finally { scope.cancel() }
    }

    @Test fun digitsMapToKeycode0Through9() {
        for (d in '0'..'9') assertEquals(7 + (d - '0'), ChannelKeys.keyFor(d).code)
        assertEquals("NUM_0", ChannelKeys.keyFor('0').name)
        assertEquals(16, RemoteKey.NUM_9.code)
    }

    @Test fun eachDigitIsOneShortPressWhichTheBoxDeliversAsDownThenUp() {
        val sink = RecordingSink()
        assertEquals(4, ChannelKeys.send(sink, "105", RemoteKey.ENTER))
        assertEquals(listOf(8, 7, 12, 66), sink.codes)
        assertTrue(sink.keys.all { it.second == KeyDirection.SHORT })
        // Wire form: remote_key_inject { key_code: 8, direction: SHORT }
        assertEquals("520408081003", RemoteMessages.keyInject(8, KeyDirection.SHORT).joinToString("") { "%02x".format(it) })
    }

    @Test fun multiDigitEntryIsCollectedThenSentOnEnter() = test {
        val h = Harness(this)
        h.type("123")
        assertEquals("123", h.input.digits.value)
        assertTrue("nothing sent before Enter", h.rec.keys.isEmpty())
        assertEquals(ChannelResult.Delivered("123"), h.input.submit())
        assertEquals(listOf(8, 9, 10, RemoteKey.ENTER.code), h.rec.codes)
        assertEquals("", h.input.digits.value)
    }

    @Test fun maxDigitsIsEnforced() = test {
        val h = Harness(this)
        h.type("123456")
        assertEquals("1234", h.input.digits.value)
    }

    @Test fun backspaceAndClear() = test {
        val h = Harness(this)
        h.type("987")
        h.input.backspace()
        assertEquals("98", h.input.digits.value)
        h.input.clear()
        assertEquals("", h.input.digits.value)
        h.input.backspace() // no-op on empty
        assertNull(h.input.submit())
        assertTrue(h.rec.keys.isEmpty())
    }

    @Test fun confirmKeyIsConfigurable() = test {
        val h = Harness(this)
        h.settings = h.settings.copy(confirmKey = ChannelConfirmKey.OK)
        h.type("7"); h.input.submit()
        assertEquals(listOf(14, 23), h.rec.codes)
        h.settings = h.settings.copy(confirmKey = ChannelConfirmKey.NONE)
        h.type("7"); h.input.submit()
        assertEquals(listOf(14, 23, 14), h.rec.codes)
    }

    @Test fun autoSubmitAfterInactivity() = test {
        val h = Harness(this, ChannelSettings(autoSubmitMs = 150))
        h.type("10")
        delay(80)
        h.input.press('1') // restarts the timer
        delay(100)
        assertTrue(h.rec.keys.isEmpty())
        delay(150)
        assertEquals(listOf(ChannelResult.Delivered("101")), h.results)
        assertEquals(listOf(8, 7, 8, 66), h.rec.codes)
    }

    @Test fun clearCancelsAutoSubmit() = test {
        val h = Harness(this, ChannelSettings(autoSubmitMs = 100))
        h.type("5")
        h.input.clear()
        delay(200)
        assertTrue(h.results.isEmpty())
        assertTrue(h.rec.keys.isEmpty())
    }

    @Test fun notConnectedKeepsDigitsForRetry() = test {
        val h = Harness(this, sink = null)
        h.type("42")
        assertEquals(ChannelResult.NotConnected("42"), h.input.submit())
        assertEquals("42", h.input.digits.value)
        h.sink = RecordingSink()
        assertEquals(ChannelResult.Delivered("42"), h.input.submit())
    }

    @Test fun connectionDropMidSendIsReportedAsPartial() = test {
        val h = Harness(this, sink = RecordingSink(failAfter = 2))
        h.type("123")
        assertEquals(ChannelResult.Partial("123", 2), h.input.submit())
        assertEquals("123", h.input.digits.value)
        val dead = Harness(this, sink = RecordingSink(failAfter = 0))
        dead.type("9")
        assertEquals(ChannelResult.NotConnected("9"), dead.input.submit())
    }

    @Test fun immediateModeSendsEachDigitAsPressed() = test {
        val h = Harness(this, ChannelSettings(autoSubmitMs = 0, sendImmediately = true))
        h.type("12")
        assertEquals(listOf(8, 9), h.rec.codes)
        assertEquals(ChannelResult.Delivered("12"), h.input.submit())
        assertEquals(listOf(8, 9, 66), h.rec.codes) // only the confirm key is left to send
    }

    @Test fun immediateModeReportsDroppedConnection() = test {
        val h = Harness(this, ChannelSettings(autoSubmitMs = 0, sendImmediately = true), sink = RecordingSink(failAfter = 1))
        h.type("12")
        assertEquals("1", h.input.digits.value)
        assertEquals(ChannelResult.NotConnected("12"), h.results.single())
        h.sink = null
        assertEquals(ChannelResult.Partial("1", 1), h.input.submit())
    }
}
