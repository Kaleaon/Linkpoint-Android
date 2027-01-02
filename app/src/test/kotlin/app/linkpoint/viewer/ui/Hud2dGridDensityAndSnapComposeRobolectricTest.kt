package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dGridDensity
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Hud2dGridDensityAndSnapComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun prefsPersistsGridDensityAndSnapToggleAcrossReloadAndResetsToDefaults() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(context)

        val saved = HudOverlayLayoutSettings.DEFAULT
            .withGridDensity(Hud2dGridDensity.ULTRA_FINE)
            .withSnapToGrid(false)
        prefs.hudOverlayLayoutSettings = saved

        val reloaded = Prefs(context).hudOverlayLayoutSettings
        assertEquals(Hud2dGridDensity.ULTRA_FINE, reloaded.gridDensity)
        assertEquals(12, reloaded.gridColumns)
        assertEquals(12, reloaded.gridRows)
        assertFalse(reloaded.snapToGrid)
        assertFalse(reloaded.isDefault)

        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_HUD_2D_GRID_DENSITY)?.category)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_HUD_2D_SNAP_TO_GRID)?.category)

        prefs.hudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT
        val afterReset = Prefs(context).hudOverlayLayoutSettings
        assertEquals(Hud2dGridDensity.STANDARD, afterReset.gridDensity)
        assertTrue(afterReset.snapToGrid)
        assertTrue(afterReset.isDefault)
    }

    @Test
    fun editBannerExposes48dpSnapToggleAndFourGridDensityPresetsWithTalkBackLabels() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var currentDensity by mutableStateOf(Hud2dGridDensity.STANDARD)
        var currentSnap by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Hud2dLayoutEditBanner(
                    hasCustomPositions = false,
                    onResetLayout = {},
                    onDone = {},
                    gridDensity = currentDensity,
                    snapToGrid = currentSnap,
                    onGridDensityChange = { currentDensity = it },
                    onSnapToGridChange = { currentSnap = it },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_2d_edit_snap_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertFalse("Tapping Snap to Grid toggle must turn snap off", currentSnap)

        for (density in Hud2dGridDensity.entries) {
            composeRule.onNodeWithTag("world_hud_2d_edit_grid_${density.key}")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assertContentDescriptionEquals(
                    context.getString(R.string.hud_layout_grid_density_cd, density.columns, density.rows),
                )
                .performClick()
            assertEquals("Clicking ${density.key} chip must update density", density, currentDensity)
        }
    }

    @Test
    fun settingsControlsExposes48dpSnapToggleAndFourGridDensityPresets() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var settings by mutableStateOf(HudOverlayLayoutSettings.DEFAULT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HudOverlayLayoutControls(
                        settings = settings,
                        onGlobalScaleChange = {},
                        onHorizontalPaddingChange = {},
                        onTopPaddingChange = {},
                        onBottomPaddingChange = {},
                        onSelectPreset = {},
                        onReset = { settings = HudOverlayLayoutSettings.DEFAULT },
                        onGridDensityChange = { settings = settings.withGridDensity(it) },
                        onSnapToGridChange = { settings = settings.withSnapToGrid(it) },
                        tagPrefix = "test_grid_settings",
                    )
                }
            }
        }

        composeRule.onNodeWithTag("test_grid_settings_snap_to_grid_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertFalse(settings.snapToGrid)

        for (density in Hud2dGridDensity.entries) {
            composeRule.onNodeWithTag("test_grid_settings_grid_density_${density.key}")
                .performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assertContentDescriptionEquals(
                    context.getString(R.string.hud_layout_grid_density_cd, density.columns, density.rows),
                )
                .performClick()
            assertEquals(density, settings.gridDensity)
        }

        composeRule.onNodeWithTag("test_grid_settings_reset_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(Hud2dGridDensity.STANDARD, settings.gridDensity)
        assertTrue(settings.snapToGrid)
        assertTrue(settings.isDefault)
    }

    @Test
    fun clusterSlotBoxCommitsFreeformCoordinatesWhenSnapToGridIsOff() {
        var committedPos: Hud2dClusterPosition? = null
        val dragGuideEvents = mutableListOf<Hud2dActiveDragGuide?>()
        val freeformSettings = HudOverlayLayoutSettings.DEFAULT
            .withGridDensity(Hud2dGridDensity.COARSE)
            .withSnapToGrid(false)
            .withClusterPosition(Hud2dClusterId.MINIMAP, Hud2dClusterPosition(0f, 0f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    Hud2dSnapGridOverlay(
                        layoutSettings = freeformSettings,
                        activeDragGuide = null,
                    )
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = true,
                        viewportWidthDp = 400.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = freeformSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        onCommitPosition = { _, pos -> committedPos = pos },
                        onResetClusterPosition = {},
                        onDragGuideChange = { guide -> dragGuideEvents += guide },
                    ) {
                        Box(modifier = Modifier.size(width = 200.dp, height = 140.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_2d_drag_surface_${Hud2dClusterId.MINIMAP.key}")
            .performTouchInput {
                swipe(
                    start = Offset(width * 0.85f, height * 0.85f),
                    end = Offset(width * 0.85f + 137f, height * 0.85f + 173f),
                    durationMillis = 200L,
                )
            }
        composeRule.waitForIdle()

        val pos = committedPos
        assertNotNull("Freeform drag must commit a normalized position (dragGuides=$dragGuideEvents)", pos)
        val snappedTo4x4 = pos!!.snapped(columns = 4, rows = 4)
        val differsFromCoarseGrid = abs(pos.x - snappedTo4x4.x) > 1e-3f || abs(pos.y - snappedTo4x4.y) > 1e-3f
        assertTrue(
            "Freeform drag should commit unclamped-to-grid coordinates inside safe area, got $pos vs 4x4 $snappedTo4x4",
            differsFromCoarseGrid,
        )
    }
}
