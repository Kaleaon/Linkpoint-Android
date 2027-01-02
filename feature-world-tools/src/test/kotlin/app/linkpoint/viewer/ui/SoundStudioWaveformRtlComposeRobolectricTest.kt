package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SoundStudioWaveformRtlComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rtlTrimHandlesStayOrderedLeftToRightAndDraggingRightIncreasesFraction() {
        var trimStart by mutableFloatStateOf(0.20f)
        var trimEnd by mutableFloatStateOf(0.70f)
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.width(360.dp)) {
                        SoundStudioWaveformScrubber(
                            waveformPeaks = FloatArray(32) { 0.5f },
                            totalDurationSec = 10f,
                            trimStartFraction = trimStart,
                            trimEndFraction = trimEnd,
                            playbackProgress = 0f,
                            isPlaying = false,
                            chunkPlans = emptyList(),
                            enabled = true,
                            onTrimStartChange = { trimStart = it },
                            onTrimEndChange = { trimEnd = it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val startBefore = composeRule.onNodeWithTag("mic_studio_trim_start_handle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val endBefore = composeRule.onNodeWithTag("mic_studio_trim_end_handle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected start handle (${startBefore.left}) to sit left of end handle (${endBefore.left}) in RTL",
            startBefore.left < endBefore.left,
        )

        val dragDeltaPx = 60f * densityScale
        composeRule.onNodeWithTag("mic_studio_trim_start_handle").performTouchInput {
            swipe(
                start = center,
                end = Offset(center.x + dragDeltaPx, center.y),
                durationMillis = 150,
            )
        }
        composeRule.waitForIdle()

        val startAfter = composeRule.onNodeWithTag("mic_studio_trim_start_handle")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected dragging start handle right in RTL to increase trimStartFraction (was 0.20, now $trimStart)",
            trimStart > 0.25f,
        )
        assertTrue(
            "Expected dragging start handle right in RTL to move handle physically right (before=${startBefore.left}, after=${startAfter.left})",
            startAfter.left > startBefore.left,
        )

        val endFractionBeforeDrag = trimEnd
        composeRule.onNodeWithTag("mic_studio_trim_end_handle").performTouchInput {
            swipe(
                start = center,
                end = Offset(center.x + dragDeltaPx, center.y),
                durationMillis = 150,
            )
        }
        composeRule.waitForIdle()

        val endAfter = composeRule.onNodeWithTag("mic_studio_trim_end_handle")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected dragging end handle right in RTL to increase trimEndFraction (before=$endFractionBeforeDrag, after=$trimEnd)",
            trimEnd > endFractionBeforeDrag + 0.05f,
        )
        assertTrue(
            "Expected dragging end handle right in RTL to move handle physically right (before=${endBefore.left}, after=${endAfter.left})",
            endAfter.left > endBefore.left,
        )
    }
}
