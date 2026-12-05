package com.solis.remote.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The phone's TLS client identity: an RSA-2048 key and a self-signed certificate. The TV
 * remembers this certificate when pairing succeeds, so it must be kept across app restarts.
 */
class ClientIdentity(val privateKey: PrivateKey, val certificate: X509Certificate) {

    val publicKey: RSAPublicKey get() = certificate.publicKey as RSAPublicKey

    fun encodedPrivateKey(): ByteArray = privateKey.encoded

    fun encodedCertificate(): ByteArray = certificate.encoded

    companion object {
        const val DEFAULT_COMMON_NAME = "atvremote"

        fun generate(
            commonName: String = DEFAULT_COMMON_NAME,
            random: SecureRandom = SecureRandom(),
            now: Instant = Instant.now(),
        ): ClientIdentity {
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(2048, random)
            val pair = generator.generateKeyPair()
            val der = SelfSignedCertificate.build(commonName, pair.public, pair.private, random, now)
            return ClientIdentity(pair.private, parseCertificate(der))
        }

        fun decode(privateKeyPkcs8: ByteArray, certificateDer: ByteArray): ClientIdentity {
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privateKeyPkcs8))
            return ClientIdentity(key, parseCertificate(certificateDer))
        }

        fun parseCertificate(der: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }
}

/** SHA-256 over a public key's SubjectPublicKeyInfo: the value pinned for a paired TV. */
object KeyPin {
    fun of(key: PublicKey): ByteArray = MessageDigest.getInstance("SHA-256").digest(key.encoded)
    fun of(certificate: X509Certificate): ByteArray = of(certificate.publicKey)
    fun toHex(pin: ByteArray): String = pin.joinToString("") { "%02x".format(it) }
    fun fromHex(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Odd hex length" }
        return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
    /** Short, human-readable form shown in the device details screen. */
    fun display(pin: ByteArray): String =
        pin.take(8).joinToString(":") { "%02X".format(it) }
}

/** Pairing secret computation, identical to the Android TV "Polo" pairing protocol. */
object PairingSecret {

    fun isWellFormed(code: String): Boolean =
        code.length == Polo.CODE_LENGTH && code.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }

    /**
     * SHA-256(client modulus, client exponent, server modulus, server exponent, code[2..6]).
     * The first code byte is a checksum: it must equal the first byte of the hash.
     */
    fun compute(client: RSAPublicKey, server: RSAPublicKey, code: String): ByteArray {
        require(isWellFormed(code)) { "Code must be 6 hexadecimal characters" }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(unsignedBytes(client.modulus))
        digest.update(unsignedBytes(client.publicExponent))
        digest.update(unsignedBytes(server.modulus))
        digest.update(unsignedBytes(server.publicExponent))
        digest.update(KeyPin.fromHex(code.substring(2)))
        return digest.digest()
    }

    fun checksumMatches(secret: ByteArray, code: String): Boolean =
        (secret[0].toInt() and 0xFF) == code.substring(0, 2).toInt(16)

    /** Big-endian magnitude without sign or leading zero bytes (Python int.to_bytes semantics). */
    fun unsignedBytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        var start = 0
        while (start < raw.size && raw[start] == 0.toByte()) start++
        return raw.copyOfRange(start, raw.size)
    }
}

/** Tiny DER writer for a self-signed X.509 v3 certificate (no third-party crypto library). */
internal object SelfSignedCertificate {
    private const val OID_SHA256_WITH_RSA = "1.2.840.113549.1.1.11"
    private const val OID_COMMON_NAME = "2.5.4.3"
    private const val OID_BASIC_CONSTRAINTS = "2.5.29.19"
    private const val OID_SUBJECT_ALT_NAME = "2.5.29.17"

