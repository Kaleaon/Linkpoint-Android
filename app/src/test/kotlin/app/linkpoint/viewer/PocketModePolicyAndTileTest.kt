package app.linkpoint.viewer

import app.linkpoint.viewer.host.R as ViewerHostR
import android.service.quicksettings.Tile
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.tiles.handlePocketModeTileClick
import app.linkpoint.viewer.tiles.mapPocketModeTileState
import app.linkpoint.viewer.ui.shouldMountWorldViewport
import app.linkpoint.viewer.world.WorldRenderEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PocketModePolicyAndTileTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun shouldMountWorldViewportReturnsFalseWheneverPocketModeIsEnabled() {
        assertFalse(
            "Foreground World tab must not mount 3D viewport while Pocket Mode is enabled",
            shouldMountWorldViewport(
                isWorldDestination = true,
                worldVisited = true,
                keepWorldInBackground = false,
                appInForeground = true,
                backgroundWorldTeardownActive = false,
                pocketModeEnabled = true,
            ),
        )
        assertFalse(
            "keepWorldInBackground=true must not mount 3D viewport while Pocket Mode is enabled",
            shouldMountWorldViewport(
                isWorldDestination = true,
                worldVisited = true,
                keepWorldInBackground = true,
                appInForeground = true,
                backgroundWorldTeardownActive = false,
                pocketModeEnabled = true,
            ),
        )
        assertFalse(
            "Non-World tab with keepWorldInBackground=true must not mount 3D viewport while Pocket Mode is enabled",
            shouldMountWorldViewport(
                isWorldDestination = false,
                worldVisited = true,
                keepWorldInBackground = true,
                appInForeground = true,
                backgroundWorldTeardownActive = false,
                pocketModeEnabled = true,
            ),
        )
        assertTrue(
            "Disabling Pocket Mode on foreground World tab must remount 3D viewport",
            shouldMountWorldViewport(
                isWorldDestination = true,
                worldVisited = true,
                keepWorldInBackground = false,
                appInForeground = true,
                backgroundWorldTeardownActive = false,
                pocketModeEnabled = false,
            ),
        )
    }

    @Test
    fun pocketModeQuickSettingsTileStateAndClickHandlerReflectEnabledState() {
        val inactive = mapPocketModeTileState(enabled = false)
        assertEquals(Tile.STATE_INACTIVE, inactive.state)
        assertEquals(R.string.qs_tile_pocket_mode_label, inactive.labelRes)
        assertEquals(ViewerHostR.string.qs_tile_pocket_mode_off, inactive.subtitleRes)
        assertEquals(R.drawable.ic_qs_pocket_mode, inactive.iconRes)

        val active = mapPocketModeTileState(enabled = true)
        assertEquals(Tile.STATE_ACTIVE, active.state)
        assertEquals(R.string.qs_tile_pocket_mode_label, active.labelRes)
        assertEquals(ViewerHostR.string.qs_tile_pocket_mode_on, active.subtitleRes)
        assertEquals(R.drawable.ic_qs_pocket_mode, active.iconRes)

        val recorded = mutableListOf<Boolean>()
        val afterFirstClick = handlePocketModeTileClick(currentEnabled = false) { recorded += it }
        assertTrue(afterFirstClick)
        val afterSecondClick = handlePocketModeTileClick(currentEnabled = afterFirstClick) { recorded += it }
        assertFalse(afterSecondClick)
        assertEquals(listOf(true, false), recorded)
    }

    @Test
    fun pocketModePropagatesToMountedRendererAndNewRendererRegistration() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var renderPocketMode = false
        val engine = java.lang.reflect.Proxy.newProxyInstance(
            WorldRenderEngine::class.java.classLoader,
            arrayOf(WorldRenderEngine::class.java),
        ) { _, method, args ->
            when (method.name) {
                "setPocketModeEnabled" -> {
                    renderPocketMode = args!![0] as Boolean
                    Unit
                }

                "getPocketModeEnabled" -> renderPocketMode

                "nearbyComplexityReports" -> emptyMap<Any, Any>()

                "getSupportsExternalPresentationDisplay" -> false

                "equals" -> false

                "hashCode" -> 0

                else -> null
            }
        } as WorldRenderEngine
        try {
            host.setPocketModeEnabled(false)
            host.registerActiveWorldRenderEngine(engine)
            assertFalse(renderPocketMode)
            host.setPocketModeEnabled(true)
            assertTrue("Mounted renderer must stop headless warmup before UI unmount", renderPocketMode)
            host.unregisterActiveWorldRenderEngine(engine)
            renderPocketMode = false
            host.registerActiveWorldRenderEngine(engine)
            assertTrue("An engine registered during Pocket Mode must inherit it", renderPocketMode)
            host.setPocketModeEnabled(false)
            assertFalse("Resuming 3D must restore renderer warmup policy", renderPocketMode)
        } finally {
            host.unregisterActiveWorldRenderEngine(engine)
            host.setPocketModeEnabled(false)
        }
    }

    @Test
    fun viewerHostPocketModePersistsPausesFetchersAndPreservesGraphicsPrefs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialMaxTexDim = host.prefs.maxTextureDimension
        val initialKeepWorldInBg = host.prefs.keepWorldSceneInBackground
        try {
            host.setPocketModeEnabled(false)
            assertFalse(host.pocketModeEnabled.value)
            assertFalse(host.prefs.pocketModeEnabled)
            assertFalse(host.textures.sceneFetchPaused)
            assertFalse(host.meshes.sceneFetchPaused)
            assertFalse(host.session.pocketModeEnabled.value)

            host.setPocketModeEnabled(true)
            assertTrue(host.pocketModeEnabled.value)
            assertTrue(host.prefs.pocketModeEnabled)
            assertTrue(host.textures.sceneFetchPaused)
            assertTrue(host.meshes.sceneFetchPaused)
            assertTrue(host.session.pocketModeEnabled.value)
            assertEquals("Pocket Mode must not mutate maxTextureDimension", initialMaxTexDim, host.prefs.maxTextureDimension)
            assertEquals("Pocket Mode must not mutate keepWorldSceneInBackground", initialKeepWorldInBg, host.prefs.keepWorldSceneInBackground)

            // Toggling off restores fetchers and session cleanly.
            host.togglePocketMode()
            assertFalse(host.pocketModeEnabled.value)
            assertFalse(host.prefs.pocketModeEnabled)
            assertFalse(host.textures.sceneFetchPaused)
            assertFalse(host.meshes.sceneFetchPaused)
            assertFalse(host.session.pocketModeEnabled.value)

            // Syncing from Prefs (as triggered when Quick Settings tile updates Prefs) updates runtime state.
            host.prefs.pocketModeEnabled = true
            host.syncPocketModeFromPrefs()
            assertTrue(host.pocketModeEnabled.value)
            assertTrue(host.textures.sceneFetchPaused)
            assertTrue(host.meshes.sceneFetchPaused)
            assertTrue(host.session.pocketModeEnabled.value)
        } finally {
            host.setPocketModeEnabled(false)
        }
    }
}
