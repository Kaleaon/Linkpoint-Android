package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import java.util.UUID

/**
 * Behavioral Robolectric tests verifying that all primary teardown paths route through the
 * centralized companion-aware guard in [ViewerHost.stopSessionForegroundService], retaining
 * [ViewerService], [BackgroundKeepaliveScheduler], [AndroidConnectivityObserver], and
 * [PowerAndWifiLockManager] while any companion alt is active or auto-reconnecting, and tearing
 * them down immediately once the final session disconnects.
 */
@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class CompanionStopServiceGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class TestActionDisconnectViewerService : ViewerService() {
        override fun buildNotification(
            context: Context,
            statusText: String,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
        ): android.app.Notification = android.app.Notification()
    }

    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        ViewerService.isRunning = false
        ViewerService.clearStopPending()
        ViewerService.activeInstance = null
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            runBlocking { host.companionSessionManager.disconnectAll() }
            host.close()
        }
        createdHosts.clear()
        ViewerService.isRunning = false
        ViewerService.clearStopPending()
        ViewerService.activeInstance = null
    }

    private fun createHost(name: String): Pair<Application, ViewerHost> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("companion_stop_guard_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD).apply {
            keepWifiOn = true
        }
        val host = ViewerHost(app, prefs).also { createdHosts += it }
        // Keep companion login coroutines deterministically suspended in CONNECTING state
        // so offline sandbox environments cannot fail the background login and auto-teardown
        // the companion session mid-assertion.
        val stubLoginAction: suspend (Grid, SavedAccountProfile, String, String, EndpointPolicy) -> LoginResult = { _, _, _, _, _ ->
            awaitCancellation()
        }
        CompanionSessionManager::class.java.getDeclaredField("loginAction").apply {
            isAccessible = true
            set(host.companionSessionManager, stubLoginAction)
        }
        return app to host
    }

    private fun startActiveCompanion(host: ViewerHost): String {
        val profile = SavedAccountProfile(
            gridKey = Grid.OSGRID.key,
            gridLabel = Grid.OSGRID.label,
            residentName = "Companion Alt ${UUID.randomUUID().toString().take(8)}",
        )
        val started = host.companionSessionManager.startCompanion(
            profile = profile,
            grid = Grid.OSGRID,
            password = "companion-password",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue("Expected companion session to start", started is CompanionStartResult.Started)
        assertTrue(host.companionSessionManager.hasActiveCompanionSessions())
        return (started as CompanionStartResult.Started).accountScope
    }

    private fun drainStoppedServices(app: Application): List<Intent> {
        val shadowApp = shadowOf(app)
        return buildList {
            while (true) {
                val next = shadowApp.nextStoppedService ?: break
                add(next)
            }
        }
    }

    private fun assertSharedResourcesRetained(
        app: Application,
        host: ViewerHost,
        scenario: String,
    ) {
        assertFalse("$scenario must not mark ViewerService.stopPending", ViewerService.stopPending)
        val stopped = drainStoppedServices(app)
        assertTrue(
            "$scenario must not call stopService(ViewerService); stopped=$stopped",
            stopped.none { it.component?.className == ViewerService::class.java.name },
        )
        val observer = host.connectivityObserver
        if (observer != null) {
            assertTrue("$scenario must keep connectivityObserver registered", observer.isRegistered)
        }
        assertTrue("$scenario must keep Wi-Fi lock held for active companion", host.powerAndWifiLocks.isWifiLockHeld)
    }

    @Test
    fun primaryTeardownPathsRetainServiceAndSharedResourcesWhileCompanionIsActive() {
        val (app, host) = createHost("active_companion")
        val _ = startActiveCompanion(host)
        ViewerService.isRunning = true
        ViewerService.clearStopPending()
        host.connectivityObserver?.start()
        host.syncPowerWifiLock()
        host.syncBackgroundKeepalive()
        val _ = drainStoppedServices(app)

        // 1. Primary DISCONNECTED (!willAutoReconnect) / exhausted reconnect teardown
        host.stopSessionForegroundService()
        assertSharedResourcesRetained(app, host, "primary DISCONNECTED")

        // 2. Primary kick teardown
        host.stopSessionForegroundService(primaryConnectionState = ConnectionState.DISCONNECTED)
        assertSharedResourcesRetained(app, host, "primary kick")

        // 3. Primary cancelLogin()
        host.cancelLogin()
        assertSharedResourcesRetained(app, host, "cancelLogin()")

        // 4. Primary abortInFlightLindenLoginAndConnection()
        val abortJob = host.abortInFlightLindenLoginAndConnection()
        runBlocking { abortJob?.join() }
        assertSharedResourcesRetained(app, host, "abortInFlightLindenLoginAndConnection()")

        // 5. Primary cancelAutoReconnect()
        host.cancelAutoReconnect()
        assertSharedResourcesRetained(app, host, "cancelAutoReconnect()")

        // 6. Primary MFA demand (LoginUi.NeedsMfa + stopSessionForegroundService + finally syncPowerWifiLock)
        host.loginUi.value = LoginUi.NeedsMfa(message = "Enter 2FA code")
        host.stopSessionForegroundService(primaryAutoReconnectActive = false)
        host.syncPowerWifiLock()
        assertSharedResourcesRetained(app, host, "LoginUi.NeedsMfa")

        // 7. Primary permanent auto-reconnect failure
        host.stopSessionForegroundService(primaryAutoReconnectActive = false)
        assertSharedResourcesRetained(app, host, "onPermanentFailure")
    }

    @Test
    fun primaryTeardownRetainsServiceAndKeepaliveWhileCompanionIsAutoReconnecting(): Unit = runBlocking {
        val (app, host) = createHost("reconnecting_companion")
        ViewerService.isRunning = true
        val scopeKey = startActiveCompanion(host)
        host.connectivityObserver?.start()

        val companionsField = CompanionSessionManager::class.java.getDeclaredField("companions")
        companionsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val companions = companionsField.get(host.companionSessionManager) as Map<String, Any>
        val managed = checkNotNull(companions[scopeKey]) { "Expected ManagedCompanion for $scopeKey" }
        val connectJobField = managed::class.java.getDeclaredField("connectJob")
        connectJobField.isAccessible = true
        (connectJobField.get(managed) as? kotlinx.coroutines.Job)?.cancel()
        val stateField = managed::class.java.getDeclaredField("connectionState")
        stateField.isAccessible = true
        stateField.set(managed, ConnectionState.DISCONNECTED)
        val controllerField = managed::class.java.getDeclaredField("autoReconnectController")
        controllerField.isAccessible = true
        val companionController = controllerField.get(managed) as AutoReconnectController

        val gate = CompletableDeferred<Unit>()
        val started = companionController.start(
            shouldContinue = { true },
            attemptReconnect = {
                gate.await()
                ReconnectAttemptResult.ABORT
            },
        )
        assertTrue(started)
        withTimeout(5_000L) {
            val _ = companionController.state.first { it !is AutoReconnectState.Idle && it !is AutoReconnectState.Exhausted }
        }
        assertTrue(host.companionSessionManager.hasActiveAutoReconnect())

        ViewerService.clearStopPending()
        val _ = drainStoppedServices(app)

        // Primary teardown paths must retain ViewerService while companion auto-reconnect is active.
        host.stopSessionForegroundService()
        host.stopSessionForegroundService(hasActiveCompanionSessions = false, hasCompanionAutoReconnect = true)
        host.cancelLogin()
        host.cancelAutoReconnect()
        host.stopSessionForegroundService(primaryAutoReconnectActive = false)

        assertFalse("ViewerService.stopPending must remain false while companion auto-reconnects", ViewerService.stopPending)
        val stopped = drainStoppedServices(app)
        assertTrue(
            "stopService(ViewerService) must not be called while companion auto-reconnects",
            stopped.none { it.component?.className == ViewerService::class.java.name },
        )
        val observer = host.connectivityObserver
        if (observer != null) {
            assertTrue("connectivityObserver must remain registered while companion auto-reconnects", observer.isRegistered)
        }

        // ViewerService.hasActiveCompanionSessions() must also recognize auto-reconnecting companions
        // so ACTION_DISCONNECT fallback timer stays aligned.
        val hostProviderField = ViewerHostBridge::class.java.getDeclaredField("hostOrNullProviderImpl")
        hostProviderField.isAccessible = true
        val previousProvider = hostProviderField.get(ViewerHostBridge)
        try {
            hostProviderField.set(ViewerHostBridge, { _: Context -> host })
            val service = Robolectric.buildService(ViewerService::class.java).get()
            assertTrue(
                "ViewerService.hasActiveCompanionSessions() must return true while a companion is auto-reconnecting",
                service.hasActiveCompanionSessions(),
            )
        } finally {
            hostProviderField.set(ViewerHostBridge, previousProvider)
        }

        companionController.cancel()
        val _ = gate.complete(Unit)
    }

    @Test
    fun disconnectingLastRemainingSessionStopsServiceAndReleasesAllSharedResources(): Unit = runBlocking {
        val (app, host) = createHost("final_teardown")
        ViewerService.isRunning = true
        val _ = startActiveCompanion(host)
        host.connectivityObserver?.start()
        host.syncPowerWifiLock()
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)
        val _ = drainStoppedServices(app)

        // Primary teardown while companion is active retains service.
        host.stopSessionForegroundService()
        assertFalse(ViewerService.stopPending)
        assertNull(shadowOf(app).nextStoppedService)

        // Now disconnect the last remaining companion; onCompanionStateChanged routes through
        // stopSessionForegroundService() and tears down ViewerService and shared resources.
        host.companionSessionManager.disconnectAll()
        assertFalse(host.companionSessionManager.hasActiveCompanionSessions())
        assertFalse(host.companionSessionManager.hasActiveAutoReconnect())

        assertTrue("Disconnecting final companion must mark ViewerService.stopPending", ViewerService.stopPending)
        val stopped = drainStoppedServices(app)
        assertNotNull(
            "Disconnecting final companion must call stopService(ViewerService)",
            stopped.firstOrNull { it.component?.className == ViewerService::class.java.name },
        )
        assertFalse("backgroundKeepaliveScheduler must not remain armed after teardown", host.backgroundKeepaliveScheduler.isArmed)
        val observer = host.connectivityObserver
        if (observer != null) {
            assertFalse("connectivityObserver must be stopped after teardown", observer.isRegistered)
        }
        assertFalse("Wi-Fi lock must be released after teardown", host.powerAndWifiLocks.isWifiLockHeld)
    }

    @Test
    fun singleAccountPrimaryTeardownStopsServiceImmediately() {
        val (app, host) = createHost("single_account")
        ViewerService.isRunning = true
        host.connectivityObserver?.start()
        host.syncPowerWifiLock(state = ConnectionState.CONNECTED)
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)
        val _ = drainStoppedServices(app)

        // Single-account primary cancelLogin() with no companions must immediately tear down.
        host.cancelLogin()

        assertTrue("Single-account teardown must mark ViewerService.stopPending", ViewerService.stopPending)
        val stopped = drainStoppedServices(app)
        assertTrue(
            "Single-account teardown must stop ViewerService",
            stopped.any { it.component?.className == ViewerService::class.java.name },
        )
        assertFalse(host.backgroundKeepaliveScheduler.isArmed)
        val observer = host.connectivityObserver
        if (observer != null) {
            assertFalse(observer.isRegistered)
        }
        assertFalse(host.powerAndWifiLocks.isWifiLockHeld)
    }

    @Test
    fun primaryLogoutAndHandoffRetainActiveCompanionsWhileDisconnectAllSessionsStopsService(): Unit = runBlocking {
        val (app, host) = createHost("disconnect_all_vs_primary_logout")
        val _ = startActiveCompanion(host)
        ViewerService.isRunning = true
        ViewerService.clearStopPending()
        host.connectivityObserver?.start()
        host.syncPowerWifiLock()
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)
        val _ = drainStoppedServices(app)

        // In-app ViewerHost.logout() must keep companion sessions connected and retain ViewerService.
        host.logout()
        val logoutJobField = ViewerHost::class.java.getDeclaredField("logoutJob").apply { isAccessible = true }
        (logoutJobField.get(host) as? kotlinx.coroutines.Job)?.join()
        assertTrue("Primary logout() must leave active companions connected", host.companionSessionManager.hasActiveCompanionSessions())
        assertSharedResourcesRetained(app, host, "ViewerHost.logout()")

        // logoutForHandoff() must also keep companion sessions connected and retain ViewerService.
        val handoffCompleted = host.logoutForHandoff(timeoutMs = 1_000L)
        assertTrue(handoffCompleted)
        assertTrue("logoutForHandoff() must leave active companions connected", host.companionSessionManager.hasActiveCompanionSessions())
        assertSharedResourcesRetained(app, host, "ViewerHost.logoutForHandoff()")

        // Full teardown via disconnectAllSessions() must disconnect all companions and stop ViewerService.
        host.disconnectAllSessions()
        (logoutJobField.get(host) as? kotlinx.coroutines.Job)?.join()

        assertFalse("disconnectAllSessions() must disconnect all companions", host.companionSessionManager.hasActiveCompanionSessions())
        assertFalse("disconnectAllSessions() must cancel companion auto-reconnect", host.companionSessionManager.hasActiveAutoReconnect())
        assertTrue("disconnectAllSessions() must mark ViewerService.stopPending", ViewerService.stopPending)
        val stopped = drainStoppedServices(app)
        assertNotNull(
            "disconnectAllSessions() must call stopService(ViewerService)",
            stopped.firstOrNull { it.component?.className == ViewerService::class.java.name },
        )
        assertFalse("disconnectAllSessions() must release Wi-Fi lock", host.powerAndWifiLocks.isWifiLockHeld)
    }

    @Test
    fun actionDisconnectRoutesToDisconnectAllSessionsInCompanionOnlyMode(): Unit = runBlocking {
        val (app, host) = createHost("action_disconnect_companion_only")
        ViewerService.isRunning = true
        val _ = startActiveCompanion(host)
        host.connectivityObserver?.start()
        host.syncPowerWifiLock()
        val _ = drainStoppedServices(app)

        val hostProviderField = ViewerHostBridge::class.java.getDeclaredField("hostOrNullProviderImpl").apply {
            isAccessible = true
        }
        val previousProvider = hostProviderField.get(ViewerHostBridge)
        try {
            hostProviderField.set(ViewerHostBridge, { _: Context -> host })
            val service = Robolectric.buildService(TestActionDisconnectViewerService::class.java).get()
            ViewerService.activeInstance = service
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val _ = service.onStartCommand(Intent(ViewerService.ACTION_DISCONNECT), 0, 101)
            }

            val logoutJobField = ViewerHost::class.java.getDeclaredField("logoutJob").apply { isAccessible = true }
            (logoutJobField.get(host) as? kotlinx.coroutines.Job)?.join()

            assertFalse(
                "ACTION_DISCONNECT must disconnect companion-only sessions",
                host.companionSessionManager.hasActiveCompanionSessions(),
            )
            assertFalse(
                "ACTION_DISCONNECT must cancel companion auto-reconnect",
                host.companionSessionManager.hasActiveAutoReconnect(),
            )
            assertTrue("ACTION_DISCONNECT must mark ViewerService.stopPending", ViewerService.stopPending)
            val stopped = drainStoppedServices(app)
            assertNotNull(
                "ACTION_DISCONNECT must stop ViewerService after companion-only teardown",
                stopped.firstOrNull { it.component?.className == ViewerService::class.java.name },
            )
        } finally {
            hostProviderField.set(ViewerHostBridge, previousProvider)
        }
    }

    @Test
    fun logoutWithPausedCustomRadioStreamClearsContinuityAndStopsViewerService(): Unit = runBlocking {
        val (app, host) = createHost("logout_paused_custom_radio")
        val customUrl = "https://radio.example/paused-logout.mp3"
        val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val sessionState = sessionStateField.get(host.session) as MutableStateFlow<ConnectionState>
        host.setAudio { it.copy(muteWhenMinimized = false) }
        sessionState.value = ConnectionState.CONNECTED
        host.parcelAudio.setCustomMusicUrl(customUrl)
        withTimeout(5_000L) {
            val _ = host.parcelAudio.state.first { it.isAnyStreamActive && it.mediaContinuityActive }
        }

        // Pause the custom radio stream while connected: continuity stays active in-world, but stream is not active.
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            host.parcelAudio.pauseFromMediaControls()
        }
        withTimeout(5_000L) {
            val _ = host.parcelAudio.state.first { !it.isAnyStreamActive && it.mediaContinuityActive }
        }

        ViewerService.isRunning = true
        host.connectivityObserver?.start()
        val _ = drainStoppedServices(app)

        // Logout with a paused custom radio stream must clear mediaContinuityActive and stop ViewerService.
        host.logout()
        val logoutJobField = ViewerHost::class.java.getDeclaredField("logoutJob").apply { isAccessible = true }
        (logoutJobField.get(host) as? kotlinx.coroutines.Job)?.join()

        assertFalse(
            "Logout with paused custom radio stream must clear mediaContinuityActive",
            host.parcelAudio.state.value.mediaContinuityActive,
        )
        assertFalse(host.parcelAudio.state.value.isAnyStreamActive)
        assertNull(
            "Logout with paused custom radio stream must keep MediaSession released",
            host.parcelAudio.activeMediaSession,
        )
        assertTrue(
            "Logout must preserve saved customMusicUrl preference",
            host.parcelAudio.state.value.customMusicUrl == customUrl,
        )
        assertTrue("Logout with paused custom radio stream must mark ViewerService.stopPending", ViewerService.stopPending)
        val stopped = drainStoppedServices(app)
        assertNotNull(
            "Logout with paused custom radio stream must call stopService(ViewerService)",
            stopped.firstOrNull { it.component?.className == ViewerService::class.java.name },
        )
    }

    @Test
    fun logoutWithPlayingCustomRadioStreamRetainsContinuityAndViewerService(): Unit = runBlocking {
        val (app, host) = createHost("logout_playing_custom_radio")
        val customUrl = "https://radio.example/playing-logout.mp3"
        val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val sessionState = sessionStateField.get(host.session) as MutableStateFlow<ConnectionState>
        host.setAudio { it.copy(muteWhenMinimized = false) }
        sessionState.value = ConnectionState.CONNECTED
        host.parcelAudio.setCustomMusicUrl(customUrl)
        withTimeout(5_000L) {
            val _ = host.parcelAudio.state.first { it.isAnyStreamActive && it.mediaContinuityActive }
        }

        ViewerService.isRunning = true
        host.connectivityObserver?.start()
        val _ = drainStoppedServices(app)

        // Logout with an actively playing custom radio stream must retain continuity and ViewerService.
        host.logout()
        val logoutJobField = ViewerHost::class.java.getDeclaredField("logoutJob").apply { isAccessible = true }
        (logoutJobField.get(host) as? kotlinx.coroutines.Job)?.join()

        assertTrue(
            "Logout with playing custom radio stream must keep mediaContinuityActive true",
            host.parcelAudio.state.value.mediaContinuityActive,
        )
        assertTrue(host.parcelAudio.state.value.isAnyStreamActive)
        assertFalse(
            "Logout with playing custom radio stream must not mark ViewerService.stopPending",
            ViewerService.stopPending,
        )
        val stopped = drainStoppedServices(app)
        assertTrue(
            "Logout with playing custom radio stream must not stop ViewerService",
            stopped.none { it.component?.className == ViewerService::class.java.name },
        )
    }

    @Test
    fun autoReconnectWithPausedCustomRadioStreamRetainsContinuityAndViewerService(): Unit = runBlocking {
        val (app, host) = createHost("autoreconnect_paused_custom_radio")
        val customUrl = "https://radio.example/paused-reconnect.mp3"
        val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val snapshotActiveField = ViewerSession::class.java.getDeclaredField("_reconnectSnapshotActive").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val sessionState = sessionStateField.get(host.session) as MutableStateFlow<ConnectionState>

        @Suppress("UNCHECKED_CAST")
        val snapshotActive = snapshotActiveField.get(host.session) as MutableStateFlow<Boolean>

        host.setAudio { it.copy(muteWhenMinimized = false) }
        sessionState.value = ConnectionState.CONNECTED
        host.parcelAudio.setCustomMusicUrl(customUrl)
        withTimeout(5_000L) {
            val _ = host.parcelAudio.state.first { it.isAnyStreamActive && it.mediaContinuityActive }
        }

        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            host.parcelAudio.pauseFromMediaControls()
        }
        withTimeout(5_000L) {
            val _ = host.parcelAudio.state.first { !it.isAnyStreamActive && it.mediaContinuityActive }
        }

        ViewerService.isRunning = true
        host.connectivityObserver?.start()
        val _ = drainStoppedServices(app)

        // Configure host so ViewerHostSessionRegionCollectors evaluates willAutoReconnect == true.
        host.userWantsConnected = true
        val gate = CompletableDeferred<Unit>()
        val started = host.autoReconnectController.start(
            shouldContinue = { true },
            attemptReconnect = {
                gate.await()
                ReconnectAttemptResult.ABORT
            },
        )
        assertTrue(started)
        withTimeout(5_000L) {
            val _ = host.autoReconnectController.state.first { it !is AutoReconnectState.Idle && it !is AutoReconnectState.Exhausted }
        }

        try {
            // Simulate involuntary disconnect with willAutoReconnect == true (reconnectSnapshotActive = true).
            snapshotActive.value = true
            sessionState.value = ConnectionState.DISCONNECTED
            // Allow ParcelAudioPlayer and ViewerHost collectors to process the DISCONNECTED emission.
            kotlinx.coroutines.delay(150L)

            assertTrue(
                "Auto-reconnect must retain mediaContinuityActive for a paused custom radio stream",
                host.parcelAudio.state.value.mediaContinuityActive,
            )
            host.stopSessionForegroundService(primaryAutoReconnectActive = true)
            assertFalse(
                "Auto-reconnect with paused custom radio stream must not mark ViewerService.stopPending",
                ViewerService.stopPending,
            )
            val stopped = drainStoppedServices(app)
            assertTrue(
                "Auto-reconnect with paused custom radio stream must not stop ViewerService",
                stopped.none { it.component?.className == ViewerService::class.java.name },
            )
        } finally {
            host.autoReconnectController.cancel()
            val _ = gate.complete(Unit)
        }
    }
}
