package com.solis.remote.core

import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Bounded exponential backoff with jitter. */
class ReconnectPolicy(
    val maxAttempts: Int = 5,
    val baseDelayMs: Long = 1_000,
    val maxDelayMs: Long = 15_000,
    val jitterRatio: Double = 0.2,
    private val random: Random = Random.Default,
) {
    /** Delay before the next attempt after [failedAttempts] failures, or null to give up. */
    fun delayFor(failedAttempts: Int): Long? {
        if (failedAttempts >= maxAttempts) return null
        val shift = (failedAttempts - 1).coerceIn(0, 20)
        val exp = (baseDelayMs shl shift).coerceAtMost(maxDelayMs)
        val jitter = if (jitterRatio > 0) (exp * jitterRatio * (random.nextDouble() * 2 - 1)).toLong() else 0L
        return (exp + jitter).coerceAtLeast(0)
    }
}

data class ConnectTarget(val deviceId: String, val host: String, val port: Int)

sealed interface ConnectionState {
    val deviceId: String? get() = null

    data object NoDevice : ConnectionState
    data class Disconnected(override val deviceId: String?) : ConnectionState
    data class Connecting(override val deviceId: String, val attempt: Int, val maxAttempts: Int) : ConnectionState
    data class Connected(override val deviceId: String) : ConnectionState
    data class Reconnecting(
        override val deviceId: String,
        val nextAttempt: Int,
        val maxAttempts: Int,
        val delayMs: Long,
        val reason: String,
    ) : ConnectionState
    data class WaitingForNetwork(override val deviceId: String) : ConnectionState
    /** Disconnected on purpose while the app is in the background. */
    data class Paused(override val deviceId: String) : ConnectionState
    data class NeedsPairing(override val deviceId: String, val reason: String) : ConnectionState
    data class Failed(override val deviceId: String, val reason: String) : ConnectionState
}

fun interface LinkFactory {
    fun create(target: ConnectTarget, scope: CoroutineScope): RemoteLink
}

/**
 * Owns the connection to the selected box: retries with bounded backoff, waits for Wi-Fi,
 * disconnects while the app is in the background, and stops for re-pairing when the box
 * refuses us or its identity changes. All methods must be called from one thread (main).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionController(
    private val scope: CoroutineScope,
    private val factory: LinkFactory,
    private val policy: ReconnectPolicy = ReconnectPolicy(),
    private val backgroundGraceMs: Long = 30_000,
    /** A connection that lived this long earns a fresh retry budget when it drops. */
    private val stableConnectionMs: Long = 30_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.NoDevice)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _link = MutableStateFlow<RemoteLink?>(null)
    val link: StateFlow<RemoteLink?> = _link.asStateFlow()

    val remoteState: Flow<RemoteState> = _link.flatMapLatest { it?.state ?: flowOf(RemoteState()) }

    private val networkAvailable = MutableStateFlow(true)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    private var pauseJob: Job? = null
    private var target: ConnectTarget? = null

    val currentTarget: ConnectTarget? get() = target

    fun connect(newTarget: ConnectTarget) {
        target = newTarget
        restart()
    }

    /** User-initiated retry: fresh attempt budget. */
    fun retry() {
        if (target != null) restart()
    }

    fun disconnect() {
        val id = target?.deviceId
        target = null
        stop()
        _state.value = if (id == null) ConnectionState.NoDevice else ConnectionState.Disconnected(id)
    }

    /** Called when the selected device is forgotten or must re-pair. */
    fun clear() {
        target = null
        stop()
        _state.value = ConnectionState.NoDevice
    }

    fun setNetworkAvailable(available: Boolean) {
        val was = networkAvailable.value
        networkAvailable.value = available
        if (!available && was) {
            // Don't wait for the 16 s keep-alive timeout to notice.
            _link.value?.close()
        } else if (available && !was) {
            when (_state.value) {
                is ConnectionState.Failed -> retry()
                else -> wake.trySend(Unit)
            }
        }
    }

    fun setAppVisible(visible: Boolean) {
        if (visible) {
            pauseJob?.cancel()
            pauseJob = null
            if (_state.value is ConnectionState.Paused) restart()
        } else if (pauseJob == null && target != null) {
            pauseJob = scope.launch {
                delay(backgroundGraceMs)
                pauseJob = null
                val id = target?.deviceId ?: return@launch
                if (_state.value is ConnectionState.NeedsPairing) return@launch
                stop()
                _state.value = ConnectionState.Paused(id)
            }
        }
    }

    private fun restart() {
        stop()
        val t = target ?: return
        job = scope.launch { runLoop(t) }
    }

    private fun stop() {
        job?.cancel()
        job = null
        _link.value?.close()
        _link.value = null
    }

    private suspend fun runLoop(t: ConnectTarget) {
        var failed = 0
        var refused = 0
        var lastReason = ""
        while (true) {
            if (!networkAvailable.value) {
                _state.value = ConnectionState.WaitingForNetwork(t.deviceId)
                networkAvailable.first { it }
                failed = 0
                continue
            }
            _state.value = ConnectionState.Connecting(t.deviceId, failed + 1, policy.maxAttempts)
            val link = try {
                factory.create(t, scope)
            } catch (e: Exception) {
                _state.value = ConnectionState.Failed(t.deviceId, e.message ?: "Could not prepare the connection")
                return
            }
            try {
                link.connect()
                refused = 0
                _link.value = link
                _state.value = ConnectionState.Connected(t.deviceId)
                val since = clock()
                val cause = link.awaitClosed()
                _link.value = null
                if (clock() - since >= stableConnectionMs) failed = 0
                if (cause is RemoteException.ServerIdentityChanged) {
                    _state.value = ConnectionState.NeedsPairing(t.deviceId, cause.message.orEmpty())
                    return
                }
                lastReason = cause?.message ?: "Connection closed"
            } catch (e: CancellationException) {
                link.close()
                _link.value = null
                throw e
            } catch (e: RemoteException.ServerIdentityChanged) {
                link.close()
                _state.value = ConnectionState.NeedsPairing(t.deviceId, e.message.orEmpty())
                return
            } catch (e: RemoteException.NotAuthorized) {
                link.close()
                lastReason = e.message.orEmpty()
                // One refusal can be a glitch; two in a row means the box forgot this phone.
                if (++refused >= 2) {
                    _state.value = ConnectionState.NeedsPairing(t.deviceId, lastReason)
                    return
                }
            } catch (e: Exception) {
                link.close()
                lastReason = e.message ?: e.javaClass.simpleName
            }
            if (!networkAvailable.value) continue
            failed++
            val wait = policy.delayFor(failed)
            if (wait == null) {
                _state.value = ConnectionState.Failed(t.deviceId, lastReason)
                return
            }
            _state.value = ConnectionState.Reconnecting(t.deviceId, failed + 1, policy.maxAttempts, wait, lastReason)
            while (wake.tryReceive().isSuccess) Unit // drop stale wake-ups
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }
}
