package app.linkpoint.viewer.voice

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewerHostVoiceEngineTrimAndReleaseRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
    }

    @Test
    fun viewerHostTrimsVoiceEngineOnNormalAndAggressiveAndReleasesOnShutdown() {
        val sp = app.getSharedPreferences("viewer_host_voice_trim_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app = app, prefs = Prefs(sp, DeviceTierDefaults.STANDARD)).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
        try {
            assertFalse(host.voiceEngine.isReleased)
            assertEquals(0L, host.voiceEngine.appliedTrimCount)

            host.trimMemory(MemoryTrimTier.MODERATE)
            assertEquals(
                "MODERATE trim must be ignored by AndroidWebRtcVoiceEngine",
                0L,
                host.voiceEngine.appliedTrimCount,
            )

            host.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(
                "NORMAL trim must be forwarded to AndroidWebRtcVoiceEngine",
                1L,
                host.voiceEngine.appliedTrimCount,
            )

            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(
                "AGGRESSIVE trim must be forwarded to AndroidWebRtcVoiceEngine",
                2L,
                host.voiceEngine.appliedTrimCount,
            )
            assertFalse(host.voiceEngine.isReleased)
        } finally {
            host.releaseResources()
        }
        assertTrue(
            "ViewerHost.releaseResources() must invoke voiceEngine.release()",
            host.voiceEngine.isReleased,
        )
    }

    @Test
    fun viewerHostConfiguresShorterVoiceIdleGraceWindowOnConstrainedTier() {
        val constrainedSp = app.getSharedPreferences("viewer_host_voice_constrained_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = constrainedSp.edit().clear().commit()
        val standardSp = app.getSharedPreferences("viewer_host_voice_standard_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = standardSp.edit().clear().commit()

        val constrainedHost = ViewerHost(app = app, prefs = Prefs(constrainedSp, DeviceTierDefaults.CONSTRAINED)).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
        val standardHost = ViewerHost(app = app, prefs = Prefs(standardSp, DeviceTierDefaults.STANDARD)).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
        try {
            assertEquals(AndroidWebRtcVoiceEngine.CONSTRAINED_IDLE_GRACE_MS, constrainedHost.voiceEngine.idleGraceMs)
            assertEquals(AndroidWebRtcVoiceEngine.DEFAULT_IDLE_GRACE_MS, standardHost.voiceEngine.idleGraceMs)
            assertTrue(
                "Constrained tier must use a shorter voice idle grace window than standard tier",
                constrainedHost.voiceEngine.idleGraceMs < standardHost.voiceEngine.idleGraceMs,
            )
        } finally {
            constrainedHost.releaseResources()
            standardHost.releaseResources()
        }
    }
}
