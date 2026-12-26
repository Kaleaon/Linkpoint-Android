package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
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
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TerrainSculptStudioComposeRobolectricTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dockedPanelExposesAllSixActionsAndMeets48dpTouchTargets() {
        var selectedAction by mutableStateOf(TerraformAction.RAISE)
        var selectedSize by mutableStateOf(1)
        var cameraMode by mutableStateOf(false)
        var sampleMode by mutableStateOf(false)
        var radiusMeters by mutableStateOf(4f)
        var strengthFraction by mutableStateOf(0.25f)
        val captured = mutableListOf<UiInteractionSound>()
        val haptics = mutableListOf<HapticEffect>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    TerrainSculptDockedPanel(
                        action = selectedAction,
                        brushSize = selectedSize,
                        radiusMeters = radiusMeters,
                        strengthFraction = strengthFraction,
                        cameraMode = cameraMode,
                        sampleMode = sampleMode,
                        lockedHeightMeters = null,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        onSelectAction = { selectedAction = it },
                        onSelectBrushSize = { selectedSize = it },
                        onRadiusChange = { radiusMeters = it },
                        onStrengthChange = { strengthFraction = it },
                        onCameraModeChange = { cameraMode = it },
                        onToggleSampleMode = { sampleMode = !sampleMode },
                        onClearLockedHeight = {},
                        onHaptic = { haptics += it },
                    )
                }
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

        captured.clear()
        haptics.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_size_2").performScrollTo().performClick().assertIsSelected()
        assertEquals(2, selectedSize)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), captured)
        assertEquals(listOf(HapticEffect.CHIP_TAP), haptics)

        captured.clear()
        haptics.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_mode_camera").performScrollTo().performClick().assertIsSelected()
        assertTrue(cameraMode)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), captured)
        assertEquals(listOf(HapticEffect.CHIP_TAP), haptics)

        captured.clear()
        haptics.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_sample_z").performScrollTo().performClick()
        assertTrue(sampleMode)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)
        assertEquals(listOf(HapticEffect.CHIP_TAP), haptics)

        captured.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_radius_slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { action -> assertTrue(action(9f)) }
        composeRule.waitForIdle()
        assertEquals(9f, radiusMeters, 0.001f)
        assertEquals(listOf(UiInteractionSound.SLIDER_DETENT), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_strength_slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { action -> assertTrue(action(0.75f)) }
        composeRule.waitForIdle()
        assertEquals(0.75f, strengthFraction, 0.001f)
        assertEquals(listOf(UiInteractionSound.SLIDER_DETENT), captured)
    }

    @Test
    fun topStatusPillDisplaysElevationUndoAndBlockedState() {
        var undoClicks = 0
        var closeClicks = 0
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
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
        }

        composeRule.onNodeWithTag("terrain_sculpt_top_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("terrain_sculpt_telemetry_pill").assertIsDisplayed()
        composeRule.onNodeWithText("24.5 m", substring = true).assertIsDisplayed()
        val undoNode = composeRule.onNodeWithTag("terrain_sculpt_undo_button")
        undoNode.assertIsEnabled()
        assertTrue(undoNode.getUnclippedBoundsInRoot().height >= 48.dp)
        captured.clear()
        undoNode.performClick()
        assertEquals(1, undoClicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)
        assertEquals("Undo must not close terrain sculpt tool", 0, closeClicks)

        val closeNode = composeRule.onNodeWithTag("terrain_sculpt_close_button")
        assertTrue(closeNode.getUnclippedBoundsInRoot().height >= 48.dp)
        captured.clear()
        closeNode.performClick()
        assertEquals(1, closeClicks)
        // WorldToolAndSessionEffects emits the drawer-close transition, not this button.
        assertTrue(captured.isEmpty())
    }

    @Test
    fun blockedStatusPillDisablesUndoAndShowsBlockedReason() {
        val captured = mutableListOf<UiInteractionSound>()
        var undoClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    TerrainSculptTopStatusPill(
                        elevationMeters = null,
                        lockedHeightMeters = null,
                        stylusPressure = null,
                        strengthFraction = 0.25f,
                        canTerraform = false,
                        regionBlocksTerraform = true,
                        isConnected = true,
                        undoFeedback = null,
                        onUndo = { undoClicks++ },
                        onClose = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("terrain_sculpt_blocked_status").assertIsDisplayed()
        captured.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_undo_button")
            .assertIsNotEnabled()
            .performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(0, undoClicks)
        assertTrue(captured.isEmpty())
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
}
