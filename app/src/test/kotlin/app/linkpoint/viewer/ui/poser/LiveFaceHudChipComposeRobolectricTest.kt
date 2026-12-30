package app.linkpoint.viewer.ui.poser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.computeScaledTouchTargetDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveFaceHudChipComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun liveFaceHudChipMeetsTouchTargetAndReflectsActiveCameraIndicator() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val state = mutableStateOf(LiveFacePuppeteerState())
        var toggles = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                LiveFaceHudChip(
                    state = state.value,
                    onToggle = {
                        toggles++
                        val nextActive = !state.value.isStreaming
                        state.value = state.value.copy(
                            userRequested = nextActive,
                            cameraActive = nextActive,
                            pauseReason = LiveFacePauseReason.NONE,
                        )
                    },
                )
            }
        }

        val chip = composeRule.onNodeWithTag("world_live_face_chip")
        val _ = chip.assertIsDisplayed()
        val _ = chip.assertHeightIsAtLeast(48.dp)
        val _ = chip.assertContentDescriptionEquals(context.getString(R.string.world_hud_live_face_inactive_cd))

        val _ = chip.performClick()
        composeRule.waitForIdle()
        assertEquals(1, toggles)
        val _ = chip.assertContentDescriptionEquals(context.getString(R.string.world_hud_live_face_active_cd))

        val _ = chip.performClick()
        composeRule.waitForIdle()
        assertEquals(2, toggles)
        val _ = chip.assertContentDescriptionEquals(context.getString(R.string.world_hud_live_face_inactive_cd))
    }

    @Test
    fun liveFaceHudChipScalesAbove48DpAt140PercentAndEnforcesMinimumFloorAt75Percent() {
        var chipMinHeight by mutableStateOf(computeScaledTouchTargetDp(scale = 0.75f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                LiveFaceHudChip(
                    state = LiveFacePuppeteerState(),
                    onToggle = {},
                    minHeight = chipMinHeight,
                )
            }
        }

        val chip = composeRule.onNodeWithTag("world_live_face_chip")
        val _ = chip.assertIsDisplayed()
        val _ = chip.assertHeightIsAtLeast(48.dp)
        val compactBounds = chip.getUnclippedBoundsInRoot()

        // Even a raw sub-48.dp minHeight must clamp at the 48.dp touch-target floor.
        composeRule.runOnUiThread {
            chipMinHeight = 32.dp
        }
        composeRule.waitForIdle()
        val _ = chip.assertHeightIsAtLeast(48.dp)

        // Scaling up to 1.40x must grow the chip height above 48.dp.
        composeRule.runOnUiThread {
            chipMinHeight = computeScaledTouchTargetDp(scale = 1.40f)
        }
        composeRule.waitForIdle()
        val scaledBounds = chip.getUnclippedBoundsInRoot()
        assertTrue(
            "LiveFaceHudChip must grow above 48.dp at 1.40x scale (actual=${scaledBounds.height})",
            scaledBounds.height > 48.dp,
        )
        assertTrue(
            "LiveFaceHudChip height must grow from 0.75x to 1.40x (${scaledBounds.height} > ${compactBounds.height})",
            scaledBounds.height > compactBounds.height,
        )
    }
}
