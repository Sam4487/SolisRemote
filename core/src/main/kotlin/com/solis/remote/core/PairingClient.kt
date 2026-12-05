package com.solis.remote.core

import java.io.Closeable
import java.net.Socket
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.atomic.AtomicReference

/** Result of successful pairing: what to save for later connections. */
class PairingResult(
    val serverKeyPin: ByteArray,
    val serverInfo: ServerCertificateInfo,
    val serverName: String?,
)

data class PairingTimeouts(
    val connectMs: Int = 5_000,
    val handshakeMs: Int = 8_000,
    /** Each pairing step is answered by the box itself, not by a person. */
    val stepMs: Int = 10_000,
)

/**
 * Client side of the Polo pairing protocol (port 6467):
 *
 * 1. PairingRequest → PairingRequestAck
 * 2. Options → Options
 * 3. Configuration → ConfigurationAck (the TV now shows a 6-character code)
 * 4. Secret → SecretAck
 */
class PairingClient(
    private val identity: ClientIdentity,
    private val clientName: String,
    private val timeouts: PairingTimeouts = PairingTimeouts(),
    /** Lets the app route the socket over Wi-Fi even when mobile data is the default network. */
    private val socketBinder: (Socket) -> Unit = {},
) {
    /** Connects and runs steps 1–3. When this returns, the code is on the TV screen. */
    suspend fun begin(host: String, port: Int = DEFAULT_PAIRING_PORT): PairingSession {
        val socketRef = AtomicReference<Socket?>()
        val guard = Closeable { closeQuietly(socketRef.get()) }
        val connection = try {
            cancellableIo(guard) {
                TlsConnector.connect(
                    host, port, identity, ServerTrust.CaptureForPairing,
                    timeouts.connectMs, timeouts.handshakeMs,
                ) { socketRef.set(it); socketBinder(it) }
            }
        } catch (e: Exception) {
            if (e.isCancellation()) throw e
            throw classifyConnectFailure(e, "pairing connection")
        }
        val session = PairingSession(connection, identity, timeouts)
        try {
            session.handshake(clientName)
        } catch (e: Exception) {
            session.close()
            throw e
        }
        return session
    }

    companion object {
        const val DEFAULT_PAIRING_PORT = 6467
    }
}

class PairingSession internal constructor(
    private val connection: TlsConnection,
    private val identity: ClientIdentity,
    private val timeouts: PairingTimeouts,
) : Closeable {

    var serverName: String? = null
        private set

    val serverInfo: ServerCertificateInfo get() = ServerCertificateInfo.from(connection.serverCertificate)

    internal suspend fun handshake(clientName: String) = exchange("pairing") {
        connection.socket.soTimeout = timeouts.stepMs
        send(Polo.pairingRequest(clientName))
        serverName = expect(Polo.Kind.PAIRING_REQUEST_ACK).name
        send(Polo.options())
        expect(Polo.Kind.OPTIONS)
        send(Polo.configuration())
        expect(Polo.Kind.CONFIGURATION_ACK)
    }

    /**
     * Checks [code] locally first: a typo is reported as [RemoteException.WrongCode] without
     * ending the session, so the user can correct it. Then sends the secret and waits for the ack.
     */
    suspend fun submitCode(rawCode: String): PairingResult {
        val code = rawCode.trim().uppercase()
        if (!PairingSecret.isWellFormed(code)) throw RemoteException.WrongCode()
        val serverKey = connection.serverCertificate.publicKey as? RSAPublicKey
            ?: throw RemoteException.ProtocolError("The set-top box uses an unsupported key type.")
        val secret = PairingSecret.compute(identity.publicKey, serverKey, code)
        if (!PairingSecret.checksumMatches(secret, code)) throw RemoteException.WrongCode()
        exchange("code confirmation") {
            send(Polo.secret(secret))
            expect(Polo.Kind.SECRET_ACK)
        }
        val result = PairingResult(KeyPin.of(connection.serverCertificate), serverInfo, serverName)
        close()
        return result
    }

    override fun close() = connection.close()

    private suspend fun exchange(stage: String, block: () -> Unit) {
        try {
            cancellableIo(connection) { block() }
        } catch (e: Exception) {
            if (e.isCancellation()) throw e
            close()
            throw classifyConnectFailure(e, stage).let {
                // During pairing a dropped connection is not an authorization problem.
                if (it is RemoteException.NotAuthorized) RemoteException.ConnectionLost(e) else it
            }
        }
    }

    private fun send(payload: ByteArray) = Frames.write(connection.output, payload)

    private fun expect(kind: Polo.Kind): Polo.Message {
        val frame = Frames.read(connection.input) ?: throw RemoteException.ConnectionLost(null)
        val msg = Polo.parse(frame)
        if (msg.status != Polo.STATUS_OK) throw RemoteException.PairingRejected(msg.status)
        if (msg.kind != kind) throw RemoteException.ProtocolError("Expected $kind during pairing, got ${msg.kind}.")
        return msg
    }
}
