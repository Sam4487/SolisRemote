package com.solis.remote

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.solis.remote.core.ClientIdentity
import com.solis.remote.core.ConnectTarget
import com.solis.remote.core.ConnectionController
import com.solis.remote.core.ConnectionState
import com.solis.remote.core.CredentialStore
import com.solis.remote.core.DeviceRecord
import com.solis.remote.core.LinkFactory
import com.solis.remote.core.RemoteSession
import com.solis.remote.core.RemoteState
import com.solis.remote.core.SecretBox
import com.solis.remote.data.DeviceRepository
import com.solis.remote.data.FileBlobStore
import com.solis.remote.data.KeystoreKey
import com.solis.remote.data.SettingsRepository
import com.solis.remote.net.NetworkMonitor
import com.solis.remote.net.NsdDiscovery
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SolisApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.start()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = container.controller.setAppVisible(true)
            override fun onStop(owner: LifecycleOwner) = container.controller.setAppVisible(false)
        })
    }
}

/** Single owner of long-lived objects. Everything here is confined to the main thread. */
class AppContainer(private val app: Application) {
    /** A failure in one background task must never crash the remote. Messages carry no secrets. */
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Log.w("SolisRemote", "Background task failed: ${e.javaClass.simpleName}") },
    )
    val credentials = CredentialStore(SecretBox { KeystoreKey.get() }, FileBlobStore(app))
    val devices = DeviceRepository(credentials, scope)
    val settings = SettingsRepository(app)
    val network = NetworkMonitor(app)
    val discovery = NsdDiscovery(app, scope)

    private val _identity = MutableStateFlow<ClientIdentity?>(null)
    val identity: StateFlow<ClientIdentity?> = _identity.asStateFlow()

    /** Set when stored credentials could not be decrypted and were discarded. */
    private val _credentialsReset = MutableStateFlow(false)
    val credentialsReset: StateFlow<Boolean> = _credentialsReset.asStateFlow()

    val clientName: String = "Solis Remote (${Build.MODEL})"

    val controller = ConnectionController(
        scope,
        LinkFactory { target, linkScope ->
            val device = devices.find(target.deviceId) ?: error("Unknown device")
            RemoteSession(
                host = target.host,
                port = target.port,
                identity = requireNotNull(_identity.value),
                serverKeyPin = device.keyPin,
                clientModel = Build.MODEL,
                clientVendor = Build.MANUFACTURER,
                appVersion = BuildConfig.VERSION_NAME,
                parentScope = linkScope,
                socketBinder = network::bind,
            )
        },
    )

    val remoteState: StateFlow<RemoteState> =
        controller.remoteState.stateIn(scope, SharingStarted.Eagerly, RemoteState())

    private var rediscoveryJob: Job? = null

    fun start() {
        network.start()
        devices.load()
        scope.launch {
            val id = withContext(Dispatchers.Default) { credentials.loadOrCreateIdentity() }
            _credentialsReset.value = credentials.credentialsWereReset
            _identity.value = id
            devices.loaded.await()
            if (credentials.credentialsWereReset) devices.clearAll()
            devices.find(settings.settings.value.selectedDeviceId)?.let { connect(it) }
        }
        scope.launch {
            var lastHandle: Long? = null
            network.status.collect { s ->
                // A different Wi-Fi network: old sockets are dead, reconnect right away.
                if (s.available && lastHandle != null && s.networkHandle != lastHandle) {
                    controller.setNetworkAvailable(false)
                }
                controller.setNetworkAvailable(s.available)
                if (s.available) lastHandle = s.networkHandle
            }
        }
        // Remember apps the box reports in the foreground: the only app list the protocol offers.
        scope.launch {
            remoteState.map { it.currentApp }.distinctUntilChanged().filterNotNull().collect { pkg ->
                val id = controller.currentTarget?.deviceId ?: return@collect
                devices.update(id) { d ->
                    if (pkg in d.seenApps) d else d.copy(seenApps = (listOf(pkg) + d.seenApps).take(MAX_SEEN_APPS))
                }
            }
        }
        scope.launch {
            controller.state.collect { s ->
                when (s) {
                    is ConnectionState.Connected -> devices.update(s.deviceId) {
                        it.copy(lastConnectedAt = System.currentTimeMillis(), model = remoteState.value.model.ifEmpty { it.model })
                    }
                    is ConnectionState.Failed -> rediscover(s.deviceId)
                    else -> Unit
                }
            }
        }
    }

    fun connect(device: DeviceRecord) {
        settings.update { it.copy(selectedDeviceId = device.id) }
        if (_identity.value == null) return // start() connects once the identity is ready
        controller.connect(ConnectTarget(device.id, device.host, device.port))
    }

    suspend fun forget(deviceId: String) {
        if (controller.currentTarget?.deviceId == deviceId) controller.clear()
        if (settings.settings.value.selectedDeviceId == deviceId) settings.update { it.copy(selectedDeviceId = null) }
        devices.remove(deviceId)
    }

    /** New key pair: removes every pairing. */
    suspend fun resetIdentity() {
        controller.clear()
        settings.update { it.copy(selectedDeviceId = null) }
        devices.clearAll()
        _identity.value = null
        _identity.value = withContext(Dispatchers.Default) { credentials.resetIdentity() }
    }

    suspend fun awaitIdentity(): ClientIdentity = identity.filterNotNull().first()

    /**
     * The box's IP may change (DHCP). After retries fail, look for it by its advertised name
     * for a short while and reconnect at the new address.
     */
    private fun rediscover(deviceId: String) {
        val device = devices.find(deviceId) ?: return
        val name = device.serviceName ?: return
        if (rediscoveryJob?.isActive == true) return
        rediscoveryJob = scope.launch {
            discovery.start()
            try {
                val deadline = System.currentTimeMillis() + 15_000
                while (System.currentTimeMillis() < deadline) {
                    val match = discovery.found.value.firstOrNull { it.serviceName == name }
                    if (match != null) {
                        if (match.host != device.host) {
                            devices.update(deviceId) { it.copy(host = match.host) }
                            devices.find(deviceId)?.let { connect(it) }
                        }
                        return@launch
                    }
                    delay(500)
                }
            } finally {
                discovery.stop()
            }
        }
    }

    companion object {
        const val MAX_SEEN_APPS = 30
    }
}
