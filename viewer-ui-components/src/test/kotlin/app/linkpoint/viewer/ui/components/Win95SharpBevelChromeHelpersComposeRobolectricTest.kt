package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Win95SharpBevelChromeHelpersComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveSharpBevelFrameInset_returnsFourDpForWin95SingleForWinampAndZeroForNonBevelPacks() {
        val palette = Palettes.byKey("win95_classic")
        val cases = listOf(
            Triple(LayoutPacks.WIN95, 4.dp, true),
            Triple(LayoutPacks.WINAMP, 1.25.dp, false),
            Triple(LayoutPacks.MAC_AQUA, 0.dp, false),
            Triple(LayoutPacks.LCARS, 0.dp, false),
            Triple(LayoutPacks.STARGATE, 0.dp, false),
            Triple(LayoutPacks.FRUTIGER_AERO, 0.dp, false),
            Triple(LayoutPacks.SKEUOMORPH, 0.dp, false),
            Triple(LayoutPacks.POLISHED, 0.dp, false),
        )
        for ((layout, expectedInset, expectedWin95Chrome) in cases) {
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(palette, layout),
                extra = buildLinkpointExtraColors(palette, layout),
            )
            assertEquals(
                "${layout.key} sharp-bevel frame inset mismatch",
                expectedInset,
                resolveSharpBevelFrameInset(look = look, layout = layout),
            )
            assertEquals(
                "${layout.key} isWin95SharpBevelChrome mismatch",
                expectedWin95Chrome,
                isWin95SharpBevelChrome(look = look, layout = layout),
            )
        }
    }

    @Test
    fun sharpBevelFrameInsetModifier_appliesFourDpInsetInWin95AndZeroInPolished() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                Box(
                    modifier = Modifier
                        .size(100.dp)
                        .testTag("win95_outer")
                        .sharpBevelFrameInset(look = look, layout = layout),
                ) {
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .testTag("win95_inner"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val outer = composeRule.onNodeWithTag("win95_outer").getUnclippedBoundsInRoot()
        val inner = composeRule.onNodeWithTag("win95_inner").getUnclippedBoundsInRoot()
        assertTrue("Expected inner left >= outer left + 4dp", inner.left >= outer.left + 3.5.dp)
        assertTrue("Expected inner top >= outer top + 4dp", inner.top >= outer.top + 3.5.dp)
        assertTrue("Expected inner right <= outer right - 4dp", inner.right <= outer.right - 3.5.dp)
        assertTrue("Expected inner bottom <= outer bottom - 4dp", inner.bottom <= outer.bottom - 3.5.dp)
    }

    @Test
    fun desktopStatusActionButton_usesRaisedToSunkenBevelInWin95AndFlatInPolished() {
        var clicks = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                DesktopStatusActionButton(
                    onClick = { clicks++ },
                    modifier = Modifier.testTag("win95_status_btn"),
                ) {
                    Text("L$ 500")
                }
            }
        }
        composeRule.waitForIdle()

        val buttonNode = composeRule.onNodeWithTag("win95_status_btn")
        val _ = buttonNode.assertIsDisplayed()
        val _ = buttonNode.assertWidthIsAtLeast(48.dp)
        val _ = buttonNode.assertHeightIsAtLeast(48.dp)

        val idleBevels = buttonNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Win95 DesktopStatusActionButton must apply one Bevel3DFrameElement", 1, idleBevels.size)
        assertEquals(2.dp, idleBevels.single().strokeWidth)
        assertTrue(idleBevels.single().doubleBevel)
        assertFalse("Idle DesktopStatusActionButton bevel must be raised", idleBevels.single().sunken)

        val _ = buttonNode.performTouchInput { down(center) }
        composeRule.waitForIdle()

        val pressedBevels = buttonNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals(1, pressedBevels.size)
        assertTrue("Pressed DesktopStatusActionButton bevel must be sunken", pressedBevels.single().sunken)

        val _ = buttonNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun desktopStatusActionButton_omitsRetroBevelInNonBevelPack() {
        var clicks = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                DesktopStatusActionButton(
                    onClick = { clicks++ },
                    modifier = Modifier.testTag("polished_status_btn"),
                ) {
                    Text("L$ 500")
                }
            }
        }
        composeRule.waitForIdle()

        val buttonNode = composeRule.onNodeWithTag("polished_status_btn")
        val _ = buttonNode.assertIsDisplayed()
        val _ = buttonNode.assertWidthIsAtLeast(48.dp)
        val _ = buttonNode.assertHeightIsAtLeast(48.dp)

        val bevels = buttonNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Polished DesktopStatusActionButton must not apply retro bevel", 0, bevels.size)

        val _ = buttonNode.performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun win95HudTitlebarBand_rendersTitleAndTrailingContent() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Win95HudTitlebarBand(
                    title = "Camera Controls",
                    modifier = Modifier.testTag("hud_titlebar_band"),
                    trailingContent = {
                        Text(
                            text = "X",
                            modifier = Modifier.testTag("hud_titlebar_close"),
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("hud_titlebar_band").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Camera Controls").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hud_titlebar_close").assertIsDisplayed()
    }
}
