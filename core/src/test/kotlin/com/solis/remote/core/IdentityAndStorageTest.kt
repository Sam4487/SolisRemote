package com.solis.remote.core

import java.net.InetAddress
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class IdentityAndStorageTest {

    companion object {
        // RSA key generation is slow; share one identity across tests.
        val identity: ClientIdentity by lazy { ClientIdentity.generate() }
    }

    private fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun generatedCertificateIsValidSelfSignedRsa2048() {
        val cert = identity.certificate
        cert.checkValidity()
        cert.verify(cert.publicKey) // self-signed
        assertEquals(2048, identity.publicKey.modulus.bitLength())
        assertEquals("SHA256withRSA", cert.sigAlgName)
        assertEquals(3, cert.version)
        assertEquals(0, cert.basicConstraints) // CA with pathLen 0, like the reference client
        assertTrue(cert.subjectAlternativeNames!!.any { it[1] == "atvremote" })
        assertEquals(cert.subjectX500Principal, cert.issuerX500Principal)
    }

    @Test fun identityRoundTripsThroughEncoding() {
        val copy = ClientIdentity.decode(identity.encodedPrivateKey(), identity.encodedCertificate())
        assertEquals(identity.certificate, copy.certificate)
        assertArrayEquals(identity.privateKey.encoded, copy.privateKey.encoded)
    }

    @Test fun keyPinIsStableAndHexRoundTrips() {
        val pin = KeyPin.of(identity.certificate)
        assertEquals(32, pin.size)
        assertArrayEquals(pin, KeyPin.fromHex(KeyPin.toHex(pin)))
        assertEquals(8, KeyPin.display(pin).split(':').size)
    }

    @Test fun serverCertificateSubjectsParse() {
        val shield = ServerCertificateInfo.parse("CN=atvremote/darcy/darcy/SHIELD Android TV/AA:BB:CC:DD:EE:FF")
        assertEquals("SHIELD Android TV", shield.name)
        assertEquals("AA:BB:CC:DD:EE:FF", shield.mac)
        val nexus = ServerCertificateInfo.parse("CN=atvremote/11:22:33:44:55:66,DNQ=fugu/fugu/Nexus Player")
        assertEquals("Nexus Player", nexus.name)
        assertEquals("11:22:33:44:55:66", nexus.mac)
        val plain = ServerCertificateInfo.parse("CN=MyBox")
        assertEquals("MyBox", plain.name)
        assertNull(plain.mac)
    }

    @Test fun secretBoxRoundTripsAndDetectsTampering() {
        val key = aesKey()
        val box = SecretBox { key }
        val sealed = box.seal("secret".toByteArray())
        assertEquals("secret", String(box.open(sealed)))
        assertNotEquals(box.seal(byteArrayOf(1)).toList(), box.seal(byteArrayOf(1)).toList()) // fresh IV
        sealed[sealed.size - 1] = (sealed[sealed.size - 1].toInt() xor 1).toByte()
        try {
            box.open(sealed)
            fail("tampering must be detected")
        } catch (_: Exception) {
        }
    }

    @Test fun credentialStorePersistsIdentityAndDevicesEncrypted() {
        val key = aesKey()
        val blobs = MemoryBlobStore()
        var generated = 0
        val store = CredentialStore(SecretBox { key }, blobs)
        val first = store.loadOrCreateIdentity { generated++; identity }
        val again = CredentialStore(SecretBox { key }, blobs).loadOrCreateIdentity { generated++; identity }
        assertEquals(1, generated)
        assertEquals(first.certificate, again.certificate)

        val device = DeviceRecord(id = "d1", name = "Living room", host = "192.168.1.20", keyPinHex = "ab".repeat(32))
        store.saveDevices(listOf(device))
        assertEquals(listOf(device), CredentialStore(SecretBox { key }, blobs).loadDevices())
        // Nothing readable on disk
        val raw = String(blobs.files[CredentialStore.DEVICES]!!, Charsets.ISO_8859_1)
        assertFalse(raw.contains("192.168.1.20"))
        assertFalse(raw.contains(String(java.util.Base64.getUrlEncoder().withoutPadding().encode("192.168.1.20".toByteArray()))))
    }

    @Test fun lostKeystoreKeyDiscardsStaleCredentials() {
        val blobs = MemoryBlobStore()
        val old = CredentialStore(SecretBox(aesKey().let { k -> { k } }), blobs)
        old.loadOrCreateIdentity { identity }
        old.saveDevices(listOf(DeviceRecord(id = "d", name = "x", host = "10.0.0.2", keyPinHex = "00")))

        val other = ClientIdentity.generate()
        val fresh = CredentialStore(SecretBox(aesKey().let { k -> { k } }), blobs)
        val loaded = fresh.loadOrCreateIdentity { other }
        assertTrue(fresh.credentialsWereReset)
        assertEquals(other.certificate, loaded.certificate)
        assertTrue(fresh.loadDevices().isEmpty())
    }

    @Test fun deviceRecordCodecHandlesAnyText() {
        val d = DeviceRecord(
            id = "id.1", name = "ஹால் டிவி | Hall\nTV", host = "fe80::1%wlan0", port = 6466,
            keyPinHex = "ff".repeat(32), certificateName = "XstreamIPTV1-VT", mac = "AA:BB:CC:DD:EE:FF",
            serviceName = "Airtel Xstream", pairedAt = 1, lastConnectedAt = 2, model = "m",
            seenApps = listOf("com.netflix.ninja", "com.google.android.youtube.tv"), pinnedApps = listOf("a.b"),
        )
        assertEquals(listOf(d, d.copy(id = "2", seenApps = emptyList())),
            DeviceRecordCodec.decode(DeviceRecordCodec.encode(listOf(d, d.copy(id = "2", seenApps = emptyList())))))
        assertTrue(DeviceRecordCodec.decode("").isEmpty())
    }

    @Test fun textDiffProducesMinimalEdits() {
        assertEquals(TextDiff.Edit(0, "c"), TextDiff.between("ab", "abc"))
        assertEquals(TextDiff.Edit(1, ""), TextDiff.between("abc", "ab"))
        assertEquals(TextDiff.Edit(2, "XY"), TextDiff.between("abc", "aXY").let { TextDiff.Edit(it.deleteCodePoints, it.insert) })
        assertEquals(TextDiff.Edit(1, ""), TextDiff.between("hi😀", "hi")) // one code point, two chars
        assertEquals(TextDiff.Edit(1, "😃"), TextDiff.between("hi😀", "hi😃"))
        assertEquals(TextDiff.Edit(0, "மிழ்"), TextDiff.between("த", "தமிழ்").let { TextDiff.Edit(0, it.insert) })
        assertTrue(TextDiff.between("same", "same").isEmpty)
    }

    @Test fun onlyLocalAddressesAreAccepted() {
        for (ok in listOf("192.168.1.10", "10.0.0.5", "172.16.4.2", "169.254.3.3", "fe80::1", "fd12:3456::1")) {
            assertTrue(ok, LocalNetwork.isLocal(LocalNetwork.parseIpLiteral(ok)!!))
        }
        for (bad in listOf("8.8.8.8", "100.64.0.1", "2001:4860::8888")) {
            assertFalse(bad, LocalNetwork.isLocal(LocalNetwork.parseIpLiteral(bad)!!))
        }
        assertNull(LocalNetwork.parseIpLiteral("example.com"))
        assertNull(LocalNetwork.parseIpLiteral("192.168.1.300"))
        assertEquals("192.168.1.10", LocalNetwork.requireLocalHost(" 192.168.1.10 "))
        try {
            LocalNetwork.requireLocalHost("8.8.8.8")
            fail()
        } catch (_: RemoteException.NotLocalAddress) {
        }
        assertFalse(LocalNetwork.isLocal(InetAddress.getByName("127.0.0.1")))
    }

    @Test fun reconnectPolicyIsBoundedAndExponential() {
        val p = ReconnectPolicy(maxAttempts = 5, baseDelayMs = 1000, maxDelayMs = 5000, jitterRatio = 0.0)
        assertEquals(listOf(1000L, 2000L, 4000L, 5000L), (1..4).map { p.delayFor(it) })
        assertNull(p.delayFor(5))
        val jittered = ReconnectPolicy(baseDelayMs = 1000, jitterRatio = 0.2)
        repeat(50) { assertTrue(jittered.delayFor(1)!! in 800L..1200L) }
    }
}
