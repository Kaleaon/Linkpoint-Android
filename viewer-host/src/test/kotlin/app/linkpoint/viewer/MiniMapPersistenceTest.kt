package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapZoom
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MiniMapPersistenceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        createdHosts.forEach { it.close() }
        createdHosts.clear()
    }

    private fun openPrefs(name: String): SharedPreferences {
        val app = ApplicationProvider.getApplicationContext<Application>()
        return app.getSharedPreferences("minimap_persistence_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
    }

    private fun createHost(sp: SharedPreferences): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        val _ = createdHosts.add(host)
        return host
    }

    @Test
    fun miniMapScaleAndRotationKeysAreRegisteredInPrefsKeyRegistry() {
        val spanSpec = PrefsKeyRegistry.resolve("minimap_span_meters")
        assertNotNull("minimap_span_meters must be registered", spanSpec)
        assertEquals(SettingsCategory.APPEARANCE_UI, spanSpec?.category)
        assertEquals(PrefValueType.FLOAT, spanSpec?.valueType)

        val rotateSpec = PrefsKeyRegistry.resolve("minimap_rotate_with_camera")
        assertNotNull("minimap_rotate_with_camera must be registered", rotateSpec)
        assertEquals(SettingsCategory.APPEARANCE_UI, rotateSpec?.category)
        assertEquals(PrefValueType.BOOLEAN, rotateSpec?.valueType)
    }

    @Test
    fun pinchZoomUpdatesMemoryWithoutWritingPrefsUntilCommitAndRestoresOnRestart() {
        val sp = openPrefs("pinch_commit")
        val firstHost = createHost(sp)

        // Default state on cold start
        assertEquals(MiniMapNavigation.DEFAULT_SPAN_METERS, firstHost.miniMapState.value.spanMeters, 1e-3f)
        assertTrue(firstHost.miniMapState.value.rotateWithCamera)
        assertFalse("SharedPreferences should not have span written before commit", sp.contains("minimap_span_meters"))

        // Continuous pinch frames update in-memory state only (no disk write per frame)
        firstHost.updateMiniMapPinchZoom(spanMeters = 86.4f, panOffsetX = 12f, panOffsetY = -8f)
        assertEquals(86.4f, firstHost.miniMapState.value.spanMeters, 1e-3f)
        assertEquals(12f, firstHost.miniMapState.value.panOffsetX, 1e-3f)
        assertEquals(-8f, firstHost.miniMapState.value.panOffsetY, 1e-3f)
        assertFalse("updateMiniMapPinchZoom must not write to SharedPreferences on every frame", sp.contains("minimap_span_meters"))

        // Releasing pinch commits span to SharedPreferences; toggling rotation persists immediately
        firstHost.commitMiniMapSpanMeters(72f)
        firstHost.toggleMiniMapRotation()
        assertEquals(72f, sp.getFloat("minimap_span_meters", -1f), 1e-3f)
        assertFalse(sp.getBoolean("minimap_rotate_with_camera", true))

        // Fresh ViewerHost restores both saved span and North-up rotation
        val restartedHost = createHost(sp)
        assertEquals(72f, restartedHost.miniMapState.value.spanMeters, 1e-3f)
        assertEquals("72m", restartedHost.miniMapState.value.spanLabel)
        assertFalse(restartedHost.miniMapState.value.rotateWithCamera)
    }

    @Test
    fun cycleMiniMapZoomSnapsToNextPresetAndPersistsSpan() {
        val sp = openPrefs("cycle_preset")
        val host = createHost(sp)

        // From custom 86m span, cycling snaps to 128m, then 256m, then wraps to 48m
        host.commitMiniMapSpanMeters(86f)
        host.cycleMiniMapZoom()
        assertEquals(MiniMapZoom.STANDARD_128M, host.miniMapState.value.zoom)
        assertEquals(128f, host.miniMapState.value.spanMeters, 1e-3f)
        assertEquals(128f, sp.getFloat("minimap_span_meters", -1f), 1e-3f)

        host.cycleMiniMapZoom()
        assertEquals(MiniMapZoom.REGION_256M, host.miniMapState.value.zoom)
        assertEquals(256f, host.miniMapState.value.spanMeters, 1e-3f)
        assertEquals(256f, sp.getFloat("minimap_span_meters", -1f), 1e-3f)

        host.cycleMiniMapZoom()
        assertEquals(MiniMapZoom.CLOSE_48M, host.miniMapState.value.zoom)
        assertEquals(48f, host.miniMapState.value.spanMeters, 1e-3f)
        assertEquals(48f, sp.getFloat("minimap_span_meters", -1f), 1e-3f)
    }
}
