package app.linkpoint.viewer

import android.content.BroadcastReceiver
import android.os.Build
import android.os.PowerManager
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.viewer.net.AndroidConnectivityObserver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class DozeExitRecoveryTest {

    @Test
    fun connectivityObserverRegistersDozeReceiverAndTriggersCallbackOnDeepAndLightDozeExit() {
        var deepIdle = false
        var lightIdle = false
        val registeredActions = CopyOnWriteArrayList<List<String>>()
        val unregisterCount = AtomicInteger(0)
        val dozeExitCount = AtomicInteger(0)

        val observer = AndroidConnectivityObserver(
            connectivityAccess = null,
            networkMonitor = BasicNetworkMonitor(initialOnline = true),
            registrar = null,
            dozeStateAccess = object : AndroidConnectivityObserver.DozeStateAccess {
                override fun isDeviceIdleMode(): Boolean = deepIdle
                override fun isDeviceLightIdleMode(): Boolean = lightIdle
            },
            dozeReceiverRegistrar = object : AndroidConnectivityObserver.DozeReceiverRegistrar {
                override fun register(receiver: BroadcastReceiver, actions: List<String>) {
                    registeredActions += actions
                }

                override fun unregister(receiver: BroadcastReceiver) {
                    unregisterCount.incrementAndGet()
                }
            },
            sdkIntProvider = { Build.VERSION_CODES.TIRAMISU },
        )
        observer.onDozeExit = { dozeExitCount.incrementAndGet() }

        observer.start()
        assertTrue(observer.isDozeReceiverRegistered)
        assertEquals(
            listOf(
                listOf(
                    PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED,
                    AndroidConnectivityObserver.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED,
                ),
            ),
            registeredActions,
        )

        // Entering deep or light Doze does NOT trigger recovery.
        deepIdle = true
        observer.onDozeBroadcast(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        lightIdle = true
        observer.onDozeBroadcast(AndroidConnectivityObserver.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED)
        assertEquals(0, dozeExitCount.get())

        // Exiting deep Doze triggers recovery.
        deepIdle = false
        observer.onDozeBroadcast(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        assertEquals(1, dozeExitCount.get())

        // Exiting light Doze on API 33+ triggers recovery.
        lightIdle = false
        observer.onDozeBroadcast(AndroidConnectivityObserver.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED)
        assertEquals(2, dozeExitCount.get())

        observer.stop()
        assertFalse(observer.isDozeReceiverRegistered)
        assertEquals(1, unregisterCount.get())
    }

    @Test
    fun connectivityObserverOmitsLightIdleActionBeforeApi33() {
        val registeredActions = CopyOnWriteArrayList<List<String>>()
        val dozeExitCount = AtomicInteger(0)
        val observer = AndroidConnectivityObserver(
            connectivityAccess = null,
            networkMonitor = BasicNetworkMonitor(initialOnline = true),
            registrar = null,
            dozeStateAccess = object : AndroidConnectivityObserver.DozeStateAccess {
                override fun isDeviceIdleMode(): Boolean = false
                override fun isDeviceLightIdleMode(): Boolean = false
            },
            dozeReceiverRegistrar = object : AndroidConnectivityObserver.DozeReceiverRegistrar {
                override fun register(receiver: BroadcastReceiver, actions: List<String>) {
                    registeredActions += actions
                }

                override fun unregister(receiver: BroadcastReceiver) = Unit
            },
            sdkIntProvider = { Build.VERSION_CODES.S },
        )
        observer.onDozeExit = { dozeExitCount.incrementAndGet() }

        observer.start()
        assertEquals(listOf(listOf(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)), registeredActions)

        // Light idle broadcast is ignored on API < 33.
        observer.onDozeBroadcast(AndroidConnectivityObserver.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED)
        assertEquals(0, dozeExitCount.get())

        observer.onDozeBroadcast(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        assertEquals(1, dozeExitCount.get())
        observer.stop()
    }

    @Test
    fun dozeExitCoordinatorWakesScheduledAutoReconnectAndRunsBoundedWakeLockCircuitProbe(): Unit = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val acquiredTimeouts = CopyOnWriteArrayList<Long>()
        var wakeHeld = false
        var wakeReleaseCalls = 0
        val wakeReleased = CompletableDeferred<Unit>()
        val fakeWakeLock = object : WakeLockHandle {
            override val isHeld: Boolean get() = wakeHeld
            override fun acquire(timeoutMs: Long) {
                wakeHeld = true
                acquiredTimeouts += timeoutMs
            }

            override fun release() {
                wakeHeld = false
                wakeReleaseCalls++
                wakeReleased.complete(Unit)
            }
        }
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWakeLock },
            clockMs = { 1_000L },
        )
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val autoReconnect = AutoReconnectController(
            scope = sc,
            networkMonitor = monitor,
            maxAttempts = 3,
            baseDelayMs = 60_000L,
            maxDelayMs = 60_000L,
        )

        var connectionState = ConnectionState.CONNECTED
        val probeStarted = CompletableDeferred<Boolean>()
        val probeRelease = CompletableDeferred<Unit>()
        val probeFinished = CompletableDeferred<Unit>()
        val probeCalls = AtomicInteger(0)

        val coordinator = DozeExitRecoveryCoordinator(
            scope = sc,
            connectionStateProvider = { connectionState },
            wakeAutoReconnect = { autoReconnect.wakeScheduledBackoff() },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            probeSession = {
                probeCalls.incrementAndGet()
                probeStarted.complete(locks.isWakeLockHeld)
                probeRelease.await()
                probeFinished.complete(Unit)
            },
        )

        try {
            // 1. While CONNECTED: Doze exit acquires a bounded wake lock, runs circuit probe, and releases it.
            coordinator.onDozeExited()
            val heldDuringProbe = withTimeout(1_000L) { probeStarted.await() }
            assertTrue("Expected bounded wake lock to be held during Doze-exit circuit probe", heldDuringProbe)
            assertEquals(listOf(DOZE_EXIT_WAKE_LOCK_TIMEOUT_MS), acquiredTimeouts)
            assertTrue(DOZE_EXIT_WAKE_LOCK_TIMEOUT_MS <= PowerAndWifiLockManager.MAX_WAKE_LOCK_TIMEOUT_MS)

            probeRelease.complete(Unit)
            withTimeout(1_000L) { probeFinished.await() }
            // Wake on the release itself, not by polling isWakeLockHeld.
            withTimeout(1_000L) { wakeReleased.await() }
            assertFalse(locks.isWakeLockHeld)
            assertEquals(1, wakeReleaseCalls)
            assertEquals(1, probeCalls.get())

            // 2. While DISCONNECTED with a 60s scheduled auto-reconnect: Doze exit wakes backoff immediately.
            connectionState = ConnectionState.DISCONNECTED
            val reconnectAttempted = CompletableDeferred<Int>()
            assertTrue(
                autoReconnect.start(
                    shouldContinue = { true },
                    attemptReconnect = { attempt ->
                        reconnectAttempted.complete(attempt)
                        ReconnectAttemptResult.CONNECTED
                    },
                ),
            )
            withTimeout(1_000L) {
                autoReconnect.state.first { it is AutoReconnectState.Scheduled }
            }

            coordinator.onDozeExited()
            assertEquals(1, withTimeout(1_000L) { reconnectAttempted.await() })
            assertEquals("Disconnected Doze exit should not run an extra circuit probe", 1, probeCalls.get())
        } finally {
            autoReconnect.cancel()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @Test
    fun dozeExitCoordinatorRunsHttpEvictProbeVoiceHandoverAndParcelAudioInOrderUnderWakeLockWhenOnline(): Unit = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val acquiredTimeouts = CopyOnWriteArrayList<Long>()
        var wakeHeld = false
        var wakeReleased = CompletableDeferred<Unit>()
        val fakeWakeLock = object : WakeLockHandle {
            override val isHeld: Boolean get() = wakeHeld
            override fun acquire(timeoutMs: Long) {
                wakeHeld = true
                acquiredTimeouts += timeoutMs
            }

            override fun release() {
                wakeHeld = false
                wakeReleased.complete(Unit)
            }
        }
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWakeLock },
            clockMs = { 1_000L },
        )

        var connectionState = ConnectionState.CONNECTED
        val events = CopyOnWriteArrayList<String>()
        val heldStates = CopyOnWriteArrayList<Boolean>()

        val coordinator = DozeExitRecoveryCoordinator(
            scope = sc,
            connectionStateProvider = { connectionState },
            wakeAutoReconnect = {},
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            probeSession = {
                events += "probe"
                heldStates += locks.isWakeLockHeld
            },
            isOnlineProvider = { true },
            onEvictHttpConnections = {
                events += "evict"
                heldStates += locks.isWakeLockHeld
            },
            onVoiceHandover = {
                events += "voice"
                heldStates += locks.isWakeLockHeld
            },
            onParcelAudioReconnect = {
                events += "parcel_audio"
                heldStates += locks.isWakeLockHeld
            },
        )

        try {
            // 1. CONNECTED + online runs full recovery sequence under bounded wake lock.
            coordinator.onDozeExited()
            withTimeout(1_000L) { wakeReleased.await() }
            withTimeout(1_000L) {
                sc.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.join() }
            }
            assertEquals(listOf("evict", "probe", "voice", "parcel_audio"), events)
            assertEquals(listOf(true, true, true, true), heldStates)
            assertEquals(listOf(DOZE_EXIT_WAKE_LOCK_TIMEOUT_MS), acquiredTimeouts)
            assertFalse(locks.isWakeLockHeld)

            // 2. RECONNECTING + online also runs full recovery sequence under bounded wake lock.
            events.clear()
            heldStates.clear()
            wakeReleased = CompletableDeferred()
            connectionState = ConnectionState.RECONNECTING

            coordinator.onDozeExited()
            withTimeout(1_000L) { wakeReleased.await() }
            withTimeout(1_000L) {
                sc.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.join() }
            }
            assertEquals(listOf("evict", "probe", "voice", "parcel_audio"), events)
            assertEquals(listOf(true, true, true, true), heldStates)
            assertEquals(
                listOf(DOZE_EXIT_WAKE_LOCK_TIMEOUT_MS, DOZE_EXIT_WAKE_LOCK_TIMEOUT_MS),
                acquiredTimeouts,
            )
            assertFalse(locks.isWakeLockHeld)
        } finally {
            locks.releaseAll()
            sc.cancel()
        }
    }

    @Test
    fun dozeExitCoordinatorSkipsWakeLockAndProbeWhenDisconnectedOrOfflineAndCoalescesOverlappingExits(): Unit = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        var wakeHeld = false
        val wakeAcquireCalls = AtomicInteger(0)
        var wakeReleased = CompletableDeferred<Unit>()
        val fakeWakeLock = object : WakeLockHandle {
            override val isHeld: Boolean get() = wakeHeld
            override fun acquire(timeoutMs: Long) {
                wakeHeld = true
                val _ = wakeAcquireCalls.incrementAndGet()
            }

            override fun release() {
                wakeHeld = false
                val _ = wakeReleased.complete(Unit)
            }
        }
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWakeLock },
            clockMs = { 1_000L },
        )

        var connectionState = ConnectionState.DISCONNECTED
        var isOnline = true
        val events = CopyOnWriteArrayList<String>()
        val breadcrumbs = CopyOnWriteArrayList<ConnectionState>()
        val wakeAutoReconnectCalls = AtomicInteger(0)
        var probeStarted = CompletableDeferred<Unit>()
        var probeGate = CompletableDeferred<Unit>()

        val coordinator = DozeExitRecoveryCoordinator(
            scope = sc,
            connectionStateProvider = { connectionState },
            wakeAutoReconnect = { val _ = wakeAutoReconnectCalls.incrementAndGet() },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            probeSession = {
                events += "probe"
                val _ = probeStarted.complete(Unit)
                probeGate.await()
            },
            onDozeExitBreadcrumb = { breadcrumbs += it },
            isOnlineProvider = { isOnline },
            onEvictHttpConnections = { events += "evict" },
            onVoiceHandover = { events += "voice" },
            onParcelAudioReconnect = { events += "parcel_audio" },
        )

        try {
            // 1. DISCONNECTED: wakes auto-reconnect, records breadcrumb, skips wake lock, HTTP eviction, probe, voice, and parcel audio.
            coordinator.onDozeExited()
            assertEquals(1, wakeAutoReconnectCalls.get())
            assertEquals(listOf(ConnectionState.DISCONNECTED), breadcrumbs)
            assertEquals(0, wakeAcquireCalls.get())
            assertTrue(events.isEmpty())
            assertFalse(locks.isWakeLockHeld)

            // 2. CONNECTED + offline: wakes auto-reconnect and records breadcrumb, but skips wake lock, HTTP eviction, probe, voice, and parcel audio.
            connectionState = ConnectionState.CONNECTED
            isOnline = false
            coordinator.onDozeExited()
            assertEquals(2, wakeAutoReconnectCalls.get())
            assertEquals(listOf(ConnectionState.DISCONNECTED, ConnectionState.CONNECTED), breadcrumbs)
            assertEquals(0, wakeAcquireCalls.get())
            assertTrue(events.isEmpty())
            assertFalse(locks.isWakeLockHeld)

            // 2b. RECONNECTING + offline: also skips wake lock and probe so active offline waits are undisturbed.
            connectionState = ConnectionState.RECONNECTING
            coordinator.onDozeExited()
            assertEquals(3, wakeAutoReconnectCalls.get())
            assertEquals(
                listOf(ConnectionState.DISCONNECTED, ConnectionState.CONNECTED, ConnectionState.RECONNECTING),
                breadcrumbs,
            )
            assertEquals(0, wakeAcquireCalls.get())
            assertTrue(events.isEmpty())
            assertFalse(locks.isWakeLockHeld)

            // 3. Overlapping online Doze exit events while active are coalesced into a single recovery run.
            connectionState = ConnectionState.CONNECTED
            isOnline = true
            probeStarted = CompletableDeferred()
            probeGate = CompletableDeferred()
            wakeReleased = CompletableDeferred()

            coordinator.onDozeExited()
            withTimeout(1_000L) { probeStarted.await() }
            // Second overlapping Doze exit wakes auto-reconnect but does not launch a concurrent probe/handover.
            coordinator.onDozeExited()
            val _ = probeGate.complete(Unit)
            withTimeout(1_000L) { wakeReleased.await() }
            withTimeout(1_000L) {
                sc.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.join() }
            }

            assertEquals(listOf("evict", "probe", "voice", "parcel_audio"), events)
            assertEquals(1, wakeAcquireCalls.get())
            assertEquals(5, wakeAutoReconnectCalls.get())
            assertFalse(locks.isWakeLockHeld)
        } finally {
            locks.releaseAll()
            sc.cancel()
        }
    }

    @Test
    fun offlineDozeExitDefersToNetworkHandoverCoordinatorWhenValidationCompletes(): Unit = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val monitor = BasicNetworkMonitor(initialOnline = false)
        val observer = AndroidConnectivityObserver(
            connectivityAccess = null,
            networkMonitor = monitor,
            registrar = null,
        )
        val dozeWakeAcquires = AtomicInteger(0)
        val wakeAutoReconnectCalls = AtomicInteger(0)
        val handoverEvents = CopyOnWriteArrayList<String>()
        val handoverComplete = CompletableDeferred<Unit>()

        val dozeCoordinator = DozeExitRecoveryCoordinator(
            scope = sc,
            connectionStateProvider = { ConnectionState.CONNECTED },
            wakeAutoReconnect = { val _ = wakeAutoReconnectCalls.incrementAndGet() },
            withWakeLock = { _, _, block ->
                val _ = dozeWakeAcquires.incrementAndGet()
                block()
            },
            probeSession = { handoverEvents += "doze_probe" },
            isOnlineProvider = { monitor.isOnline.value },
            onEvictHttpConnections = { handoverEvents += "doze_evict" },
            onVoiceHandover = { handoverEvents += "doze_voice" },
            onParcelAudioReconnect = { handoverEvents += "doze_parcel_audio" },
        )
        val handoverCoordinator = app.linkpoint.viewer.net.NetworkHandoverCoordinator(
            scope = sc,
            networkMonitor = monitor,
            debounceMs = 0L,
            connectionStateProvider = { ConnectionState.CONNECTED },
            withWakeLock = { _, block -> block() },
            onEvictHttpConnections = { handoverEvents += "handover_evict" },
            probeOrReconnect = { handoverEvents += "handover_probe" },
            rebindTransport = { handoverEvents += "handover_rebind" },
            onVoiceHandover = { handoverEvents += "handover_voice" },
            onParcelAudioReconnect = {
                handoverEvents += "handover_parcel_audio"
                val _ = handoverComplete.complete(Unit)
            },
        )
        handoverCoordinator.start()

        try {
            // Doze exits while Android has not yet validated connectivity.
            dozeCoordinator.onDozeExited()
            assertEquals(1, wakeAutoReconnectCalls.get())
            assertEquals(0, dozeWakeAcquires.get())
            assertTrue("Expected offline Doze exit to skip probing", handoverEvents.isEmpty())

            // Connectivity validates: observer transitions isOnline false -> true and increments networkGeneration.
            observer.onNetworkSnapshot(networkHandle = 77L, online = true)
            assertTrue(monitor.isOnline.value)
            assertEquals(1L, monitor.networkGeneration.value)

            withTimeout(1_000L) { handoverComplete.await() }
            assertEquals(
                listOf("handover_evict", "handover_probe", "handover_voice", "handover_parcel_audio"),
                handoverEvents,
            )
            assertEquals(0, dozeWakeAcquires.get())
        } finally {
            handoverCoordinator.stop()
            sc.cancel()
        }
    }

    @Test
    fun companionOnlyDozeExitEvictsHttpAndProbesCompanionsWithoutPrimaryVoiceOrParcelAudio() = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val primaryState = ConnectionState.DISCONNECTED
        val companionState = ConnectionState.CONNECTED
        val events = CopyOnWriteArrayList<String>()
        val probeCompleted = CompletableDeferred<Unit>()

        val coordinator = DozeExitRecoveryCoordinator(
            scope = sc,
            connectionStateProvider = {
                resolveEffectiveKeepaliveConnectionState(
                    primaryState = primaryState,
                    companionState = companionState,
                )
            },
            wakeAutoReconnect = { events += "wake_reconnect" },
            withWakeLock = { _, _, block ->
                events += "wake_lock_enter"
                try {
                    block()
                } finally {
                    events += "wake_lock_exit"
                    val _ = probeCompleted.complete(Unit)
                }
            },
            probeSession = {
                if (isPrimarySessionRecoveryEligible(primaryState)) {
                    events += "primary_probe"
                }
                events += "companion_probe"
            },
            isOnlineProvider = { true },
            onEvictHttpConnections = { events += "evict_http" },
            onVoiceHandover = {
                if (isPrimarySessionRecoveryEligible(primaryState)) {
                    events += "primary_voice"
                }
            },
            onParcelAudioReconnect = {
                if (isPrimarySessionRecoveryEligible(primaryState)) {
                    events += "primary_parcel_audio"
                }
            },
        )

        try {
            coordinator.onDozeExited()
            withTimeout(2_000L) { probeCompleted.await() }
            assertEquals(
                listOf("wake_reconnect", "wake_lock_enter", "evict_http", "companion_probe", "wake_lock_exit"),
                events,
            )
        } finally {
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun companionAutoReconnectDozeExitWakesScheduledCompanionController() = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val companionController = AutoReconnectController(
            scope = sc,
            networkMonitor = monitor,
            maxAttempts = 3,
            baseDelayMs = 30_000L,
            maxDelayMs = 30_000L,
        )
        val attemptStarted = CompletableDeferred<Unit>()
        val _ = companionController.start(
            shouldContinue = { true },
            attemptReconnect = {
                val _ = attemptStarted.complete(Unit)
                ReconnectAttemptResult.CONNECTED
            },
        )
        runCurrent()
        assertTrue(companionController.state.value is AutoReconnectState.Scheduled)

        val coordinator = DozeExitRecoveryCoordinator(
            scope = sc,
            connectionStateProvider = { ConnectionState.DISCONNECTED },
            wakeAutoReconnect = { companionController.wakeScheduledBackoff() },
            withWakeLock = { _, _, block -> block() },
            probeSession = {},
            isOnlineProvider = { true },
        )

        try {
            coordinator.onDozeExited()
            runCurrent()
            assertTrue("Doze exit must wake scheduled companion auto-reconnect immediately", attemptStarted.isCompleted)
        } finally {
            companionController.cancel()
            sc.cancel()
        }
    }

    @Test
    fun dozeExitCoordinatorFlushesPendingDigestsUnderBoundedWakeLockWhenOnlineAndSkipsWhenOffline(): Unit = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        var wakeHeld = false
        val wakeAcquireCalls = AtomicInteger(0)
        var wakeReleased = CompletableDeferred<Unit>()
        val fakeWakeLock = object : WakeLockHandle {
            override val isHeld: Boolean get() = wakeHeld
            override fun acquire(timeoutMs: Long) {
                wakeHeld = true
                val _ = wakeAcquireCalls.incrementAndGet()
            }

            override fun release() {
                wakeHeld = false
                val _ = wakeReleased.complete(Unit)
            }
        }
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWakeLock },
            clockMs = { 1_000L },
        )

        var isOnline = true
        var failDigestFlush = false
        val events = CopyOnWriteArrayList<String>()
        val digestHeldStates = CopyOnWriteArrayList<Boolean>()

        val coordinator = DozeExitRecoveryCoordinator(
            scope = sc,
            connectionStateProvider = { ConnectionState.CONNECTED },
            wakeAutoReconnect = {},
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            probeSession = { events += "probe" },
            isOnlineProvider = { isOnline },
            onEvictHttpConnections = { events += "evict" },
            onVoiceHandover = { events += "voice" },
            onParcelAudioReconnect = { events += "parcel_audio" },
            onFlushPendingDigests = {
                events += "flush_digests"
                digestHeldStates += locks.isWakeLockHeld
                if (failDigestFlush) {
                    throw IllegalStateException("Simulated digest IPC failure")
                }
            },
        )

        try {
            // 1. Online + CONNECTED: invokes onFlushPendingDigests inside the bounded wake lock.
            coordinator.onDozeExited()
            withTimeout(1_000L) { wakeReleased.await() }
            withTimeout(1_000L) {
                sc.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.join() }
            }
            assertEquals(listOf("evict", "probe", "voice", "parcel_audio", "flush_digests"), events)
            assertEquals(listOf(true), digestHeldStates)
            assertEquals(1, wakeAcquireCalls.get())
            assertFalse(locks.isWakeLockHeld)

            // 2. Non-cancellation exception in onFlushPendingDigests is isolated and still releases wake lock.
            events.clear()
            digestHeldStates.clear()
            failDigestFlush = true
            wakeReleased = CompletableDeferred()
            coordinator.onDozeExited()
            withTimeout(1_000L) { wakeReleased.await() }
            withTimeout(1_000L) {
                sc.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.join() }
            }
            assertEquals(listOf("evict", "probe", "voice", "parcel_audio", "flush_digests"), events)
            assertEquals(listOf(true), digestHeldStates)
            assertEquals(2, wakeAcquireCalls.get())
            assertFalse(locks.isWakeLockHeld)

            // 3. Offline + CONNECTED: skips wake lock and does not invoke onFlushPendingDigests.
            events.clear()
            digestHeldStates.clear()
            failDigestFlush = false
            isOnline = false
            coordinator.onDozeExited()
            assertTrue(events.isEmpty())
            assertTrue(digestHeldStates.isEmpty())
            assertEquals(2, wakeAcquireCalls.get())
            assertFalse(locks.isWakeLockHeld)
        } finally {
            locks.releaseAll()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun disconnectedDozeExitAndHandoverRecoverTransientAudioAndSkipPermanentOrPausedStreams(): Unit = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val monitor = BasicNetworkMonitor(initialOnline = true)
        var wakeHeld = false
        val wakeAcquireCalls = AtomicInteger(0)
        var wakeReleased = CompletableDeferred<Unit>()
        val fakeWakeLock = object : WakeLockHandle {
            override val isHeld: Boolean get() = wakeHeld
            override fun acquire(timeoutMs: Long) {
                wakeHeld = true
                val _ = wakeAcquireCalls.incrementAndGet()
            }

            override fun release() {
                wakeHeld = false
                val _ = wakeReleased.complete(Unit)
            }
        }
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWakeLock },
            clockMs = { 1_000L },
        )

        var recoverableStream = false
        val events = CopyOnWriteArrayList<String>()

        val dozeCoordinator = DozeExitRecoveryCoordinator(
            scope = sc,
            connectionStateProvider = { ConnectionState.DISCONNECTED },
            wakeAutoReconnect = {},
            withWakeLock = { reason, timeoutMs, block ->
                events += "doze_wake:$reason"
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            probeSession = { events += "doze_probe" },
            isOnlineProvider = { monitor.isOnline.value },
            isOfflineAudioActiveProvider = { recoverableStream },
            onEvictHttpConnections = { events += "doze_evict" },
            onVoiceHandover = { events += "doze_voice" },
            onParcelAudioReconnect = {
                if (recoverableStream) {
                    events += "doze_parcel_audio"
                }
            },
        )
        val handoverCoordinator = app.linkpoint.viewer.net.NetworkHandoverCoordinator(
            scope = sc,
            networkMonitor = monitor,
            debounceMs = 0L,
            connectionStateProvider = { ConnectionState.DISCONNECTED },
            isOfflineAudioActiveProvider = { recoverableStream },
            withWakeLock = { reason, block ->
                events += "handover_wake:$reason"
                locks.withWakeLock(reason) {
                    block()
                }
            },
            onEvictHttpConnections = { events += "handover_evict" },
            probeOrReconnect = { events += "handover_probe" },
            rebindTransport = { events += "handover_rebind" },
            onVoiceHandover = { events += "handover_voice" },
            onParcelAudioReconnect = {
                if (recoverableStream) {
                    events += "handover_parcel_audio"
                }
            },
        )
        handoverCoordinator.start()

        try {
            // 1. Permanent error / paused / idle while DISCONNECTED: neither coordinator acquires wake locks or reconnects.
            dozeCoordinator.onDozeExited()
            monitor.notifyNetworkHandover()
            runCurrent()
            assertTrue("Expected zero recovery events when no stream is recoverable", events.isEmpty())
            assertEquals(0, wakeAcquireCalls.get())

            // 2. Transient StreamStatus.ERROR (recoverable): Doze exit evicts HTTP connections and reconnects audio.
            recoverableStream = true
            dozeCoordinator.onDozeExited()
            withTimeout(1_000L) { wakeReleased.await() }
            runCurrent()
            assertEquals(
                listOf("doze_wake:$DOZE_EXIT_WAKE_LOCK_REASON", "doze_evict", "doze_parcel_audio"),
                events,
            )
            assertEquals(1, wakeAcquireCalls.get())
            assertFalse(locks.isWakeLockHeld)

            // 3. Transient StreamStatus.ERROR (recoverable): Network handover evicts HTTP connections and reconnects audio.
            events.clear()
            wakeReleased = CompletableDeferred()
            monitor.notifyNetworkHandover()
            withTimeout(1_000L) { wakeReleased.await() }
            runCurrent()
            assertEquals(
                listOf("handover_wake:network_handover_audio", "handover_evict", "handover_parcel_audio"),
                events,
            )
            assertEquals(2, wakeAcquireCalls.get())
            assertFalse(locks.isWakeLockHeld)
        } finally {
            handoverCoordinator.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }
}
