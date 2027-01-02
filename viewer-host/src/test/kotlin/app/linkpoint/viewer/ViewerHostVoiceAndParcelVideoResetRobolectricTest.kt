package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.voice.VoiceActionResult
import app.linkpoint.core.voice.VoiceFailure
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.ui.VoiceActionGroup
import app.linkpoint.viewer.ui.VoiceActionGroupState
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostVoiceAndParcelVideoResetRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val customGridA = Grid(
        key = "custom_voice_video_grid_a",
        label = "Custom Voice Video Grid A",
        loginUrl = "https://login.voicevideogrida.example:8002/",
    )

    private val customGridB = Grid(
        key = "custom_voice_video_grid_b",
        label = "Custom Voice Video Grid B",
        loginUrl = "https://login.voicevideogridb.example:8002/",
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

    private fun createHost(name: String): ViewerHost {
        val sp = app.getSharedPreferences(
            "voice_video_reset_${name}_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.saveCustomGrids(listOf(customGridA, customGridB))
        return ViewerHost(app = app, prefs = prefs).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private suspend fun seedVoiceAndParcelVideoState(host: ViewerHost) {
        val result = host.voiceActionCoordinator.runAction(
            group = VoiceActionGroup.CALL_SIGNALING,
            scopeKey = "im:alice",
            formatFailure = { "Voice call failed" },
        ) {
            VoiceActionResult.Failure(VoiceFailure.SignalingError(httpCode = 502))
        }
        assertTrue(result is VoiceActionResult.Failure)
        assertEquals(
            AsyncActionFeedback.Error("Voice call failed"),
            host.voiceActionCoordinator.callState.value.feedback,
        )

        val poppedOut = host.parcelVideo.requestPopOut("https://media.example.com/parcel-stream.mp4")
        assertTrue(poppedOut)
        assertEquals(
            "https://media.example.com/parcel-stream.mp4",
            host.parcelVideo.popOutVideoUrl.value,
        )
    }

    private fun assertVoiceAndParcelVideoReset(host: ViewerHost, context: String) {
        for (group in VoiceActionGroup.entries) {
            assertFalse(
                "$context must clear in-flight state for $group",
                host.voiceActionCoordinator.isBusy(group),
            )
            assertEquals(
                "$context must reset VoiceActionCoordinator state for $group",
                VoiceActionGroupState(),
                host.voiceActionCoordinator.stateFor(group).value,
            )
        }
        assertNull(
            "$context must dismiss parcelVideo popOutVideoUrl",
            host.parcelVideo.popOutVideoUrl.value,
        )
    }

    @Test
    fun disconnectLogoutGridSwitchAndCacheClearsResetVoiceCoordinatorAndParcelVideoPopOut() = runBlocking {
        val host = createHost("lifecycle_resets")
        host.switchActiveGridCacheLocked(customGridA)

        // 1. ConnectionState.CONNECTED -> ConnectionState.DISCONNECTED collector path
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        seedVoiceAndParcelVideoState(host)
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        withTimeout(5_000L) {
            val _ = host.parcelVideo.popOutVideoUrl.first { it == null }
            val _ = host.voiceActionCoordinator.callState.first { it == VoiceActionGroupState() }
        }
        assertVoiceAndParcelVideoReset(host, "ConnectionState.DISCONNECTED")

        // 2. clearSessionTransientStateImpl (logout / session teardown)
        seedVoiceAndParcelVideoState(host)
        host.clearSessionTransientStateImpl(userInitiated = true)
        assertVoiceAndParcelVideoReset(host, "clearSessionTransientStateImpl")

        // 3. switchActiveGridCacheLocked
        seedVoiceAndParcelVideoState(host)
        host.switchActiveGridCacheLocked(customGridB)
        assertVoiceAndParcelVideoReset(host, "switchActiveGridCacheLocked")

        // 4. clearActiveGridCachesLocked
        seedVoiceAndParcelVideoState(host)
        host.clearActiveGridCachesLocked()
        assertVoiceAndParcelVideoReset(host, "clearActiveGridCachesLocked")

        // 5. clearAllGridCachesLocked
        seedVoiceAndParcelVideoState(host)
        host.clearAllGridCachesLocked()
        assertVoiceAndParcelVideoReset(host, "clearAllGridCachesLocked")
    }
}
