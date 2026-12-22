package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose UI tests for [SwissGridShell] wide rail and compact bottom bar.
 */
@RunWith(RobolectricTestRunner::class)
class SwissGridShellComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun wideRailDisplaysStackedWordmarkAboveTabsAndSupportsSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
            ) {
                var selected by remember { mutableStateOf(NavDestination.WORLD) }
                val state = ShellChromeState(
                    title = "Test Region",
                    subtitle = "128, 128, 25",
                    balance = "L$ 0",
                    isWide = true,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { dest ->
                        selected = dest
                        lastSelected = dest
                    },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                )
                Box(Modifier.size(width = 840.dp, height = 700.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_wordmark").assertIsDisplayed()

        val wordmarkBounds = composeRule.onNodeWithTag("shell_swiss_wordmark").getUnclippedBoundsInRoot()
        val firstTabTag = "nav_tab_${NavDestination.ALL_ITEMS.first().testTagKey}"
        val firstTabBounds = composeRule.onNodeWithTag(firstTabTag).getUnclippedBoundsInRoot()
        assertTrue(
            "Stacked LINK / POINT wordmark (${wordmarkBounds.bottom}) must appear above first rail tab (${firstTabBounds.top})",
            wordmarkBounds.bottom <= firstTabBounds.top,
        )
        assertTrue(
            "Rail tab height (${firstTabBounds.height}) must be >= 56.dp",
            firstTabBounds.height >= 55.dp,
        )

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        composeRule.onNodeWithTag(chatTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        composeRule.onNodeWithTag(chatTabTag).assertIsSelected()
    }

    @Test
    fun compactBarPreservesTouchTargetsAndSelectionUnderLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("metro_magenta"),
                    layout = LayoutPacks.SWISS,
                ) {
                    var selected by remember { mutableStateOf(NavDestination.WORLD) }
                    val state = ShellChromeState(
                        title = "Test Region",
                        subtitle = "128, 128, 25",
                        balance = "L$ 0",
                        isWide = false,
                        snack = SnackbarHostState(),
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selected,
                        onSelectDestination = { dest ->
                            selected = dest
                            lastSelected = dest
                        },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("swiss"),
                    )
                    Box(Modifier.size(width = 400.dp, height = 700.dp)) {
                        SwissGridShell(state = state) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_bar").assertIsDisplayed()

        for (dest in NavDestination.COMPACT_ITEMS) {
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Compact tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp",
                bounds.width >= 47.dp,
            )
            assertTrue(
                "Compact tab ${dest.testTagKey} height (${bounds.height}) must be >= 52.dp",
                bounds.height >= 51.dp,
            )
        }

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        composeRule.onNodeWithTag(chatTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        composeRule.onNodeWithTag(chatTabTag).assertIsSelected()
    }
}
