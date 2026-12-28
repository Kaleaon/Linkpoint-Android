package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyTransportRebindCoordinatorTest {

    @Test
    fun socks5EnableDisableAndEndpointChangeTriggerPrimaryAndCompanionRebind() = runTest(UnconfinedTestDispatcher()) {
        var current = ProxyConfig.DISABLED
        var primaryRebinds = 0
        var companionRebinds = 0
        val coordinator = ProxyTransportRebindCoordinator(
            scope = backgroundScope,
            commitProxyConfig = { next ->
                val prev = current
                current = next
                prev to next
            },
            primaryConnectionState = { ConnectionState.CONNECTED },
            rebindPrimaryTransport = {
                primaryRebinds++
                true
            },
            hasActiveCompanionTransports = { true },
            rebindCompanionTransports = {
                companionRebinds++
                true
            },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val socksA = ProxyConfig(
            socks5Enabled = true,
            socks5Host = "127.0.0.1",
            socks5Port = 1080,
        )
        val enableResult = coordinator.applyProxyConfig(socksA)
        assertTrue(enableResult.transportRebindAttempted)
        assertTrue(enableResult.transportRebindSucceeded)
        assertEquals(1, primaryRebinds)
        assertEquals(1, companionRebinds)

        // Endpoint change triggers another rebind.
        val socksB = socksA.copy(socks5Port = 1081)
        val changeResult = coordinator.applyProxyConfig(socksB)
        assertTrue(changeResult.transportRebindAttempted)
        assertTrue(changeResult.transportRebindSucceeded)
        assertEquals(2, primaryRebinds)
        assertEquals(2, companionRebinds)

        // Disabling SOCKS5 triggers rebind back to direct transport.
        val disableResult = coordinator.applyProxyConfig(ProxyConfig.DISABLED)
        assertTrue(disableResult.transportRebindAttempted)
        assertTrue(disableResult.transportRebindSucceeded)
        assertEquals(3, primaryRebinds)
        assertEquals(3, companionRebinds)
    }

    @Test
    fun unchangedSocks5OrHttpOnlyEditDoesNotRebindTransports() = runTest(UnconfinedTestDispatcher()) {
        var current = ProxyConfig(
            socks5Enabled = true,
            socks5Host = "127.0.0.1",
            socks5Port = 1080,
        )
        var primaryRebinds = 0
        var companionRebinds = 0
        val coordinator = ProxyTransportRebindCoordinator(
            scope = backgroundScope,
            commitProxyConfig = { next ->
                val prev = current
                current = next
                prev to next
            },
            primaryConnectionState = { ConnectionState.CONNECTED },
            rebindPrimaryTransport = {
                primaryRebinds++
                true
            },
            hasActiveCompanionTransports = { true },
            rebindCompanionTransports = {
                companionRebinds++
                true
            },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val httpOnlyEdit = current.copy(
            httpEnabled = true,
            httpHost = "proxy.example.com",
            httpPort = 8080,
            otherHttpMode = OtherHttpProxyMode.USE_HTTP_PROXY,
        )
        val result = coordinator.applyProxyConfig(httpOnlyEdit)
        assertFalse(result.transportRebindAttempted)
        assertTrue(result.transportRebindSucceeded)
        assertEquals(0, primaryRebinds)
        assertEquals(0, companionRebinds)

        val _ = coordinator.updateProxyConfig(httpOnlyEdit)
        assertEquals(0, primaryRebinds)
        assertEquals(0, companionRebinds)
    }

    @Test
    fun disconnectedSessionsReportSuccessWithoutAttemptingRebind() = runTest(UnconfinedTestDispatcher()) {
        var current = ProxyConfig.DISABLED
        var primaryRebinds = 0
        var companionRebinds = 0
        val coordinator = ProxyTransportRebindCoordinator(
            scope = backgroundScope,
            commitProxyConfig = { next ->
                val prev = current
                current = next
                prev to next
            },
            primaryConnectionState = { ConnectionState.DISCONNECTED },
            rebindPrimaryTransport = {
                primaryRebinds++
                false
            },
            hasActiveCompanionTransports = { false },
            rebindCompanionTransports = {
                companionRebinds++
                false
            },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val socksA = ProxyConfig(socks5Enabled = true, socks5Host = "127.0.0.1", socks5Port = 1080)
        val result = coordinator.applyProxyConfig(socksA)
        assertEquals(socksA, result.savedConfig)
        assertFalse(result.transportRebindAttempted)
        assertTrue(result.transportRebindSucceeded)
        assertEquals(0, primaryRebinds)
        assertEquals(0, companionRebinds)
    }

    @Test
    fun unreachableSocks5PrimaryOrCompanionFailureReportsRebindFailure() = runTest(UnconfinedTestDispatcher()) {
        var current = ProxyConfig.DISABLED
        var primaryResult = false
        var companionResult = true
        val coordinator = ProxyTransportRebindCoordinator(
            scope = backgroundScope,
            commitProxyConfig = { next ->
                val prev = current
                current = next
                prev to next
            },
            primaryConnectionState = { ConnectionState.CONNECTED },
            rebindPrimaryTransport = { primaryResult },
            hasActiveCompanionTransports = { true },
            rebindCompanionTransports = { companionResult },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val first = coordinator.applyProxyConfig(
            ProxyConfig(socks5Enabled = true, socks5Host = "127.0.0.1", socks5Port = 1080),
        )
        assertTrue(first.transportRebindAttempted)
        assertFalse(first.transportRebindSucceeded)

        primaryResult = true
        companionResult = false
        val second = coordinator.applyProxyConfig(
            ProxyConfig(socks5Enabled = true, socks5Host = "127.0.0.1", socks5Port = 1081),
        )
        assertTrue(second.transportRebindAttempted)
        assertFalse(second.transportRebindSucceeded)
    }

    @Test
    fun rapidRepeatedSocks5UpdatesCancelAndCoalescePriorInFlightRebind() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var current = ProxyConfig.DISABLED
        val firstRebindStarted = CompletableDeferred<Unit>()
        val firstRebindCancelled = CompletableDeferred<Unit>()
        val completedRebinds = AtomicInteger(0)
        val startedRebinds = AtomicInteger(0)

        val coordinator = ProxyTransportRebindCoordinator(
            scope = backgroundScope,
            commitProxyConfig = { next ->
                val prev = current
                current = next
                prev to next
            },
            primaryConnectionState = { ConnectionState.CONNECTED },
            rebindPrimaryTransport = {
                val attempt = startedRebinds.incrementAndGet()
                if (attempt == 1) {
                    val _ = firstRebindStarted.complete(Unit)
                    try {
                        kotlinx.coroutines.awaitCancellation()
                    } finally {
                        val _ = firstRebindCancelled.complete(Unit)
                    }
                }
                val _ = completedRebinds.incrementAndGet()
                true
            },
            hasActiveCompanionTransports = { false },
            rebindCompanionTransports = { true },
            ioDispatcher = dispatcher,
        )

        val _ = coordinator.updateProxyConfig(
            ProxyConfig(socks5Enabled = true, socks5Host = "127.0.0.1", socks5Port = 1080),
        )
        val waiter = launch { firstRebindStarted.await() }
        advanceUntilIdle()
        waiter.join()

        // Second rapid update must cancel the first in-flight rebind and run the newer one.
        val second = coordinator.applyProxyConfig(
            ProxyConfig(socks5Enabled = true, socks5Host = "127.0.0.1", socks5Port = 1081),
        )
        assertTrue(firstRebindCancelled.isCompleted)
        assertTrue(second.transportRebindAttempted)
        assertTrue(second.transportRebindSucceeded)
        assertEquals(2, startedRebinds.get())
        assertEquals(1, completedRebinds.get())
    }
}
