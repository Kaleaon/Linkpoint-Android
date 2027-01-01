package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Robolectric tests verifying that `EepDayCycleTimelineCard` adapts its time-axis tick density
 * under compact widths / large font scales (`00:00`, `12:00`, `24:00`) while keeping all five
 * ticks (`00:00`, `06:00`, `12:00`, `18:00`, `24:00`) on wide layouts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w600dp-h800dp-port")
class EepAdaptiveLayoutRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    @Test
    fun timelineRendersThreeCompactTicksAt320dp() {
        renderTimeline(width = 320.dp, fontScale = 1.0f)
        val _ = composeRule.onNodeWithText("00:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("12:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("24:00").assertIsDisplayed()
        composeRule.onNodeWithText("06:00").assertDoesNotExist()
        composeRule.onNodeWithText("18:00").assertDoesNotExist()
    }

    @Test
    fun timelineRendersFiveTicksAtWideWidth() {
        renderTimeline(width = 560.dp, fontScale = 1.0f)
        val _ = composeRule.onNodeWithText("00:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("06:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("12:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("18:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("24:00").assertIsDisplayed()
    }

    @Test
    fun timelineFallsBackToThreeCompactTicksAtLargeFontScale() {
        renderTimeline(width = 560.dp, fontScale = 1.5f)
        val _ = composeRule.onNodeWithText("00:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("12:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("24:00").assertIsDisplayed()
        composeRule.onNodeWithText("06:00").assertDoesNotExist()
        composeRule.onNodeWithText("18:00").assertDoesNotExist()
    }

    private fun renderTimeline(
        width: Dp,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Surface {
                        Box(modifier = Modifier.width(width)) {
                            EepDayCycleTimelineCard(
                                draft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0),
                                isPlaying = false,
                                working = false,
                                envLockedByRlva = false,
                                onTogglePlay = {},
                                onScrub = {},
                                onSelectKeyframe = {},
                                onMoveKeyframe = { _, _ -> },
                                onAddKeyframe = {},
                                onLoadAssetToKeyframe = {},
                                onDeleteKeyframe = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }
}
