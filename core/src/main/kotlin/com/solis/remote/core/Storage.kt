package com.solis.remote.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM authenticated encryption. On the phone the key lives in the Android Keystore
 * and never leaves it; tests use a software key.
 * Format: version(1) | ivLength(1) | iv | ciphertext+tag.
 */
class SecretBox(private val keyProvider: () -> SecretKey) {

    fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider()) // provider picks a fresh random IV
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain)
        return byteArrayOf(VERSION, iv.size.toByte()) + iv + sealed
    }

    /** Throws if the data was tampered with or the key changed. */
    fun open(data: ByteArray): ByteArray {
        require(data.size > 2 && data[0] == VERSION) { "Unknown sealed format" }
        val ivLen = data[1].toInt() and 0xFF
        require(ivLen in 12..16 && data.size > 2 + ivLen) { "Corrupt sealed data" }
        val iv = data.copyOfRange(2, 2 + ivLen)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(128, iv))
        return cipher.doFinal(data, 2 + ivLen, data.size - 2 - ivLen)
    }

    companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val VERSION: Byte = 1
    }
}

/** Raw file storage (app-private files on the phone, memory in tests). */
interface BlobStore {
    fun read(name: String): ByteArray?
    fun write(name: String, data: ByteArray)
    fun delete(name: String)
}

class MemoryBlobStore : BlobStore {
    val files = HashMap<String, ByteArray>()
    override fun read(name: String) = files[name]?.copyOf()
    override fun write(name: String, data: ByteArray) { files[name] = data.copyOf() }
    override fun delete(name: String) { files.remove(name) }
}

/** A paired set-top box. */
data class DeviceRecord(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 6466,
    val pairingPort: Int = 6467,
    val keyPinHex: String,
    val certificateName: String? = null,
    val mac: String? = null,
    val serviceName: String? = null,
    val pairedAt: Long = 0,
    val lastConnectedAt: Long = 0,
    val model: String? = null,
    val seenApps: List<String> = emptyList(),
    val pinnedApps: List<String> = emptyList(),
) {
    val keyPin: ByteArray get() = KeyPin.fromHex(keyPinHex)
}

/** Versioned line format; each field is base64url-encoded UTF-8, so any text round-trips. */
object DeviceRecordCodec {
    private const val HEADER = "solis-devices-v1"
    private val enc = Base64.getUrlEncoder().withoutPadding()
    private val dec = Base64.getUrlDecoder()

    fun encode(devices: List<DeviceRecord>): String = buildString {
        append(HEADER).append('\n')
        for (d in devices) {
            val fields = listOf(
                d.id, d.name, d.host, d.port.toString(), d.pairingPort.toString(), d.keyPinHex,
                d.certificateName.orEmpty(), d.mac.orEmpty(), d.serviceName.orEmpty(),
                d.pairedAt.toString(), d.lastConnectedAt.toString(), d.model.orEmpty(),
                d.seenApps.joinToString("\n"), d.pinnedApps.joinToString("\n"),
            )
            append(fields.joinToString(".") { enc.encodeToString(it.toByteArray(Charsets.UTF_8)) })
            append('\n')
        }
    }

    fun decode(text: String): List<DeviceRecord> {
        val lines = text.split('\n').filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        require(lines.first() == HEADER) { "Unknown device list format" }
        return lines.drop(1).mapNotNull { line ->
            val f = line.split('.').map { String(dec.decode(it), Charsets.UTF_8) }
            if (f.size < 14) return@mapNotNull null
            fun list(s: String) = s.split('\n').filter { it.isNotEmpty() }
            DeviceRecord(
                id = f[0], name = f[1], host = f[2], port = f[3].toIntOrNull() ?: 6466,
                pairingPort = f[4].toIntOrNull() ?: 6467, keyPinHex = f[5],
                certificateName = f[6].ifEmpty { null }, mac = f[7].ifEmpty { null },
                serviceName = f[8].ifEmpty { null }, pairedAt = f[9].toLongOrNull() ?: 0,
                lastConnectedAt = f[10].toLongOrNull() ?: 0, model = f[11].ifEmpty { null },
                seenApps = list(f[12]), pinnedApps = list(f[13]),
            )
        }
    }
}

/**
 * Encrypted storage of the client identity (private key + certificate) and the paired-device
 * list. If the Keystore key is gone (e.g. data restored to a new phone), stored credentials
 * cannot be opened; they are discarded and a new identity is created, so devices must re-pair.
 */
class CredentialStore(private val box: SecretBox, private val blobs: BlobStore) {

    /** True when the last [loadOrCreateIdentity] had to discard unreadable credentials. */
    var credentialsWereReset = false
        private set

    fun loadOrCreateIdentity(generate: () -> ClientIdentity = { ClientIdentity.generate() }): ClientIdentity {
        blobs.read(IDENTITY)?.let { sealed ->
            try {
                return decodeIdentity(box.open(sealed))
            } catch (_: Exception) {
                credentialsWereReset = true
                blobs.delete(DEVICES)
            }
        }
        val identity = generate()
        blobs.write(IDENTITY, box.seal(encodeIdentity(identity)))
        return identity
    }

    /** New key pair: every TV must be paired again. */
    fun resetIdentity(generate: () -> ClientIdentity = { ClientIdentity.generate() }): ClientIdentity {
        blobs.delete(IDENTITY)
        blobs.delete(DEVICES)
        return loadOrCreateIdentity(generate)
    }

    fun loadDevices(): List<DeviceRecord> {
        val sealed = blobs.read(DEVICES) ?: return emptyList()
        return try {
            DeviceRecordCodec.decode(String(box.open(sealed), Charsets.UTF_8))
        } catch (_: Exception) {
            blobs.delete(DEVICES)
            credentialsWereReset = true
            emptyList()
        }
    }

    fun saveDevices(devices: List<DeviceRecord>) {
        blobs.write(DEVICES, box.seal(DeviceRecordCodec.encode(devices).toByteArray(Charsets.UTF_8)))
    }

    private fun encodeIdentity(identity: ClientIdentity): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { o ->
            val key = identity.encodedPrivateKey()
            val cert = identity.encodedCertificate()
            o.writeInt(key.size); o.write(key)
            o.writeInt(cert.size); o.write(cert)
        }
        return out.toByteArray()
    }

    private fun decodeIdentity(data: ByteArray): ClientIdentity {
        DataInputStream(data.inputStream()).use { i ->
            val key = ByteArray(i.readInt().also { require(it in 1..16384) }).also { i.readFully(it) }
            val cert = ByteArray(i.readInt().also { require(it in 1..16384) }).also { i.readFully(it) }
            return ClientIdentity.decode(key, cert)
        }
    }

    companion object {
        const val IDENTITY = "identity.bin"
        const val DEVICES = "devices.bin"
    }
}
