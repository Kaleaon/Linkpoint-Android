package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.resolveHudOverlayLayoutPreviewStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedDashedBorderAndPreviewStrokeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hudOverlayLayoutPreviewStyleStepsStrokesUpToTwoDpInHighContrast() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.CYBERPUNK, LayoutPacks.METRO)) {
            val stdCs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(ink, pack, highContrast = false)
            val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)
            val stdPreview = resolveHudOverlayLayoutPreviewStyle(pack, stdLook, stdCs)

            assertEquals("${pack.key} std safeAreaStrokeWidth", 1.25.dp, stdPreview.safeAreaStrokeWidth)
            assertEquals("${pack.key} std indicatorStrokeWidth", 1.dp, stdPreview.indicatorStrokeWidth)

            val hcCs = buildLinkpointColorScheme(ink, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(ink, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
            val hcPreview = resolveHudOverlayLayoutPreviewStyle(pack, hcLook, hcCs)

            assertTrue(
                "${pack.key} HC safeAreaStrokeWidth must be >= 2dp, got ${hcPreview.safeAreaStrokeWidth}",
                hcPreview.safeAreaStrokeWidth >= 2.dp,
            )
            assertTrue(
                "${pack.key} HC indicatorStrokeWidth must be >= 2dp, got ${hcPreview.indicatorStrokeWidth}",
                hcPreview.indicatorStrokeWidth >= 2.dp,
            )
        }

        // Terminal standard locks both strokes to 1dp wireframe grid; Terminal HC steps both to >= 2dp.
        val termStdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdLook = LookResolver.resolve(LayoutPacks.TERMINAL, termStdCs, termStdExtra, highContrast = false)
        val termStdPreview = resolveHudOverlayLayoutPreviewStyle(LayoutPacks.TERMINAL, termStdLook, termStdCs)
        assertEquals(1.dp, termStdPreview.safeAreaStrokeWidth)
        assertEquals(1.dp, termStdPreview.indicatorStrokeWidth)

        val termHcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcLook = LookResolver.resolve(LayoutPacks.TERMINAL, termHcCs, termHcExtra, highContrast = true)
        val termHcPreview = resolveHudOverlayLayoutPreviewStyle(LayoutPacks.TERMINAL, termHcLook, termHcCs)
        assertTrue(termHcPreview.safeAreaStrokeWidth >= 2.dp)
        assertTrue(termHcPreview.indicatorStrokeWidth >= 2.dp)
    }

    @Test
    fun themedDashedBorderModifierComposesAcrossStandardTerminalAndHighContrast() {
        var pack by mutableStateOf(LayoutPacks.DEFAULT)
        var highContrast by mutableStateOf(false)
        var preserveCue by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = pack,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                Box(
                    modifier = Modifier
                        .size(width = 120.dp, height = 40.dp)
                        .themedDashedBorder(
                            shape = look.tileShape,
                            containerColor = cs.surfaceContainerLow,
                            preserveDashAsNonColorCue = preserveCue,
                        )
                        .testTag("themed_dashed_border_box"),
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_dashed_border_box").assertIsDisplayed()

        pack = LayoutPacks.TERMINAL
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_dashed_border_box").assertIsDisplayed()

        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_dashed_border_box").assertIsDisplayed()

        preserveCue = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_dashed_border_box").assertIsDisplayed()
    }
}
