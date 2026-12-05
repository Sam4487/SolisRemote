package com.solis.remote.core

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Keeps all traffic on the home network. */
object LocalNetwork {
    private val IPV4 = Regex("""^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$""")

    /** Parses an IP literal without any DNS lookup; null for host names or garbage. */
    fun parseIpLiteral(text: String): InetAddress? {
        val t = text.trim().removePrefix("[").removeSuffix("]")
        return when {
            IPV4.matches(t) -> InetAddress.getByName(t)
            t.contains(':') && t.all { it.isLetterOrDigit() || it == ':' || it == '.' || it == '%' } ->
                runCatching { InetAddress.getByName(t) }.getOrNull()?.takeIf { it is Inet6Address }
            else -> null
        }
    }

    fun isLocal(address: InetAddress): Boolean = when (address) {
        is Inet4Address -> address.isSiteLocalAddress || address.isLinkLocalAddress
        is Inet6Address -> address.isLinkLocalAddress || address.isSiteLocalAddress ||
            (address.address[0].toInt() and 0xFE) == 0xFC // fc00::/7 unique local
        else -> false
    }

    /** Returns the normalized host if [text] is a local IP literal, else throws. */
    fun requireLocalHost(text: String): String {
        val address = parseIpLiteral(text) ?: throw RemoteException.NotLocalAddress(text.trim())
        if (!isLocal(address)) throw RemoteException.NotLocalAddress(text.trim())
        return address.hostAddress
    }
}

/** Turns a change in the phone's text box into "delete N characters, then type X" for the TV. */
object TextDiff {
    data class Edit(val deleteCodePoints: Int, val insert: String) {
        val isEmpty get() = deleteCodePoints == 0 && insert.isEmpty()
    }

    fun between(old: String, new: String): Edit {
        var p = 0
        val max = minOf(old.length, new.length)
        while (p < max && old[p] == new[p]) p++
        // Never split a surrogate pair.
        if (p > 0 && p < old.length && Character.isLowSurrogate(old[p]) && Character.isHighSurrogate(old[p - 1])) p--
        if (p > 0 && p < new.length && Character.isLowSurrogate(new[p]) && Character.isHighSurrogate(new[p - 1])) p--
        return Edit(old.codePointCount(p, old.length), new.substring(p))
    }
}

/** Plain TCP reachability check used by "Test connection". Sends no data. */
object PortProbe {
    fun isOpen(host: String, port: Int, timeoutMs: Int = 2_500, socketBinder: (Socket) -> Unit = {}): Boolean = try {
        Socket().use {
            socketBinder(it)
            it.connect(InetSocketAddress(host, port), timeoutMs)
        }
        true
    } catch (_: Exception) {
        false
    }
}

/** App launching uses RemoteAppLinkLaunchRequest: an https app link or a market://launch link. */
data class AppShortcut(
    val id: String,
    val title: String,
    val link: String,
    /** Expected foreground package, used to confirm a launch; null if unknown. */
    val expectedPackage: String? = null,
    val builtIn: Boolean = false,
)

object AppLinks {
    fun launchLinkForPackage(packageName: String) = "market://launch?id=$packageName"

    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    fun isValidPackage(name: String) = PACKAGE.matches(name)

    /**
     * Built-ins use the services' public https app links, which the box resolves to whichever
     * installed app handles them; no package name is assumed. A launch is reported as confirmed
     * only if the box then reports a foreground app whose package contains [AppShortcut.expectedPackage]'s
     * hint. Airtel apps have no published app link, so they are added from "Seen on this box".
     */
    val builtIns = listOf(
        AppShortcut("yt", "YouTube", "https://www.youtube.com", expectedPackage = "youtube", builtIn = true),
        AppShortcut("nf", "Netflix", "https://www.netflix.com/title", expectedPackage = "netflix", builtIn = true),
        AppShortcut("pv", "Prime Video", "https://app.primevideo.com", expectedPackage = "amazon", builtIn = true),
        // JioHotstar has no public TV app link; its Android TV app's package is in.startv.hotstar.
        // If it isn't installed, the box ignores the request and the launch is reported as unconfirmed.
        AppShortcut("jh", "JioHotstar", launchLinkForPackage("in.startv.hotstar"), expectedPackage = "hotstar", builtIn = true),
    )
}
