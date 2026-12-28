package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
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
}
