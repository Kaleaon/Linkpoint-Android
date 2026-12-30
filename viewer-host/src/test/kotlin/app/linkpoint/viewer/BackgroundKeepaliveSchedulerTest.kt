package app.linkpoint.viewer

import android.os.Build
import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.ReconnectAttemptResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class BackgroundKeepaliveSchedulerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeAlarmBackend(
        var exactPermissionGranted: Boolean = true,
        var throwSecurityExceptionOnExact: Boolean = false,
    ) : BackgroundKeepaliveAlarmBackend {
        val exactSchedules = CopyOnWriteArrayList<Long>()
        val inexactSchedules = CopyOnWriteArrayList<Long>()
        val cancelCalls = AtomicInteger(0)

        override fun canScheduleExactAlarms(sdkInt: Int): Boolean = sdkInt < Build.VERSION_CODES.S || exactPermissionGranted

        override fun setExactAndAllowWhileIdle(triggerAtElapsedMs: Long) {
            if (throwSecurityExceptionOnExact) {
                throw SecurityException("exact alarm revoked")
            }
            exactSchedules += triggerAtElapsedMs
        }

        override fun setAndAllowWhileIdle(triggerAtElapsedMs: Long) {
            inexactSchedules += triggerAtElapsedMs
        }

        override fun cancel() {
            val _ = cancelCalls.incrementAndGet()
        }
    }

    private class FakeNetworkMonitor(online: Boolean = true) : NetworkMonitor {
        private val _isOnline = MutableStateFlow(online)
        override val isOnline: StateFlow<Boolean> = _isOnline
        private val _isMetered = MutableStateFlow(false)
        override val isMetered: StateFlow<Boolean> = _isMetered
        private val _networkGeneration = MutableStateFlow(0L)
        override val networkGeneration: StateFlow<Long> = _networkGeneration
        override fun setOnlineStatus(online: Boolean) {
            _isOnline.value = online
        }
    }

    private class TrackingWakeLock {
        val acquiredTimeouts = CopyOnWriteArrayList<Long>()
        val releaseCount = AtomicInteger(0)

        @Volatile var held: Boolean = false
            private set

        val handle: WakeLockHandle = object : WakeLockHandle {
            override val isHeld: Boolean get() = held
            override fun acquire(timeoutMs: Long) {
                held = true
                acquiredTimeouts += timeoutMs
            }

            override fun release() {
                held = false
                val _ = releaseCount.incrementAndGet()
            }
        }
    }

    @Test
    fun armsOnBackgroundPausedOnlineSessionsAndCancelsOnForegroundOfflineOrDisconnect() {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var state = ConnectionState.DISCONNECTED
        var paused = false
        var online = true
        var inForeground = true

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { state },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { online },
            isInForegroundProvider = { inForeground },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // Disconnected or foreground-active sessions must not arm.
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertTrue(backend.exactSchedules.isEmpty())

            state = ConnectionState.CONNECTED
            paused = false
            inForeground = true
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertTrue(backend.exactSchedules.isEmpty())

            // Background-paused + online + CONNECTED arms one-shot at elapsedRealtime + 25,000ms.
            inForeground = false
            paused = true
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(
                listOf(100_000L + BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS),
                backend.exactSchedules,
            )

            // Redundant sync while already armed does not double-schedule.
            scheduler.sync()
            assertEquals(1, backend.exactSchedules.size)

            // Foreground resume cancels immediately.
            val cancelsBeforeResume = backend.cancelCalls.get()
            inForeground = true
            paused = false
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeResume + 1, backend.cancelCalls.get())

            // Re-arming on pause, then going offline cancels immediately.
            elapsed.set(200_000L)
            inForeground = false
            paused = true
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(225_000L, backend.exactSchedules.last())

            val cancelsBeforeOffline = backend.cancelCalls.get()
            online = false
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeOffline + 1, backend.cancelCalls.get())

            // RECONNECTING + paused + online arms; LOGGING_OUT and DISCONNECTED cancel immediately.
            elapsed.set(300_000L)
            online = true
            state = ConnectionState.RECONNECTING
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(325_000L, backend.exactSchedules.last())

            val cancelsBeforeLogout = backend.cancelCalls.get()
            state = ConnectionState.LOGGING_OUT
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeLogout + 1, backend.cancelCalls.get())

            state = ConnectionState.CONNECTED
            scheduler.sync()
            assertTrue(scheduler.isArmed)

            val cancelsBeforeDisconnect = backend.cancelCalls.get()
            state = ConnectionState.DISCONNECTED
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeDisconnect + 1, backend.cancelCalls.get())
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @Test
    fun usesExactAlarmWhenPermittedAndFallsBackToInexactOnDenialOrSecurityException() {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(10_000L)
        var sdkInt = Build.VERSION_CODES.Q

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { sdkInt },
        )

        try {
            // API 29 (Q): uses setExactAndAllowWhileIdle even if exactPermissionGranted is false.
            backend.exactPermissionGranted = false
            scheduler.sync()
            assertEquals(listOf(35_000L), backend.exactSchedules)
            assertTrue(backend.inexactSchedules.isEmpty())

            // API 30 (R): uses setExactAndAllowWhileIdle.
            scheduler.cancel()
            sdkInt = Build.VERSION_CODES.R
            elapsed.set(20_000L)
            scheduler.sync()
            assertEquals(listOf(35_000L, 45_000L), backend.exactSchedules)
            assertTrue(backend.inexactSchedules.isEmpty())

            // API 31+ (S) with permission granted: uses setExactAndAllowWhileIdle.
            scheduler.cancel()
            sdkInt = Build.VERSION_CODES.S
            backend.exactPermissionGranted = true
            elapsed.set(30_000L)
            scheduler.sync()
            assertEquals(listOf(35_000L, 45_000L, 55_000L), backend.exactSchedules)
            assertTrue(backend.inexactSchedules.isEmpty())

            // API 31+ (S) with permission denied: falls back cleanly to setAndAllowWhileIdle.
            scheduler.cancel()
            backend.exactPermissionGranted = false
            elapsed.set(40_000L)
            scheduler.sync()
            assertEquals(3, backend.exactSchedules.size)
            assertEquals(listOf(65_000L), backend.inexactSchedules)

            // API 31+ (S) with concurrent SecurityException: catches and falls back to setAndAllowWhileIdle.
            scheduler.cancel()
            backend.exactPermissionGranted = true
            backend.throwSecurityExceptionOnExact = true
            elapsed.set(50_000L)
            scheduler.sync()
            assertEquals(3, backend.exactSchedules.size)
            assertEquals(listOf(65_000L, 75_000L), backend.inexactSchedules)
            assertTrue(scheduler.isArmed)
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun alarmTickSuspendsWakeLockAndCompletionUntilAsyncHeartbeatAndReconnectFinish() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(50_000L)
        val wakeLock = TrackingWakeLock()
        val acquiredReasonsDuringHeartbeat = CopyOnWriteArrayList<Set<String>>()
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { wakeLock.handle },
            clockMs = elapsed::get,
        )

        val heartbeatStarted = CompletableDeferred<Unit>()
        val heartbeatGate = CompletableDeferred<Unit>()
        val reconnectGate = CompletableDeferred<Unit>()
        val firstCompleteCount = AtomicInteger(0)
        val overlappingCompleteCount = AtomicInteger(0)
        val heartbeatCount = AtomicInteger(0)
        val wakeAutoReconnectCount = AtomicInteger(0)

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            onHeartbeat = {
                val _ = heartbeatCount.incrementAndGet()
                acquiredReasonsDuringHeartbeat += locks.activeWakeLockReasons
                val _ = heartbeatStarted.complete(Unit)
                heartbeatGate.await()
            },
            wakeAutoReconnect = {
                val _ = wakeAutoReconnectCount.incrementAndGet()
                reconnectGate.await()
            },
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            scheduler.onAlarmTriggered(onComplete = { val _ = firstCompleteCount.incrementAndGet() })
            runCurrent()
            assertTrue(heartbeatStarted.isCompleted)

            // Wake lock must remain held and PendingResult must NOT finish while suspending callbacks are in flight.
            assertTrue(locks.isWakeLockHeld)
            assertEquals(0, firstCompleteCount.get())
            assertEquals(listOf(setOf(BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON)), acquiredReasonsDuringHeartbeat)
            assertEquals(listOf(PowerAndWifiLockManager.MIN_WAKE_LOCK_TIMEOUT_MS), wakeLock.acquiredTimeouts)

            // An overlapping alarm trigger while a heartbeat is in flight must be coalesced immediately.
            scheduler.onAlarmTriggered(onComplete = { val _ = overlappingCompleteCount.incrementAndGet() })
            assertEquals(1, overlappingCompleteCount.get())
            assertEquals(1, heartbeatCount.get())

            // Completing only onHeartbeat must still keep the wake lock held until wakeAutoReconnect completes.
            val _ = heartbeatGate.complete(Unit)
            runCurrent()
            assertTrue(locks.isWakeLockHeld)
            assertEquals(0, firstCompleteCount.get())

            // Completing wakeAutoReconnect releases the wake lock, re-arms next alarm, and invokes onComplete once.
            elapsed.set(75_000L)
            val _ = reconnectGate.complete(Unit)
            runCurrent()

            assertFalse(locks.isWakeLockHeld)
            assertEquals(1, wakeLock.releaseCount.get())
            assertEquals(1, firstCompleteCount.get())
            assertEquals(1, heartbeatCount.get())
            assertEquals(1, wakeAutoReconnectCount.get())
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(100_000L), backend.exactSchedules)
        } finally {
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun alarmTickCapsStalledWorkAtInnerTimeoutReleasesWakeLockAndFinishesOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(10_000L)
        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { wakeLock.handle },
            clockMs = elapsed::get,
        )
        val completeCount = AtomicInteger(0)

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            onHeartbeat = { awaitCancellation() },
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            workTimeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
        )

        try {
            assertTrue(
                "Inner timeout must be strictly shorter than wake lock timeout",
                BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS < BACKGROUND_KEEPALIVE_WAKE_LOCK_TIMEOUT_MS,
            )
            scheduler.onAlarmTriggered(onComplete = { val _ = completeCount.incrementAndGet() })
            runCurrent()
            assertTrue(locks.isWakeLockHeld)
            assertEquals(0, completeCount.get())

            advanceTimeBy(BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS - 1L)
            runCurrent()
            assertTrue(locks.isWakeLockHeld)
            assertEquals(0, completeCount.get())

            // Crossing the inner timeout must release the wake lock, re-arm, and invoke onComplete exactly once.
            advanceTimeBy(1L)
            runCurrent()
            assertFalse(locks.isWakeLockHeld)
            assertEquals(1, wakeLock.releaseCount.get())
            assertEquals(1, completeCount.get())
            assertTrue(scheduler.isArmed)
        } finally {
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun alarmTickHoldsWakeLockUntilAutoReconnectLeavesScheduledForWakeLockHandoff() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(20_000L)
        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { wakeLock.handle },
            clockMs = elapsed::get,
        )
        val net = FakeNetworkMonitor(online = true)
        val controller = AutoReconnectController(
            scope = sc,
            networkMonitor = net,
            maxAttempts = 3,
            baseDelayMs = 30_000L,
            maxDelayMs = 30_000L,
            monotonicClock = elapsed::get,
        )
        val attemptGate = CompletableDeferred<Unit>()
        val reconnectWakeLockAcquiredWhileBackgroundHeld = AtomicBoolean(false)
        val completeCount = AtomicInteger(0)

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.RECONNECTING },
            isAgentPausedProvider = { true },
            isOnlineProvider = { net.isOnline.value },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            onHeartbeat = {},
            wakeAutoReconnect = {
                val _ = controller.wakeScheduledBackoffAndAwait(timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS)
            },
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            val started = controller.start(
                shouldContinue = { true },
                onAttemptStarting = { _, _ ->
                    // Simulate syncReconnectWakeLockForState acquiring session_reconnecting as reconnect begins.
                    val _ = syncReconnectWakeLockForState(
                        state = ConnectionState.RECONNECTING,
                        isOnline = true,
                        currentlyHeld = locks.isWakeLockReasonHeld(SESSION_RECONNECTING_WAKE_LOCK_REASON),
                        locks = locks,
                    )
                    reconnectWakeLockAcquiredWhileBackgroundHeld.set(
                        locks.isWakeLockReasonHeld(BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON) &&
                            locks.isWakeLockReasonHeld(SESSION_RECONNECTING_WAKE_LOCK_REASON),
                    )
                },
                attemptReconnect = {
                    attemptGate.await()
                    ReconnectAttemptResult.CONNECTED
                },
            )
            assertTrue(started)
            runCurrent()
            assertTrue(controller.state.value is AutoReconnectState.Scheduled)

            elapsed.addAndGet(30_000L)
            scheduler.onAlarmTriggered(onComplete = { val _ = completeCount.incrementAndGet() })
            runCurrent()

            assertTrue(
                "Expected session_reconnecting to be acquired before background_keepalive released",
                reconnectWakeLockAcquiredWhileBackgroundHeld.get(),
            )
            assertFalse(
                "background_keepalive reason must release after handoff",
                locks.isWakeLockReasonHeld(BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON),
            )
            assertTrue(
                "session_reconnecting reason must keep wake lock held",
                locks.isWakeLockReasonHeld(SESSION_RECONNECTING_WAKE_LOCK_REASON),
            )
            assertTrue(locks.isWakeLockHeld)
            assertEquals(1, completeCount.get())

            val _ = attemptGate.complete(Unit)
            runCurrent()
        } finally {
            controller.cancel()
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @Test
    fun alarmTickHoldsWakeLockUntilRealAsyncUdpPacketTransmitsOnIoDispatcher(): Unit = runBlocking {
        val executor = Executors.newFixedThreadPool(2)
        val asyncDispatcher = executor.asCoroutineDispatcher()
        val sc = CoroutineScope(SupervisorJob() + asyncDispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(30_000L)
        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { wakeLock.handle },
            clockMs = elapsed::get,
        )
        val receiverSocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val packetReachedSocket = CountDownLatch(1)
        val releaseSocketGate = CountDownLatch(1)
        val packetTransmitted = AtomicBoolean(false)
        val gatedSocket = object : DatagramSocket() {
            override fun send(p: DatagramPacket) {
                packetReachedSocket.countDown()
                val _ = releaseSocketGate.await(5, TimeUnit.SECONDS)
                super.send(p)
                packetTransmitted.set(true)
            }
        }
        val circuit = Circuit(
            scope = sc,
            remote = InetSocketAddress(InetAddress.getByName("127.0.0.1"), receiverSocket.localPort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maintenanceDispatcher = asyncDispatcher,
            socketFactory = { gatedSocket },
        )
        circuit.start()

        val completed = CompletableDeferred<Unit>()
        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            onHeartbeat = {
                circuit.send(Messages.startPingCheck(1, 0))
                val _ = circuit.awaitSendQueueDrain(BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS)
            },
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            scheduler.onAlarmTriggered(onComplete = { val _ = completed.complete(Unit) })
            assertTrue(
                "Expected UDP packet to reach DatagramSocket.send() on Dispatchers.IO",
                packetReachedSocket.await(3, TimeUnit.SECONDS),
            )
            // Wake lock MUST remain held and onComplete() MUST NOT fire before UDP transmission finishes.
            assertTrue("Wake lock must stay held while UDP send is in flight", locks.isWakeLockHeld)
            assertFalse("PendingResult.finish() must wait for UDP transmission", completed.isCompleted)
            assertFalse(packetTransmitted.get())

            releaseSocketGate.countDown()
            withTimeout(3_000L) { completed.await() }

            assertTrue("UDP packet must have finished transmitting before wake lock release", packetTransmitted.get())
            assertFalse("Wake lock must release immediately after UDP flush", locks.isWakeLockHeld)
            assertEquals(1, wakeLock.releaseCount.get())
        } finally {
            releaseSocketGate.countDown()
            circuit.close()
            receiverSocket.close()
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
            val _ = executor.shutdownNow()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun alarmTickNeverLeaksWakeLockWhenHeartbeatThrows() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(10_000L)
        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { wakeLock.handle },
            clockMs = elapsed::get,
        )
        val completeCount = AtomicInteger(0)

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            onHeartbeat = {
                throw IllegalStateException("simulated heartbeat failure")
            },
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            scheduler.onAlarmTriggered(onComplete = { val _ = completeCount.incrementAndGet() })
            runCurrent()

            assertEquals(listOf(PowerAndWifiLockManager.MIN_WAKE_LOCK_TIMEOUT_MS), wakeLock.acquiredTimeouts)
            assertFalse("Wake lock must not leak when heartbeat throws", locks.isWakeLockHeld)
            assertEquals(1, wakeLock.releaseCount.get())
            assertEquals(1, completeCount.get())
            assertTrue("Eligible session should still re-arm next keepalive alarm", scheduler.isArmed)
        } finally {
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun stopCancelsInFlightSuspendingHeartbeatReleasesWakeLockAndPreventsReArming() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { wakeLock.handle },
            clockMs = { 5_000L },
        )
        val completeCount = AtomicInteger(0)

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            onHeartbeat = { awaitCancellation() },
            wakeAutoReconnect = {},
            elapsedRealtimeMs = { 5_000L },
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            scheduler.onAlarmTriggered(onComplete = { val _ = completeCount.incrementAndGet() })
            runCurrent()
            assertTrue(locks.isWakeLockHeld)
            assertEquals(0, completeCount.get())

            val cancelsBeforeStop = backend.cancelCalls.get()
            scheduler.stop()
            runCurrent()

            assertFalse("Wake lock must release when scheduler stops mid-heartbeat", locks.isWakeLockHeld)
            assertEquals(1, wakeLock.releaseCount.get())
            assertEquals(1, completeCount.get())
            assertFalse(scheduler.isArmed)
            assertTrue(backend.cancelCalls.get() > cancelsBeforeStop)

            // Further syncs after shutdown must not re-arm.
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertTrue(backend.exactSchedules.isEmpty())
        } finally {
            locks.releaseAll()
            sc.cancel()
        }
    }

    @Test
    fun viewerServiceOnDestroyCancelsBackgroundKeepaliveAlarm() {
        val cancelledCount = AtomicInteger(0)
        val service = object : ViewerService() {
            override fun cancelBackgroundKeepaliveAlarm() {
                val _ = cancelledCount.incrementAndGet()
            }

            override fun isHostSessionActiveOrReconnecting(): Boolean = false
            override fun publishOfflinePresence() = Unit
            override fun releaseLocks() = Unit
            override fun cancelIncomingCallNotification() = Unit
            override fun cancelMediaNotification() = Unit
            override fun releaseMediaSession() = Unit
        }

        service.onDestroy()

        assertEquals(1, cancelledCount.get())
    }

    @Test
    fun viewerServiceOnDestroyPreservesBackgroundKeepaliveAlarmWhileSessionActive() {
        val cancelledCount = AtomicInteger(0)
        val service = object : ViewerService() {
            override fun cancelBackgroundKeepaliveAlarm() {
                val _ = cancelledCount.incrementAndGet()
            }

            override fun isHostSessionActiveOrReconnecting(): Boolean = true
            override fun publishOfflinePresence() = Unit
            override fun releaseLocks() = Unit
            override fun cancelIncomingCallNotification() = Unit
            override fun cancelMediaNotification() = Unit
            override fun releaseMediaSession() = Unit
        }

        service.onDestroy()

        assertEquals(0, cancelledCount.get())
    }

    @Test
    fun armsForScheduledReconnectBackoffReschedulesOnDelayAndModeChangesAndCancelsOnTransitions() {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var state = ConnectionState.DISCONNECTED
        var paused = false
        var online = true
        var inForeground = false
        var reconnectState: AutoReconnectState = AutoReconnectState.Idle

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { state },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { online },
            autoReconnectStateProvider = { reconnectState },
            isInForegroundProvider = { inForeground },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // DISCONNECTED + online + backgrounded + Scheduled(2s) arms at elapsed + 2,000ms.
            reconnectState = AutoReconnectState.Scheduled(attempt = 1, maxAttempts = 10, delayMs = 2_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(102_000L), backend.exactSchedules)

            // Redundant sync with same mode and delayMs does not duplicate-schedule.
            elapsed.set(101_000L)
            scheduler.sync()
            assertEquals(1, backend.exactSchedules.size)

            // Backoff delay change reschedules the one-shot alarm for the new delayMs.
            elapsed.set(110_000L)
            reconnectState = AutoReconnectState.Scheduled(attempt = 2, maxAttempts = 10, delayMs = 4_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(102_000L, 114_000L), backend.exactSchedules)

            // Returning to foreground cancels immediately.
            val cancelsBeforeForeground = backend.cancelCalls.get()
            inForeground = true
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeForeground + 1, backend.cancelCalls.get())

            // Returning to background re-arms for the active backoff delay.
            elapsed.set(120_000L)
            inForeground = false
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(124_000L, backend.exactSchedules.last())

            // Going offline cancels immediately.
            val cancelsBeforeOffline = backend.cancelCalls.get()
            online = false
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeOffline + 1, backend.cancelCalls.get())

            // WaitingForNetwork, Attempting, Idle, Exhausted, and LOGGING_OUT cancel immediately.
            online = true
            elapsed.set(130_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)

            val nonBackoffStates = listOf(
                AutoReconnectState.WaitingForNetwork(attempt = 2, maxAttempts = 10),
                AutoReconnectState.Attempting(attempt = 2, maxAttempts = 10),
                AutoReconnectState.Idle,
                AutoReconnectState.Exhausted(attempts = 10),
            )
            for (next in nonBackoffStates) {
                reconnectState = AutoReconnectState.Scheduled(attempt = 3, maxAttempts = 10, delayMs = 8_000L)
                scheduler.sync()
                assertTrue(scheduler.isArmed)

                val cancelsBefore = backend.cancelCalls.get()
                reconnectState = next
                scheduler.sync()
                assertFalse("Expected $next to cancel backoff alarm", scheduler.isArmed)
                assertEquals(cancelsBefore + 1, backend.cancelCalls.get())
            }

            // Transitioning from RECONNECT_BACKOFF to KEEPALIVE reschedules even if delayMs matches 25,000ms.
            elapsed.set(200_000L)
            reconnectState = AutoReconnectState.Scheduled(
                attempt = 4,
                maxAttempts = 10,
                delayMs = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
            )
            scheduler.sync()
            val schedulesBeforeModeChange = backend.exactSchedules.size
            assertEquals(225_000L, backend.exactSchedules.last())

            elapsed.set(205_000L)
            state = ConnectionState.CONNECTED
            paused = true
            reconnectState = AutoReconnectState.Idle
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(schedulesBeforeModeChange + 1, backend.exactSchedules.size)
            assertEquals(230_000L, backend.exactSchedules.last())

            // LOGGING_OUT cancels immediately even if a Scheduled state races with logout.
            val cancelsBeforeLogout = backend.cancelCalls.get()
            state = ConnectionState.LOGGING_OUT
            reconnectState = AutoReconnectState.Scheduled(attempt = 5, maxAttempts = 10, delayMs = 16_000L)
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeLogout + 1, backend.cancelCalls.get())
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun alarmTickDuringScheduledBackoffAcquiresWakeLockWakesAutoReconnectSkipsHeartbeatAndReEvaluates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(50_000L)
        var state = ConnectionState.DISCONNECTED
        var paused = false
        var online = true
        var inForeground = false
        var reconnectState: AutoReconnectState = AutoReconnectState.Scheduled(
            attempt = 1,
            maxAttempts = 10,
            delayMs = 4_000L,
        )

        val acquiredTimeouts = CopyOnWriteArrayList<Long>()
        val acquiredReasonsDuringWake = CopyOnWriteArrayList<Set<String>>()
        var wakeHeld = false
        val wakeReleaseCount = AtomicInteger(0)
        val fakeWakeLock = object : WakeLockHandle {
            override val isHeld: Boolean get() = wakeHeld
            override fun acquire(timeoutMs: Long) {
                wakeHeld = true
                acquiredTimeouts += timeoutMs
            }

            override fun release() {
                wakeHeld = false
                val _ = wakeReleaseCount.incrementAndGet()
            }
        }
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWakeLock },
            clockMs = elapsed::get,
        )

        val heartbeatCount = AtomicInteger(0)
        val wakeAutoReconnectCount = AtomicInteger(0)
        var onWakeTransition: () -> Unit = {}

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { state },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { online },
            autoReconnectStateProvider = { reconnectState },
            isInForegroundProvider = { inForeground },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            onHeartbeat = {
                val _ = heartbeatCount.incrementAndGet()
            },
            wakeAutoReconnect = {
                val _ = wakeAutoReconnectCount.incrementAndGet()
                acquiredReasonsDuringWake += locks.activeWakeLockReasons
                onWakeTransition()
            },
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // 1) Alarm fires during Scheduled backoff: acquires 5s wake lock, skips onHeartbeat(),
            // wakes auto-reconnect, and cancels when reconnect transitions to Attempting.
            val firstComplete = CompletableDeferred<Unit>()
            onWakeTransition = {
                reconnectState = AutoReconnectState.Attempting(attempt = 1, maxAttempts = 10)
            }
            scheduler.onAlarmTriggered(onComplete = { val _ = firstComplete.complete(Unit) })
            runCurrent()
            assertTrue(firstComplete.isCompleted)

            assertFalse(locks.isWakeLockHeld)
            assertEquals(1, wakeReleaseCount.get())
            assertEquals(listOf(PowerAndWifiLockManager.MIN_WAKE_LOCK_TIMEOUT_MS), acquiredTimeouts)
            assertEquals(listOf(setOf(BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON)), acquiredReasonsDuringWake)
            assertEquals("onHeartbeat must be skipped while DISCONNECTED", 0, heartbeatCount.get())
            assertEquals(1, wakeAutoReconnectCount.get())
            assertFalse(scheduler.isArmed)
            assertTrue(backend.exactSchedules.isEmpty())

            // 2) Next backoff alarm fires and transitions directly to CONNECTED + paused keepalive:
            // re-evaluation immediately arms the 25,000ms keepalive alarm.
            elapsed.set(80_000L)
            reconnectState = AutoReconnectState.Scheduled(attempt = 2, maxAttempts = 10, delayMs = 8_000L)
            val secondComplete = CompletableDeferred<Unit>()
            onWakeTransition = {
                state = ConnectionState.CONNECTED
                paused = true
                reconnectState = AutoReconnectState.Idle
            }
            scheduler.onAlarmTriggered(onComplete = { val _ = secondComplete.complete(Unit) })
            runCurrent()
            assertTrue(secondComplete.isCompleted)

            assertFalse(locks.isWakeLockHeld)
            assertEquals(2, wakeReleaseCount.get())
            assertEquals(0, heartbeatCount.get())
            assertEquals(2, wakeAutoReconnectCount.get())
            assertTrue(scheduler.isArmed)
            assertEquals(
                listOf(80_000L + BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS),
                backend.exactSchedules,
            )
        } finally {
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @Test
    fun syncUpgradesArmedInexactAlarmOnPermissionGrantAndDowngradesCleanlyOnRevoke() {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val backend = FakeAlarmBackend(exactPermissionGranted = false)
        val elapsed = AtomicLong(10_000L)

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // Initial state before sync reports denied exact-alarm capability and unarmed.
            assertEquals(
                BackgroundKeepaliveExactAlarmState(
                    canScheduleExactAlarms = false,
                    isArmed = false,
                    armedWithExactAlarm = false,
                ),
                scheduler.exactAlarmState.value,
            )
            assertFalse(scheduler.exactAlarmState.value.isDegradedToInexact)

            // Sync with permission denied arms inexact alarm and marks state degraded.
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertTrue(backend.exactSchedules.isEmpty())
            assertEquals(listOf(35_000L), backend.inexactSchedules)
            assertEquals(
                BackgroundKeepaliveExactAlarmState(
                    canScheduleExactAlarms = false,
                    isArmed = true,
                    armedWithExactAlarm = false,
                ),
                scheduler.exactAlarmState.value,
            )
            assertTrue(scheduler.exactAlarmState.value.isDegradedToInexact)

            // Redundant sync while still denied does not re-schedule.
            elapsed.set(15_000L)
            scheduler.sync()
            assertEquals(1, backend.inexactSchedules.size)
            assertTrue(backend.exactSchedules.isEmpty())

            // Granting exact-alarm permission upgrades the armed inexact alarm immediately on sync()
            // while preserving the anchored keepalive deadline (35_000L).
            backend.exactPermissionGranted = true
            elapsed.set(20_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(35_000L), backend.exactSchedules)
            assertEquals(1, backend.inexactSchedules.size)
            assertEquals(
                BackgroundKeepaliveExactAlarmState(
                    canScheduleExactAlarms = true,
                    isArmed = true,
                    armedWithExactAlarm = true,
                ),
                scheduler.exactAlarmState.value,
            )
            assertFalse(scheduler.exactAlarmState.value.isDegradedToInexact)

            // Redundant sync while exact stays granted does not double-schedule.
            elapsed.set(25_000L)
            scheduler.sync()
            assertEquals(1, backend.exactSchedules.size)

            // Revoking exact-alarm permission downgrades cleanly to inexact on sync()
            // while preserving the anchored keepalive deadline (35_000L).
            backend.exactPermissionGranted = false
            elapsed.set(30_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(1, backend.exactSchedules.size)
            assertEquals(listOf(35_000L, 35_000L), backend.inexactSchedules)
            assertEquals(
                BackgroundKeepaliveExactAlarmState(
                    canScheduleExactAlarms = false,
                    isArmed = true,
                    armedWithExactAlarm = false,
                ),
                scheduler.exactAlarmState.value,
            )
            assertTrue(scheduler.exactAlarmState.value.isDegradedToInexact)

            // Concurrent SecurityException falls back to inexact (clamped to now=40_000L past 35_000L)
            // and allows subsequent upgrade on sync() (clamped to now=50_000L).
            backend.exactPermissionGranted = true
            backend.throwSecurityExceptionOnExact = true
            elapsed.set(40_000L)
            scheduler.sync()
            assertEquals(1, backend.exactSchedules.size)
            assertEquals(listOf(35_000L, 35_000L, 40_000L), backend.inexactSchedules)
            assertFalse(scheduler.exactAlarmState.value.armedWithExactAlarm)
            assertTrue(scheduler.exactAlarmState.value.isDegradedToInexact)

            backend.throwSecurityExceptionOnExact = false
            elapsed.set(50_000L)
            scheduler.sync()
            assertEquals(listOf(35_000L, 50_000L), backend.exactSchedules)
            assertTrue(scheduler.exactAlarmState.value.armedWithExactAlarm)
            assertFalse(scheduler.exactAlarmState.value.isDegradedToInexact)

            // Cancel clears armed & armedWithExactAlarm while preserving live capability.
            scheduler.cancel()
            assertEquals(
                BackgroundKeepaliveExactAlarmState(
                    canScheduleExactAlarms = true,
                    isArmed = false,
                    armedWithExactAlarm = false,
                ),
                scheduler.exactAlarmState.value,
            )
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun armsPauseTransitionAlarmWhenBackgroundedUnpausedAndCompletesPauseToKeepaliveOnTrigger() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var state = ConnectionState.CONNECTED
        var paused = false
        var online = true
        var inForeground = false

        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { wakeLock.handle },
            clockMs = elapsed::get,
        )
        val callOrder = CopyOnWriteArrayList<String>()
        val pauseDueCount = AtomicInteger(0)
        val heartbeatCount = AtomicInteger(0)

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { state },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { online },
            isInForegroundProvider = { inForeground },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            onHeartbeat = {
                val _ = heartbeatCount.incrementAndGet()
                callOrder += "heartbeat(paused=$paused)"
            },
            wakeAutoReconnect = {},
            onPauseTransitionDue = {
                val _ = pauseDueCount.incrementAndGet()
                callOrder += "pauseDue(held=${locks.isWakeLockReasonHeld(BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON)})"
                paused = true
            },
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // CONNECTED + backgrounded + unpaused + online arms a 10s PAUSE_TRANSITION alarm.
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(100_000L + BACKGROUND_PAUSE_TRANSITION_DELAY_MS), backend.exactSchedules)

            // Redundant sync does not double-schedule.
            scheduler.sync()
            assertEquals(1, backend.exactSchedules.size)

            // Returning to foreground cancels immediately.
            val cancelsBeforeFg = backend.cancelCalls.get()
            inForeground = true
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeFg + 1, backend.cancelCalls.get())

            // Backgrounding again re-arms PAUSE_TRANSITION; going offline cancels immediately.
            elapsed.set(120_000L)
            inForeground = false
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(130_000L, backend.exactSchedules.last())

            val cancelsBeforeOffline = backend.cancelCalls.get()
            online = false
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeOffline + 1, backend.cancelCalls.get())

            // Re-arm PAUSE_TRANSITION, then fire the alarm: completes pause under wake lock
            // before heartbeat and transitions immediately to 25s KEEPALIVE.
            online = true
            elapsed.set(140_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(150_000L, backend.exactSchedules.last())

            elapsed.set(150_000L)
            val firstComplete = CompletableDeferred<Unit>()
            scheduler.onAlarmTriggered(onComplete = { val _ = firstComplete.complete(Unit) })
            runCurrent()
            assertTrue(firstComplete.isCompleted)

            assertTrue("Expected onPauseTransitionDue to mark agent paused", paused)
            assertEquals(1, pauseDueCount.get())
            assertEquals(1, heartbeatCount.get())
            assertEquals(listOf("pauseDue(held=true)", "heartbeat(paused=true)"), callOrder)
            assertFalse(locks.isWakeLockHeld)
            assertTrue(scheduler.isArmed)
            assertEquals(
                150_000L + BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
                backend.exactSchedules.last(),
            )

            // Subsequent KEEPALIVE alarm must NOT invoke onPauseTransitionDue again.
            elapsed.set(175_000L)
            val secondComplete = CompletableDeferred<Unit>()
            scheduler.onAlarmTriggered(onComplete = { val _ = secondComplete.complete(Unit) })
            runCurrent()
            assertTrue(secondComplete.isCompleted)
            assertEquals(1, pauseDueCount.get())
            assertEquals(2, heartbeatCount.get())
        } finally {
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @Test
    fun armsKeepaliveAlarmForUnpausedReconnectingSessionWhenBackgroundedAndOnline() {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(50_000L)
        var state = ConnectionState.RECONNECTING
        val paused = false
        var online = true
        var inForeground = false

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { state },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { online },
            autoReconnectStateProvider = { AutoReconnectState.Idle },
            isInForegroundProvider = { inForeground },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // RECONNECTING + !inForeground + !agentPaused + online + Idle arms 25s KEEPALIVE.
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(
                listOf(50_000L + BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS),
                backend.exactSchedules,
            )

            // Foreground cancels immediately.
            val cancelsBeforeFg = backend.cancelCalls.get()
            inForeground = true
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeFg + 1, backend.cancelCalls.get())

            // Back to background re-arms; offline and DISCONNECTED cancel.
            inForeground = false
            elapsed.set(60_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(85_000L, backend.exactSchedules.last())

            online = false
            scheduler.sync()
            assertFalse(scheduler.isArmed)

            online = true
            elapsed.set(70_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)

            state = ConnectionState.DISCONNECTED
            scheduler.sync()
            assertFalse(scheduler.isArmed)
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @Test
    fun syncBackgroundPauseWakeLockForStateAcquiresBoundedLockWhileUnpausedInBackgroundAndReleasesOnExit() {
        val elapsed = AtomicLong(1_000L)
        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { wakeLock.handle },
            clockMs = elapsed::get,
        )

        try {
            // Foreground connected session must not acquire.
            var held = syncBackgroundPauseWakeLockForState(
                state = ConnectionState.CONNECTED,
                inForeground = true,
                agentPaused = false,
                isOnline = true,
                currentlyHeld = false,
                locks = locks,
            )
            assertFalse(held)
            assertFalse(locks.isWakeLockHeld)
            assertTrue(wakeLock.acquiredTimeouts.isEmpty())

            // Entering background while CONNECTED, unpaused, online acquires 15s bounded wake lock.
            held = syncBackgroundPauseWakeLockForState(
                state = ConnectionState.CONNECTED,
                inForeground = false,
                agentPaused = false,
                isOnline = true,
                currentlyHeld = held,
                locks = locks,
            )
            assertTrue(held)
            assertTrue(locks.isWakeLockReasonHeld(BACKGROUND_PAUSE_WAKE_LOCK_REASON))
            assertEquals(listOf(BACKGROUND_PAUSE_WAKE_LOCK_TIMEOUT_MS), wakeLock.acquiredTimeouts)

            // Redundant sync while held does not double-acquire.
            held = syncBackgroundPauseWakeLockForState(
                state = ConnectionState.CONNECTED,
                inForeground = false,
                agentPaused = false,
                isOnline = true,
                currentlyHeld = held,
                locks = locks,
            )
            assertTrue(held)
            assertEquals(1, wakeLock.acquiredTimeouts.size)

            // Completing AgentPause releases immediately.
            held = syncBackgroundPauseWakeLockForState(
                state = ConnectionState.CONNECTED,
                inForeground = false,
                agentPaused = true,
                isOnline = true,
                currentlyHeld = held,
                locks = locks,
            )
            assertFalse(held)
            assertFalse(locks.isWakeLockHeld)
            assertEquals(1, wakeLock.releaseCount.get())

            // Re-acquires for next transition, then releases on foreground return.
            held = syncBackgroundPauseWakeLockForState(
                state = ConnectionState.CONNECTED,
                inForeground = false,
                agentPaused = false,
                isOnline = true,
                currentlyHeld = held,
                locks = locks,
            )
            assertTrue(held)
            held = syncBackgroundPauseWakeLockForState(
                state = ConnectionState.CONNECTED,
                inForeground = true,
                agentPaused = false,
                isOnline = true,
                currentlyHeld = held,
                locks = locks,
            )
            assertFalse(held)
            assertFalse(locks.isWakeLockHeld)
            assertEquals(2, wakeLock.releaseCount.get())

            // Releases immediately on offline, RECONNECTING, and DISCONNECTED.
            val exitCases = listOf(
                Triple(ConnectionState.CONNECTED, false, false),
                Triple(ConnectionState.RECONNECTING, false, true),
                Triple(ConnectionState.DISCONNECTED, false, true),
                Triple(ConnectionState.LOGGING_OUT, false, true),
            )
            for ((exitState, exitFg, exitOnline) in exitCases) {
                held = syncBackgroundPauseWakeLockForState(
                    state = ConnectionState.CONNECTED,
                    inForeground = false,
                    agentPaused = false,
                    isOnline = true,
                    currentlyHeld = false,
                    locks = locks,
                )
                assertTrue(held)
                held = syncBackgroundPauseWakeLockForState(
                    state = exitState,
                    inForeground = exitFg,
                    agentPaused = false,
                    isOnline = exitOnline,
                    currentlyHeld = held,
                    locks = locks,
                )
                assertFalse("Expected wake lock release for state=$exitState online=$exitOnline", held)
                assertFalse(locks.isWakeLockHeld)
            }
        } finally {
            locks.releaseAll()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun companionOnlySessionArmsKeepaliveAlarmAndFansOutHeartbeatWhenPrimaryDisconnected() = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(200_000L)
        val primaryState = ConnectionState.DISCONNECTED
        var companionState = ConnectionState.CONNECTED
        val companionsAllPaused = true
        val online = true
        val inForeground = false
        val primaryHeartbeats = AtomicInteger(0)
        val companionHeartbeats = AtomicInteger(0)
        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(wifiLockFactory = { null }, wakeLockFactory = { wakeLock.handle })

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = {
                resolveEffectiveKeepaliveConnectionState(
                    primaryState = primaryState,
                    companionState = companionState,
                )
            },
            isAgentPausedProvider = {
                resolveKeepaliveAgentPaused(
                    primaryState = primaryState,
                    primaryAgentPaused = false,
                    companionState = companionState,
                    companionsAllPaused = companionsAllPaused,
                )
            },
            isOnlineProvider = { online },
            autoReconnectStateProvider = { AutoReconnectState.Idle },
            isInForegroundProvider = { inForeground },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) { block() }
            },
            onHeartbeat = {
                if (primaryState != ConnectionState.DISCONNECTED && primaryState != ConnectionState.LOGGING_OUT) {
                    val _ = primaryHeartbeats.incrementAndGet()
                }
                if (companionState == ConnectionState.CONNECTED || companionState == ConnectionState.RECONNECTING) {
                    val _ = companionHeartbeats.incrementAndGet()
                }
            },
            wakeAutoReconnect = {},
            elapsedRealtimeMs = { elapsed.get() },
        )

        try {
            scheduler.sync()
            assertTrue("Companion-only background session must arm keepalive alarm", scheduler.isArmed)
            assertEquals(1, backend.exactSchedules.size)
            assertEquals(
                200_000L + BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
                backend.exactSchedules.single(),
            )

            val done = CompletableDeferred<Unit>()
            scheduler.onAlarmTriggered(onComplete = { val _ = done.complete(Unit) })
            runCurrent()
            assertTrue("Alarm heartbeat must complete under virtual time", done.isCompleted)

            assertEquals(0, primaryHeartbeats.get())
            assertEquals(1, companionHeartbeats.get())
            assertEquals(listOf(BACKGROUND_KEEPALIVE_WAKE_LOCK_TIMEOUT_MS), wakeLock.acquiredTimeouts)
            assertFalse(locks.isWakeLockHeld)
            assertTrue("Alarm should re-arm while companion stays connected", scheduler.isArmed)

            // Disconnecting the last companion cancels the keepalive alarm.
            companionState = ConnectionState.DISCONNECTED
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertTrue(backend.cancelCalls.get() >= 1)
        } finally {
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun companionAutoReconnectBackoffArmsEarliestDeadlineAlarmAndWakesCompanionController() = runTest {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(300_000L)
        val primaryState = ConnectionState.DISCONNECTED
        val companionState = ConnectionState.RECONNECTING
        val companionAutoReconnectState = AutoReconnectState.Scheduled(attempt = 1, maxAttempts = 10, delayMs = 2_000L)
        val primaryAutoReconnectState = AutoReconnectState.Idle
        val companionWakes = AtomicInteger(0)
        val wakeLock = TrackingWakeLock()
        val locks = PowerAndWifiLockManager(wifiLockFactory = { null }, wakeLockFactory = { wakeLock.handle })

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = {
                resolveEffectiveKeepaliveConnectionState(
                    primaryState = primaryState,
                    companionState = companionState,
                )
            },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            autoReconnectStateProvider = {
                resolveEffectiveAutoReconnectState(
                    primaryState = primaryAutoReconnectState,
                    companionState = companionAutoReconnectState,
                )
            },
            isInForegroundProvider = { false },
            withWakeLock = { reason, timeoutMs, block ->
                locks.withWakeLock(reason, timeoutMs) { block() }
            },
            onHeartbeat = {},
            wakeAutoReconnect = {
                val _ = companionWakes.incrementAndGet()
            },
            elapsedRealtimeMs = { elapsed.get() },
        )

        try {
            scheduler.sync()
            assertTrue("Companion scheduled backoff must arm RECONNECT_BACKOFF alarm", scheduler.isArmed)
            assertEquals(listOf(302_000L), backend.exactSchedules)

            val done = CompletableDeferred<Unit>()
            scheduler.onAlarmTriggered(onComplete = { val _ = done.complete(Unit) })
            runCurrent()
            assertTrue(done.isCompleted)
            assertEquals(1, companionWakes.get())
            assertFalse(locks.isWakeLockHeld)
        } finally {
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun scheduledBackoffDeadlineArmsRemainingTimeClampsPastDeadlineDeduplicatesSyncAndFallsBackWhenNull() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        val net = FakeNetworkMonitor(online = true)
        var inForeground = true
        val controller = AutoReconnectController(
            scope = sc,
            networkMonitor = net,
            maxAttempts = 5,
            baseDelayMs = 30_000L,
            maxDelayMs = 30_000L,
            monotonicClock = elapsed::get,
        )
        var reconnectStateOverride: AutoReconnectState? = null

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.DISCONNECTED },
            isAgentPausedProvider = { false },
            isOnlineProvider = { net.isOnline.value },
            autoReconnectStateProvider = { reconnectStateOverride ?: controller.state.value },
            isInForegroundProvider = { inForeground },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // 1) Mid-backoff backgrounding: controller enters Scheduled(30s) in foreground at t=100_000ms
            // (deadline=130_000ms). Backgrounding 22s later at t=122_000ms must arm at 130_000ms (8s left).
            assertTrue(
                controller.start(
                    shouldContinue = { true },
                    attemptReconnect = { ReconnectAttemptResult.CONNECTED },
                ),
            )
            runCurrent()
            val scheduled = controller.state.value as AutoReconnectState.Scheduled
            assertEquals(130_000L, scheduled.scheduledDeadlineElapsedMs)

            scheduler.sync()
            assertFalse("Foreground backoff must not arm alarm", scheduler.isArmed)
            assertTrue(backend.exactSchedules.isEmpty())

            elapsed.set(122_000L)
            inForeground = false
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(130_000L), backend.exactSchedules)

            // 2) Redundant sync() while still waiting on the same deadline must not reschedule.
            elapsed.set(125_000L)
            scheduler.sync()
            assertEquals(listOf(130_000L), backend.exactSchedules)

            // A new attempt with the same capped delayMs (30_000ms) but a later deadline DOES reschedule.
            reconnectStateOverride = AutoReconnectState.Scheduled(
                attempt = 2,
                maxAttempts = 5,
                delayMs = 30_000L,
                scheduledDeadlineElapsedMs = 160_000L,
            )
            scheduler.sync()
            assertEquals(listOf(130_000L, 160_000L), backend.exactSchedules)

            // 3) Past-deadline clamping: if elapsedRealtimeMs() has already passed the deadline, clamp to now.
            scheduler.cancel()
            elapsed.set(175_000L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(130_000L, 160_000L, 175_000L), backend.exactSchedules)

            // 4) Null deadline fallback: when scheduledDeadlineElapsedMs is null, fall back to now + delayMs.
            elapsed.set(200_000L)
            reconnectStateOverride = AutoReconnectState.Scheduled(
                attempt = 3,
                maxAttempts = 5,
                delayMs = 6_000L,
                scheduledDeadlineElapsedMs = null,
            )
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(130_000L, 160_000L, 175_000L, 206_000L), backend.exactSchedules)
        } finally {
            controller.cancel()
            scheduler.stop()
            sc.cancel()
        }
    }

    @Test
    fun longReconnectBackoffDoesNotDelayShorterPauseTransitionOrKeepaliveAlarmForConnectedSession() {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var state = ConnectionState.CONNECTED
        var paused = false
        var reconnectState: AutoReconnectState = AutoReconnectState.Scheduled(
            attempt = 6,
            maxAttempts = 10,
            delayMs = 60_000L,
            scheduledDeadlineElapsedMs = 160_000L,
        )

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { state },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { true },
            autoReconnectStateProvider = { reconnectState },
            isInForegroundProvider = { false },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // 60s reconnect backoff must NOT eclipse 10s PAUSE_TRANSITION for a connected unpaused session.
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(
                listOf(100_000L + BACKGROUND_PAUSE_TRANSITION_DELAY_MS),
                backend.exactSchedules,
            )

            // Once paused, 60s reconnect backoff must NOT eclipse 25s KEEPALIVE heartbeat alarm.
            elapsed.set(110_000L)
            paused = true
            scheduler.sync()
            assertEquals(
                listOf(
                    110_000L,
                    110_000L + BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
                ),
                backend.exactSchedules,
            )

            // When reconnect backoff is shorter than the remaining 25s keepalive, earliest deadline wins.
            elapsed.set(112_000L)
            reconnectState = AutoReconnectState.Scheduled(
                attempt = 1,
                maxAttempts = 10,
                delayMs = 4_000L,
                scheduledDeadlineElapsedMs = 116_000L,
            )
            scheduler.sync()
            assertEquals(listOf(110_000L, 135_000L, 116_000L), backend.exactSchedules)
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun onPauseTransitionDueExecutesWhenPauseDeadlineElapsesAlongsideReconnectBackoff() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var paused = false
        var reconnectState: AutoReconnectState = AutoReconnectState.Scheduled(
            attempt = 1,
            maxAttempts = 10,
            delayMs = 4_000L,
            scheduledDeadlineElapsedMs = 104_000L,
        )
        val pauseDueCount = AtomicInteger(0)
        val wakeCount = AtomicInteger(0)

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { true },
            autoReconnectStateProvider = { reconnectState },
            isInForegroundProvider = { false },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {
                val _ = wakeCount.incrementAndGet()
                val scheduled = reconnectState as? AutoReconnectState.Scheduled
                val deadline = scheduled?.scheduledDeadlineElapsedMs
                if (deadline != null && elapsed.get() >= deadline) {
                    reconnectState = AutoReconnectState.Scheduled(
                        attempt = scheduled.attempt + 1,
                        maxAttempts = 10,
                        delayMs = 12_000L,
                        scheduledDeadlineElapsedMs = elapsed.get() + 12_000L,
                    )
                }
            },
            onPauseTransitionDue = {
                val _ = pauseDueCount.incrementAndGet()
                paused = true
            },
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // Pause anchored at 110_000L; shorter sibling reconnect at 104_000L wins the alarm slot.
            scheduler.sync()
            assertEquals(listOf(104_000L), backend.exactSchedules)

            // At t=104_000L, reconnect alarm fires: pause is NOT due yet, and next alarm must arm
            // for the preserved 110_000L pause deadline (ahead of the sibling's new 116_000L backoff).
            elapsed.set(104_000L)
            scheduler.onAlarmTriggered()
            runCurrent()
            assertEquals(0, pauseDueCount.get())
            assertFalse(paused)
            assertEquals(1, wakeCount.get())
            assertEquals(listOf(104_000L, 110_000L), backend.exactSchedules)

            // At t=110_000L, pause deadline is reached while sibling is still in RECONNECT_BACKOFF (116_000L).
            elapsed.set(110_000L)
            scheduler.onAlarmTriggered()
            runCurrent()
            assertEquals(1, pauseDueCount.get())
            assertTrue(paused)
            assertEquals(listOf(104_000L, 110_000L, 116_000L), backend.exactSchedules)

            // Late delivery case: RECONNECT_BACKOFF wins the alarm slot at 209_000L ahead of
            // PAUSE_TRANSITION at 210_000L, then alarm delivers at 210_500L -> pause must still run.
            scheduler.cancel()
            paused = false
            elapsed.set(200_000L)
            reconnectState = AutoReconnectState.Scheduled(
                attempt = 1,
                maxAttempts = 10,
                delayMs = 9_000L,
                scheduledDeadlineElapsedMs = 209_000L,
            )
            scheduler.sync()
            assertEquals(209_000L, backend.exactSchedules.last())

            elapsed.set(210_500L)
            scheduler.onAlarmTriggered()
            runCurrent()
            assertEquals(2, pauseDueCount.get())
            assertTrue(paused)
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @Test
    fun rapidReconnectBackoffChurnInSyncDoesNotResetAnchoredPauseOrKeepaliveDeadline() {
        val sc = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var paused = false
        var reconnectState: AutoReconnectState = AutoReconnectState.Idle

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { true },
            autoReconnectStateProvider = { reconnectState },
            isInForegroundProvider = { false },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            // 1) Anchor PAUSE_TRANSITION at 110_000L.
            scheduler.sync()
            assertEquals(listOf(110_000L), backend.exactSchedules)

            // Churn reconnect states with longer deadlines -> pause deadline must remain 110_000L without rescheduling.
            elapsed.set(102_000L)
            reconnectState = AutoReconnectState.Scheduled(1, 10, 60_000L, scheduledDeadlineElapsedMs = 162_000L)
            scheduler.sync()
            elapsed.set(104_000L)
            reconnectState = AutoReconnectState.Scheduled(2, 10, 30_000L, scheduledDeadlineElapsedMs = 134_000L)
            scheduler.sync()
            assertEquals(listOf(110_000L), backend.exactSchedules)

            // Briefly preempt with an earlier reconnect at 108_000L, then clear reconnect at 106_000L:
            // scheduler must restore the original anchored 110_000L pause deadline (NOT 116_000L).
            elapsed.set(105_000L)
            reconnectState = AutoReconnectState.Scheduled(1, 10, 3_000L, scheduledDeadlineElapsedMs = 108_000L)
            scheduler.sync()
            assertEquals(listOf(110_000L, 108_000L), backend.exactSchedules)

            elapsed.set(106_000L)
            reconnectState = AutoReconnectState.Idle
            scheduler.sync()
            assertEquals(listOf(110_000L, 108_000L, 110_000L), backend.exactSchedules)

            // 2) Transition to paused and anchor KEEPALIVE at 225_000L.
            scheduler.cancel()
            elapsed.set(200_000L)
            paused = true
            scheduler.sync()
            assertEquals(225_000L, backend.exactSchedules.last())
            val countAfterKeepaliveAnchor = backend.exactSchedules.size

            // Rapid longer reconnect churn must not push back 225_000L or double-schedule.
            elapsed.set(205_000L)
            reconnectState = AutoReconnectState.Scheduled(3, 10, 60_000L, scheduledDeadlineElapsedMs = 265_000L)
            scheduler.sync()
            elapsed.set(212_000L)
            reconnectState = AutoReconnectState.Scheduled(4, 10, 45_000L, scheduledDeadlineElapsedMs = 257_000L)
            scheduler.sync()
            assertEquals(countAfterKeepaliveAnchor, backend.exactSchedules.size)

            // Brief earlier reconnect at 218_000L followed by Idle at 215_000L restores 225_000L (NOT 240_000L).
            elapsed.set(214_000L)
            reconnectState = AutoReconnectState.Scheduled(1, 10, 4_000L, scheduledDeadlineElapsedMs = 218_000L)
            scheduler.sync()
            assertEquals(218_000L, backend.exactSchedules.last())

            elapsed.set(215_000L)
            reconnectState = AutoReconnectState.Idle
            scheduler.sync()
            assertEquals(225_000L, backend.exactSchedules.last())
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun onAlarmTriggeredAppliesRescheduleFloorOnPastDeadlineAfterWakeTimeoutWithoutBreakingSyncClamp() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        val reconnectState = AutoReconnectState.Scheduled(
            attempt = 1,
            maxAttempts = 5,
            delayMs = 20_000L,
            scheduledDeadlineElapsedMs = 120_000L,
        )

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.DISCONNECTED },
            isAgentPausedProvider = { false },
            isOnlineProvider = { true },
            autoReconnectStateProvider = { reconnectState },
            isInForegroundProvider = { false },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {
                elapsed.set(123_500L)
                awaitCancellation()
            },
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            workTimeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
            reconnectRescheduleFloorMs = BACKGROUND_RECONNECT_RESCHEDULE_FLOOR_MS,
        )

        try {
            scheduler.sync()
            assertEquals(listOf(120_000L), backend.exactSchedules)

            // Alarm fires at 120_000L; wakeAutoReconnect times out at 123_500L with unchanged
            // past-deadline Scheduled state -> must apply cooldown floor instead of 0ms spin.
            elapsed.set(120_000L)
            val done = CompletableDeferred<Unit>()
            scheduler.onAlarmTriggered(onComplete = { val _ = done.complete(Unit) })
            runCurrent()
            advanceTimeBy(BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS)
            runCurrent()

            assertTrue(done.isCompleted)
            assertTrue(scheduler.isArmed)
            val expectedFloored = 123_500L + BACKGROUND_RECONNECT_RESCHEDULE_FLOOR_MS
            assertEquals(listOf(120_000L, expectedFloored), backend.exactSchedules)

            // Redundant sync() before the cooldown expires must preserve the floored alarm.
            elapsed.set(124_000L)
            scheduler.sync()
            assertEquals(listOf(120_000L, expectedFloored), backend.exactSchedules)

            // Unarmed sync() with a past deadline still clamps to nowMs for prompt initial recovery.
            scheduler.cancel()
            elapsed.set(124_500L)
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(listOf(120_000L, expectedFloored, 124_500L), backend.exactSchedules)
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun onAlarmTriggeredSchedulesExactFutureDeadlineWithoutAddingFloor() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var reconnectState: AutoReconnectState = AutoReconnectState.Scheduled(
            attempt = 1,
            maxAttempts = 5,
            delayMs = 20_000L,
            scheduledDeadlineElapsedMs = 120_000L,
        )

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.DISCONNECTED },
            isAgentPausedProvider = { false },
            isOnlineProvider = { true },
            autoReconnectStateProvider = { reconnectState },
            isInForegroundProvider = { false },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {
                // Valid future deadline only 1_000ms ahead (< 5_000ms floor) must not be padded.
                reconnectState = AutoReconnectState.Scheduled(
                    attempt = 2,
                    maxAttempts = 5,
                    delayMs = 1_000L,
                    scheduledDeadlineElapsedMs = 121_000L,
                )
            },
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            reconnectRescheduleFloorMs = BACKGROUND_RECONNECT_RESCHEDULE_FLOOR_MS,
        )

        try {
            scheduler.sync()
            assertEquals(listOf(120_000L), backend.exactSchedules)

            elapsed.set(120_000L)
            val done = CompletableDeferred<Unit>()
            scheduler.onAlarmTriggered(onComplete = { val _ = done.complete(Unit) })
            runCurrent()

            assertTrue(done.isCompleted)
            assertEquals(listOf(120_000L, 121_000L), backend.exactSchedules)
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun onAlarmTriggeredLetsEarlierPauseTransitionAndKeepaliveWinOverFlooredReconnect() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var paused = false
        var reconnectState: AutoReconnectState = AutoReconnectState.Scheduled(
            attempt = 1,
            maxAttempts = 5,
            delayMs = 8_000L,
            scheduledDeadlineElapsedMs = 108_000L,
        )

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { true },
            autoReconnectStateProvider = { reconnectState },
            isInForegroundProvider = { false },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            intervalMs = 3_000L,
            pauseTransitionDelayMs = 10_000L,
            reconnectRescheduleFloorMs = 5_000L,
        )

        try {
            // 1) PAUSE_TRANSITION anchored at 110_000L; earlier reconnect at 108_000L arms first.
            scheduler.sync()
            assertEquals(listOf(108_000L), backend.exactSchedules)

            // At 108_000L, reconnect remains unchanged (past deadline -> floored to 113_000L),
            // so anchored PAUSE_TRANSITION at 110_000L must win.
            elapsed.set(108_000L)
            scheduler.onAlarmTriggered()
            runCurrent()
            assertEquals(listOf(108_000L, 110_000L), backend.exactSchedules)

            // 2) Once paused, KEEPALIVE interval (3_000ms -> 203_000L) is earlier than floored
            // past-deadline RECONNECT_BACKOFF (200_000L + 5_000ms -> 205_000L), so KEEPALIVE wins.
            scheduler.cancel()
            paused = true
            elapsed.set(200_000L)
            reconnectState = AutoReconnectState.Scheduled(
                attempt = 2,
                maxAttempts = 5,
                delayMs = 2_000L,
                scheduledDeadlineElapsedMs = 199_000L,
            )
            scheduler.onAlarmTriggered()
            runCurrent()
            assertEquals(listOf(108_000L, 110_000L, 203_000L), backend.exactSchedules)
        } finally {
            scheduler.stop()
            sc.cancel()
        }
    }
}
