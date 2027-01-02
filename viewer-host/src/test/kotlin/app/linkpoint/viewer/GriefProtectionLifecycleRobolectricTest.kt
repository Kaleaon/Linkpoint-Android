package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualComfortMode
import app.linkpoint.viewer.audio.SoundController
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadAssetBlacklist
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.saveAssetBlacklist
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.data.visualComfortMode
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class GriefProtectionLifecycleRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val customGridA = Grid(
        key = "custom_grief_grid_a",
        label = "Custom Grief Grid A",
        loginUrl = "https://login.griefgrida.example:8002/",
    )

    private val customGridB = Grid(
        key = "custom_grief_grid_b",
        label = "Custom Grief Grid B",
        loginUrl = "https://login.griefgridb.example:8002/",
    )

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        ViewerService.isRunning = false
        ViewerService.stopPending = false
    }

    private fun createHost(
        name: String,
        dispatcher: TestDispatcher? = null,
    ): ViewerHost {
        val sp = app.getSharedPreferences(
            "grief_protection_lifecycle_${name}_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.saveCustomGrids(listOf(customGridA, customGridB))
        val host = if (dispatcher != null) {
            ViewerHost(
                app = app,
                prefs = prefs,
                scopeDispatcher = dispatcher,
                persistenceIoDispatcher = dispatcher,
            )
        } else {
            ViewerHost(app = app, prefs = prefs)
        }
        createdHosts += host
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun soundControllerMuteNonHud3dSounds(host: ViewerHost): Boolean {
        val field = SoundController::class.java.getDeclaredField("muteNonHud3dSounds").apply {
            isAccessible = true
        }
        val lambda = field.get(host.soundController) as () -> Boolean
        return lambda()
    }

    private data class SeededGriefState(
        val accountKey: String,
        val grieferAvatarId: UUID,
        val exemptTargetId: UUID,
        val permanentEntry: AssetBlacklistEntry,
        val savedMaxAvatarComplexity: Int,
        val savedVisualComfortMode: VisualComfortMode,
    )

    private fun seedActiveGriefProtectionState(host: ViewerHost): SeededGriefState {
        val savedMaxAvatarComplexity = 150_000
        val savedVisualComfortMode = VisualComfortMode.OFF
        host.prefs.maxAvatarComplexity = savedMaxAvatarComplexity
        host.prefs.visualComfortMode = savedVisualComfortMode

        val accountKey = "custom_grief_grid_a|alice.resident"
        val permanentEntry = AssetBlacklistEntry(
            id = UUID.fromString("11111111-2222-3333-8444-555555555555"),
            name = "Permanent Blocked Object",
            type = AssetBlacklistType.OBJECT,
            regionName = "Grid A Sandbox",
            timestampMs = 1_000L,
        )
        host.prefs.saveAssetBlacklist(accountKey, listOf(permanentEntry))
        host.assetBlacklistStore.loadPermanent(
            entries = listOf(permanentEntry),
            clearTemporary = false,
            selfAvatarId = host.session.selfId,
        )

        val grieferAvatarId = UUID.fromString("aaaaaaaa-1111-2222-8333-444444444444")
        val exemptTargetId = UUID.fromString("bbbbbbbb-1111-2222-8333-444444444444")
        val incident = host.griefGuard.recordAvatarComplexity(
            avatarId = grieferAvatarId,
            report = AvatarComplexityReport(
                avatarId = grieferAvatarId,
                localId = 77L,
                score = 450_000,
                attachmentCount = 24,
                triangleEstimate = 500_000,
                isJellyDoll = false,
                isCrasherSpike = true,
            ),
            avatarName = "Grid A Griefer",
            position = Vec3(128f, 128f, 25f),
            isSelf = false,
        )
        assertNotNull("Expected crasher avatar complexity spike to record an incident", incident)
        val exemptIncident = host.griefGuard.recordAvatarComplexity(
            avatarId = exemptTargetId,
            report = AvatarComplexityReport(
                avatarId = exemptTargetId,
                localId = 78L,
                score = 460_000,
                attachmentCount = 25,
                triangleEstimate = 510_000,
                isJellyDoll = false,
                isCrasherSpike = true,
            ),
            avatarName = "Grid A Restored Friend",
            position = Vec3(130f, 128f, 25f),
            isSelf = false,
        )
        assertNotNull("Expected second avatar complexity spike to record an incident before exempting", exemptIncident)
        host.griefGuard.markSessionExempt(exemptTargetId)
        host.griefPanicShieldController.setActive(true)

        assertTrue(host.griefGuard.state.value.incidents.isNotEmpty())
        assertTrue(exemptTargetId in host.griefGuard.state.value.sessionExemptIds)
        assertTrue(grieferAvatarId in host.griefGuard.state.value.quarantinedAvatarIds)
        assertTrue(host.griefPanicShieldController.isActive)
        assertTrue(host.griefPanicShieldController.state.value.effectiveMuteNonHud3dSounds)
        assertTrue(soundControllerMuteNonHud3dSounds(host))

        return SeededGriefState(
            accountKey = accountKey,
            grieferAvatarId = grieferAvatarId,
            exemptTargetId = exemptTargetId,
            permanentEntry = permanentEntry,
            savedMaxAvatarComplexity = savedMaxAvatarComplexity,
            savedVisualComfortMode = savedVisualComfortMode,
        )
    }

    private fun assertGriefStateClearedAndPreservedInvariants(
        host: ViewerHost,
        seeded: SeededGriefState,
        expectInMemoryPermanentRetained: Boolean = false,
    ) {
        val guardState = host.griefGuard.state.value
        assertTrue("incidents must be empty", guardState.incidents.isEmpty())
        assertTrue("sessionExemptIds must be empty", guardState.sessionExemptIds.isEmpty())
        assertTrue("quarantinedAvatarIds must be empty", guardState.quarantinedAvatarIds.isEmpty())

        assertFalse("Panic Shield must be inactive", host.griefPanicShieldController.isActive)
        assertFalse(
            "effectiveMuteNonHud3dSounds must be false",
            host.griefPanicShieldController.state.value.effectiveMuteNonHud3dSounds,
        )
        assertFalse(
            "SoundController muteNonHud3dSounds lambda must return false",
            soundControllerMuteNonHud3dSounds(host),
        )

        assertTrue(
            "Persisted permanent AssetBlacklist entries must not be cleared",
            host.prefs.loadAssetBlacklist(seeded.accountKey).any { it.id == seeded.permanentEntry.id },
        )
        if (expectInMemoryPermanentRetained) {
            assertTrue(
                "In-memory permanent AssetBlacklistStore entries must not be cleared by GriefGuard reset",
                host.assetBlacklistStore.state.value.isPermanent(seeded.permanentEntry.id),
            )
        }
        assertEquals(seeded.savedMaxAvatarComplexity, host.prefs.maxAvatarComplexity)
        assertEquals(seeded.savedVisualComfortMode, host.prefs.visualComfortMode)
    }

    @Test
    fun unexpectedDisconnectClearsGriefGuardAndResetsPanicShieldWithoutClearingPermanentBlacklistOrPrefs() {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("unexpected_disconnect", dispatcher)
        scheduler.runCurrent()

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scheduler.runCurrent()

        val seeded = seedActiveGriefProtectionState(host)

        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        scheduler.runCurrent()

        assertGriefStateClearedAndPreservedInvariants(host, seeded)
    }

    @Test
    fun logoutTeardownClearsGriefGuardAndResetsPanicShieldWithoutClearingPermanentBlacklistOrPrefs() {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("logout_teardown", dispatcher)
        scheduler.runCurrent()

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scheduler.runCurrent()

        val seeded = seedActiveGriefProtectionState(host)

        host.clearSessionTransientStateImpl(userInitiated = true)

        assertGriefStateClearedAndPreservedInvariants(host, seeded)
    }

    @Test
    fun gridSwitchClearsGriefGuardAndPanicShieldAndPreventsPriorGridIncidentLeakIntoForensicDossier() = runBlocking {
        val host = createHost("grid_switch_isolation")
        host.switchActiveGridCacheLocked(customGridA)

        val seeded = seedActiveGriefProtectionState(host)

        host.switchActiveGridCacheLocked(customGridB)

        assertGriefStateClearedAndPreservedInvariants(host, seeded)

        // Activate Panic Shield on Grid B before ConnectionState.CONNECTED and capture a forensic dossier.
        host.griefPanicShieldController.setActive(true)
        assertTrue(host.griefPanicShieldController.isActive)
        val snapshot = host.capturePanicShieldForensicSnapshotSync()
        assertNotNull("Expected forensic snapshot to be created on Grid B", snapshot)
        val dossier = checkNotNull(snapshot).second
        assertTrue(
            "Grid B forensic dossier before CONNECTED must have zero incidents from Grid A",
            dossier.griefGuardIncidents.isEmpty(),
        )
        assertFalse(
            "Grid B forensic dossier must not include Grid A griefer target",
            dossier.targets.any { it.id == seeded.grieferAvatarId.toString() },
        )
    }

    @Test
    fun supersededDisconnectDoesNotResetReconnectedSessionGriefGuardOrPanicShield() {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("superseded_disconnect", dispatcher)
        scheduler.runCurrent()

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scheduler.runCurrent()

        val seeded = seedActiveGriefProtectionState(host)

        // Simulate a lagging DISCONNECTED emission evaluated while session is already CONNECTED.
        host.resetGriefProtectionIfDisconnected()
        assertEquals(2, host.griefGuard.state.value.incidents.size)
        assertTrue(seeded.exemptTargetId in host.griefGuard.state.value.sessionExemptIds)
        assertTrue(seeded.grieferAvatarId in host.griefGuard.state.value.quarantinedAvatarIds)
        assertTrue(host.griefPanicShieldController.isActive)
        assertTrue(soundControllerMuteNonHud3dSounds(host))

        // Also verify while session is already CONNECTING for a fast reconnect.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTING)
        host.resetGriefProtectionIfDisconnected()
        assertEquals(2, host.griefGuard.state.value.incidents.size)
        assertTrue(seeded.exemptTargetId in host.griefGuard.state.value.sessionExemptIds)
        assertTrue(seeded.grieferAvatarId in host.griefGuard.state.value.quarantinedAvatarIds)
        assertTrue(host.griefPanicShieldController.isActive)
        assertTrue(soundControllerMuteNonHud3dSounds(host))

        // Once session actually returns to DISCONNECTED, the guard allows reset.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.resetGriefProtectionIfDisconnected()
        assertGriefStateClearedAndPreservedInvariants(host, seeded, expectInMemoryPermanentRetained = true)
    }
}
