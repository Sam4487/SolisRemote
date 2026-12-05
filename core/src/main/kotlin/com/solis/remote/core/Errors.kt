package com.solis.remote.core

import java.io.Closeable
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Failures with a user-facing explanation. */
sealed class RemoteException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No TCP connection: wrong IP, box off, different network, or AP client isolation. */
    class Unreachable(cause: Throwable?) :
        RemoteException("Can't reach the set-top box. Check it is on and on the same Wi-Fi.", cause)

    class Timeout(what: String, cause: Throwable? = null) :
        RemoteException("The set-top box did not respond in time ($what).", cause)

    /** TLS handshake / connection refused by the box for our certificate: pairing is gone. */
    class NotAuthorized(cause: Throwable?) :
        RemoteException("The set-top box refused this phone. Pair again.", cause)

    /** Pinned key changed: box was reset, replaced, or something else is answering at that IP. */
    class ServerIdentityChanged(cause: Throwable?) :
        RemoteException("The set-top box's identity changed (reset or a different device). Pair again to trust it.", cause)

    class WrongCode : RemoteException("That code doesn't match the one on the TV. Check it and try again.")

    class PairingRejected(status: Int) :
        RemoteException(
            when (status) {
                Polo.STATUS_BAD_SECRET -> "The set-top box rejected the code. Start pairing again."
                Polo.STATUS_BAD_CONFIGURATION -> "The set-top box rejected the pairing settings."
                else -> "The set-top box ended pairing (status $status)."
            },
        )

    class ProtocolError(message: String, cause: Throwable? = null) : RemoteException(message, cause)

    class ConnectionLost(cause: Throwable?) :
        RemoteException("Connection to the set-top box was lost.", cause)

    class NotLocalAddress(host: String) :
        RemoteException("$host is not a local network address. Solis Remote only talks to devices on your home network.")
}

internal fun Throwable.isConnectFailure(): Boolean =
    this is ConnectException || this is NoRouteToHostException || this is UnknownHostException ||
        this is PortUnreachableException

/** Maps a low-level failure while opening a connection to a [RemoteException]. */
internal fun classifyConnectFailure(e: Throwable, stage: String): RemoteException {
    var t: Throwable? = e
    while (t != null) {
        if (t is RemoteException) return t
        if (t is ServerKeyMismatchException) return RemoteException.ServerIdentityChanged(e)
        t = t.cause
    }
    return when {
        e.isConnectFailure() -> RemoteException.Unreachable(e)
        e is SocketTimeoutException -> RemoteException.Timeout(stage, e)
        e is SSLException || e is EOFException || e is SocketException -> RemoteException.NotAuthorized(e)
        e is ProtoException -> RemoteException.ProtocolError("Unexpected data from the set-top box.", e)
        else -> RemoteException.ProtocolError(e.message ?: e.javaClass.simpleName, e)
    }
}

/**
 * Runs blocking socket work on [Dispatchers.IO]. Cancelling the caller closes [resource],
 * which unblocks any read or write in progress.
 */
suspend fun <T> cancellableIo(resource: Closeable, block: () -> T): T = coroutineScope {
    val finished = AtomicBoolean(false)
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!finished.get()) closeQuietly(resource)
        }
    }
    try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: Throwable) {
        // A socket closed by cancellation surfaces as an IOException; report the cancellation.
        coroutineContext.ensureActive()
        throw e
    } finally {
        finished.set(true)
        watcher.cancel()
    }
}

internal fun closeQuietly(c: Closeable?) {
    try { c?.close() } catch (_: Exception) {}
}

internal fun Throwable.isCancellation() = this is CancellationException
