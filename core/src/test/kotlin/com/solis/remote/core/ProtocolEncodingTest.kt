package com.solis.remote.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProtocolEncodingTest {

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test fun varintRoundTripsAcrossSizes() {
        for (v in listOf(0L, 1L, 127L, 128L, 300L, 16_383L, 16_384L, Int.MAX_VALUE.toLong(), -1L)) {
            val m = ProtoMessage.parse(ProtoWriter().varint(5, v).toByteArray())
            assertEquals(v, m.long(5))
        }
        assertEquals("ac02", hex(ProtoWriter.encodeVarint(300)))
    }

    @Test fun nestedMessagesStringsAndUnknownFieldsParse() {
        val bytes = ProtoWriter()
            .message(3) { string(1, "தமிழ் hello"); int32(2, 7) }
            .varint(99, 1)
            .toByteArray()
        val m = ProtoMessage.parse(bytes)
        assertEquals("தமிழ் hello", m.message(3)!!.string(1))
        assertEquals(7, m.message(3)!!.int(2))
        assertTrue(m.has(99))
    }

    @Test fun malformedInputIsRejected() {
        for (bad in listOf(byteArrayOf(0x0A, 0x05, 0x01), byteArrayOf(0x08), byteArrayOf(0x0B))) {
            try {
                ProtoMessage.parse(bad)
                fail("expected ProtoException for ${hex(bad)}")
            } catch (_: ProtoException) {
            }
        }
    }

    @Test fun framesAreVarintLengthPrefixed() {
        val out = ByteArrayOutputStream()
        Frames.write(out, ByteArray(3) { 7 })
        Frames.write(out, ByteArray(200) { 1 })
        val bytes = out.toByteArray()
        assertEquals(3, bytes[0].toInt())
        val input = ByteArrayInputStream(bytes)
        assertEquals(3, Frames.read(input)!!.size)
        assertEquals(200, Frames.read(input)!!.size)
        assertNull(Frames.read(input))
    }

    @Test fun frameTruncatedMidPayloadThrows() {
        try {
            Frames.read(ByteArrayInputStream(byteArrayOf(5, 1, 2)))
            fail()
        } catch (_: EOFException) {
        }
    }

    @Test fun oversizedFrameRejected() {
        val prefix = ProtoWriter.encodeVarint(Frames.MAX_FRAME_BYTES + 1L)
        try {
            Frames.read(ByteArrayInputStream(prefix))
            fail()
        } catch (_: ProtoException) {
        }
    }

    @Test fun pairingRequestMatchesReferenceEncoding() {
        // protocol_version=2, status=200, pairing_request{service_name="atvremote", client_name="A"}
        val expected = "0802" + "10c801" + "520e" + "0a0961747672656d6f7465" + "120141"
        assertEquals(expected, hex(Polo.pairingRequest("A")))
    }

    /** Expected bytes were produced by the official protobuf runtime from polo.proto / remotemessage.proto. */
    @Test fun encodingMatchesOfficialProtobufOutput() {
        assertEquals("080210c801a201080a04080310061801", hex(Polo.options()))
        assertEquals("080210c801f201080a04080310061001", hex(Polo.configuration()))
        assertEquals("080210c801c202050a03010203", hex(Polo.secret(byteArrayOf(1, 2, 3))))
        assertEquals("0a1c08ee04121718012201312a0961747672656d6f74653205312e302e30", hex(RemoteMessages.configure(622, "", "", "1.0.0")))
        assertEquals("aa0112080510091a0c08011208080210021a026869", hex(RemoteMessages.imeBatchEdit(5, 9, "hi")))
        assertEquals("d205190a1768747470733a2f2f7777772e796f75747562652e636f6d", hex(RemoteMessages.appLinkLaunch("https://www.youtube.com")))
        assertEquals("4a020811", hex(RemoteMessages.pingResponse(17)))
        assertEquals("120308ee04", hex(RemoteMessages.setActive(622)))
        assertEquals("f20102082a", hex(RemoteMessages.voiceBegin(42)))
        assertEquals("820202082a", hex(RemoteMessages.voiceEnd(42)))
    }

    @Test fun pairingMessagesParse() {
        assertEquals(Polo.Kind.CONFIGURATION_ACK, Polo.parse(Polo.configurationAck()).kind)
        val ack = Polo.parse(Polo.pairingRequestAck("Box"))
        assertEquals(Polo.Kind.PAIRING_REQUEST_ACK, ack.kind)
        assertEquals("Box", ack.name)
        assertEquals(Polo.STATUS_BAD_SECRET, Polo.parse(Polo.error(Polo.STATUS_BAD_SECRET)).status)
    }

    @Test fun keyInjectEncodingMatchesProtobuf() {
        // remote_key_inject (field 10) { key_code: 19, direction: SHORT(3) }
        assertEquals("520408131003", hex(RemoteMessages.keyInject(RemoteKey.DPAD_UP.code, KeyDirection.SHORT)))
        assertEquals("520408171001", hex(RemoteMessages.keyInject(23, KeyDirection.START_LONG)))
        assertEquals("520408171002", hex(RemoteMessages.keyInject(23, KeyDirection.END_LONG)))
    }

    @Test fun keyCodesMatchAndroidKeyEvent() {
        val expected = mapOf(
            RemoteKey.DPAD_UP to 19, RemoteKey.DPAD_DOWN to 20, RemoteKey.DPAD_LEFT to 21,
            RemoteKey.DPAD_RIGHT to 22, RemoteKey.DPAD_CENTER to 23, RemoteKey.BACK to 4,
            RemoteKey.HOME to 3, RemoteKey.MENU to 82, RemoteKey.MEDIA_PLAY to 126,
            RemoteKey.MEDIA_PAUSE to 127, RemoteKey.MEDIA_PLAY_PAUSE to 85, RemoteKey.MEDIA_STOP to 86,
            RemoteKey.MEDIA_REWIND to 89, RemoteKey.MEDIA_FAST_FORWARD to 90, RemoteKey.VOLUME_UP to 24,
            RemoteKey.VOLUME_DOWN to 25, RemoteKey.VOLUME_MUTE to 164, RemoteKey.CHANNEL_UP to 166,
            RemoteKey.CHANNEL_DOWN to 167, RemoteKey.POWER to 26, RemoteKey.SETTINGS to 176,
            RemoteKey.TV_INPUT to 178, RemoteKey.DEL to 67, RemoteKey.ENTER to 66, RemoteKey.SEARCH to 84,
            RemoteKey.GUIDE to 172, RemoteKey.INFO to 165, RemoteKey.CAPTIONS to 175,
            RemoteKey.ALL_APPS to 284, RemoteKey.APP_SWITCH to 187, RemoteKey.TV to 170,
            RemoteKey.LAST_CHANNEL to 229, RemoteKey.SLEEP to 223, RemoteKey.WAKEUP to 224,
        )
        expected.forEach { (key, code) -> assertEquals(key.name, code, key.code) }
        for (d in 0..9) assertEquals(7 + d, RemoteKey.digit(d).code)
        assertEquals(RemoteKey.entries.size, RemoteKey.entries.map { it.code }.toSet().size)
        assertEquals(RemoteKey.DPAD_CENTER, RemoteKey.fromCode(23))
    }

    @Test fun configureReplyCarriesFeaturesAndDeviceInfo() {
        val m = ProtoMessage.parse(RemoteMessages.configure(622, "Redmi 10", "Xiaomi", "1.0.0"))
        val c = m.message(1)!!
        assertEquals(622, c.int(1))
        assertEquals("Redmi 10", c.message(2)!!.string(1))
        assertEquals("atvremote", c.message(2)!!.string(5))
        assertEquals(622, ProtoMessage.parse(RemoteMessages.setActive(622)).message(2)!!.int(1))
    }

    @Test fun pingResponseEchoesValue() {
        val m = ProtoMessage.parse(RemoteMessages.pingResponse(17))
        assertEquals(17, m.message(RemoteMessages.F_PING_RESPONSE)!!.int(1))
    }

    @Test fun imeBatchEditPlacesTextAndCounters() {
        val m = ProtoMessage.parse(RemoteMessages.imeBatchEdit(5, 9, "नमस्ते"))
        val b = m.message(RemoteMessages.F_IME_BATCH_EDIT)!!
        assertEquals(5, b.int(1))
        assertEquals(9, b.int(2))
        val edit = b.messages(3).single()
        assertEquals(1, edit.int(1))
        assertEquals("नमस्ते", edit.message(2)!!.string(3))
        assertEquals("नमस्ते".length, edit.message(2)!!.int(1))
    }

    @Test fun inboundMessagesDecode() {
        val start = RemoteMessages.parse(ProtoWriter().message(40) { bool(1, true) }.toByteArray())
        assertEquals(Inbound.Start(true), start)
        val off = RemoteMessages.parse(ProtoWriter().message(40) {}.toByteArray())
        assertEquals(Inbound.Start(false), off)
        val ping = RemoteMessages.parse(ProtoWriter().message(8) {}.toByteArray())
        assertEquals(Inbound.PingRequest(0), ping)
        val vol = RemoteMessages.parse(ProtoWriter().message(50) { int32(6, 100); int32(7, 30); bool(8, true) }.toByteArray())
        assertEquals(Inbound.SetVolume(VolumeInfo(30, 100, true)), vol)
        val ime = RemoteMessages.parse(ProtoWriter().message(20) {
            message(1) { int32(1, 3); string(12, "com.netflix.ninja") }
            message(2) { int32(1, 4); string(2, "abc"); string(6, "Search") }
        }.toByteArray()) as Inbound.ImeKeyInject
        assertEquals("com.netflix.ninja", ime.appPackage)
        assertEquals(3, ime.imeCounter)
        assertEquals(4, ime.fieldCounter)
        assertEquals("abc", ime.text)
        assertEquals("Search", ime.label)
        assertTrue(RemoteMessages.parse(ProtoWriter().varint(77, 1).toByteArray()) is Inbound.Unknown)
    }

    @Test fun appLinkAndVoiceMessages() {
        val app = ProtoMessage.parse(RemoteMessages.appLinkLaunch("https://www.youtube.com"))
        assertEquals("https://www.youtube.com", app.message(90)!!.string(1))
        assertEquals("market://launch?id=com.example.app", AppLinks.launchLinkForPackage("com.example.app"))
        assertTrue(AppLinks.isValidPackage("com.airtel.xstream"))
        assertFalse(AppLinks.isValidPackage("not a package"))
        val hotstar = AppLinks.builtIns.single { it.title == "JioHotstar" }
        assertEquals("market://launch?id=in.startv.hotstar", hotstar.link)
        assertEquals(listOf("YouTube", "Netflix", "Prime Video", "JioHotstar"), AppLinks.builtIns.map { it.title })
        val payload = ProtoMessage.parse(RemoteMessages.voicePayload(42, ByteArray(10))).message(31)!!
        assertEquals(42, payload.int(1))
    }

    @Test fun voiceChunksArePaddedAndSplit() {
        assertTrue(VoiceChunks.split(ByteArray(0)).isEmpty())
        assertEquals(listOf(VoiceChunks.MIN_BYTES), VoiceChunks.split(ByteArray(100)).map { it.size })
        assertEquals(
            listOf(VoiceChunks.MAX_BYTES, VoiceChunks.MAX_BYTES, VoiceChunks.MIN_BYTES),
            VoiceChunks.split(ByteArray(VoiceChunks.MAX_BYTES * 2 + 10)).map { it.size },
        )
    }

    @Test fun pairingSecretMatchesReferenceImplementation() {
        val kf = KeyFactory.getInstance("RSA")
        fun key(hexModulus: String) =
            kf.generatePublic(RSAPublicKeySpec(BigInteger(hexModulus, 16), BigInteger.valueOf(65537))) as RSAPublicKey
        val client = key(CLIENT_MODULUS)
        val server = key(SERVER_MODULUS)
        val secret = PairingSecret.compute(client, server, "84A1B2")
        assertEquals("84e70bf8f19cf5deb0e94bed9ac0a9258bc8a21b0fd63ae211dba1901df1957e", hex(secret))
        assertTrue(PairingSecret.checksumMatches(secret, "84A1B2"))
        assertFalse(PairingSecret.checksumMatches(secret, "85A1B2"))
        // lower case input is accepted the same way
        assertArrayEquals(secret, PairingSecret.compute(client, server, "84a1b2"))
    }

    @Test fun pairingCodeValidation() {
        assertTrue(PairingSecret.isWellFormed("0F9A3c"))
        assertFalse(PairingSecret.isWellFormed("12345"))
        assertFalse(PairingSecret.isWellFormed("12345G"))
        assertArrayEquals(byteArrayOf(1, 0, 1), PairingSecret.unsignedBytes(BigInteger.valueOf(65537)))
        assertEquals(0, PairingSecret.unsignedBytes(BigInteger.ZERO).size)
    }

    companion object {
        // Generated with Python's random.seed(7); expected hash computed with hashlib exactly as
        // androidtvremote2's pairing.py does.
        const val CLIENT_MODULUS = "98f135d25f557203301850c5a38fd547923a736994e3bf911a61dbe22e44158bae97ba94d0eda82f8f6d05584ef8aa38922766581e27a1c08a6a63ec24ede6a46b4cb2424a23d5962217beaddbc496cb8e81973e0becd7b03898d190f9ebdacc0cb1e29c658cda1495e60af593bd04cf0fd630f1f29d0da9953f48f1a09f76b5a170b33839263059f28c105d1fb17c2390c192cfd3ac94af0f21ddb66cad4a268d116ece1738f7d93d9c172411e20b8f6b0d549b6f03675a1600a35a099950d836f675cc81e74ef5e8e25d940ed904759531985d5d9dc9f81818e811892f902bd23f0824128b2f330c5c7fd0a6a3a4506513270e269e0d37f2a74de452e6b439"
        const val SERVER_MODULUS = "ff26144b98289fcd59a54a7bb1fee08f571242425051c1ccd17f9acae01f5057ca02135e92b1d3f28ede0d7ac3baea9e13deef86ab1031d0f646e1f40a097c976bf46c697d2caf82eeeacbe226e875555790f82ec1d3fcff2a3af4d46b0a18e8830e07bc1e398f1012bd4acefaecbd389be4bcfc49b64a0872e6cc3ababced2057ee05cde00902c77ebff206867347214cdd2055930d6eaf14f4733f3e7d1bfbc7a2ea20b2f14c942e05319acb5c74273f98e2774cbd87ad5c90a9587403e430ec66a78795e761d17731af10506bf2efc6f877186d76b07e881ed162ae2eb1547f15052434b9b5df9e7769b10f4205b4907a70c31012f037b64ce4228c38fb29"
    }
}
