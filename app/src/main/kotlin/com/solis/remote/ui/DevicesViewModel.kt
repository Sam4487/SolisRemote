package com.solis.remote.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.solis.remote.AppContainer
import com.solis.remote.core.DeviceRecord
import com.solis.remote.core.KeyPin
import com.solis.remote.core.LocalNetwork
import com.solis.remote.core.PairingClient
import com.solis.remote.core.PairingSession
import com.solis.remote.core.PortProbe
import com.solis.remote.core.RemoteException
import com.solis.remote.net.DiscoveredTv
import com.solis.remote.net.DiscoveryState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A discovered box plus the saved device it corresponds to, if any. */
data class DiscoveredRow(val tv: DiscoveredTv, val pairedDeviceId: String?)

sealed interface PairingUi {
    data object Idle : PairingUi
    data class Connecting(val name: String, val host: String) : PairingUi
    data class AwaitingCode(
        val name: String,
        val host: String,
        val error: String? = null,
        val submitting: Boolean = false,
    ) : PairingUi
    data class Paired(val name: String) : PairingUi
    data class Failed(val name: String, val host: String, val message: String) : PairingUi
}

class DevicesViewModel(private val c: AppContainer) : ViewModel() {
    val devices: StateFlow<List<DeviceRecord>> = c.devices.devices
    val discoveryState: StateFlow<DiscoveryState> = c.discovery.state
    val settings = c.settings.settings

