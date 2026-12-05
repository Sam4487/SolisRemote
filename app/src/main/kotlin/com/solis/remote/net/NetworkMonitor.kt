package com.solis.remote.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Socket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether a local network (Wi-Fi or Ethernet) is up, and which one. */
data class LocalNetworkStatus(val available: Boolean, val networkHandle: Long? = null)

/**
 * Tracks the phone's Wi-Fi/Ethernet network. Sockets to the box are bound to it, so the
 * connection still works when mobile data is the default network (e.g. Wi-Fi reports
 * "no internet").
 */
class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val networks = LinkedHashSet<Network>()
    @Volatile private var current: Network? = null
    private val _status = MutableStateFlow(LocalNetworkStatus(available = true))
    val status: StateFlow<LocalNetworkStatus> = _status.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = synchronized(networks) {
            networks.add(network)
            publish()
        }

        override fun onLost(network: Network) = synchronized(networks) {
            networks.remove(network)
            publish()
        }
    }

    fun start() {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val initial = cm.allNetworksCompat().filter { isLocal(it) }
        synchronized(networks) {
            networks.addAll(initial)
            publish()
        }
        cm.registerNetworkCallback(request, callback)
    }

    /** Routes [socket] over the local network when one is known. */
    fun bind(socket: Socket) {
        val net = current ?: return
        try {
            net.bindSocket(socket)
        } catch (_: Exception) {
            // Network went away between check and bind; the connect will fail and be retried.
        }
    }

    private fun publish() {
        val net = networks.lastOrNull()
        current = net
        _status.value = LocalNetworkStatus(available = net != null, networkHandle = net?.networkHandle)
    }

    private fun isLocal(network: Network): Boolean {
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    @Suppress("DEPRECATION")
    private fun ConnectivityManager.allNetworksCompat(): List<Network> = allNetworks.toList()
}
