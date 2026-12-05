package com.solis.remote.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** An Android TV Remote service found on the network. */
data class DiscoveredTv(
    val serviceName: String,
    val host: String,
    val port: Int,
    val bluetoothMac: String? = null,
) {
    /** Airtel Xstream boxes advertise names containing "Airtel" or "Xstream" by default. */
    val looksLikeAirtel: Boolean
        get() = serviceName.contains("airtel", ignoreCase = true) || serviceName.contains("xstream", ignoreCase = true)
}

data class DiscoveryState(val running: Boolean = false, val error: String? = null)

/**
 * Finds `_androidtvremote2._tcp` services with the system mDNS (NsdManager). Resolves one
 * service at a time because Android 13 allows only one resolve in flight.
 */
class NsdDiscovery(context: Context, private val scope: CoroutineScope) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val _found = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val found: StateFlow<List<DiscoveredTv>> = _found.asStateFlow()
    private val _state = MutableStateFlow(DiscoveryState())
    val state: StateFlow<DiscoveryState> = _state.asStateFlow()

    private var listener: NsdManager.DiscoveryListener? = null
    private var resolver: Job? = null
    private var users = 0

    /** Reference counted: several screens may want discovery at once. */
    fun start() {
        users++
        if (listener != null) return
        val queue = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        resolver = scope.launch {
            for (info in queue) {
                val resolved = withTimeoutOrNull(6_000) { resolve(info) } ?: continue
                @Suppress("DEPRECATION") // getHostAddresses() needs API 34; host is correct on 26–34.
                val host = resolved.host ?: continue
                if (host !is Inet4Address && host.isLinkLocalAddress) continue
                val tv = DiscoveredTv(
                    serviceName = resolved.serviceName,
                    host = host.hostAddress ?: continue,
                    port = resolved.port,
                    bluetoothMac = resolved.attributes["bt"]?.let { String(it, Charsets.UTF_8) },
                )
                _found.update { list -> list.filterNot { it.serviceName == tv.serviceName } + tv }
            }
        }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                _state.value = DiscoveryState(running = true)
            }

            override fun onServiceFound(info: NsdServiceInfo) {
                queue.trySend(info)
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                _found.update { list -> list.filterNot { it.serviceName == info.serviceName } }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _state.value = DiscoveryState(running = false)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _state.value = DiscoveryState(false, "Network discovery could not start (error $errorCode).")
                listener = null
                queue.close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        listener = l
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: Exception) {
            listener = null
            _state.value = DiscoveryState(false, "Network discovery is unavailable: ${e.message}")
        }
    }

    fun stop() {
        users = (users - 1).coerceAtLeast(0)
        if (users > 0) return
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        resolver?.cancel()
        resolver = null
        _state.value = DiscoveryState(running = false)
    }

    @Suppress("DEPRECATION") // resolveService is the API available on Android 8–13.
    private suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { cont ->
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    if (cont.isActive) cont.resume(serviceInfo)
                }
            })
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    companion object {
        const val SERVICE_TYPE = "_androidtvremote2._tcp"
    }
}
