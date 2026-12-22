package app.linkpoint.viewer

import android.os.Build
import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.model.ConnectionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class BackgroundKeepaliveSchedulerTest {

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

    @Test
    fun armsOnBackgroundPausedOnlineSessionsAndCancelsOnForegroundOfflineOrDisconnect() {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(100_000L)
        var state = ConnectionState.DISCONNECTED
        var paused = false
        var online = true

        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { state },
            isAgentPausedProvider = { paused },
            isOnlineProvider = { online },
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
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertTrue(backend.exactSchedules.isEmpty())

            // Background-paused + online + CONNECTED arms one-shot at elapsedRealtime + 25,000ms.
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
            paused = false
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeResume + 1, backend.cancelCalls.get())

            // Re-arming on pause, then going offline cancels immediately.
            elapsed.set(200_000L)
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
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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

    @Test
    fun alarmTickAcquiresBounded5sWakeLockInvokesHeartbeatAndAutoReconnectCoalescesAndReArms(): Unit = runBlocking {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(50_000L)
        val acquiredTimeouts = CopyOnWriteArrayList<Long>()
        val acquiredReasonsDuringHeartbeat = CopyOnWriteArrayList<Set<String>>()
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

        val heartbeatStarted = CompletableDeferred<Unit>()
        val heartbeatGate = CompletableDeferred<Unit>()
        val firstComplete = CompletableDeferred<Unit>()
        val overlappingComplete = CompletableDeferred<Unit>()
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
                runBlocking {
                    withTimeout(2_000L) { heartbeatGate.await() }
                }
            },
            wakeAutoReconnect = {
                val _ = wakeAutoReconnectCount.incrementAndGet()
            },
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            scheduler.onAlarmTriggered(onComplete = { val _ = firstComplete.complete(Unit) })
            withTimeout(2_000L) { heartbeatStarted.await() }

            // Wake lock must be held with "background_keepalive" and 5,000ms timeout during heartbeat.
            assertTrue(locks.isWakeLockHeld)
            assertEquals(listOf(setOf(BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON)), acquiredReasonsDuringHeartbeat)
            assertEquals(listOf(PowerAndWifiLockManager.MIN_WAKE_LOCK_TIMEOUT_MS), acquiredTimeouts)

            // An overlapping alarm trigger while a heartbeat is in flight must be coalesced.
            scheduler.onAlarmTriggered(onComplete = { val _ = overlappingComplete.complete(Unit) })
            withTimeout(2_000L) { overlappingComplete.await() }
            assertEquals(1, heartbeatCount.get())

            // Allow heartbeat to complete: wake lock releases immediately and next one-shot alarm arms.
            elapsed.set(75_000L)
            val _ = heartbeatGate.complete(Unit)
            withTimeout(2_000L) { firstComplete.await() }

            assertFalse(locks.isWakeLockHeld)
            assertEquals(1, wakeReleaseCount.get())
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

    @Test
    fun alarmTickNeverLeaksWakeLockWhenHeartbeatThrows(): Unit = runBlocking {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val backend = FakeAlarmBackend()
        val elapsed = AtomicLong(10_000L)
        val acquiredTimeouts = CopyOnWriteArrayList<Long>()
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
                throw IllegalStateException("simulated heartbeat failure")
            },
            wakeAutoReconnect = {},
            elapsedRealtimeMs = elapsed::get,
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            scheduler.onAlarmTriggered(onComplete = { val _ = completed.complete(Unit) })
            withTimeout(2_000L) { completed.await() }

            assertEquals(listOf(PowerAndWifiLockManager.MIN_WAKE_LOCK_TIMEOUT_MS), acquiredTimeouts)
            assertFalse("Wake lock must not leak when heartbeat throws", locks.isWakeLockHeld)
            assertEquals(1, wakeReleaseCount.get())
            assertTrue("Eligible session should still re-arm next keepalive alarm", scheduler.isArmed)
        } finally {
            scheduler.stop()
            locks.releaseAll()
            sc.cancel()
        }
    }

    @Test
    fun stopCancelsPendingAlarmAndPreventsReArming() {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val backend = FakeAlarmBackend()
        val scheduler = BackgroundKeepaliveScheduler(
            scope = sc,
            alarmBackend = backend,
            connectionStateProvider = { ConnectionState.CONNECTED },
            isAgentPausedProvider = { true },
            isOnlineProvider = { true },
            withWakeLock = { _, _, block -> block() },
            onHeartbeat = {},
            wakeAutoReconnect = {},
            elapsedRealtimeMs = { 5_000L },
            sdkIntProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
        )

        try {
            scheduler.sync()
            assertTrue(scheduler.isArmed)
            assertEquals(1, backend.exactSchedules.size)

            val cancelsBeforeStop = backend.cancelCalls.get()
            scheduler.stop()
            assertFalse(scheduler.isArmed)
            assertEquals(cancelsBeforeStop + 1, backend.cancelCalls.get())

            // Further syncs after shutdown must not re-arm.
            scheduler.sync()
            assertFalse(scheduler.isArmed)
            assertEquals(1, backend.exactSchedules.size)
        } finally {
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
}
