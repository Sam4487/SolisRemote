package com.solis.remote.core

import java.io.Closeable
import java.io.EOFException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Text field state reported by the TV's input method. */
data class ImeState(
    val imeCounter: Int = 0,
    val fieldCounter: Int = 0,
    val text: String? = null,
    val label: String? = null,
)

/** Everything the TV has told us on the command channel. */
data class RemoteState(
    val features: Int = 0,
    val model: String = "",
    val vendor: String = "",
    val isOn: Boolean? = null,
    val currentApp: String? = null,
    val volume: VolumeInfo? = null,
    val ime: ImeState = ImeState(),
    val lastErrorFromBox: Boolean = false,
) {
    fun supports(feature: Int) = features and feature != 0
}

data class RemoteTimeouts(
    val connectMs: Int = 5_000,
    val handshakeMs: Int = 8_000,
    /** Time allowed from TLS handshake until the box says it is ready. */
    val readyMs: Long = 8_000,
    /** The box pings about every 5 s; silence this long means the link is dead. */
    val idleMs: Int = 16_000,
    val voiceBeginMs: Long = 2_000,
)

/** A command channel to one TV. Implemented by [RemoteSession]; faked in tests. */
interface RemoteLink {
    val state: StateFlow<RemoteState>
    /** Connects and waits until the TV is ready for commands. Throws [RemoteException]. */
    suspend fun connect()
    /** Suspends until the link closes; returns the cause, or null for a requested close. */
    suspend fun awaitClosed(): Throwable?
    fun sendKey(code: Int, direction: KeyDirection = KeyDirection.SHORT): Boolean
    fun sendText(text: String): Boolean
    fun launchApp(link: String): Boolean
    suspend fun startVoice(): Int
    fun sendVoice(sessionId: Int, pcm16Mono8k: ByteArray): Boolean
    fun endVoice(sessionId: Int)
    fun close()
}

class UnsupportedFeatureException(what: String) :
    Exception("This set-top box does not support $what over the network remote protocol.")

/**
 * Android TV Remote v2 command channel (port 6466) over mutually authenticated TLS with the
 * TV key pinned from pairing.
 *
 * Handshake: TV → RemoteConfigure, we answer RemoteConfigure with our features; TV →
 * RemoteSetActive, we answer RemoteSetActive; TV → RemoteStart means ready. TV pings every few
 * seconds and we must answer.
 */