    val discovered: StateFlow<List<DiscoveredRow>> = combine(c.discovery.found, c.devices.devices) { found, saved ->
        found.sortedByDescending { it.looksLikeAirtel }.map { tv ->
            DiscoveredRow(tv, saved.firstOrNull { it.serviceName == tv.serviceName || it.host == tv.host }?.id)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _pairing = MutableStateFlow<PairingUi>(PairingUi.Idle)
    val pairing: StateFlow<PairingUi> = _pairing.asStateFlow()

    private val _testResult = MutableStateFlow<String?>(null)
    val testResult: StateFlow<String?> = _testResult.asStateFlow()

    private var session: PairingSession? = null
    private var pairingJob: Job? = null
    private var codeTimeout: Job? = null
    private var pairingContext: PairingRequest? = null

    private data class PairingRequest(val host: String, val name: String, val serviceName: String?, val replaceId: String?)

    private var discovering = false

    fun startDiscovery() {
        if (!discovering) { discovering = true; c.discovery.start() }
    }

    fun stopDiscovery() {
        if (discovering) { discovering = false; c.discovery.stop() }
    }

    /** Starts pairing; the box then shows a 6-character code on the TV. */
    fun pair(hostInput: String, displayName: String?, serviceName: String? = null, replaceId: String? = null) {
        cancelPairing()
        pairingContext = null
        val name = displayName?.takeIf { it.isNotBlank() } ?: "Set-top box"
        val host = try {
            LocalNetwork.requireLocalHost(hostInput)
        } catch (e: RemoteException) {
            _pairing.value = PairingUi.Failed(name, hostInput, e.message.orEmpty())
            return
        }
        pairingContext = PairingRequest(host, name, serviceName, replaceId)
        _pairing.value = PairingUi.Connecting(name, host)
        pairingJob = viewModelScope.launch {
            try {
                val identity = c.awaitIdentity()
                val s = PairingClient(identity, c.clientName, socketBinder = c.network::bind).begin(host)
                session = s
                _pairing.value = PairingUi.AwaitingCode(name, host)
                codeTimeout = viewModelScope.launch {
                    delay(CODE_ENTRY_TIMEOUT_MS)
                    closeSession()
                    _pairing.value = PairingUi.Failed(name, host, "Pairing timed out. Start again and enter the code within 3 minutes.")
                }
            } catch (e: RemoteException) {
                _pairing.value = PairingUi.Failed(name, host, pairingHint(e))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _pairing.value = PairingUi.Failed(name, host, "Pairing failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun submitCode(code: String) {
        val s = session ?: return
        val req = pairingContext ?: return
        val current = _pairing.value as? PairingUi.AwaitingCode ?: return
        if (current.submitting) return
        _pairing.value = current.copy(submitting = true, error = null)
        pairingJob = viewModelScope.launch {
            try {
                val result = s.submitCode(code)
                codeTimeout?.cancel()
                session = null
                val previous = req.replaceId?.let { c.devices.find(it) }
                val pinHex = KeyPin.toHex(result.serverKeyPin)
                val id = pinHex.take(20)
                val device = DeviceRecord(
                    id = id,
                    name = previous?.name ?: req.serviceName ?: result.serverInfo.name ?: result.serverName ?: req.name,
                    host = req.host,
                    keyPinHex = pinHex,
                    certificateName = result.serverInfo.name ?: result.serverName,
                    mac = result.serverInfo.mac,
                    serviceName = req.serviceName ?: previous?.serviceName,
                    pairedAt = System.currentTimeMillis(),
                    pinnedApps = previous?.pinnedApps.orEmpty(),
                    seenApps = previous?.seenApps.orEmpty(),
                )
                if (previous != null && previous.id != id) c.devices.remove(previous.id)
                c.devices.upsert(device)
                c.connect(device)
                _pairing.value = PairingUi.Paired(device.name)
            } catch (e: RemoteException.WrongCode) {
                _pairing.value = current.copy(submitting = false, error = e.message)
            } catch (e: RemoteException) {
                codeTimeout?.cancel()
                closeSession()
                _pairing.value = PairingUi.Failed(req.name, req.host, pairingHint(e))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                codeTimeout?.cancel()
                closeSession()
                _pairing.value = PairingUi.Failed(req.name, req.host, "Pairing failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Retries the last pairing attempt with the same target. */
    fun retryPairing() {
        val r = pairingContext ?: return dismissPairing()
        pair(r.host, r.name, r.serviceName, r.replaceId)
    }

    fun cancelPairing() {
        pairingJob?.cancel()
        codeTimeout?.cancel()
        closeSession()
        _pairing.value = PairingUi.Idle
    }

    fun dismissPairing() {
        if (_pairing.value is PairingUi.Paired || _pairing.value is PairingUi.Failed) _pairing.value = PairingUi.Idle
    }

    private fun closeSession() {
        session?.close()
        session = null
    }

    /** Checks TCP reachability of both remote ports. Sends nothing. */
    fun testConnection(hostInput: String) {
        _testResult.value = "Testing…"
        viewModelScope.launch {
            val host = try {
                LocalNetwork.requireLocalHost(hostInput)
            } catch (e: RemoteException) {
                _testResult.value = e.message
                return@launch
            }
            val (remote, pairing) = withContext(Dispatchers.IO) {
                PortProbe.isOpen(host, 6466, socketBinder = c.network::bind) to
                    PortProbe.isOpen(host, PairingClient.DEFAULT_PAIRING_PORT, socketBinder = c.network::bind)
            }
            _testResult.value = when {
                remote && pairing -> "✓ $host is an Android TV remote endpoint (ports 6466 and 6467 open). Ready to pair."
                remote || pairing -> "Partly reachable: port 6466 ${if (remote) "open" else "closed"}, 6467 ${if (pairing) "open" else "closed"}. Wake the box and try again."
                else -> "No answer from $host on ports 6466/6467. Check the IP, that the box is on, and that both are on the same Wi-Fi (no guest network)."
            }
        }
    }

    fun clearTestResult() { _testResult.value = null }

    fun connect(device: DeviceRecord) = c.connect(device)

    fun rename(id: String, name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        viewModelScope.launch { c.devices.update(id) { it.copy(name = clean) } }
    }

    fun forget(id: String) {
        viewModelScope.launch { c.forget(id) }
    }

    private fun pairingHint(e: RemoteException): String = when (e) {
        is RemoteException.Unreachable -> e.message + " Make sure the box is awake (not in deep standby)."
        is RemoteException.Timeout -> e.message + " The box may be busy; try again."
        else -> e.message.orEmpty()
    }

    override fun onCleared() {
        stopDiscovery()
        closeSession()
    }

    companion object {
        const val CODE_ENTRY_TIMEOUT_MS = 3 * 60_000L
    }
}
