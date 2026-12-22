package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class WinampClassicShellLedReadoutRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderWinampShell(
        viewportWidth: Dp,
        viewportHeight: Dp = 800.dp,
        title: String = "World",
        subtitle: String = "Ahern · Resident",
        isWide: Boolean = false,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.WINAMP,
            ) {
                Box(Modifier.width(viewportWidth).height(viewportHeight)) {
                    WinampClassicShell(
                        state = ShellChromeState(
                            title = title,
                            subtitle = subtitle,
                            balance = "L$ 0",
                            isWide = isWide,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = LayoutPacks.WINAMP,
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }
    }

    @Test
    fun compact360DpShowsRealSubtitleWithCompactEqAndHeaderTracking() {
        val liveSubtitle = "Ahern · Resident"
        val expectedSubtitle = liveSubtitle.uppercase(Locale.getDefault())
        renderWinampShell(
            viewportWidth = 360.dp,
            title = "World",
            subtitle = liveSubtitle,
        )

        composeRule.onNodeWithText(expectedSubtitle).assertIsDisplayed()
        composeRule.onAllNodesWithText("128KBPS", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("44KHZ", substring = true).assertCountEquals(0)

        val eqNode = composeRule.onNodeWithTag("winamp_eq_visualizer")
        eqNode.assertIsDisplayed()
        val eqBounds = eqNode.getUnclippedBoundsInRoot()
        assertEquals(24f, eqBounds.width.value, 0.5f)

        val titleNode = composeRule.onNode(hasText("WORLD") and isHeading())
        titleNode.assertIsDisplayed()
        val titleBounds = titleNode.getUnclippedBoundsInRoot()
        // Outer 6dp + inner 6dp + compact EQ 24dp + spacer 4dp = 40dp (saves 34dp on left + 2dp on right = 36dp)
        assertTrue(
            "Expected LED text column to start near 40dp on 360dp viewport, was ${titleBounds.left}",
            titleBounds.left <= 42.dp,
        )

        val textLayouts = mutableListOf<TextLayoutResult>()
        val getLayoutAction = titleNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertNotNull("LED title should expose GetTextLayoutResult", getLayoutAction)
        assertEquals(true, getLayoutAction!!.action?.invoke(textLayouts))
        assertTrue("Expected at least one TextLayoutResult for LED title", textLayouts.isNotEmpty())
        assertEquals(
            LayoutPacks.WINAMP.headerLetterSpacing.sp,
            textLayouts.first().layoutInput.style.letterSpacing,
        )
    }

    @Test
    fun wide412DpShowsFullEqAndLocalizedFallbackStatusWhenSubtitleBlank() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedFallback = app.getString(R.string.shell_classic_winamp_status_online).uppercase(Locale.getDefault())

        renderWinampShell(
            viewportWidth = 412.dp,
            title = "World",
            subtitle = "   ",
        )

        composeRule.onNodeWithText(expectedFallback).assertIsDisplayed()
        composeRule.onAllNodesWithText("128KBPS", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("44KHZ", substring = true).assertCountEquals(0)

        val eqNode = composeRule.onNodeWithTag("winamp_eq_visualizer")
        eqNode.assertIsDisplayed()
        val eqBounds = eqNode.getUnclippedBoundsInRoot()
        assertEquals(52f, eqBounds.width.value, 0.5f)

        val titleNode = composeRule.onNode(hasText("WORLD") and isHeading())
        titleNode.assertIsDisplayed()
        val textLayouts = mutableListOf<TextLayoutResult>()
        val getLayoutAction = titleNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertNotNull("LED title should expose GetTextLayoutResult", getLayoutAction)
        assertEquals(true, getLayoutAction!!.action?.invoke(textLayouts))
        assertTrue("Expected at least one TextLayoutResult for LED title", textLayouts.isNotEmpty())
        assertEquals(
            LayoutPacks.WINAMP.headerLetterSpacing.sp,
            textLayouts.first().layoutInput.style.letterSpacing,
        )
    }
}
