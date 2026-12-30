package app.linkpoint.viewer.audio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerHostSharedTtsTrimRobolectricTest {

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
    fun viewerHostSharesOneAndroidTtsEngineAndTrimsAndReleasesCleanly() {
        val sp = app.getSharedPreferences("viewer_host_shared_tts_trim_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app = app, prefs = Prefs(sp)).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
        try {
            assertTrue(host.runtime.sharedTtsEngine.delegate is AndroidSpokenReadoutTtsEngine)
            assertEquals(false, host.runtime.sharedTtsEngine.isShutDown)
            assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, host.spokenReadout.state.value.engineStatus)
            assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, host.documentAudioReader.state.value.engineStatus)

            host.trimMemory(MemoryTrimTier.MODERATE)
            host.trimMemory(MemoryTrimTier.NORMAL)
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)

            assertEquals(false, host.runtime.sharedTtsEngine.isShutDown)
            assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, host.spokenReadout.state.value.engineStatus)
            assertEquals(SpokenReadoutEngineStatus.UNINITIALIZED, host.documentAudioReader.state.value.engineStatus)
            assertEquals(DocumentAudioPlaybackStatus.IDLE, host.documentAudioReader.state.value.status)
        } finally {
            host.releaseResources()
        }
        assertTrue(host.runtime.sharedTtsEngine.isShutDown)
    }
}
