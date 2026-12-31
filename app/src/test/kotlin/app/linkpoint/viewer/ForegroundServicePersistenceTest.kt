package app.linkpoint.viewer

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.Build
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.viewer.net.AndroidConnectivityObserver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Unit tests for Lumiya-style foreground service (`FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING`),
 * counted Activity/session lifecycle decoupling, wake/Wi-Fi lock scoping, and
 * `ConnectivityManager.NetworkCallback` registration/handover handling.
 */
class ForegroundServicePersistenceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/AndroidManifest.xml").isFile) return dir
            dir = dir.parentFile
        }
        error("Repository root not found")
    }

    @Test
    fun manifestDeclaresRemoteMessagingServiceTypeAndRequiredPermissions() {
        val manifest = File(repoRoot(), "app/src/main/AndroidManifest.xml").readText()
        val requiredPermissions = listOf(
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_REMOTE_MESSAGING",
            "android.permission.WAKE_LOCK",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.POST_NOTIFICATIONS",
        )
        for (perm in requiredPermissions) {
            assertTrue("Missing permission $perm in AndroidManifest.xml", manifest.contains(perm))
        }
        val viewerServiceBlock = Regex("""<service[^>]*android:name="\.ViewerService"[^>]*/>""")
            .find(manifest)?.value
            ?: error("ViewerService declaration not found in AndroidManifest.xml")
        assertTrue(
            "ViewerService must declare remoteMessaging foregroundServiceType: $viewerServiceBlock",
            viewerServiceBlock.contains("remoteMessaging"),
        )
    }

    @Test
    fun resolveForegroundServiceCapabilitiesSelectsRemoteMessagingOnAndroid14Plus() {
        // Android 14+ (API 34+): primary type is REMOTE_MESSAGING (avoids Android 15 dataSync cap).
        val api34Base = resolveForegroundServiceCapabilities(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            voiceActive = false,
            mediaActive = false,
            hasRecordAudioPermission = false,
        )
        assertEquals(setOf(ForegroundServiceCapability.REMOTE_MESSAGING), api34Base)

        val api35All = resolveForegroundServiceCapabilities(
            sdkInt = 35,
            voiceActive = true,
            mediaActive = true,
            hasRecordAudioPermission = true,
        )
        assertEquals(
            setOf(
                ForegroundServiceCapability.REMOTE_MESSAGING,
                ForegroundServiceCapability.MEDIA_PLAYBACK,
                ForegroundServiceCapability.MICROPHONE,
            ),
            api35All,
        )

        // Voice without RECORD_AUDIO permission must NOT request MICROPHONE foreground type.
        val api35NoMicPerm = resolveForegroundServiceCapabilities(
            sdkInt = 35,
            voiceActive = true,
            mediaActive = false,
            hasRecordAudioPermission = false,
        )
        assertEquals(setOf(ForegroundServiceCapability.REMOTE_MESSAGING), api35NoMicPerm)

        // API 29-33 falls back to DATA_SYNC.
        val api33 = resolveForegroundServiceCapabilities(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            voiceActive = true,
            mediaActive = true,
            hasRecordAudioPermission = true,
        )
        assertEquals(
            setOf(
                ForegroundServiceCapability.DATA_SYNC,
                ForegroundServiceCapability.MEDIA_PLAYBACK,
                ForegroundServiceCapability.MICROPHONE,
            ),
            api33,
        )

        // Android 10 (API 29) uses DATA_SYNC + MEDIA_PLAYBACK without MICROPHONE (API 30+).
        val api29 = resolveForegroundServiceCapabilities(
            sdkInt = Build.VERSION_CODES.Q,
            voiceActive = true,
            mediaActive = true,
            hasRecordAudioPermission = true,
        )
        assertEquals(
            setOf(
                ForegroundServiceCapability.DATA_SYNC,
                ForegroundServiceCapability.MEDIA_PLAYBACK,
            ),
            api29,
        )
    }

    @Test
    fun connectionNotificationInfoFormatsGridRegionAndMediaVoiceState() {
        val connected = ConnectionNotificationInfo(
            connectionState = ConnectionState.CONNECTED,
            gridName = "Second Life",
            regionName = "Ahern",
            voiceActive = true,
            mediaActive = true,
            nowPlaying = "SomaFM Groove Salad",
        )
        assertEquals("Linkpoint · Second Life", connected.formatTitle("Linkpoint"))
        assertEquals(
            "Region: Ahern • Voice active • SomaFM Groove Salad",
            connected.formatContentText(),
        )

        val reconnecting = ConnectionNotificationInfo(
            connectionState = ConnectionState.RECONNECTING,
            gridName = "OSGrid",
            regionName = "Wright Plaza",
        )
        assertEquals("Linkpoint · Reconnecting (OSGrid)", reconnecting.formatTitle("Linkpoint"))
        assertEquals("Reconnecting to Wright Plaza…", reconnecting.formatContentText())

        val overrideStatus = ConnectionNotificationInfo(
            connectionState = ConnectionState.DISCONNECTED,
            gridName = "Second Life",
            statusOverride = "Waiting for network…",
        )
        assertEquals("Linkpoint", overrideStatus.formatTitle("Linkpoint"))
        assertEquals("Waiting for network…", overrideStatus.formatContentText())
    }

    @Test
    fun sessionLifecycleTrackerCountsVisibleActivitiesAndDecouplesSessionTeardown() {
        val transitions = mutableListOf<Boolean>()
        val tracker = SessionLifecycleTracker(
            initialVisibleCount = 0,
            onTransition = { transitions += it },
        )
        assertEquals(0, tracker.visibleActivityCount.value)
        assertFalse(tracker.appInForeground.value)

        // Activity 1 starts -> enters foreground.
        tracker.onActivityStarted()
        assertEquals(1, tracker.visibleActivityCount.value)
        assertTrue(tracker.appInForeground.value)
        assertEquals(listOf(true), transitions)

        // Overlapping Activity recreation: Activity 2 starts before Activity 1 stops.
        tracker.onActivityStarted()
        assertEquals(2, tracker.visibleActivityCount.value)
        assertTrue(tracker.appInForeground.value)
        assertEquals(listOf(true), transitions)

        tracker.onActivityStopped()
        assertEquals(1, tracker.visibleActivityCount.value)
        assertTrue(tracker.appInForeground.value)
        assertEquals(listOf(true), transitions)

        // Last visible Activity stops -> moves to background.
        tracker.onActivityStopped()
        assertEquals(0, tracker.visibleActivityCount.value)
        assertFalse(tracker.appInForeground.value)
        assertEquals(listOf(true, false), transitions)

        // Extra stop clamps cleanly at 0 without emitting duplicate transition.
        tracker.onActivityStopped()
        assertEquals(0, tracker.visibleActivityCount.value)
        assertFalse(tracker.appInForeground.value)
        assertEquals(listOf(true, false), transitions)

        // Teardown policy: keep service alive during active/reconnecting/auto-reconnect windows.
        assertFalse(SessionLifecycleTracker.shouldStopService(ConnectionState.CONNECTING, willAutoReconnect = false, explicitDisconnect = false))
        assertFalse(SessionLifecycleTracker.shouldStopService(ConnectionState.CONNECTED, willAutoReconnect = false, explicitDisconnect = false))
        assertFalse(SessionLifecycleTracker.shouldStopService(ConnectionState.RECONNECTING, willAutoReconnect = false, explicitDisconnect = false))
        assertFalse(SessionLifecycleTracker.shouldStopService(ConnectionState.DISCONNECTED, willAutoReconnect = true, explicitDisconnect = false))

        // Stop only on explicit disconnect or unrecoverable disconnect (not auto-reconnecting).
        assertTrue(SessionLifecycleTracker.shouldStopService(ConnectionState.CONNECTED, willAutoReconnect = true, explicitDisconnect = true))
        assertTrue(SessionLifecycleTracker.shouldStopService(ConnectionState.DISCONNECTED, willAutoReconnect = false, explicitDisconnect = false))
    }

    @Test
    fun sessionLifecycleTrackerDecouplesBubbleUiAudioSurfaceFromAppForeground() {
        val foregroundTransitions = mutableListOf<Boolean>()
        val uiAudioTransitions = mutableListOf<Boolean>()
        val tracker = SessionLifecycleTracker(
            initialVisibleCount = 0,
            onTransition = { foregroundTransitions += it },
            onUiAudioSurfaceTransition = { uiAudioTransitions += it },
        )
        val bubbleA = Any()
        val bubbleB = Any()

        assertFalse(tracker.appInForeground.value)
        assertFalse(tracker.uiAudioSurfaceActive.value)
        assertEquals(0, tracker.visibleBubbleCount.value)

        // Opening Bubble A while MainActivity is stopped activates UI audio without promoting appInForeground.
        tracker.onBubbleWindowStarted(bubbleA)
        assertFalse(tracker.appInForeground.value)
        assertTrue(tracker.uiAudioSurfaceActive.value)
        assertEquals(1, tracker.visibleBubbleCount.value)
        assertEquals(emptyList<Boolean>(), foregroundTransitions)
        assertEquals(listOf(true), uiAudioTransitions)

        // Repeated start for the same bubble token is idempotent.
        tracker.onBubbleWindowStarted(bubbleA)
        assertEquals(1, tracker.visibleBubbleCount.value)
        assertEquals(listOf(true), uiAudioTransitions)

        // Opening Bubble B increments bubble count without redundant audio transition.
        tracker.onBubbleWindowStarted(bubbleB)
        assertEquals(2, tracker.visibleBubbleCount.value)
        assertFalse(tracker.appInForeground.value)
        assertTrue(tracker.uiAudioSurfaceActive.value)
        assertEquals(listOf(true), uiAudioTransitions)

        // Closing Bubble A leaves Bubble B active so UI audio stays active.
        tracker.onBubbleWindowStopped(bubbleA)
        assertEquals(1, tracker.visibleBubbleCount.value)
        assertTrue(tracker.uiAudioSurfaceActive.value)
        assertEquals(listOf(true), uiAudioTransitions)

        // Starting and then stopping MainActivity while Bubble B is open toggles appInForeground
        // without dropping uiAudioSurfaceActive.
        tracker.onActivityStarted()
        assertTrue(tracker.appInForeground.value)
        assertTrue(tracker.uiAudioSurfaceActive.value)
        assertEquals(listOf(true), foregroundTransitions)
        assertEquals(listOf(true), uiAudioTransitions)

        tracker.onActivityStopped()
        assertFalse(tracker.appInForeground.value)
        assertTrue(tracker.uiAudioSurfaceActive.value)
        assertEquals(listOf(true, false), foregroundTransitions)
        assertEquals(listOf(true), uiAudioTransitions)

        // Closing the last bubble while MainActivity is stopped deactivates UI audio.
        tracker.onBubbleWindowStopped(bubbleB)
        assertEquals(0, tracker.visibleBubbleCount.value)
        assertFalse(tracker.appInForeground.value)
        assertFalse(tracker.uiAudioSurfaceActive.value)
        assertEquals(listOf(true, false), uiAudioTransitions)

        // Stopping an already-stopped token is a no-op.
        tracker.onBubbleWindowStopped(bubbleB)
        assertEquals(0, tracker.visibleBubbleCount.value)
        assertEquals(listOf(true, false), uiAudioTransitions)
    }

    @Test
    fun powerAndWifiLockManagerScopesWifiLockAndBoundedWakeLockSafely() = runBlocking {
        class FakeWifiLock : WifiLockHandle {
            override var isHeld: Boolean = false
            var acquireCalls = 0
            var releaseCalls = 0
            override fun acquire() {
                isHeld = true
                acquireCalls++
            }
            override fun release() {
                isHeld = false
                releaseCalls++
            }
        }

        class FakeWakeLock : WakeLockHandle {
            override var isHeld: Boolean = false
            val acquiredTimeouts = mutableListOf<Long>()
            var releaseCalls = 0
            override fun acquire(timeoutMs: Long) {
                isHeld = true
                acquiredTimeouts += timeoutMs
            }
            override fun release() {
                isHeld = false
                releaseCalls++
            }
        }

        val fakeWifi = FakeWifiLock()
        val fakeWake = FakeWakeLock()
        var nowMs = 1_000L
        val manager = PowerAndWifiLockManager(
            wifiLockFactory = { fakeWifi },
            wakeLockFactory = { fakeWake },
            clockMs = { nowMs },
        )

        // WifiLock not acquired when disconnected even if keep_wifi_on = true or voiceContinuityActive = true.
        manager.syncWifiLock(keepWifiOn = true, sessionActive = false, voiceContinuityActive = true)
        assertFalse(manager.isWifiLockHeld)
        assertEquals(0, fakeWifi.acquireCalls)

        // Acquired when keep_wifi_on = true and session is active.
        manager.syncWifiLock(keepWifiOn = true, sessionActive = true)
        assertTrue(manager.isWifiLockHeld)
        assertEquals(1, fakeWifi.acquireCalls)

        // Idempotent re-sync does not re-acquire.
        manager.syncWifiLock(keepWifiOn = true, sessionActive = true)
        assertEquals(1, fakeWifi.acquireCalls)

        // Entering idle background AgentPause releases Wi-Fi lock when neither voice continuity nor reconnect is active.
        manager.syncWifiLock(keepWifiOn = true, sessionActive = true, agentPaused = true)
        assertFalse(manager.isWifiLockHeld)
        assertEquals(1, fakeWifi.releaseCalls)

        // Active reconnect window while agentPaused = true reacquires and holds Wi-Fi lock when keep_wifi_on = true.
        manager.syncWifiLock(
            keepWifiOn = true,
            sessionActive = true,
            agentPaused = true,
            reconnectActive = true,
        )
        assertTrue(manager.isWifiLockHeld)
        assertEquals(2, fakeWifi.acquireCalls)

        // Ending reconnect while still idle-paused releases Wi-Fi lock again.
        manager.syncWifiLock(
            keepWifiOn = true,
            sessionActive = true,
            agentPaused = true,
            reconnectActive = false,
        )
        assertFalse(manager.isWifiLockHeld)
        assertEquals(2, fakeWifi.releaseCalls)

        // Starting voice continuity while keep_wifi_on = false acquires Wi-Fi lock even when agentPaused = true.
        manager.syncWifiLock(keepWifiOn = false, sessionActive = true, agentPaused = true, voiceContinuityActive = true)
        assertTrue(manager.isWifiLockHeld)
        assertEquals(3, fakeWifi.acquireCalls)

        // Ending voice continuity while agentPaused = true releases Wi-Fi lock immediately.
        manager.syncWifiLock(keepWifiOn = false, sessionActive = true, agentPaused = true, voiceContinuityActive = false)
        assertFalse(manager.isWifiLockHeld)
        assertEquals(3, fakeWifi.releaseCalls)

        // Returning to foreground (agentPaused = false) reacquires Wi-Fi lock when keep_wifi_on = true.
        manager.syncWifiLock(keepWifiOn = true, sessionActive = true, agentPaused = false)
        assertTrue(manager.isWifiLockHeld)
        assertEquals(4, fakeWifi.acquireCalls)

        // Disconnecting releases Wi-Fi lock even if keep_wifi_on, voiceContinuityActive, and reconnectActive are true.
        manager.syncWifiLock(
            keepWifiOn = true,
            sessionActive = false,
            agentPaused = false,
            voiceContinuityActive = true,
            reconnectActive = true,
        )
        assertFalse(manager.isWifiLockHeld)
        assertEquals(4, fakeWifi.releaseCalls)

        // WakeLock timeout is strictly bounded and a shorter overlapping acquire does NOT
        // overwrite a longer active deadline.
        manager.acquireHandshakeWakeLock("reconnect_window", timeoutMs = 999_999L)
        assertTrue(manager.isWakeLockHeld)
        assertEquals(listOf(PowerAndWifiLockManager.MAX_WAKE_LOCK_TIMEOUT_MS), fakeWake.acquiredTimeouts)

        nowMs += 10_000L
        manager.acquireHandshakeWakeLock("handover_probe", timeoutMs = 100L)
        assertEquals(
            listOf(PowerAndWifiLockManager.MAX_WAKE_LOCK_TIMEOUT_MS),
            fakeWake.acquiredTimeouts,
        )

        // A later acquire whose deadline exceeds the current deadline extends the wake lock.
        nowMs += 20_000L
        manager.acquireHandshakeWakeLock("extended_probe", timeoutMs = 120_000L)
        assertEquals(
            listOf(
                PowerAndWifiLockManager.MAX_WAKE_LOCK_TIMEOUT_MS,
                PowerAndWifiLockManager.MAX_WAKE_LOCK_TIMEOUT_MS,
            ),
            fakeWake.acquiredTimeouts,
        )

        // If the native wake lock expires before release, the next acquire re-acquires it.
        fakeWake.isHeld = false
        nowMs += 1_000L
        manager.acquireHandshakeWakeLock("post_expiry_probe", timeoutMs = 5_000L)
        assertTrue(manager.isWakeLockHeld)
        assertEquals(
            listOf(
                PowerAndWifiLockManager.MAX_WAKE_LOCK_TIMEOUT_MS,
                PowerAndWifiLockManager.MAX_WAKE_LOCK_TIMEOUT_MS,
                PowerAndWifiLockManager.MIN_WAKE_LOCK_TIMEOUT_MS,
            ),
            fakeWake.acquiredTimeouts,
        )

        // Releasing reasons keeps wake lock held until all reasons release.
        manager.releaseHandshakeWakeLock("reconnect_window")
        manager.releaseHandshakeWakeLock("extended_probe")
        manager.releaseHandshakeWakeLock("post_expiry_probe")
        assertTrue(manager.isWakeLockHeld)
        assertEquals(setOf("handover_probe"), manager.activeWakeLockReasons)

        manager.releaseHandshakeWakeLock("handover_probe")
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())

        // withWakeLock releases even when block throws.
        val thrown = runCatching {
            manager.withWakeLock("failing_handshake", timeoutMs = 30_000L) {
                assertTrue(manager.isWakeLockHeld)
                throw IllegalStateException("simulated failure")
            }
        }
        assertTrue(thrown.isFailure)
        assertFalse(manager.isWakeLockHeld)

        // releaseAll() clears both locks unconditionally.
        manager.syncWifiLock(keepWifiOn = true, sessionActive = true)
        manager.acquireHandshakeWakeLock("bg_handshake")
        assertTrue(manager.isWifiLockHeld)
        assertTrue(manager.isWakeLockHeld)
        manager.releaseAll()
        assertFalse(manager.isWifiLockHeld)
        assertFalse(manager.isWakeLockHeld)
    }

    @Test
    fun powerAndWifiLockManagerReferenceCountsOverlappingNetworkHandoverCallers() = runBlocking {
        class FakeWakeLock : WakeLockHandle {
            override var isHeld: Boolean = false
            var acquireCalls = 0
            var releaseCalls = 0
            override fun acquire(timeoutMs: Long) {
                isHeld = true
                acquireCalls++
            }
            override fun release() {
                isHeld = false
                releaseCalls++
            }
        }

        val fakeWake = FakeWakeLock()
        var nowMs = 1_000L
        val manager = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWake },
            clockMs = { nowMs },
        )

        // Two overlapping network_handover callers acquire the same reason.
        manager.acquireHandshakeWakeLock("network_handover")
        nowMs += 1_000L
        manager.acquireHandshakeWakeLock("network_handover")
        assertTrue(manager.isWakeLockHeld)
        assertEquals(setOf("network_handover"), manager.activeWakeLockReasons)
        assertEquals(2, fakeWake.acquireCalls)
        assertEquals(0, fakeWake.releaseCalls)

        // First caller finishes: wake lock MUST remain held for the second caller.
        manager.releaseHandshakeWakeLock("network_handover")
        assertTrue(manager.isWakeLockHeld)
        assertEquals(setOf("network_handover"), manager.activeWakeLockReasons)
        assertEquals(0, fakeWake.releaseCalls)

        // Final caller finishes: wake lock releases cleanly.
        manager.releaseHandshakeWakeLock("network_handover")
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())
        assertEquals(1, fakeWake.releaseCalls)

        // Extra release does not underflow or throw.
        manager.releaseHandshakeWakeLock("network_handover")
        assertFalse(manager.isWakeLockHeld)
        assertEquals(1, fakeWake.releaseCalls)
    }

    @Test
    fun sessionReconnectingWakeLockReleasesOnLoggingOutAndConnectingWithoutLeaking() {
        class FakeWakeLock : WakeLockHandle {
            override var isHeld: Boolean = false
            var acquireCalls = 0
            var releaseCalls = 0
            override fun acquire(timeoutMs: Long) {
                isHeld = true
                acquireCalls++
            }
            override fun release() {
                isHeld = false
                releaseCalls++
            }
        }

        val fakeWake = FakeWakeLock()
        var nowMs = 1_000L
        val manager = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWake },
            clockMs = { nowMs },
        )

        var held = false

        // Repeated RECONNECTING emissions while online only acquire once.
        held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = true, held, manager)
        nowMs += 1_000L
        held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = true, held, manager)
        assertTrue(held)
        assertTrue(manager.isWakeLockHeld)
        assertEquals(setOf(SESSION_RECONNECTING_WAKE_LOCK_REASON), manager.activeWakeLockReasons)
        assertEquals(1, fakeWake.acquireCalls)

        // Transition to LOGGING_OUT releases the wake lock cleanly.
        held = syncReconnectWakeLockForState(ConnectionState.LOGGING_OUT, isOnline = true, held, manager)
        assertFalse(held)
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())
        assertEquals(1, fakeWake.releaseCalls)

        // Re-entering RECONNECTING and transitioning to CONNECTING also releases cleanly.
        nowMs += 1_000L
        held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = true, held, manager)
        assertTrue(held)
        assertTrue(manager.isWakeLockHeld)
        assertEquals(2, fakeWake.acquireCalls)

        held = syncReconnectWakeLockForState(ConnectionState.CONNECTING, isOnline = true, held, manager)
        assertFalse(held)
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())
        assertEquals(2, fakeWake.releaseCalls)

        // Transitioning to CONNECTED and DISCONNECTED when not held does not leak or underflow.
        held = syncReconnectWakeLockForState(ConnectionState.CONNECTED, isOnline = true, held, manager)
        held = syncReconnectWakeLockForState(ConnectionState.DISCONNECTED, isOnline = false, held, manager)
        assertFalse(held)
        assertFalse(manager.isWakeLockHeld)
        assertEquals(2, fakeWake.releaseCalls)
    }

    @Test
    fun sessionReconnectingWakeLockGatesOnConnectivityAndStaysBalancedAcrossRapidFlaps() {
        class FakeWakeLock : WakeLockHandle {
            override var isHeld: Boolean = false
            var acquireCalls = 0
            var releaseCalls = 0
            val acquiredTimeouts = mutableListOf<Long>()
            override fun acquire(timeoutMs: Long) {
                isHeld = true
                acquireCalls++
                acquiredTimeouts += timeoutMs
            }
            override fun release() {
                isHeld = false
                releaseCalls++
            }
        }

        val fakeWake = FakeWakeLock()
        var nowMs = 1_000L
        val manager = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWake },
            clockMs = { nowMs },
        )

        var held = false

        // Entering RECONNECTING while offline must acquire zero partial wake locks.
        held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = false, held, manager)
        nowMs += 1_000L
        held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = false, held, manager)
        assertFalse(held)
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())
        assertEquals(0, fakeWake.acquireCalls)
        assertEquals(0, fakeWake.releaseCalls)

        // Connectivity returns while still RECONNECTING -> acquires bounded wake lock once.
        nowMs += 1_000L
        held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = true, held, manager)
        assertTrue(held)
        assertTrue(manager.isWakeLockHeld)
        assertEquals(setOf(SESSION_RECONNECTING_WAKE_LOCK_REASON), manager.activeWakeLockReasons)
        assertEquals(1, fakeWake.acquireCalls)
        assertEquals(listOf(PowerAndWifiLockManager.DEFAULT_WAKE_LOCK_TIMEOUT_MS), fakeWake.acquiredTimeouts)

        // Connectivity drops mid-recovery while still RECONNECTING -> releases immediately.
        nowMs += 1_000L
        held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = false, held, manager)
        assertFalse(held)
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())
        assertEquals(1, fakeWake.releaseCalls)

        // Rapid online/offline flaps while in RECONNECTING keep reference counting balanced.
        repeat(5) {
            nowMs += 500L
            held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = true, held, manager)
            assertTrue(held)
            assertTrue(manager.isWakeLockHeld)
            nowMs += 500L
            held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = false, held, manager)
            assertFalse(held)
            assertFalse(manager.isWakeLockHeld)
        }
        assertEquals(6, fakeWake.acquireCalls)
        assertEquals(6, fakeWake.releaseCalls)
        assertTrue(manager.activeWakeLockReasons.isEmpty())

        // Final online recovery followed by CONNECTED releases cleanly.
        nowMs += 500L
        held = syncReconnectWakeLockForState(ConnectionState.RECONNECTING, isOnline = true, held, manager)
        assertTrue(held)
        assertTrue(manager.isWakeLockHeld)
        held = syncReconnectWakeLockForState(ConnectionState.CONNECTED, isOnline = true, held, manager)
        assertFalse(held)
        assertFalse(manager.isWakeLockHeld)
        assertEquals(7, fakeWake.acquireCalls)
        assertEquals(7, fakeWake.releaseCalls)
        assertTrue(manager.activeWakeLockReasons.isEmpty())
    }

    @Test
    fun powerAndWifiLockManagerGuardsAcquireFailuresAndClearsExpiredReconnectWithoutWipingOtherReasons() = runBlocking {
        class FakeWakeLock : WakeLockHandle {
            override var isHeld: Boolean = false
            var failAcquire: Boolean = false
            var acquireCalls = 0
            var releaseCalls = 0
            override fun acquire(timeoutMs: Long) {
                acquireCalls++
                if (failAcquire) throw IllegalStateException("wake lock acquire failed")
                isHeld = true
            }
            override fun release() {
                releaseCalls++
                isHeld = false
            }
        }

        val fakeWake = FakeWakeLock()
        var nowMs = 1_000L
        val manager = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWake },
            clockMs = { nowMs },
        )

        // Failed acquire does not leak activeWakeLockReasons.
        fakeWake.failAcquire = true
        manager.acquireHandshakeWakeLock("login_handshake")
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())

        // Releasing an absent reason returns early without disturbing subsequent acquires.
        manager.releaseHandshakeWakeLock("missing_reason")
        assertEquals(0, fakeWake.releaseCalls)

        // Recovering acquire allows withWakeLock to acquire and release early cleanly.
        fakeWake.failAcquire = false
        manager.withWakeLock("doze_exit_probe", timeoutMs = 15_000L) {
            assertTrue(manager.isWakeLockHeld)
            assertEquals(setOf("doze_exit_probe"), manager.activeWakeLockReasons)
        }
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())
        assertEquals(1, fakeWake.releaseCalls)

        // Clearing an expired reconnect reason does not wipe unrelated active reasons.
        nowMs += 1_000L
        val reconnectHeld = syncReconnectWakeLockForState(
            state = ConnectionState.RECONNECTING,
            isOnline = true,
            currentlyHeld = manager.isWakeLockReasonHeld(SESSION_RECONNECTING_WAKE_LOCK_REASON),
            locks = manager,
        )
        assertTrue(reconnectHeld)
        nowMs += 1_000L
        manager.acquireHandshakeWakeLock("network_handover", timeoutMs = 60_000L)
        assertEquals(
            setOf(SESSION_RECONNECTING_WAKE_LOCK_REASON, "network_handover"),
            manager.activeWakeLockReasons,
        )

        // Simulate OS timeout expiry; leaving RECONNECTING clears only session_reconnecting.
        fakeWake.isHeld = false
        val afterLeave = syncReconnectWakeLockForState(
            state = ConnectionState.CONNECTED,
            isOnline = true,
            currentlyHeld = manager.isWakeLockReasonHeld(SESSION_RECONNECTING_WAKE_LOCK_REASON),
            locks = manager,
        )
        assertFalse(afterLeave)
        assertEquals(setOf("network_handover"), manager.activeWakeLockReasons)

        // Releasing the remaining unrelated reason empties the map cleanly.
        manager.releaseHandshakeWakeLock("network_handover")
        assertTrue(manager.activeWakeLockReasons.isEmpty())
    }

    @Test
    fun acquireHandshakeWakeLockReturnsStatusAndFailedOverlappingCallerDoesNotDropActiveLock() = runBlocking {
        // Null factory returns false and leaves active reasons empty.
        val nullFactoryManager = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { null },
        )
        assertFalse(nullFactoryManager.acquireHandshakeWakeLock("login_handshake"))
        assertTrue(nullFactoryManager.activeWakeLockReasons.isEmpty())

        class FakeWakeLock : WakeLockHandle {
            override var isHeld: Boolean = false
            var failAcquire: Boolean = false
            var acquireCalls = 0
            var releaseCalls = 0
            override fun acquire(timeoutMs: Long) {
                acquireCalls++
                if (failAcquire) throw IllegalStateException("wake lock acquire failed")
                isHeld = true
            }

            override fun release() {
                releaseCalls++
                isHeld = false
            }
        }

        val fakeWake = FakeWakeLock()
        var nowMs = 1_000L
        val manager = PowerAndWifiLockManager(
            wifiLockFactory = { null },
            wakeLockFactory = { fakeWake },
            clockMs = { nowMs },
        )

        // Throwing acquire while !isHeld returns false.
        fakeWake.failAcquire = true
        assertFalse(manager.acquireHandshakeWakeLock("login_handshake"))
        assertTrue(manager.activeWakeLockReasons.isEmpty())

        // Caller A acquires "network_handover" successfully.
        fakeWake.failAcquire = false
        assertTrue(manager.acquireHandshakeWakeLock("network_handover", timeoutMs = 30_000L))
        assertTrue(manager.isWakeLockHeld)
        assertEquals(setOf("network_handover"), manager.activeWakeLockReasons)

        // Simulate native lock expiry followed by a failing overlapping withWakeLock caller B
        // on the same reason: B fails to acquire, so B's finally must NOT drop A's reference.
        fakeWake.isHeld = false
        fakeWake.failAcquire = true
        var innerRan = false
        manager.withWakeLock("network_handover", timeoutMs = 30_000L) {
            innerRan = true
        }
        assertTrue(innerRan)
        assertEquals(setOf("network_handover"), manager.activeWakeLockReasons)
        assertEquals(0, fakeWake.releaseCalls)

        // A releasing its own reference now clears the reason cleanly.
        manager.releaseHandshakeWakeLock("network_handover")
        assertTrue(manager.activeWakeLockReasons.isEmpty())

        // Overlapping login_handshake pattern (matching ViewerHost): caller 1 acquires,
        // native lock expires and caller 2's acquire fails -> caller 2 skips release and
        // preserves caller 1's tracked reference.
        fakeWake.failAcquire = false
        val caller1Held = manager.acquireHandshakeWakeLock("login_handshake", timeoutMs = 30_000L)
        assertTrue(caller1Held)
        fakeWake.isHeld = false
        fakeWake.failAcquire = true
        val caller2Held = manager.acquireHandshakeWakeLock("login_handshake", timeoutMs = 30_000L)
        assertFalse(caller2Held)
        if (caller2Held) {
            manager.releaseHandshakeWakeLock("login_handshake")
        }
        assertEquals(setOf("login_handshake"), manager.activeWakeLockReasons)
        if (caller1Held) {
            manager.releaseHandshakeWakeLock("login_handshake")
        }
        assertTrue(manager.activeWakeLockReasons.isEmpty())

        // Edge case: when handle.isHeld is already true and extending the deadline throws,
        // acquireHandshakeWakeLock still returns true and increments the ref-count so the
        // overlapping caller releases only its own reference without dropping the first caller's lock.
        fakeWake.failAcquire = false
        nowMs = 10_000L
        assertTrue(manager.acquireHandshakeWakeLock("login_handshake", timeoutMs = 10_000L))
        assertTrue(manager.isWakeLockHeld)
        fakeWake.failAcquire = true
        nowMs = 15_000L
        manager.withWakeLock("login_handshake", timeoutMs = 60_000L) {
            assertTrue(manager.isWakeLockHeld)
            assertEquals(setOf("login_handshake"), manager.activeWakeLockReasons)
        }
        // First caller's reference and underlying wake lock must still be held.
        assertTrue(manager.isWakeLockHeld)
        assertEquals(setOf("login_handshake"), manager.activeWakeLockReasons)
        assertEquals(0, fakeWake.releaseCalls)

        // First caller releases -> underlying wake lock is now released once.
        manager.releaseHandshakeWakeLock("login_handshake")
        assertFalse(manager.isWakeLockHeld)
        assertTrue(manager.activeWakeLockReasons.isEmpty())
        assertEquals(1, fakeWake.releaseCalls)
    }

    @Test
    fun connectivityObserverRegistersAndUnregistersIdempotentlyAndSignalsHandovers() {
        var registerCount = 0
        var unregisterCount = 0
        var registeredCallback: ConnectivityManager.NetworkCallback? = null

        val registrar = object : AndroidConnectivityObserver.NetworkCallbackRegistrar {
            override fun register(callback: ConnectivityManager.NetworkCallback) {
                registerCount++
                registeredCallback = callback
            }

            override fun unregister(callback: ConnectivityManager.NetworkCallback) {
                unregisterCount++
                if (registeredCallback === callback) registeredCallback = null
            }
        }

        val monitor = BasicNetworkMonitor(initialOnline = true)
        val observer = AndroidConnectivityObserver(
            cm = null,
            networkMonitor = monitor,
            registrar = registrar,
        )

        assertFalse(observer.isRegistered)
        observer.start()
        observer.start() // idempotent
        assertTrue(observer.isRegistered)
        assertEquals(1, registerCount)
        assertTrue(registeredCallback != null)

        // Simulate Wi-Fi -> Cellular handover and offline -> online restoration.
        observer.onNetworkSnapshot(networkHandle = 10L, online = true)
        assertEquals(0L, observer.handoverCount.value)
        observer.onNetworkSnapshot(networkHandle = 20L, online = true)
        assertEquals(1L, observer.handoverCount.value)
        observer.onNetworkSnapshot(networkHandle = 20L, online = false)
        assertFalse(monitor.isOnline.value)
        observer.onNetworkSnapshot(networkHandle = 30L, online = true)
        assertTrue(monitor.isOnline.value)
        assertEquals(2L, observer.handoverCount.value)

        // Unregister on disconnect is idempotent.
        observer.stop()
        observer.stop()
        assertFalse(observer.isRegistered)
        assertEquals(1, unregisterCount)
        assertTrue(registeredCallback == null)

        // Reconnecting re-registers cleanly.
        observer.start()
        assertTrue(observer.isRegistered)
        assertEquals(2, registerCount)
    }

    @Test
    fun disconnectedMediaOnlyModePromotesMediaPlaybackUpgradesOnLoginDemotesOnLogoutAndHonorsTimeout() {
        class FakeMediaIntent(
            private val booleans: Map<String, Boolean> = emptyMap(),
            private val strings: Map<String, String?> = emptyMap(),
            private val ints: Map<String, Int> = emptyMap(),
        ) : Intent() {
            override fun getAction(): String? = null
            override fun hasExtra(name: String?): Boolean = name in booleans || name in strings || name in ints
            override fun getBooleanExtra(name: String?, defaultValue: Boolean): Boolean = booleans[name] ?: defaultValue
            override fun getStringExtra(name: String?): String? = strings[name]
            override fun getIntExtra(name: String?, defaultValue: Int): Int = ints[name] ?: defaultValue
        }

        class RecordingMediaOnlyViewerService : ViewerService() {
            val foregroundCalls = mutableListOf<Pair<Int, Int>>()
            var sessionNotificationCancelledCount = 0
            var mediaNotificationCancelledCount = 0
            var repostMediaNotificationCount = 0
            var releaseMediaSessionCount = 0
            var inPlaceSessionNotifyCount = 0
            val stopSelfStartIds = mutableListOf<Int>()
            val timeoutCallbacks = mutableListOf<Pair<Int, Boolean>>()
            val publishedConnectedStates = mutableListOf<Boolean>()

            override fun currentSdkInt(): Int = Build.VERSION_CODES.VANILLA_ICE_CREAM
            override fun hasRecordAudioPermission(): Boolean = true
            override fun buildNotification(
                context: Context,
                statusText: String,
                voiceActive: Boolean,
                mediaActive: Boolean,
                nowPlaying: String?,
            ): Notification = Notification()

            override fun buildMediaOnlyNotification(
                context: Context,
                nowPlaying: String?,
            ): Notification = Notification()

            override fun startForegroundCompat(notificationId: Int, notification: Notification, fgsType: Int) {
                foregroundCalls += notificationId to fgsType
            }

            override fun stopForegroundCompat(flags: Int) = Unit

            override fun postNotificationInPlace(notification: Notification) {
                inPlaceSessionNotifyCount++
            }

            override fun cancelSessionNotification() {
                sessionNotificationCancelledCount++
            }

            override fun cancelMediaNotification() {
                mediaNotificationCancelledCount++
            }

            override fun repostMediaNotificationAfterSessionPromotion() {
                repostMediaNotificationCount++
            }

            override fun releaseMediaSession() {
                releaseMediaSessionCount++
            }

            override fun requestStopSelf(startId: Int) {
                stopSelfStartIds += startId
            }

            override fun invokeHostForegroundServiceTimeout(timedOutFgsTypes: Int, serviceStopped: Boolean) {
                timeoutCallbacks += timedOutFgsTypes to serviceStopped
            }

            override fun syncWifiLock() = Unit

            override fun logWarning(message: String, error: Throwable?) = Unit

            override fun publishCurrentPresenceSnapshot(forceImmediate: Boolean) {
                publishedConnectedStates += (isRunning && lastConnectionState == ConnectionState.CONNECTED)
            }
        }

        ViewerService.isRunning = false
        ViewerService.clearStopPending()
        ViewerService.activeInstance = null
        val service = RecordingMediaOnlyViewerService()
        try {
            // 1. Disconnected media-only start uses FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK only on ID 4.
            val startResult = service.onStartCommand(
                FakeMediaIntent(
                    booleans = mapOf(
                        ViewerService.EXTRA_ACTIVE_SESSION to false,
                        ViewerService.EXTRA_MEDIA_ONLY to true,
                        ViewerService.EXTRA_MEDIA_ACTIVE to true,
                        ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
                    ),
                    strings = mapOf(
                        ViewerService.EXTRA_STATE to ConnectionState.DISCONNECTED.name,
                        ViewerService.EXTRA_NOW_PLAYING to "SomaFM Groove Salad",
                    ),
                ),
                0,
                1,
            )
            assertEquals(Service.START_NOT_STICKY, startResult)
            assertTrue(ViewerService.isRunning)
            assertTrue(service.mediaOnlyMode)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.currentFgsType)
            assertEquals(
                listOf(ViewerService.MEDIA_NOTIFICATION_ID to ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK),
                service.foregroundCalls,
            )
            assertEquals(1, service.sessionNotificationCancelledCount)
            assertEquals(0, service.inPlaceSessionNotifyCount)
            assertEquals(listOf(false), service.publishedConnectedStates)

            // 2. Logging in during offline playback upgrades in place to remoteMessaging | mediaPlayback on ID 1.
            val upgraded = ViewerService.updateNotification(
                context = service,
                connectionState = ConnectionState.CONNECTED,
                mediaActive = true,
                nowPlaying = "SomaFM Groove Salad",
            )
            assertTrue(upgraded)
            assertFalse(service.mediaOnlyMode)
            assertEquals(
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                service.currentFgsType,
            )
            assertEquals(
                ViewerService.NOTIFICATION_ID to (
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    ),
                service.foregroundCalls.last(),
            )
            assertEquals(1, service.repostMediaNotificationCount)
            assertTrue(service.publishedConnectedStates.last())

            // 3. Logging out while radio plays demotes in place back to mediaPlayback only on ID 4 and clears ID 1.
            val demoted = ViewerService.updateNotification(
                context = service,
                connectionState = ConnectionState.DISCONNECTED,
                mediaActive = true,
                nowPlaying = "SomaFM Groove Salad",
            )
            assertTrue(demoted)
            assertTrue(service.mediaOnlyMode)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.currentFgsType)
            assertEquals(
                ViewerService.MEDIA_NOTIFICATION_ID to ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                service.foregroundCalls.last(),
            )
            assertEquals(2, service.sessionNotificationCancelledCount)
            assertFalse(service.publishedConnectedStates.last())

            // 4. Android 15 onTimeout for MEDIA_PLAYBACK in media-only mode stops service, cancels ID 4, and notifies host.
            service.onTimeout(startId = 9, fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            assertFalse(ViewerService.isRunning)
            assertFalse(service.mediaOnlyMode)
            assertEquals(0, service.currentFgsType)
            assertEquals(1, service.mediaNotificationCancelledCount)
            assertEquals(1, service.releaseMediaSessionCount)
            assertEquals(listOf(9), service.stopSelfStartIds)
            assertEquals(
                listOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK to true),
                service.timeoutCallbacks,
            )
        } finally {
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
        }
    }

    @Test
    fun mediaOnlyPromotionGuardsPreserveStateForwardForegroundEligibleAndRepostMediaNotification() {
        class FakeMediaIntent(
            private val booleans: Map<String, Boolean> = emptyMap(),
            private val strings: Map<String, String?> = emptyMap(),
        ) : Intent() {
            override fun getAction(): String? = null
            override fun hasExtra(name: String?): Boolean = name in booleans || name in strings
            override fun getBooleanExtra(name: String?, defaultValue: Boolean): Boolean = booleans[name] ?: defaultValue
            override fun getStringExtra(name: String?): String? = strings[name]
        }

        class GuardedMediaOnlyViewerService : ViewerService() {
            val foregroundCalls = mutableListOf<Pair<Int, Int>>()
            var sessionNotificationCancelledCount = 0
            var repostMediaNotificationCount = 0
            var inPlaceSessionNotifyCount = 0
            var failNextPromotion: Throwable? = null

            override fun currentSdkInt(): Int = Build.VERSION_CODES.VANILLA_ICE_CREAM
            override fun hasRecordAudioPermission(): Boolean = true
            override fun buildNotification(
                context: Context,
                statusText: String,
                voiceActive: Boolean,
                mediaActive: Boolean,
                nowPlaying: String?,
            ): Notification = Notification()

            override fun buildMediaOnlyNotification(
                context: Context,
                nowPlaying: String?,
            ): Notification = Notification()

            override fun startForegroundCompat(notificationId: Int, notification: Notification, fgsType: Int) {
                failNextPromotion?.let { throw it }
                foregroundCalls += notificationId to fgsType
            }

            override fun stopForegroundCompat(flags: Int) = Unit

            override fun postNotificationInPlace(notification: Notification) {
                inPlaceSessionNotifyCount++
            }

            override fun cancelSessionNotification() {
                sessionNotificationCancelledCount++
            }

            override fun repostMediaNotificationAfterSessionPromotion() {
                repostMediaNotificationCount++
            }

            override fun syncWifiLock() = Unit

            override fun logWarning(message: String, error: Throwable?) = Unit

            override fun publishCurrentPresenceSnapshot(forceImmediate: Boolean) = Unit
        }

        ViewerService.isRunning = false
        ViewerService.clearStopPending()
        ViewerService.activeInstance = null
        val service = GuardedMediaOnlyViewerService()
        try {
            // Start in media-only mode on ID 4.
            val startResult = service.onStartCommand(
                FakeMediaIntent(
                    booleans = mapOf(
                        ViewerService.EXTRA_ACTIVE_SESSION to false,
                        ViewerService.EXTRA_MEDIA_ONLY to true,
                        ViewerService.EXTRA_MEDIA_ACTIVE to true,
                        ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
                    ),
                    strings = mapOf(
                        ViewerService.EXTRA_STATE to ConnectionState.DISCONNECTED.name,
                        ViewerService.EXTRA_NOW_PLAYING to "SomaFM Drone Zone",
                    ),
                ),
                0,
                1,
            )
            assertEquals(Service.START_NOT_STICKY, startResult)
            assertTrue(service.mediaOnlyMode)
            assertEquals(1, service.sessionNotificationCancelledCount)
            assertEquals(0, service.repostMediaNotificationCount)

            // Failed background upgrade via updateNotification must preserve mediaOnlyMode = true and skip media re-post.
            service.failNextPromotion = ForegroundServiceStartNotAllowedException("background blocked")
            assertTrue(
                ViewerService.updateNotification(
                    context = service,
                    connectionState = ConnectionState.CONNECTED,
                    voiceActive = true,
                    mediaActive = true,
                    nowPlaying = "SomaFM Drone Zone",
                    foregroundEligible = false,
                ),
            )
            assertTrue("Failed session promotion must keep mediaOnlyMode=true for retry", service.mediaOnlyMode)
            assertEquals(0, service.repostMediaNotificationCount)

            // Retrying upgrade with foregroundEligible = false succeeds with base remoteMessaging type only and re-posts media ID 4.
            service.failNextPromotion = null
            assertTrue(
                ViewerService.updateNotification(
                    context = service,
                    connectionState = ConnectionState.CONNECTED,
                    voiceActive = true,
                    mediaActive = true,
                    nowPlaying = "SomaFM Drone Zone",
                    foregroundEligible = false,
                ),
            )
            assertFalse(service.mediaOnlyMode)
            assertEquals(
                ViewerService.NOTIFICATION_ID to ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                service.foregroundCalls.last(),
            )
            assertEquals(1, service.repostMediaNotificationCount)

            // Failed demotion to media-only via updateNotification must keep mediaOnlyMode = false and preserve ID 1.
            service.failNextPromotion = ForegroundServiceStartNotAllowedException("media-only blocked")
            assertTrue(
                ViewerService.updateNotification(
                    context = service,
                    connectionState = ConnectionState.DISCONNECTED,
                    mediaActive = true,
                    nowPlaying = "SomaFM Drone Zone",
                ),
            )
            assertFalse("Failed media-only demotion must keep mediaOnlyMode=false", service.mediaOnlyMode)
            assertEquals(1, service.sessionNotificationCancelledCount)

            // Failed demotion to media-only via handleStartCommand must also keep mediaOnlyMode = false and preserve ID 1.
            val failedMediaOnlyStart = service.onStartCommand(
                FakeMediaIntent(
                    booleans = mapOf(
                        ViewerService.EXTRA_ACTIVE_SESSION to false,
                        ViewerService.EXTRA_MEDIA_ONLY to true,
                        ViewerService.EXTRA_MEDIA_ACTIVE to true,
                    ),
                    strings = mapOf(
                        ViewerService.EXTRA_STATE to ConnectionState.DISCONNECTED.name,
                        ViewerService.EXTRA_NOW_PLAYING to "SomaFM Drone Zone",
                    ),
                ),
                0,
                2,
            )
            assertEquals(Service.START_NOT_STICKY, failedMediaOnlyStart)
            assertFalse("Failed handleStartCommand media-only promotion must keep mediaOnlyMode=false", service.mediaOnlyMode)
            assertEquals(1, service.sessionNotificationCancelledCount)

            // Succeeding demotion to media-only sets mediaOnlyMode = true and cancels ID 1.
            service.failNextPromotion = null
            assertTrue(
                ViewerService.updateNotification(
                    context = service,
                    connectionState = ConnectionState.DISCONNECTED,
                    mediaActive = true,
                    nowPlaying = "SomaFM Drone Zone",
                ),
            )
            assertTrue(service.mediaOnlyMode)
            assertEquals(2, service.sessionNotificationCancelledCount)

            // Failed session upgrade via handleStartCommand must keep mediaOnlyMode = true and skip media re-post.
            service.failNextPromotion = ForegroundServiceStartNotAllowedException("session start blocked")
            val failedSessionStart = service.onStartCommand(
                FakeMediaIntent(
                    booleans = mapOf(
                        ViewerService.EXTRA_ACTIVE_SESSION to true,
                        ViewerService.EXTRA_MEDIA_ACTIVE to true,
                        ViewerService.EXTRA_FOREGROUND_ELIGIBLE to false,
                    ),
                    strings = mapOf(
                        ViewerService.EXTRA_STATE to ConnectionState.CONNECTED.name,
                        ViewerService.EXTRA_NOW_PLAYING to "SomaFM Drone Zone",
                    ),
                ),
                0,
                3,
            )
            assertEquals(Service.START_NOT_STICKY, failedSessionStart)
            assertTrue("Failed handleStartCommand session promotion must keep mediaOnlyMode=true", service.mediaOnlyMode)
            assertEquals(1, service.repostMediaNotificationCount)

            // Succeeding session upgrade via handleStartCommand flips mediaOnlyMode = false and re-posts media ID 4.
            service.failNextPromotion = null
            val succeededSessionStart = service.onStartCommand(
                FakeMediaIntent(
                    booleans = mapOf(
                        ViewerService.EXTRA_ACTIVE_SESSION to true,
                        ViewerService.EXTRA_MEDIA_ACTIVE to true,
                        ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
                    ),
                    strings = mapOf(
                        ViewerService.EXTRA_STATE to ConnectionState.CONNECTED.name,
                        ViewerService.EXTRA_NOW_PLAYING to "SomaFM Drone Zone",
                    ),
                ),
                0,
                4,
            )
            assertEquals(Service.START_NOT_STICKY, succeededSessionStart)
            assertFalse(service.mediaOnlyMode)
            assertEquals(2, service.repostMediaNotificationCount)
        } finally {
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
        }
    }

    @Test
    fun notificationDisconnectPreservesActiveMediaAndCancelsOrHandlesFallback() {
        class FakeDisconnectMediaIntent(
            private val fakeAction: String? = null,
            private val booleans: Map<String, Boolean> = emptyMap(),
            private val strings: Map<String, String?> = emptyMap(),
            private val ints: Map<String, Int> = emptyMap(),
        ) : Intent() {
            override fun getAction(): String? = fakeAction
            override fun hasExtra(name: String?): Boolean = name in booleans || name in strings || name in ints
            override fun getBooleanExtra(name: String?, defaultValue: Boolean): Boolean = booleans[name] ?: defaultValue
            override fun getStringExtra(name: String?): String? = strings[name]
            override fun getIntExtra(name: String?, defaultValue: Int): Int = ints[name] ?: defaultValue
        }

        class RecordingDisconnectMediaViewerService(
            var activeMediaStream: Boolean = true,
            var rejectMediaOnlyPromotion: Boolean = false,
        ) : ViewerService() {
            val foregroundCalls = mutableListOf<Pair<Int, Int>>()
            val builtNotifications = mutableListOf<Triple<String, Boolean, String?>>()
            var sessionNotificationCancelledCount = 0
            var mediaNotificationCancelledCount = 0
            var releaseMediaSessionCount = 0
            var inPlaceSessionNotifyCount = 0
            var hostLogoutCount = 0
            var offlinePresenceCount = 0
            var releaseLocksCount = 0
            var scheduledFallbackAction: Runnable? = null
            var cancelFallbackCount = 0
            val stopSelfStartIds = mutableListOf<Int>()

            override fun currentSdkInt(): Int = Build.VERSION_CODES.VANILLA_ICE_CREAM
            override fun hasRecordAudioPermission(): Boolean = true
            override fun hasLiveHost(): Boolean = true
            override fun hasActiveMediaStream(): Boolean = activeMediaStream
            override fun invokeHostLogout() {
                hostLogoutCount++
            }

            override fun buildNotification(
                context: Context,
                statusText: String,
                voiceActive: Boolean,
                mediaActive: Boolean,
                nowPlaying: String?,
            ): Notification {
                builtNotifications += Triple(statusText, mediaActive, nowPlaying)
                return Notification()
            }

            override fun buildMediaOnlyNotification(
                context: Context,
                nowPlaying: String?,
            ): Notification = Notification()

            override fun startForegroundCompat(notificationId: Int, notification: Notification, fgsType: Int) {
                if (rejectMediaOnlyPromotion &&
                    notificationId == MEDIA_NOTIFICATION_ID &&
                    fgsType == ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                ) {
                    throw SecurityException("media playback promotion rejected")
                }
                foregroundCalls += notificationId to fgsType
            }

            override fun stopForegroundCompat(flags: Int) = Unit

            override fun postNotificationInPlace(notification: Notification) {
                inPlaceSessionNotifyCount++
            }

            override fun cancelSessionNotification() {
                sessionNotificationCancelledCount++
            }

            override fun cancelMediaNotification() {
                mediaNotificationCancelledCount++
            }

            override fun releaseMediaSession() {
                releaseMediaSessionCount++
            }

            override fun publishOfflinePresence() {
                offlinePresenceCount++
            }

            override fun releaseLocks() {
                releaseLocksCount++
            }

            override fun scheduleDisconnectFallback(delayMs: Long, action: Runnable) {
                cancelDisconnectFallback()
                scheduledFallbackAction = action
            }

            override fun cancelDisconnectFallback() {
                if (scheduledFallbackAction != null) {
                    cancelFallbackCount++
                }
                scheduledFallbackAction = null
            }

            override fun requestStopSelf(startId: Int) {
                stopSelfStartIds += startId
            }

            override fun syncWifiLock() = Unit

            override fun logWarning(message: String, error: Throwable?) = Unit

            override fun publishCurrentPresenceSnapshot(forceImmediate: Boolean) = Unit
        }

        fun startConnectedWithMedia(service: RecordingDisconnectMediaViewerService, startId: Int) {
            val res = service.onStartCommand(
                FakeDisconnectMediaIntent(
                    booleans = mapOf(
                        ViewerService.EXTRA_ACTIVE_SESSION to true,
                        ViewerService.EXTRA_MEDIA_ACTIVE to true,
                        ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
                    ),
                    strings = mapOf(
                        ViewerService.EXTRA_STATE to ConnectionState.CONNECTED.name,
                        ViewerService.EXTRA_STATUS to "Connected",
                        ViewerService.EXTRA_NOW_PLAYING to "SomaFM Groove Salad",
                    ),
                ),
                0,
                startId,
            )
            assertEquals(Service.START_NOT_STICKY, res)
            assertTrue(ViewerService.isRunning)
        }

        try {
            // 1. ACTION_DISCONNECT with active media preserves MediaSession & media notification,
            //    and demotion to mediaOnlyMode via updateNotification cancels the fallback timer.
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
            val demoteService = RecordingDisconnectMediaViewerService(activeMediaStream = true)
            startConnectedWithMedia(demoteService, startId = 10)

            val disconnectRes = demoteService.onStartCommand(
                FakeDisconnectMediaIntent(fakeAction = ViewerService.ACTION_DISCONNECT),
                0,
                11,
            )
            assertEquals(Service.START_NOT_STICKY, disconnectRes)
            assertEquals(1, demoteService.hostLogoutCount)
            assertEquals(0, demoteService.mediaNotificationCancelledCount)
            assertEquals(0, demoteService.releaseMediaSessionCount)
            assertTrue(demoteService.lastMediaActive)
            assertEquals("SomaFM Groove Salad", demoteService.lastNowPlaying)
            assertEquals(
                Triple(ViewerService.DISCONNECTING_STATUS, true, "SomaFM Groove Salad"),
                demoteService.builtNotifications.last(),
            )
            assertTrue(demoteService.scheduledFallbackAction != null)

            val demoted = ViewerService.updateNotification(
                context = demoteService,
                connectionState = ConnectionState.DISCONNECTED,
                mediaActive = true,
                nowPlaying = "SomaFM Groove Salad",
            )
            assertTrue(demoted)
            assertTrue(demoteService.mediaOnlyMode)
            assertTrue(ViewerService.isRunning)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, demoteService.currentFgsType)
            assertEquals(
                ViewerService.MEDIA_NOTIFICATION_ID to ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                demoteService.foregroundCalls.last(),
            )
            assertEquals(1, demoteService.sessionNotificationCancelledCount)
            assertTrue(demoteService.scheduledFallbackAction == null)
            assertEquals(1, demoteService.cancelFallbackCount)
            assertTrue(demoteService.stopSelfStartIds.isEmpty())

            // 2. Stalled logout fallback with active media transitions to mediaOnlyMode instead of stopping.
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
            val stalledActiveService = RecordingDisconnectMediaViewerService(activeMediaStream = true)
            startConnectedWithMedia(stalledActiveService, startId = 20)
            val _ = stalledActiveService.onStartCommand(
                FakeDisconnectMediaIntent(fakeAction = ViewerService.ACTION_DISCONNECT),
                0,
                21,
            )
            val activeFallback = requireNotNull(stalledActiveService.scheduledFallbackAction)
            activeFallback.run()
            assertTrue(ViewerService.isRunning)
            assertTrue(stalledActiveService.mediaOnlyMode)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, stalledActiveService.currentFgsType)
            assertEquals(
                ViewerService.MEDIA_NOTIFICATION_ID to ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                stalledActiveService.foregroundCalls.last(),
            )
            assertEquals(1, stalledActiveService.sessionNotificationCancelledCount)
            assertEquals(0, stalledActiveService.mediaNotificationCancelledCount)
            assertEquals(0, stalledActiveService.releaseMediaSessionCount)
            assertEquals(1, stalledActiveService.offlinePresenceCount)
            assertEquals(1, stalledActiveService.releaseLocksCount)
            assertTrue(stalledActiveService.stopSelfStartIds.isEmpty())

            // 3. Stalled logout fallback falls back to stopping service if media-only promotion fails.
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
            val failedPromotionService = RecordingDisconnectMediaViewerService(
                activeMediaStream = true,
                rejectMediaOnlyPromotion = true,
            )
            startConnectedWithMedia(failedPromotionService, startId = 30)
            val _ = failedPromotionService.onStartCommand(
                FakeDisconnectMediaIntent(fakeAction = ViewerService.ACTION_DISCONNECT),
                0,
                31,
            )
            val failedFallback = requireNotNull(failedPromotionService.scheduledFallbackAction)
            failedFallback.run()
            assertFalse(ViewerService.isRunning)
            assertFalse(failedPromotionService.mediaOnlyMode)
            assertEquals(1, failedPromotionService.mediaNotificationCancelledCount)
            assertEquals(1, failedPromotionService.releaseMediaSessionCount)
            assertEquals(1, failedPromotionService.offlinePresenceCount)
            assertEquals(1, failedPromotionService.releaseLocksCount)
            assertEquals(listOf(31), failedPromotionService.stopSelfStartIds)

            // 4. Stalled logout fallback stops service when media stream is no longer active.
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
            val inactiveFallbackService = RecordingDisconnectMediaViewerService(activeMediaStream = true)
            startConnectedWithMedia(inactiveFallbackService, startId = 40)
            val _ = inactiveFallbackService.onStartCommand(
                FakeDisconnectMediaIntent(fakeAction = ViewerService.ACTION_DISCONNECT),
                0,
                41,
            )
            inactiveFallbackService.activeMediaStream = false
            val inactiveFallback = requireNotNull(inactiveFallbackService.scheduledFallbackAction)
            inactiveFallback.run()
            assertFalse(ViewerService.isRunning)
            assertEquals(1, inactiveFallbackService.mediaNotificationCancelledCount)
            assertEquals(1, inactiveFallbackService.releaseMediaSessionCount)
            assertEquals(listOf(41), inactiveFallbackService.stopSelfStartIds)

            // 5. ACTION_DISCONNECT tears down media and stops when MEDIA_PLAYBACK FGS has timed out.
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
            val timedOutService = RecordingDisconnectMediaViewerService(activeMediaStream = true)
            startConnectedWithMedia(timedOutService, startId = 50)
            timedOutService.timedOutFgsTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            val _ = timedOutService.onStartCommand(
                FakeDisconnectMediaIntent(fakeAction = ViewerService.ACTION_DISCONNECT),
                0,
                51,
            )
            assertEquals(1, timedOutService.mediaNotificationCancelledCount)
            assertEquals(1, timedOutService.releaseMediaSessionCount)
            assertFalse(timedOutService.lastMediaActive)
            assertEquals(null, timedOutService.lastNowPlaying)
            val timedOutFallback = requireNotNull(timedOutService.scheduledFallbackAction)
            timedOutFallback.run()
            assertFalse(ViewerService.isRunning)
            assertEquals(listOf(51), timedOutService.stopSelfStartIds)
        } finally {
            ViewerService.isRunning = false
            ViewerService.clearStopPending()
            ViewerService.activeInstance = null
        }
    }

    @Test
    fun reconcileForegroundServiceOnForegroundReturnHandlesDisconnectedMediaActive() {
        val starts = mutableListOf<String>()
        val syncs = mutableListOf<String>()

        assertFalse(
            reconcileForegroundServiceOnForegroundReturn(
                connectionState = ConnectionState.DISCONNECTED,
                serviceRunning = false,
                mediaActive = false,
                onStartService = { starts += it },
                onSync = { syncs += it },
            ),
        )
        assertTrue(starts.isEmpty())
        assertTrue(syncs.isEmpty())

        assertTrue(
            reconcileForegroundServiceOnForegroundReturn(
                connectionState = ConnectionState.DISCONNECTED,
                serviceRunning = false,
                mediaActive = true,
                onStartService = { starts += it },
                onSync = { syncs += it },
            ),
        )
        assertEquals(listOf("Music playing"), starts)
        assertEquals(listOf("Music playing"), syncs)

        assertTrue(
            reconcileForegroundServiceOnForegroundReturn(
                connectionState = ConnectionState.LOGGING_OUT,
                serviceRunning = true,
                mediaActive = true,
                onStartService = { starts += it },
                onSync = { syncs += it },
            ),
        )
        assertEquals(listOf("Music playing"), starts)
        assertEquals(listOf("Music playing", "Music playing"), syncs)
    }
}
