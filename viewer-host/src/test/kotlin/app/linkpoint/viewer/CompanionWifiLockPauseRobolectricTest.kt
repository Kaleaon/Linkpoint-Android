package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class CompanionWifiLockPauseRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()
    private val createdScopes = mutableListOf<CoroutineScope>()
    private var previousHostProvider: ((Context) -> ViewerHost?)? = null

    @Before
    fun captureHostProvider() {
        val field = ViewerHostBridge::class.java.getDeclaredField("hostOrNullProviderImpl")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        previousHostProvider = field.get(ViewerHostBridge) as ((Context) -> ViewerHost?)
    }

    @After
    fun tearDown() {
        val field = ViewerHostBridge::class.java.getDeclaredField("hostOrNullProviderImpl")
        field.isAccessible = true
        field.set(ViewerHostBridge, previousHostProvider)
        for (scope in createdScopes) {
            scope.cancel()
        }
        createdScopes.clear()
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun installHostProvider(provider: (Context) -> ViewerHost?) {
        val field = ViewerHostBridge::class.java.getDeclaredField("hostOrNullProviderImpl")
        field.isAccessible = true
        field.set(ViewerHostBridge, provider)
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("companion_wifi_lock_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun attachCompanionEntry(
        host: ViewerHost,
        residentName: String = "Aria.Trader",
        initialState: ConnectionState = ConnectionState.CONNECTED,
        initialPaused: Boolean = false,
    ): ViewerSession {
        val manager = host.companionSessionManager
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { createdScopes += it }
        val policy = EndpointPolicy.forGrid(allowsLocal = false)
        val session = CompanionSessionManager.createHeadlessCompanionSession(
            http = UrlConnectionHttp(endpointPolicy = policy),
            eventQueueHttp = UrlConnectionHttp(endpointPolicy = policy),
            scope = sessionScope,
            endpointPolicy = policy,
            networkMonitor = BasicNetworkMonitor(initialOnline = true),
        )
        setSessionFlow(session, "_state", initialState)
        setSessionFlow(session, "_agentPaused", initialPaused)

        val profile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = residentName,
            startLocation = "last",
        )
        val accountScope = "${Grid.AGNI.key}|${residentName.lowercase()}"

        val managedClass = Class.forName("app.linkpoint.viewer.CompanionSessionManager\$ManagedCompanion")
        val ctor = managedClass.declaredConstructors.first {
            it.parameterTypes.lastOrNull()?.simpleName == "DefaultConstructorMarker"
        }
        ctor.isAccessible = true
        val autoReconnect = AutoReconnectController(
            scope = sessionScope,
            networkMonitor = BasicNetworkMonitor(initialOnline = true),
        )
        // Use defaults for param 8 (connectJob) and params 10..23; supply params 0..7 and 9 (connectionState).
        val defaultMask = (1 shl 8) or (0x3FFF shl 10)
        val entry = ctor.newInstance(
            accountScope,
            profile,
            Grid.AGNI.label,
            Grid.AGNI,
            companionCanonicalAccountScope(Grid.AGNI, residentName),
            sessionScope,
            session,
            autoReconnect,
            null,
            initialState,
            false,
            false,
            null,
            0,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            defaultMask,
            null,
        )

        val lockField = CompanionSessionManager::class.java.getDeclaredField("lock")
        lockField.isAccessible = true
        val lock = requireNotNull(lockField.get(manager))

        val companionsField = CompanionSessionManager::class.java.getDeclaredField("companions")
        companionsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val companions = companionsField.get(manager) as MutableMap<String, Any>

        synchronized(lock) {
            companions[accountScope] = entry
        }

        val attachMethod = CompanionSessionManager::class.java.getDeclaredMethod("attachSessionObservers", managedClass)
        attachMethod.isAccessible = true
        val _ = attachMethod.invoke(manager, entry)

        val publishMethod = CompanionSessionManager::class.java.getDeclaredMethod("publishSnapshot")
        publishMethod.isAccessible = true
        val _ = publishMethod.invoke(manager)

        return session
    }

    /**
     * Stops the host's init collectors (session state, agent-paused, voice
     * continuity, auto-reconnect; all on Dispatchers.Default) and waits for
     * them to finish. Their initial emissions call syncPowerWifiLock() with
     * live defaults (primary DISCONNECTED, no companions), which releases
     * the Wi-Fi lock; without quiescing, such an emission can land between
     * a synthetic-input syncPowerWifiLock call below and its assertion and
     * release the lock the synthetic inputs just acquired. Live collector
     * behaviour stays covered by the companion-transition and ViewerService
     * tests, which do not quiesce.
     */
    private fun quiesceHostCollectors(host: ViewerHost) {
        val job = requireNotNull(host.scope.coroutineContext[Job])
        job.cancel()
        // Drain cancellation callbacks on the paused main looper before joining.
        shadowOf(Looper.getMainLooper()).idle()
        runBlocking { job.join() }
    }

    @Test
    fun `host syncPowerWifiLock releases Wi-Fi lock for idle paused companion-only session and holds while active or reconnecting`() {
        val host = createHost("host_sync")
        assertTrue(host.keepWifiOn.value)
        quiesceHostCollectors(host)

        // Primary DISCONNECTED, companion CONNECTED and paused -> Wi-Fi lock released.
        host.syncPowerWifiLock(
            state = ConnectionState.DISCONNECTED,
            keepWifi = true,
            primaryAgentPaused = false,
            voiceContinuityActive = false,
            loginInProgress = false,
            autoReconnectActive = false,
            companionState = ConnectionState.CONNECTED,
            companionsAllPaused = true,
        )
        assertFalse(host.powerAndWifiLocks.isWifiLockHeld)

        // Companion CONNECTED and unpaused -> Wi-Fi lock held.
        host.syncPowerWifiLock(
            state = ConnectionState.DISCONNECTED,
            keepWifi = true,
            primaryAgentPaused = false,
            voiceContinuityActive = false,
            loginInProgress = false,
            autoReconnectActive = false,
            companionState = ConnectionState.CONNECTED,
            companionsAllPaused = false,
        )
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)

        // Companion pauses -> Wi-Fi lock released.
        host.syncPowerWifiLock(
            state = ConnectionState.DISCONNECTED,
            keepWifi = true,
            primaryAgentPaused = false,
            voiceContinuityActive = false,
            loginInProgress = false,
            autoReconnectActive = false,
            companionState = ConnectionState.CONNECTED,
            companionsAllPaused = true,
        )
        assertFalse(host.powerAndWifiLocks.isWifiLockHeld)

        // Companion CONNECTING -> Wi-Fi lock held.
        host.syncPowerWifiLock(
            state = ConnectionState.DISCONNECTED,
            keepWifi = true,
            primaryAgentPaused = false,
            voiceContinuityActive = false,
            loginInProgress = false,
            autoReconnectActive = false,
            companionState = ConnectionState.CONNECTING,
            companionsAllPaused = true,
        )
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)

        // Companion RECONNECTING -> Wi-Fi lock held.
        host.syncPowerWifiLock(
            state = ConnectionState.DISCONNECTED,
            keepWifi = true,
            primaryAgentPaused = false,
            voiceContinuityActive = false,
            loginInProgress = false,
            autoReconnectActive = false,
            companionState = ConnectionState.RECONNECTING,
            companionsAllPaused = true,
        )
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)

        // Companion paused with voice continuity active -> Wi-Fi lock held.
        host.syncPowerWifiLock(
            state = ConnectionState.DISCONNECTED,
            keepWifi = true,
            primaryAgentPaused = false,
            voiceContinuityActive = true,
            loginInProgress = false,
            autoReconnectActive = false,
            companionState = ConnectionState.CONNECTED,
            companionsAllPaused = true,
        )
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)
    }

    @Test
    fun `host syncPowerWifiLock releases only when both primary and connected companions are paused`() {
        val host = createHost("both_connected")
        quiesceHostCollectors(host)

        // Primary unpaused, companion paused -> held.
        host.syncPowerWifiLock(
            state = ConnectionState.CONNECTED,
            keepWifi = true,
            primaryAgentPaused = false,
            companionState = ConnectionState.CONNECTED,
            companionsAllPaused = true,
        )
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)

        // Primary paused, companion unpaused -> still held.
        host.syncPowerWifiLock(
            state = ConnectionState.CONNECTED,
            keepWifi = true,
            primaryAgentPaused = true,
            companionState = ConnectionState.CONNECTED,
            companionsAllPaused = false,
        )
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)

        // Both paused -> released.
        host.syncPowerWifiLock(
            state = ConnectionState.CONNECTED,
            keepWifi = true,
            primaryAgentPaused = true,
            companionState = ConnectionState.CONNECTED,
            companionsAllPaused = true,
        )
        assertFalse(host.powerAndWifiLocks.isWifiLockHeld)
    }

    @Test
    fun `companion transition from unpaused to paused notifies ViewerHost and releases Wi-Fi lock immediately`() = runBlocking {
        val host = createHost("companion_transition")
        val wifiLockSignal = TestSignal()
        host.powerAndWifiLocks.onWifiLockStateChanged = { wifiLockSignal.signal() }
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(host.session, "_agentPaused", false)

        val companionSession = attachCompanionEntry(
            host = host,
            initialState = ConnectionState.CONNECTED,
            initialPaused = false,
        )

        wifiLockSignal.awaitCondition(timeoutMs = 2_000L, what = "Wi-Fi lock acquired for active companion") {
            host.powerAndWifiLocks.isWifiLockHeld
        }
        assertTrue(host.powerAndWifiLocks.isWifiLockHeld)
        assertFalse(host.isEffectiveAgentPaused())

        // Companion transitions from unpaused to paused -> ViewerHost must release Wi-Fi lock immediately.
        setSessionFlow(companionSession, "_agentPaused", true)

        wifiLockSignal.awaitCondition(timeoutMs = 2_000L, what = "Wi-Fi lock released when companion pauses") {
            !host.powerAndWifiLocks.isWifiLockHeld
        }
        assertFalse(host.powerAndWifiLocks.isWifiLockHeld)
        assertTrue(host.isEffectiveAgentPaused())
    }

    @Test
    fun `ViewerService syncWifiLock uses companion-aware pause helper and stays safe when host is null`() {
        val host = createHost("service_sync")
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(host.session, "_agentPaused", false)
        val companionSession = attachCompanionEntry(
            host = host,
            initialState = ConnectionState.CONNECTED,
            initialPaused = false,
        )
        installHostProvider { host }

        val controller = Robolectric.buildService(ViewerService::class.java).create()
        val service = controller.get()
        try {
            val countField = ViewerService::class.java.getDeclaredField("lastCompanionCount")
            countField.isAccessible = true
            countField.setInt(service, 1)

            // Companion unpaused -> service holds Wi-Fi lock.
            service.syncWifiLock()
            assertTrue(host.powerAndWifiLocks.isWifiLockHeld)

            // Companion pauses -> service releases Wi-Fi lock even though primary is DISCONNECTED & unpaused.
            setSessionFlow(companionSession, "_agentPaused", true)
            service.syncWifiLock()
            assertFalse(host.powerAndWifiLocks.isWifiLockHeld)

            // Cold service restart with null host -> remains safe without throwing.
            installHostProvider { null }
            service.syncWifiLock()
        } finally {
            controller.destroy()
        }
    }
}
