package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TerrainSculptStudioComposeRobolectricTest {
    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    private fun assertPhoneStressInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TerrainSculptTopStatusPill(
                                elevationMeters = 24.5f,
                                lockedHeightMeters = null,
                                stylusPressure = 0.75f,
                                strengthFraction = 0.5f,
                                canTerraform = true,
                                regionBlocksTerraform = false,
                                isConnected = true,
                                undoFeedback = null,
                                onUndo = {},
                                onClose = {},
                            )
                            TerrainSculptDockedPanel(
                                action = TerraformAction.RAISE,
                                brushSize = 1,
                                radiusMeters = 4f,
                                strengthFraction = 0.25f,
                                cameraMode = false,
                                sampleMode = false,
                                lockedHeightMeters = null,
                                canTerraform = true,
                                regionBlocksTerraform = false,
                                onSelectAction = {},
                                onSelectBrushSize = {},
                                onRadiusChange = {},
                                onStrengthChange = {},
                                onCameraModeChange = {},
                                onToggleSampleMode = {},
                                onClearLockedHeight = {},
                                onHaptic = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "terrain_sculpt_studio",
            surfaceDisplayName = "Terrain Sculpt Studio",
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
        )
        assertTrue(
            "Expected zero layout invariant violations for $configName, got:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun dockedPanelExposesAllSixActionsAndMeets48dpTouchTargets() {
        var selectedAction = TerraformAction.RAISE
        var selectedSize = 1
        var cameraMode = false
        var sampleMode = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TerrainSculptDockedPanel(
                    action = selectedAction,
                    brushSize = selectedSize,
                    radiusMeters = 4f,
                    strengthFraction = 0.25f,
                    cameraMode = cameraMode,
                    sampleMode = sampleMode,
                    lockedHeightMeters = null,
                    canTerraform = true,
                    regionBlocksTerraform = false,
                    onSelectAction = { selectedAction = it },
                    onSelectBrushSize = { selectedSize = it },
                    onRadiusChange = {},
                    onStrengthChange = {},
                    onCameraModeChange = { cameraMode = it },
                    onToggleSampleMode = { sampleMode = !sampleMode },
                    onClearLockedHeight = {},
                    onHaptic = {},
                )
            }
        }

        for (action in TerraformAction.entries) {
            val node = composeRule.onNodeWithTag("terrain_sculpt_action_${action.name.lowercase()}")
            node.performScrollTo().assertIsDisplayed()
            assertTrue(
                "Action chip ${action.name} height should be >= 48dp",
                node.getUnclippedBoundsInRoot().height >= 48.dp,
            )
        }

        composeRule.onNodeWithTag("terrain_sculpt_action_flatten").performScrollTo().performClick()
        assertEquals(TerraformAction.FLATTEN, selectedAction)

        composeRule.onNodeWithTag("terrain_sculpt_size_2").performClick()
        assertEquals(2, selectedSize)

        composeRule.onNodeWithTag("terrain_sculpt_mode_camera").performClick()
        assertTrue(cameraMode)

        composeRule.onNodeWithTag("terrain_sculpt_sample_z").performClick()
        assertTrue(sampleMode)
    }

    @Test
    fun topStatusPillDisplaysElevationUndoAndBlockedState() {
        var undoClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TerrainSculptTopStatusPill(
                    elevationMeters = 24.5f,
                    lockedHeightMeters = null,
                    stylusPressure = 0.75f,
                    strengthFraction = 0.5f,
                    canTerraform = true,
                    regionBlocksTerraform = false,
                    isConnected = true,
                    undoFeedback = null,
                    onUndo = { undoClicks++ },
                    onClose = { closeClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("terrain_sculpt_top_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("terrain_sculpt_telemetry_pill").assertIsDisplayed()
        composeRule.onNodeWithText("24.5 m", substring = true).assertIsDisplayed()
        val undoNode = composeRule.onNodeWithTag("terrain_sculpt_undo_button")
        undoNode.assertIsEnabled()
        assertTrue(undoNode.getUnclippedBoundsInRoot().height >= 48.dp)
        undoNode.performClick()
        assertEquals(1, undoClicks)
        assertEquals("Undo must not close terrain sculpt tool", 0, closeClicks)

        val closeNode = composeRule.onNodeWithTag("terrain_sculpt_close_button")
        assertTrue(closeNode.getUnclippedBoundsInRoot().height >= 48.dp)
        closeNode.performClick()
        assertEquals(1, closeClicks)
    }

    @Test
    fun blockedStatusPillDisablesUndoAndShowsBlockedReason() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TerrainSculptTopStatusPill(
                    elevationMeters = null,
                    lockedHeightMeters = null,
                    stylusPressure = null,
                    strengthFraction = 0.25f,
                    canTerraform = false,
                    regionBlocksTerraform = true,
                    isConnected = true,
                    undoFeedback = null,
                    onUndo = {},
                    onClose = {},
                )
            }
        }

        composeRule.onNodeWithTag("terrain_sculpt_blocked_status").assertIsDisplayed()
        composeRule.onNodeWithTag("terrain_sculpt_undo_button").assertIsNotEnabled()
    }

    @Test
    fun parcelAdminShortcutRequestsTerrainSculptWorldTool() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        host.requestAppNavigation(
            tab = "WORLD",
            clearMoreScreen = true,
            worldTool = ActiveWorldTool.TERRAIN_SCULPT.name,
        )

        assertEquals("WORLD", host.pendingTabNavigation.value?.second)
        assertEquals(ActiveWorldTool.TERRAIN_SCULPT.name, host.pendingWorldToolNavigation.value?.second)
        assertEquals(WorldToolPresentationMode.DOCKED_VIEWPORT, ActiveWorldTool.TERRAIN_SCULPT.presentationMode)

        val parcel = ParcelInfo(
            localId = 1,
            name = "Test",
            description = "",
            areaSqm = 512,
            ownerId = UUID.randomUUID(),
            maxPrims = 117,
            totalPrims = 0,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.ALLOW_TERRAFORM,
        )
        assertTrue(
            host.session.canTerraformCurrentParcel(
                parcel,
                RegionInfo(name = "Sim", access = 13, handle = 1L, regionFlags = 0L),
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun terrainSculptStudioPassesPhone320dpInvariants() {
        assertPhoneStressInvariants(
            configName = "terrain_sculpt_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun terrainSculptStudioPassesPhone360dpFontScale1_5xInvariants() {
        assertPhoneStressInvariants(
            configName = "terrain_sculpt_phone_360dp_1.5x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun terrainSculptStudioPassesPhone360dpFontScale2_0xInvariants() {
        assertPhoneStressInvariants(
            configName = "terrain_sculpt_phone_360dp_2.0x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 2.0f,
        )
    }
}
