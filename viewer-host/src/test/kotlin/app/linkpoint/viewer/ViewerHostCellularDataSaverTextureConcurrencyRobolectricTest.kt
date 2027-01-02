package app.linkpoint.viewer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureConcurrencyLimits
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.data.predictiveTexturePreloading
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPreset
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerHostCellularDataSaverTextureConcurrencyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun buildHost(tierDefaults: DeviceTierDefaults, prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestViewerHostApp>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = tierDefaults)
        val probeDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            httpOverride = stubHttp,
            renderBackendProbeDispatcher = probeDispatcher,
        )
        assertFalse("Hardware probe must remain queued in this fixture", host.renderBackendProbeJob!!.isCompleted)
        return host
    }

    @Test
    fun syncCellularDataSaverRuntimeAppliesPresetTextureConcurrencyWithoutMutatingSavedPrefs() {
        val host = buildHost(DeviceTierDefaults.STANDARD, "cellular_saver_tex_concurrency")
        try {
            host.prefs.maxTextureDimension = 1024
            host.prefs.predictiveTexturePreloading = true
            host.setCellularDataSaverMode(CellularDataSaverMode.OFF)
            assertEquals(3, host.textures.maxConcurrent)
            assertEquals(3, host.textures.maxAvatarConcurrent)
            assertEquals(2, host.textures.maxPreloadConcurrent)
            assertEquals(1, host.textures.maxPreloadDecodeConcurrent)
            assertEquals(8, host.textures.httpConcurrencyLimit)

            // BALANCED preset
            host.setCellularDataSaverPreset(CellularDataSaverPreset.BALANCED)
            host.setCellularDataSaverMode(CellularDataSaverMode.ALWAYS_ON)
            assertTrue(host.cellularDataSaverActive.value)
            assertEquals(2, host.textures.maxConcurrent)
            assertEquals(2, host.textures.maxAvatarConcurrent)
            assertEquals(1, host.textures.maxPreloadConcurrent)
            assertEquals(5, host.textures.httpConcurrencyLimit)
            assertEquals(1024, host.prefs.maxTextureDimension)
            assertTrue(host.prefs.predictiveTexturePreloading)

            // STRICT preset
            host.setCellularDataSaverPreset(CellularDataSaverPreset.STRICT)
            assertEquals(1, host.textures.maxConcurrent)
            assertEquals(1, host.textures.maxAvatarConcurrent)
            assertEquals(1, host.textures.maxPreloadConcurrent)
            assertEquals(3, host.textures.httpConcurrencyLimit)
            assertEquals(1024, host.prefs.maxTextureDimension)
            assertTrue(host.prefs.predictiveTexturePreloading)

            // ULTRA preset
            host.setCellularDataSaverPreset(CellularDataSaverPreset.ULTRA)
            assertEquals(1, host.textures.maxConcurrent)
            assertEquals(1, host.textures.maxAvatarConcurrent)
            assertEquals(1, host.textures.maxPreloadConcurrent)
            assertEquals(2, host.textures.httpConcurrencyLimit)
            assertEquals(1024, host.prefs.maxTextureDimension)
            assertTrue(host.prefs.predictiveTexturePreloading)

            // Turning off Data Saver while thermal ceiling is active must remain capped by thermal ceiling.
            host.textures.updateThermalConcurrencyCeiling(
                TextureConcurrencyLimits(
                    maxConcurrent = 1,
                    maxAvatarConcurrent = 2,
                    maxPreloadConcurrent = 1,
                    maxHttpConcurrent = 4,
                    maxPreloadDecodeConcurrent = 1,
                ),
            )
            host.setCellularDataSaverMode(CellularDataSaverMode.OFF)
            assertFalse(host.cellularDataSaverActive.value)
            assertEquals(1, host.textures.maxConcurrent)
            assertEquals(2, host.textures.maxAvatarConcurrent)
            assertEquals(1, host.textures.maxPreloadConcurrent)
            assertEquals(4, host.textures.httpConcurrencyLimit)

            // Clearing thermal ceiling restores full STANDARD baseline.
            host.textures.updateThermalConcurrencyCeiling(null)
            assertEquals(3, host.textures.maxConcurrent)
            assertEquals(3, host.textures.maxAvatarConcurrent)
            assertEquals(2, host.textures.maxPreloadConcurrent)
            assertEquals(8, host.textures.httpConcurrencyLimit)
            assertEquals(1024, host.prefs.maxTextureDimension)
            assertTrue(host.prefs.predictiveTexturePreloading)
        } finally {
            host.scope.cancel()
        }
    }
}
