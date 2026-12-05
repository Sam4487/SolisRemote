package com.solis.remote.core

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** State machine tests with scripted links (no network). Single-threaded like the main thread. */
class ConnectionControllerTest {

    /** What each successive connect() attempt does. */
    private sealed interface Step {
        data object Succeed : Step
        data class Fail(val error: Exception) : Step
    }

    private class FakeLink(private val step: Step) : RemoteLink {
        override val state: StateFlow<RemoteState> = MutableStateFlow(RemoteState())
        val closedSignal = CompletableDeferred<Throwable?>()
        val keys = CopyOnWriteArrayList<Int>()
        override suspend fun connect() {
            delay(5)
            if (step is Step.Fail) throw step.error
        }
        override suspend fun awaitClosed() = closedSignal.await()
        override fun sendKey(code: Int, direction: KeyDirection) = keys.add(code)
        override fun sendText(text: String) = true
        override fun launchApp(link: String) = true
        override suspend fun startVoice() = 1
        override fun sendVoice(sessionId: Int, pcm16Mono8k: ByteArray) = true
        override fun endVoice(sessionId: Int) {}
        override fun close() { closedSignal.complete(null) }
        fun drop(cause: Throwable) { closedSignal.complete(cause) }
    }

    private class Harness(steps: List<Step>, scope: CoroutineScope, maxAttempts: Int = 3, var now: Long = 0) {
        private val queue = ArrayDeque(steps)
        val links = CopyOnWriteArrayList<FakeLink>()
        val history = CopyOnWriteArrayList<ConnectionState>()
        val controller = ConnectionController(
            scope,
            { _, _ -> FakeLink(queue.removeFirstOrNull() ?: Step.Succeed).also { links.add(it) } },
            ReconnectPolicy(maxAttempts = maxAttempts, baseDelayMs = 20, maxDelayMs = 40, jitterRatio = 0.0),
            backgroundGraceMs = 50,
            stableConnectionMs = 1_000,
            clock = { now },
        )
        val recorder: Job = scope.launch { controller.state.collect { history.add(it) } }
        val target = ConnectTarget("box", "192.168.1.5", 6466)
    }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        try {
            withTimeout(5_000) { scope.block() }
        } finally {
            scope.cancel()
        }
    }

    private suspend fun ConnectionController.await(predicate: (ConnectionState) -> Boolean) =
        withTimeout(3_000) { state.first(predicate) }

    @Test fun connectsOnFirstTry() = test {
        val h = Harness(listOf(Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        assertEquals(h.links.single(), h.controller.link.value)
    }

    @Test fun retriesAreBoundedThenFails() = test {
        val err = RemoteException.Unreachable(null)
        val h = Harness(List(10) { Step.Fail(err) }, this, maxAttempts = 3)
        h.controller.connect(h.target)
        val failed = h.controller.await { it is ConnectionState.Failed } as ConnectionState.Failed
        assertEquals(3, h.links.size) // never more than maxAttempts
        assertTrue(failed.reason.contains("reach"))
        assertTrue(h.history.any { it is ConnectionState.Reconnecting })
        delay(200)
        assertEquals("no attempts after giving up", 3, h.links.size)
    }

    @Test fun manualRetryAfterFailureGetsFreshBudget() = test {
        val err = RemoteException.Timeout("x")
        val h = Harness(listOf(Step.Fail(err), Step.Fail(err), Step.Succeed), this, maxAttempts = 2)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Failed }
        h.controller.retry()
        h.controller.await { it is ConnectionState.Connected }
    }

    @Test fun recoversAfterTransientFailure() = test {
        val h = Harness(listOf(Step.Fail(RemoteException.Timeout("x")), Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        assertEquals(2, h.links.size)
    }

    @Test fun twoRefusalsMeanRepairing() = test {
        val refused = RemoteException.NotAuthorized(null)
        val h = Harness(listOf(Step.Fail(refused), Step.Fail(refused), Step.Succeed), this, maxAttempts = 5)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.NeedsPairing }
        delay(150)
        assertEquals(2, h.links.size)
    }

    @Test fun changedIdentityStopsImmediately() = test {
        val h = Harness(listOf(Step.Fail(RemoteException.ServerIdentityChanged(null))), this, maxAttempts = 5)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.NeedsPairing }
        delay(100)
        assertEquals(1, h.links.size)
    }

    @Test fun droppedConnectionReconnects() = test {
        val h = Harness(listOf(Step.Succeed, Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        h.links[0].drop(RemoteException.ConnectionLost(null))
        h.controller.await { it is ConnectionState.Reconnecting }
        h.controller.await { it is ConnectionState.Connected }
        assertEquals(h.links[1], h.controller.link.value)
    }

    @Test fun flappingConnectionDoesNotLoopForever() = test {
        // Connects, then drops immediately, over and over: budget is NOT reset because the
        // connection never stays up for stableConnectionMs.
        val h = Harness(List(20) { Step.Succeed }, this, maxAttempts = 3)
        val dropper = launch {
            while (true) {
                h.controller.state.first { it is ConnectionState.Connected }
                h.controller.link.value?.let { (it as FakeLink).drop(RemoteException.ConnectionLost(null)) }
                delay(1)
            }
        }
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Failed }
        dropper.cancel()
        assertTrue(h.links.size <= 3)
    }

    @Test fun stableConnectionEarnsFreshBudget() = test {
        val h = Harness(List(10) { Step.Succeed }, this, maxAttempts = 2)
        h.controller.connect(h.target)
        repeat(4) {
            h.controller.await { it is ConnectionState.Connected }
            h.now += 5_000 // connection lived long enough
            (h.controller.link.value as FakeLink).drop(RemoteException.ConnectionLost(null))
            h.controller.await { it !is ConnectionState.Connected }
        }
        h.controller.await { it is ConnectionState.Connected }
        assertTrue(h.history.none { it is ConnectionState.Failed })
    }

    @Test fun networkLossWaitsAndReconnectsWhenWifiReturns() = test {
        val h = Harness(listOf(Step.Succeed, Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        h.controller.setNetworkAvailable(false)
        h.controller.await { it is ConnectionState.WaitingForNetwork }
        assertEquals(null, h.controller.link.value)
        delay(100)
        assertEquals("no attempts without Wi-Fi", 1, h.links.size)
        h.controller.setNetworkAvailable(true)
        h.controller.await { it is ConnectionState.Connected }
        assertEquals(2, h.links.size)
    }

    @Test fun wifiReturningRetriesAfterFailure() = test {
        val err = RemoteException.Unreachable(null)
        val h = Harness(listOf(Step.Fail(err), Step.Fail(err), Step.Succeed), this, maxAttempts = 2)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Failed }
        h.controller.setNetworkAvailable(false)
        h.controller.setNetworkAvailable(true)
        h.controller.await { it is ConnectionState.Connected }
    }

    @Test fun backgroundPausesAndForegroundResumes() = test {
        val h = Harness(listOf(Step.Succeed, Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        h.controller.setAppVisible(false)
        h.controller.await { it is ConnectionState.Paused }
        assertTrue(h.links[0].closedSignal.isCompleted)
        h.controller.setAppVisible(true)
        h.controller.await { it is ConnectionState.Connected }
        assertEquals(2, h.links.size)
    }

    @Test fun shortTripToBackgroundKeepsConnection() = test {
        val h = Harness(listOf(Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        h.controller.setAppVisible(false)
        delay(10)
        h.controller.setAppVisible(true)
        delay(100)
        assertTrue(h.controller.state.value is ConnectionState.Connected)
        assertEquals(1, h.links.size)
    }

    @Test fun disconnectIsGracefulAndFinal() = test {
        val h = Harness(listOf(Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        h.controller.disconnect()
        assertEquals(ConnectionState.Disconnected("box"), h.controller.state.value)
        assertTrue(h.links[0].closedSignal.isCompleted)
        delay(100)
        assertEquals(1, h.links.size)
    }

    @Test fun factoryFailureIsReportedNotThrown() = test {
        val controller = ConnectionController(this, { _, _ -> error("Unknown device") })
        controller.connect(ConnectTarget("gone", "192.168.1.9", 6466))
        val failed = controller.await { it is ConnectionState.Failed } as ConnectionState.Failed
        assertEquals("Unknown device", failed.reason)
    }

    @Test fun commandsReachActiveLink() = test {
        val h = Harness(listOf(Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        h.controller.link.value!!.sendKey(RemoteKey.HOME.code)
        assertEquals(listOf(3), h.links[0].keys)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun remoteStateFollowsLink() = test {
        val h = Harness(listOf(Step.Succeed), this)
        h.controller.connect(h.target)
        h.controller.await { it is ConnectionState.Connected }
        assertEquals(RemoteState(), withTimeout(1000) { h.controller.remoteState.first() })
    }
}
