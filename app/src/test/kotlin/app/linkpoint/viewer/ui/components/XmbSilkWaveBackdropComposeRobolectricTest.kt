package app.linkpoint.viewer.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class XmbSilkWaveBackdropComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun xmbSilkWaveBackdropDoesNotRecomposeAcrossAnimationFrames() {
        var compositions = 0
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalDecorativeMotionAllowed provides true,
                ) {
                    SideEffect { compositions++ }
                    XmbSilkWaveBackdrop(animate = true)
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val initialCompositions = compositions
        assertEquals("Expected single initial composition", 1, initialCompositions)

        // Advance through multiple 60fps animation frames (~1 second total)
        repeat(60) {
            composeRule.mainClock.advanceTimeBy(16L)
        }

        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertExists().assertIsDisplayed()
        assertEquals(
            "XmbSilkWaveBackdrop must defer phase reads to draw phase without recomposing per frame",
            initialCompositions,
            compositions,
        )
    }

    @Test
    fun xmbSilkWaveBackdropRendersStaticFallbackWhenPausedOrMotionDisallowed() {
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalDecorativeMotionAllowed provides false,
                ) {
                    XmbSilkWaveBackdrop(animate = false)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertExists().assertIsDisplayed()
    }
}
