package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class AlphaBodyMapSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bomLayerManagerExposesBothAlphaBodyMapAndSketchpadButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BomLayerManagerTab(host = app.host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bom_open_alpha_body_map_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("bom_open_sketchpad_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun alphaBodyMapSheetPresetsTogglesPreviewAndDismissClearWork() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()
        val clearCount = AtomicInteger(0)
        val dismissCount = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = { val _ = dismissCount.incrementAndGet() },
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = { val _ = clearCount.incrementAndGet() },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("alpha_body_map_close").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_undo").assertIsNotEnabled()
        composeRule.onNodeWithTag("alpha_body_map_redo").assertIsNotEnabled()
        composeRule.onNodeWithTag("alpha_body_map_view_front").assertIsSelected().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_view_back").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_mirror_toggle").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_reset").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_save_wear").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)

        // Tap Hide Feet preset -> only LOWER_ALPHA is pushed to live preview
        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        assertEquals(setOf(AvatarTextureSlots.LOWER_ALPHA), lastPushedMasks.keys)
        composeRule.onNodeWithTag("alpha_body_map_undo").assertIsEnabled()
        composeRule.onNodeWithTag("alpha_body_map_reset").assertIsEnabled()
        composeRule.onNodeWithText("Lower Alpha", substring = true).assertIsDisplayed()

        // Toggle Eyes Alpha full-channel chip -> LOWER_ALPHA + EYES_ALPHA
        composeRule.onNodeWithTag("alpha_body_map_channel_eyes").performClick()
        composeRule.waitForIdle()
        assertEquals(
            setOf(AvatarTextureSlots.LOWER_ALPHA, AvatarTextureSlots.EYES_ALPHA),
            lastPushedMasks.keys,
        )

        // Switch to Back view
        composeRule.onNodeWithTag("alpha_body_map_view_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_view_back").assertIsSelected()

        // Close sheet -> clears ephemeral previews and triggers onDismiss
        val clearsBeforeClose = clearCount.get()
        composeRule.onNodeWithTag("alpha_body_map_close").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected ephemeral previews to clear on close", clearCount.get() > clearsBeforeClose)
        assertEquals(1, dismissCount.get())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun alphaBodyMapCanvasSupportsDpadCaptureZoneNavigationToggleAndBackExitWithoutDismissal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()
        val dismissCount = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = { val _ = dismissCount.incrementAndGet() },
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val canvas = composeRule.onNodeWithTag("alpha_body_map_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()
        val _ = canvas.assertIsFocused()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = canvas.assert(
            SemanticsMatcher("initial state describes Head as visible") { node ->
                val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                desc != null && desc.contains("Head, visible")
            },
        )

        // Enter D-pad capture with DirectionCenter
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        // Press DirectionCenter again to toggle HEAD -> HEAD_ALPHA pushed to preview
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(setOf(AvatarTextureSlots.HEAD_ALPHA), lastPushedMasks.keys)
        val _ = canvas.assert(
            SemanticsMatcher("state describes Head as hidden") { node ->
                val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                desc != null && desc.contains("Head, hidden")
            },
        )

        // Move down to NECK and toggle with DirectionCenter -> HEAD_ALPHA + UPPER_ALPHA
        val _ = canvas.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = canvas.assert(
            SemanticsMatcher("state describes Neck as visible") { node ->
                val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                desc != null && desc.contains("Neck, visible")
            },
        )

        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(
            setOf(AvatarTextureSlots.HEAD_ALPHA, AvatarTextureSlots.UPPER_ALPHA),
            lastPushedMasks.keys,
        )
        val _ = canvas.assert(
            SemanticsMatcher("state describes Neck as hidden") { node ->
                val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                desc != null && desc.contains("Neck, hidden")
            },
        )

        // Press Back -> exits D-pad capture without dismissing the sheet
        val _ = canvas.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertEquals(0, dismissCount.get())
        val _ = composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
    }

    @Test
    fun alphaBodyMapCanvasCustomAccessibilityActionsCycleAndToggleZones() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val canvasNode = composeRule.onNodeWithTag("alpha_body_map_canvas").fetchSemanticsNode()
        val nextAction = canvasNode.config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "Next body zone" }
        assertTrue("Expected 'Next body zone' custom action", nextAction != null)
        assertTrue(nextAction!!.action())
        composeRule.waitForIdle()

        val afterNextNode = composeRule.onNodeWithTag("alpha_body_map_canvas").fetchSemanticsNode()
        val toggleNeckAction = afterNextNode.config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "Toggle Neck" }
        assertTrue("Expected 'Toggle Neck' custom action after cycling from Head", toggleNeckAction != null)
        assertTrue(toggleNeckAction!!.action())
        composeRule.waitForIdle()

        assertEquals(setOf(AvatarTextureSlots.UPPER_ALPHA), lastPushedMasks.keys)
    }
}