    fun build(
        commonName: String,
        publicKey: PublicKey,
        privateKey: PrivateKey,
        random: SecureRandom,
        now: Instant,
    ): ByteArray {
        val algorithm = seq(oid(OID_SHA256_WITH_RSA), byteArrayOf(0x05, 0x00))
        val name = seq(set(seq(oid(OID_COMMON_NAME), tlv(0x0C, commonName.toByteArray(Charsets.UTF_8)))))
        val serial = BigInteger(63, random).add(BigInteger.ONE)
        val validity = seq(time(now.minusSeconds(24 * 3600)), time(now.plusSeconds(20L * 365 * 24 * 3600)))
        val basicConstraints = seq(
            oid(OID_BASIC_CONSTRAINTS),
            tlv(0x04, seq(byteArrayOf(0x01, 0x01, 0xFF.toByte()), integer(BigInteger.ZERO))),
        )
        val subjectAltName = seq(
            oid(OID_SUBJECT_ALT_NAME),
            tlv(0x04, seq(tlv(0x82, commonName.toByteArray(Charsets.US_ASCII)))),
        )
        val tbs = seq(
            tlv(0xA0, integer(BigInteger.valueOf(2))), // version v3
            integer(serial),
            algorithm,
            name, // issuer
            validity,
            name, // subject
            publicKey.encoded, // SubjectPublicKeyInfo is already DER
            tlv(0xA3, seq(basicConstraints, subjectAltName)),
        )
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(tbs)
        val signature = signer.sign()
        return seq(tbs, algorithm, tlv(0x03, byteArrayOf(0) + signature))
    }

    private fun time(instant: Instant): ByteArray {
        val utc = instant.atOffset(ZoneOffset.UTC)
        return if (utc.year < 2050) {
            tlv(0x17, DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").format(utc).toByteArray(Charsets.US_ASCII))
        } else {
            tlv(0x18, DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").format(utc).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun integer(value: BigInteger) = tlv(0x02, value.toByteArray())
    private fun seq(vararg parts: ByteArray) = tlv(0x30, concat(parts))
    private fun set(vararg parts: ByteArray) = tlv(0x31, concat(parts))

    private fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((arcs[0] * 40 + arcs[1]).toInt())
        for (arc in arcs.drop(2)) {
            val chunks = ArrayList<Int>()
            var v = arc
            do {
                chunks.add((v and 0x7F).toInt())
                v = v ushr 7
            } while (v > 0)
            for (i in chunks.indices.reversed()) out.write(chunks[i] or if (i > 0) 0x80 else 0)
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 0x80 -> out.write(len)
            len <= 0xFF -> { out.write(0x81); out.write(len) }
            len <= 0xFFFF -> { out.write(0x82); out.write(len ushr 8); out.write(len and 0xFF) }
            else -> { out.write(0x83); out.write(len ushr 16); out.write((len ushr 8) and 0xFF); out.write(len and 0xFF) }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }
}

/** Name and MAC address encoded in an Android TV server certificate subject. */
data class ServerCertificateInfo(val name: String?, val mac: String?) {
    companion object {
        private val MAC = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")

        fun from(certificate: X509Certificate): ServerCertificateInfo =
            parse(certificate.subjectX500Principal.getName("RFC2253"))

        /** Examples: "CN=atvremote/darcy/darcy/SHIELD Android TV/XX:XX:..." */
        fun parse(rfc2253: String): ServerCertificateInfo {
            val attrs = splitRdn(rfc2253)
            val cn = attrs["CN"].orEmpty()
            val dnq = attrs["DNQ"] ?: attrs["2.5.4.46"]
            val cnParts = cn.split('/')
            val mac = cnParts.lastOrNull()?.takeIf { MAC.matches(it) }
            val name = when {
                !dnq.isNullOrEmpty() -> dnq.split('/').last()
                cnParts.size > 1 -> cnParts[cnParts.size - 2]
                cn.isNotEmpty() -> cn
                else -> null
            }
            return ServerCertificateInfo(name?.takeIf { it.isNotBlank() }, mac)
        }

        private fun splitRdn(dn: String): Map<String, String> {
            val result = HashMap<String, String>()
            val sb = StringBuilder()
            var escaped = false
            val parts = ArrayList<String>()
            for (c in dn) {
                when {
                    escaped -> { sb.append(c); escaped = false }
                    c == '\\' -> escaped = true
                    c == ',' || c == '+' -> { parts.add(sb.toString()); sb.clear() }
                    else -> sb.append(c)
                }
            }
            parts.add(sb.toString())
            for (p in parts) {
                val eq = p.indexOf('=')
                if (eq > 0) result.putIfAbsent(p.substring(0, eq).trim().uppercase(), p.substring(eq + 1).trim())
            }
            return result
        }
    }
}
