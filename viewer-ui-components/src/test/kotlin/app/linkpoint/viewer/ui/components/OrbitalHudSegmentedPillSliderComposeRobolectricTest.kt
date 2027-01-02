package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbitalHudSegmentedPillSliderComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun orbitalHudSkinSliderRendersSegmentedPillTrackWithOrbitalThumbInLtrRtlAndHighContrast() {
        var value by mutableFloatStateOf(0.6f)
        var enabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalHighContrastEnabled provides highContrast,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.ORBITAL,
                ) {
                    Box(modifier = Modifier.width(240.dp).testTag("orbital_slider_container")) {
                        SkinSlider(
                            value = value,
                            onValueChange = { value = it },
                            enabled = enabled,
                            modifier = Modifier.testTag("orbital_slider_probe"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val sliderNode = composeRule.onNodeWithTag("orbital_slider_probe")
        val _ = sliderNode.assertExists()
        val _ = sliderNode.assertRangeInfoEquals(ProgressBarRangeInfo(0.6f, 0f..1f, 0))
        val containerBounds = composeRule.onNodeWithTag("orbital_slider_container").getBoundsInRoot()
        assertTrue("Orbital HUD SkinSlider height (${containerBounds.height}) must be >= 48.dp", containerBounds.height >= 48.dp)

        val _ = composeRule.onNodeWithTag("skin_slider_track", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_orbital", useUnmergedTree = true).assertExists()

        // Verify RTL, high-contrast, and disabled states render cleanly without errors.
        layoutDirection = LayoutDirection.Rtl
        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("skin_slider_track", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_orbital", useUnmergedTree = true).assertExists()

        enabled = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("skin_slider_track", useUnmergedTree = true).assertExists()
    }

    @Test
    fun lcarsSkinSliderContinuesToRenderSegmentedPillTrackAndLcarsThumb() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.LCARS,
            ) {
                Box(modifier = Modifier.width(240.dp).testTag("lcars_slider_container")) {
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                        modifier = Modifier.testTag("lcars_slider_probe"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val sliderNode = composeRule.onNodeWithTag("lcars_slider_probe")
        val _ = sliderNode.assertExists()
        val containerBounds = composeRule.onNodeWithTag("lcars_slider_container").getBoundsInRoot()
        assertTrue("LCARS SkinSlider height (${containerBounds.height}) must be >= 48.dp", containerBounds.height >= 48.dp)
        val _ = composeRule.onNodeWithTag("skin_slider_track", useUnmergedTree = true).assertExists()
    }
}
