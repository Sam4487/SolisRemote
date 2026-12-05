package com.solis.remote.core

import java.net.ServerSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Real TLS (mutual authentication) against [MockTv] on localhost. */
class TlsIntegrationTest {
    private val tv = MockTv(tvIdentity)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val host = "127.0.0.1"

    companion object {
        val tvIdentity by lazy { ClientIdentity.generate("atvremote/xstream/xstream/XstreamIPTV1-VT/AA:BB:CC:DD:EE:FF") }
        val phone by lazy { ClientIdentity.generate() }
        val stranger by lazy { ClientIdentity.generate() }
        val fast = RemoteTimeouts(connectMs = 2000, handshakeMs = 3000, readyMs = 3000, idleMs = 1500, voiceBeginMs = 1000)
    }

    @After fun tearDown() {
        scope.cancel()
        tv.close()
    }

    private fun session(identity: ClientIdentity = phone, pin: ByteArray = tv.keyPin, timeouts: RemoteTimeouts = fast) =
        RemoteSession(host, tv.remotePort, identity, pin, "Redmi 10", "Xiaomi", "1.0.0", scope, timeouts)

    // ---------------- Pairing ----------------

    @Test fun pairingSucceedsWithCodeShownOnTv() = runBlocking {
        val session = PairingClient(phone, "Solis Remote (Redmi 10)").begin(host, tv.pairingPort)
        assertEquals("XstreamIPTV1-VT", session.serverName)
        assertEquals(listOf("Solis Remote (Redmi 10)"), tv.clientNames)
        val code = tv.shownCode!!
        val result = session.submitCode(code.lowercase())
        assertArrayEquals(tv.keyPin, result.serverKeyPin)
        assertEquals("XstreamIPTV1-VT", result.serverInfo.name)
        assertEquals("AA:BB:CC:DD:EE:FF", result.serverInfo.mac)
        assertTrue(KeyPin.toHex(KeyPin.of(phone.certificate)) in tv.authorizedPins)
    }

    @Test fun mistypedCodeIsCaughtLocallyAndCanBeRetried() = runBlocking {
        val session = PairingClient(phone, "Solis").begin(host, tv.pairingPort)
        val code = tv.shownCode!!
        val wrongChecksum = "%02X".format((code.substring(0, 2).toInt(16) + 1) and 0xFF) + code.substring(2)
        try {
            session.submitCode(wrongChecksum)
            fail("wrong code accepted")
        } catch (_: RemoteException.WrongCode) {
        }
        try {
            session.submitCode("XYZ")
            fail()
        } catch (_: RemoteException.WrongCode) {
        }
        // Same session still works with the right code.
        session.submitCode(code)
        Unit
    }

    @Test fun boxRejectingSecretIsReported() = runBlocking {
        tv.rejectSecrets = true
        val session = PairingClient(phone, "Solis").begin(host, tv.pairingPort)
        try {
            session.submitCode(tv.shownCode!!)
            fail()
        } catch (e: RemoteException.PairingRejected) {
            assertTrue(e.message!!.contains("rejected"))
        }
        assertFalse(KeyPin.toHex(KeyPin.of(phone.certificate)) in tv.authorizedPins)
    }

    @Test fun silentBoxTimesOutDuringPairing() = runBlocking {
        tv.silentDuringPairing = true
        val start = System.currentTimeMillis()
        try {
            PairingClient(phone, "Solis", PairingTimeouts(stepMs = 600)).begin(host, tv.pairingPort)
            fail()
        } catch (e: RemoteException.Timeout) {
        }
        assertTrue(System.currentTimeMillis() - start < 5000)
    }

    @Test fun pairingCanBeCancelled() = runBlocking {
        tv.silentDuringPairing = true
        val job = async { PairingClient(phone, "Solis", PairingTimeouts(stepMs = 30_000)).begin(host, tv.pairingPort) }
        delay(400)
        val start = System.currentTimeMillis()
        job.cancel()
        try { job.await() } catch (_: Exception) {}
        assertTrue("cancel must unblock the socket read", System.currentTimeMillis() - start < 2000)
    }

