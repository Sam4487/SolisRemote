package com.solis.remote.core

import java.io.Closeable
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Test double of an Android TV Remote Service: real TLS with client authentication on a
 * pairing port and a command port, speaking the same wire protocol as the set-top box.
 */
class MockTv(
    val identity: ClientIdentity = ClientIdentity.generate("atvremote/xstream/xstream/XstreamIPTV1-VT/AA:BB:CC:DD:EE:FF"),
) : Closeable {
    val authorizedPins: MutableSet<String> = Collections.synchronizedSet(HashSet())
    @Volatile var shownCode: String? = null
    @Volatile var rejectSecrets = false
    @Volatile var silentDuringPairing = false
    @Volatile var sendPings = true
    @Volatile var pingIntervalMs = 150L
    @Volatile var sendStart = true
    @Volatile var serverFeatures = Features.REQUESTED
    val received = LinkedBlockingQueue<ProtoMessage>()
    val clientNames = CopyOnWriteArrayList<String>()
    private val sockets = CopyOnWriteArrayList<Socket>()
    private val random = SecureRandom()

    private val pairingServer: SSLServerSocket = serverSocket(requireAuthorized = false)
    private val remoteServer: SSLServerSocket = serverSocket(requireAuthorized = true)
    val pairingPort get() = pairingServer.localPort
    val remotePort get() = remoteServer.localPort
    val keyPin: ByteArray get() = KeyPin.of(identity.certificate)

    init {
        acceptLoop(pairingServer) { handlePairing(it) }
        acceptLoop(remoteServer) { handleRemote(it) }
    }

    fun authorize(client: ClientIdentity) {
        authorizedPins.add(KeyPin.toHex(KeyPin.of(client.certificate)))
    }

    /** Drops every open connection (simulates the box going away). */
    fun dropConnections() {
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    /** Waits for the next client message containing [field]; other messages are skipped. */
    fun awaitMessage(field: Int, timeoutMs: Long = 3_000): ProtoMessage {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = deadline - System.currentTimeMillis()
            check(left > 0) { "No message with field $field received" }
            val m = received.poll(left, TimeUnit.MILLISECONDS) ?: continue
            if (m.has(field)) return m
        }
    }

    override fun close() {
        runCatching { pairingServer.close() }
        runCatching { remoteServer.close() }
        dropConnections()
    }

    private fun serverSocket(requireAuthorized: Boolean): SSLServerSocket {
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry("tv", identity.privateKey, PASSWORD, arrayOf(identity.certificate))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, PASSWORD)
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?) {
                if (requireAuthorized && KeyPin.toHex(KeyPin.of(chain[0])) !in authorizedPins) {
                    throw CertificateException("Unknown client")
                }
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                throw CertificateException()
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, arrayOf(trust), null)
        val s = ctx.serverSocketFactory.createServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress()) as SSLServerSocket
        s.needClientAuth = true
        return s
    }

    private fun acceptLoop(server: ServerSocket, handler: (SSLSocket) -> Unit) {
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() as SSLSocket }.getOrNull() ?: break
                sockets.add(s)
                Thread { runCatching { handler(s) }; runCatching { s.close() } }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun handlePairing(s: SSLSocket) {
        s.startHandshake()
        val client = s.session.peerCertificates[0] as X509Certificate
        val input = s.inputStream
        val out = s.outputStream
        while (true) {
            val frame = Frames.read(input) ?: return
            val msg = Polo.parse(frame)
            if (silentDuringPairing) continue
            when (msg.kind) {
                Polo.Kind.PAIRING_REQUEST -> {
                    clientNames.add(msg.name.orEmpty())
                    Frames.write(out, Polo.pairingRequestAck("XstreamIPTV1-VT"))
                }
                Polo.Kind.OPTIONS -> Frames.write(out, Polo.serverOptions())
                Polo.Kind.CONFIGURATION -> {
                    shownCode = makeCode(client)
                    Frames.write(out, Polo.configurationAck())
                }
                Polo.Kind.SECRET -> {
                    val expected = PairingSecret.compute(
                        client.publicKey as RSAPublicKey, identity.publicKey, shownCode!!,
                    )
                    if (rejectSecrets || !expected.contentEquals(msg.secret)) {
                        Frames.write(out, Polo.error(Polo.STATUS_BAD_SECRET))
                    } else {
                        authorizedPins.add(KeyPin.toHex(KeyPin.of(client)))
                        Frames.write(out, Polo.secretAck(expected.copyOfRange(0, 4)))
                    }
                    return
                }
                else -> Frames.write(out, Polo.error(Polo.STATUS_ERROR))
            }
        }
    }

    private fun makeCode(client: X509Certificate): String {
        val tail = "%04X".format(random.nextInt(0x10000))
        val probe = "00$tail"
        val hash = PairingSecret.compute(client.publicKey as RSAPublicKey, identity.publicKey, probe)
        return "%02X".format(hash[0].toInt() and 0xFF) + tail
    }

    private fun handleRemote(s: SSLSocket) {
        s.startHandshake() // fails for unknown clients
        val input = s.inputStream
        val out = s.outputStream
        val lock = Any()
        fun send(bytes: ByteArray) = synchronized(lock) { Frames.write(out, bytes) }

        send(ProtoWriter().message(1) {
            int32(1, serverFeatures)
            message(2) { string(1, "XstreamIPTV1-VT"); string(2, "Airtel"); string(6, "5.2.473") }
        }.toByteArray())
        val configure = ProtoMessage.parse(Frames.read(input) ?: return)
        received.add(configure)
        send(ProtoWriter().message(2) { int32(1, 622) }.toByteArray())
        received.add(ProtoMessage.parse(Frames.read(input) ?: return))
        send(ProtoWriter().message(20) {
            message(1) { int32(1, 5); string(12, "com.airtel.xstream.home") }
            message(2) { int32(1, 9) }
        }.toByteArray())
        send(ProtoWriter().message(50) { int32(6, 15); int32(7, 7); bool(8, false) }.toByteArray())
        if (sendStart) send(ProtoWriter().message(40) { bool(1, true) }.toByteArray())

        val pinger = Thread {
            var n = 1
            while (!s.isClosed) {
                try { Thread.sleep(pingIntervalMs) } catch (_: InterruptedException) { break }
                if (sendPings) runCatching { send(ProtoWriter().message(8) { int32(1, n++) }.toByteArray()) }
            }
        }.apply { isDaemon = true; start() }

        try {
            while (true) {
                val frame = Frames.read(input) ?: return
                val m = ProtoMessage.parse(frame)
                received.add(m)
                val key = m.message(RemoteMessages.F_KEY_INJECT)
                if (key != null && key.int(1) == RemoteKey.SEARCH.code && serverFeatures and Features.VOICE != 0) {
                    send(ProtoWriter().message(30) { int32(1, 42); string(2, "com.google.android.katniss") }.toByteArray())
                }
            }
        } finally {
            pinger.interrupt()
        }
    }

    companion object {
        private val PASSWORD = "test".toCharArray()
    }
}

