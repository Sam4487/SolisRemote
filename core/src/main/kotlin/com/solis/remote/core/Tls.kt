package com.solis.remote.core

import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/** How the TV's self-signed certificate is checked. */
sealed interface ServerTrust {
    /**
     * Used for the pairing port only. The TV presents a self-signed certificate that no CA can
     * vouch for, so it is captured here and authenticated by the pairing code instead: the code
     * the TV displays is bound to the TV's and the phone's public keys (see [PairingSecret]),
     * so a different key on the path makes pairing fail.
     */
    object CaptureForPairing : ServerTrust

    /** Used for every command connection: only the exact key captured during pairing is accepted. */
    class Pinned(val spkiSha256: ByteArray) : ServerTrust
}

class ServerKeyMismatchException : CertificateException(
    "The set-top box presented a different key than the one saved when it was paired",
)

/** An established TLS connection with the TV. */
class TlsConnection(val socket: SSLSocket, val serverCertificate: X509Certificate) : Closeable {
    val input get() = socket.inputStream
    val output get() = socket.outputStream
    override fun close() {
        try { socket.close() } catch (_: Exception) {}
    }
}

object TlsConnector {

    /** Blocking. Opens TCP, performs the TLS handshake with mutual authentication. */
    fun connect(
        host: String,
        port: Int,
        identity: ClientIdentity,
        trust: ServerTrust,
        connectTimeoutMs: Int,
        handshakeTimeoutMs: Int,
        onSocket: (Socket) -> Unit = {},
    ): TlsConnection {
        val raw = Socket()
        onSocket(raw)
        try {
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
            raw.soTimeout = handshakeTimeoutMs
            val context = SSLContext.getInstance("TLS")
            context.init(arrayOf(ClientKeyManager(identity)), arrayOf(TvTrustManager(trust)), null)
            val ssl = context.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            ssl.useClientMode = true
            ssl.startHandshake()
            val peer = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
                ?: throw CertificateException("The set-top box did not present a certificate")
            return TlsConnection(ssl, peer)
        } catch (e: Exception) {
            try { raw.close() } catch (_: Exception) {}
            throw e
        }
    }

    private class ClientKeyManager(private val identity: ClientIdentity) : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            if (alias == ALIAS) arrayOf(identity.certificate) else null
        override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == ALIAS) identity.privateKey else null

        companion object { const val ALIAS = "solis-remote" }
    }

    private class TvTrustManager(private val trust: ServerTrust) : X509ExtendedTrustManager() {
        private fun check(chain: Array<out X509Certificate>?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("Empty certificate chain")
            // Validity dates are deliberately not enforced: set-top boxes can boot without a synced
            // clock. The pinned public key, not the date, is what identifies the paired box.
            when (trust) {
                ServerTrust.CaptureForPairing -> Unit
                is ServerTrust.Pinned ->
                    if (!MessageDigest.isEqual(KeyPin.of(leaf), trust.spkiSha256)) throw ServerKeyMismatchException()
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = check(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = check(chain)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("Client mode only")
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) =
            throw CertificateException("Client mode only")
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) =
            throw CertificateException("Client mode only")
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