    @Test fun closedPortIsUnreachable() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        try {
            PairingClient(phone, "Solis").begin(host, port)
            fail()
        } catch (_: RemoteException.Unreachable) {
        }
        try {
            RemoteSession(host, port, phone, tv.keyPin, "m", "v", "1", scope, fast).connect()
            fail()
        } catch (_: RemoteException.Unreachable) {
        }
    }

    // ---------------- Command channel ----------------

    @Test fun pairThenConnectAndControl() = runBlocking {
        val pairing = PairingClient(phone, "Solis").begin(host, tv.pairingPort)
        val result = pairing.submitCode(tv.shownCode!!)
        val remote = session(pin = result.serverKeyPin)
        remote.connect()

        // Our handshake replies
        val configure = tv.awaitMessage(RemoteMessages.F_CONFIGURE).message(1)!!
        assertEquals(Features.REQUESTED, configure.int(1))
        assertEquals("Redmi 10", configure.message(2)!!.string(1))
        assertEquals(Features.REQUESTED, tv.awaitMessage(RemoteMessages.F_SET_ACTIVE).message(2)!!.int(1))

        // State reported by the box
        val state = withTimeout(2000) { remote.state.first { it.volume != null && it.isOn != null } }
        assertEquals(true, state.isOn)
        assertEquals(VolumeInfo(7, 15, false), state.volume)
        assertEquals("com.airtel.xstream.home", state.currentApp)
        assertEquals("XstreamIPTV1-VT", state.model)
        assertTrue(state.supports(Features.KEY))

        // Key press, long press (press + release), text, app link
        assertTrue(remote.sendKey(RemoteKey.DPAD_UP.code))
        assertTrue(remote.sendKey(RemoteKey.DPAD_CENTER.code, KeyDirection.START_LONG))
        assertTrue(remote.sendKey(RemoteKey.DPAD_CENTER.code, KeyDirection.END_LONG))
        val up = tv.awaitMessage(RemoteMessages.F_KEY_INJECT).message(10)!!
        assertEquals(19, up.int(1)); assertEquals(KeyDirection.SHORT.wire, up.int(2))
        val press = tv.awaitMessage(RemoteMessages.F_KEY_INJECT).message(10)!!
        assertEquals(23, press.int(1)); assertEquals(KeyDirection.START_LONG.wire, press.int(2))
        val release = tv.awaitMessage(RemoteMessages.F_KEY_INJECT).message(10)!!
        assertEquals(KeyDirection.END_LONG.wire, release.int(2))

        assertTrue(remote.sendText("வணக்கம்"))
        val edit = tv.awaitMessage(RemoteMessages.F_IME_BATCH_EDIT).message(21)!!
        assertEquals(5, edit.int(1)) // ime counter from the box's ImeKeyInject
        assertEquals(9, edit.int(2)) // field counter
        assertEquals("வணக்கம்", edit.messages(3).single().message(2)!!.string(3))

        assertTrue(remote.launchApp("https://www.netflix.com/title"))
        assertEquals("https://www.netflix.com/title", tv.awaitMessage(90).message(90)!!.string(1))

        // Ping answered (box keeps pinging)
        assertNotNull(tv.awaitMessage(RemoteMessages.F_PING_RESPONSE))
        remote.close()
        assertEquals(null, remote.awaitClosed())
        assertFalse("commands after close are refused", remote.sendKey(19))
    }

    @Test fun channelNumberReachesBoxAsDigitKeysThenEnter() = runBlocking {
        tv.authorize(phone)
        val remote = session()
        remote.connect()
        val accepted = ChannelKeys.send(KeySink { c, d -> remote.sendKey(c, d) }, "205", RemoteKey.ENTER)
        assertEquals(4, accepted)
        for (expected in listOf(9, 7, 12, 66)) {
            val k = tv.awaitMessage(RemoteMessages.F_KEY_INJECT).message(10)!!
            assertEquals(expected, k.int(1))
            assertEquals(KeyDirection.SHORT.wire, k.int(2))
        }
        remote.close()
        assertEquals("closed link refuses keys", 0, ChannelKeys.send(KeySink { c, d -> remote.sendKey(c, d) }, "1", null))
    }

    @Test fun voiceSessionStreamsAudio() = runBlocking {
        tv.authorize(phone)
        val remote = session()
        remote.connect()
        val id = remote.startVoice()
        assertEquals(42, id)
        assertEquals(84, tv.awaitMessage(RemoteMessages.F_KEY_INJECT).message(10)!!.int(1)) // SEARCH
        assertEquals(42, tv.awaitMessage(RemoteMessages.F_VOICE_BEGIN).message(30)!!.int(1))
        assertTrue(remote.sendVoice(id, ByteArray(1000)))
        val payload = tv.awaitMessage(RemoteMessages.F_VOICE_PAYLOAD).message(31)!!
        assertEquals(VoiceChunks.MIN_BYTES, payload.bytes(2)!!.size)
        remote.endVoice(id)
        assertEquals(42, tv.awaitMessage(RemoteMessages.F_VOICE_END).message(32)!!.int(1))
        remote.close()
    }

    @Test fun voiceUnsupportedWhenBoxDoesNotOfferIt() = runBlocking {
        tv.serverFeatures = Features.REQUESTED and Features.VOICE.inv()
        tv.authorize(phone)
        val remote = session()
        remote.connect()
        try {
            remote.startVoice()
            fail()
        } catch (_: UnsupportedFeatureException) {
        }
        remote.close()
    }

    @Test fun unpairedPhoneIsRefused() = runBlocking {
        try {
            session(identity = stranger).connect()
            fail("unauthorized client connected")
        } catch (e: RemoteException.NotAuthorized) {
        }
    }

    @Test fun changedBoxKeyIsDetected() = runBlocking {
        tv.authorize(phone)
        val wrongPin = KeyPin.of(stranger.certificate)
        try {
            session(pin = wrongPin).connect()
            fail("pinned key mismatch accepted")
        } catch (_: RemoteException.ServerIdentityChanged) {
        }
    }

    @Test fun missingKeepAliveClosesSession() = runBlocking {
        tv.authorize(phone)
        tv.sendPings = false
        val remote = session()
        remote.connect()
        val cause = withTimeout(5000) { remote.awaitClosed() }
        assertTrue(cause is RemoteException.Timeout)
    }

    @Test fun droppedConnectionIsReported() = runBlocking {
        tv.authorize(phone)
        val remote = session()
        remote.connect()
        tv.dropConnections()
        val cause = withTimeout(5000) { remote.awaitClosed() }
        assertTrue("$cause", cause is RemoteException.ConnectionLost)
    }

    @Test fun boxThatNeverStartsTimesOut() = runBlocking {
        tv.authorize(phone)
        tv.sendStart = false
        tv.sendPings = false
        try {
            session(timeouts = fast.copy(readyMs = 800)).connect()
            fail()
        } catch (_: RemoteException.Timeout) {
        }
    }

    @Test fun readyAlsoOnFirstPingIfStartNeverArrives() = runBlocking {
        tv.authorize(phone)
        tv.sendStart = false
        val remote = session()
        remote.connect()
        assertTrue(remote.sendKey(RemoteKey.HOME.code))
        assertEquals(3, tv.awaitMessage(RemoteMessages.F_KEY_INJECT).message(10)!!.int(1))
        remote.close()
    }

    @Test fun controllerReconnectsThroughRealSessionsAfterDrop() = runBlocking {
        tv.authorize(phone)
        val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ConnectionController(
            controllerScope,
            { t, s -> RemoteSession(t.host, t.port, phone, tv.keyPin, "m", "v", "1", s, fast) },
            ReconnectPolicy(maxAttempts = 4, baseDelayMs = 50, jitterRatio = 0.0),
        )
        controller.connect(ConnectTarget("box", host, tv.remotePort))
        withTimeout(5000) { controller.state.first { it is ConnectionState.Connected } }
        tv.dropConnections()
        withTimeout(5000) { controller.state.first { it !is ConnectionState.Connected } }
        withTimeout(5000) { controller.state.first { it is ConnectionState.Connected } }
        assertTrue(controller.link.value!!.sendKey(RemoteKey.BACK.code))
        controllerScope.cancel()
    }

}