class RemoteSession(
    private val host: String,
    private val port: Int,
    private val identity: ClientIdentity,
    private val serverKeyPin: ByteArray,
    private val clientModel: String,
    private val clientVendor: String,
    private val appVersion: String,
    parentScope: CoroutineScope,
    private val timeouts: RemoteTimeouts = RemoteTimeouts(),
    private val socketBinder: (Socket) -> Unit = {},
) : RemoteLink {

    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob() + Dispatchers.IO)
    private val outbox = Channel<ByteArray>(capacity = 256)
    private val _state = MutableStateFlow(RemoteState())
    override val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val closed = CompletableDeferred<Throwable?>()
    private val started = AtomicBoolean(false)
    private val socketRef = AtomicReference<Socket?>()
    private val connection = AtomicReference<TlsConnection?>()
    private val voiceBegin = AtomicReference<CompletableDeferred<Int>?>()
    @Volatile private var configured = false
    @Volatile private var ready = false
    @Volatile private var activeFeatures = 0

    override suspend fun connect() {
        check(started.compareAndSet(false, true)) { "A RemoteSession connects only once" }
        val guard = Closeable { closeQuietly(socketRef.get()) }
        val conn = try {
            cancellableIo(guard) {
                TlsConnector.connect(
                    host, port, identity, ServerTrust.Pinned(serverKeyPin),
                    timeouts.connectMs, timeouts.handshakeMs,
                ) { socketRef.set(it); socketBinder(it) }
            }
        } catch (e: Exception) {
            if (e.isCancellation()) { shutdown(null); throw e }
            val err = classifyConnectFailure(e, "secure connection")
            shutdown(err)
            throw err
        }
        connection.set(conn)
        if (closed.isCompleted) { conn.close(); throw RemoteException.ConnectionLost(null) }

        val readySignal = CompletableDeferred<Unit>()
        scope.launch { readLoop(conn, readySignal) }
        scope.launch { writeLoop(conn) }
        try {
            withTimeout(timeouts.readyMs) { readySignal.await() }
        } catch (e: TimeoutCancellationException) {
            val err = RemoteException.Timeout("waiting for the box to accept commands", e)
            shutdown(err)
            throw err
        } catch (e: Exception) {
            if (e.isCancellation()) { shutdown(null); throw e }
            shutdown(e)
            throw e
        }
    }

    override suspend fun awaitClosed(): Throwable? = closed.await()

    override fun sendKey(code: Int, direction: KeyDirection): Boolean =
        enqueue(RemoteMessages.keyInject(code, direction))

    /** Inserts [text] at the cursor of the focused field on the TV. */
    override fun sendText(text: String): Boolean {
        if (text.isEmpty()) return false
        val ime = _state.value.ime
        return enqueue(RemoteMessages.imeBatchEdit(ime.imeCounter, ime.fieldCounter, text))
    }

    override fun launchApp(link: String): Boolean = enqueue(RemoteMessages.appLinkLaunch(link))

    /**
     * Starts a voice search: sends SEARCH, waits for the TV to open a voice session, confirms it.
     * Audio must then be 16-bit little-endian PCM, mono, 8 kHz.
     */
    override suspend fun startVoice(): Int {
        if (!ready) throw RemoteException.ConnectionLost(null)
        if (activeFeatures and Features.VOICE == 0) throw UnsupportedFeatureException("voice input")
        val pending = CompletableDeferred<Int>()
        if (!voiceBegin.compareAndSet(null, pending)) throw IllegalStateException("Voice search already starting")
        try {
            if (!sendKey(RemoteKey.SEARCH.code)) throw RemoteException.ConnectionLost(null)
            val sessionId = try {
                withTimeout(timeouts.voiceBeginMs) { pending.await() }
            } catch (e: TimeoutCancellationException) {
                throw UnsupportedFeatureException("voice input (no voice session was opened)")
            }
            enqueue(RemoteMessages.voiceBegin(sessionId))
            return sessionId
        } finally {
            voiceBegin.compareAndSet(pending, null)
        }
    }

    override fun sendVoice(sessionId: Int, pcm16Mono8k: ByteArray): Boolean =
        VoiceChunks.split(pcm16Mono8k).all { enqueue(RemoteMessages.voicePayload(sessionId, it)) }

    override fun endVoice(sessionId: Int) {
        enqueue(RemoteMessages.voiceEnd(sessionId))
    }

    override fun close() = shutdown(null)

    private fun enqueue(frame: ByteArray): Boolean =
        ready && !closed.isCompleted && outbox.trySend(frame).isSuccess

    private fun reply(frame: ByteArray) {
        outbox.trySend(frame)
    }

    private fun readLoop(conn: TlsConnection, readySignal: CompletableDeferred<Unit>) {
        try {
            conn.socket.soTimeout = timeouts.idleMs
            while (true) {
                val frame = Frames.read(conn.input) ?: throw EOFException("Closed by the set-top box")
                handle(RemoteMessages.parse(frame), readySignal)
            }
        } catch (e: Throwable) {
            val err: Throwable = when {
                closed.isCompleted -> e
                !configured -> classifyConnectFailure(e, "starting remote session")
                e is SocketTimeoutException -> RemoteException.Timeout("keep-alive", e)
                e is ProtoException -> RemoteException.ProtocolError("Unexpected data from the set-top box.", e)
                else -> RemoteException.ConnectionLost(e)
            }
            readySignal.completeExceptionally(err)
            shutdown(err)
        }
    }

    /** Blocking writes are fine here: this coroutine runs on Dispatchers.IO. */
    private suspend fun writeLoop(conn: TlsConnection) {
        try {
            for (frame in outbox) Frames.write(conn.output, frame)
        } catch (e: Throwable) {
            if (e.isCancellation()) return
            shutdown(RemoteException.ConnectionLost(e))
        }
    }

    private fun handle(msg: Inbound, readySignal: CompletableDeferred<Unit>) {
        when (msg) {
            is Inbound.Configure -> {
                activeFeatures = Features.REQUESTED and msg.features
                configured = true
                _state.update {
                    it.copy(features = activeFeatures, model = msg.model, vendor = msg.vendor)
                }
                reply(RemoteMessages.configure(activeFeatures, clientModel, clientVendor, appVersion))
            }
            is Inbound.SetActive -> reply(RemoteMessages.setActive(activeFeatures))
            is Inbound.PingRequest -> {
                reply(RemoteMessages.pingResponse(msg.value))
                if (configured) markReady(readySignal)
            }
            is Inbound.Start -> {
                _state.update { it.copy(isOn = msg.started) }
                markReady(readySignal)
            }
            is Inbound.ImeKeyInject -> _state.update {
                it.copy(
                    currentApp = msg.appPackage.ifEmpty { it.currentApp },
                    ime = it.ime.copy(
                        imeCounter = if (msg.imeCounter != 0) msg.imeCounter else it.ime.imeCounter,
                        fieldCounter = if (msg.fieldCounter != 0) msg.fieldCounter else it.ime.fieldCounter,
                        text = msg.text ?: it.ime.text,
                        label = msg.label ?: it.ime.label,
                    ),
                )
            }
            is Inbound.ImeShowRequest -> _state.update {
                it.copy(
                    ime = it.ime.copy(
                        fieldCounter = msg.fieldCounter ?: it.ime.fieldCounter,
                        text = msg.text ?: it.ime.text,
                        label = msg.label ?: it.ime.label,
                    ),
                )
            }
            is Inbound.ImeBatchEdit -> _state.update {
                it.copy(
                    ime = it.ime.copy(
                        imeCounter = if (it.ime.imeCounter == 0) msg.imeCounter else it.ime.imeCounter,
                        fieldCounter = if (it.ime.fieldCounter == 0) msg.fieldCounter else it.ime.fieldCounter,
                        text = msg.text ?: it.ime.text,
                    ),
                )
            }
            is Inbound.SetVolume -> _state.update { it.copy(volume = msg.info) }
            is Inbound.VoiceBegin -> voiceBegin.get()?.complete(msg.sessionId)
            is Inbound.Error -> _state.update { it.copy(lastErrorFromBox = true) }
            is Inbound.Unknown -> Unit
        }
    }

    private fun markReady(readySignal: CompletableDeferred<Unit>) {
        if (!ready) {
            ready = true
            readySignal.complete(Unit)
        }
    }

    private fun shutdown(cause: Throwable?) {
        if (!closed.complete(cause)) return
        ready = false
        outbox.close()
        voiceBegin.getAndSet(null)?.completeExceptionally(RemoteException.ConnectionLost(cause))
        closeQuietly(connection.get())
        closeQuietly(socketRef.get())
        scope.cancel()
    }
}

/** Splits PCM audio into the payload sizes Android TV accepts (8–20 KB, zero-padded). */
object VoiceChunks {
    const val MAX_BYTES = 20 * 1024
    const val MIN_BYTES = 8 * 1024

    fun split(pcm: ByteArray): List<ByteArray> {
        if (pcm.isEmpty()) return emptyList()
        val chunks = ArrayList<ByteArray>()
        var offset = 0
        while (offset < pcm.size) {
            val end = minOf(offset + MAX_BYTES, pcm.size)
            var chunk = pcm.copyOfRange(offset, end)
            if (chunk.size < MIN_BYTES) chunk = chunk.copyOf(MIN_BYTES)
            chunks.add(chunk)
            offset = end
        }
        return chunks
    }
}
