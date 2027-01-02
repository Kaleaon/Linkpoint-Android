package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RlvaLockedScreenPlaceholderComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        viewportWidthDp: Dp = 411.dp,
        selected: NavDestination = NavDestination.WORLD,
        snack: SnackbarHostState = remember { SnackbarHostState() },
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = false,
        isCompactHeight = false,
        viewportWidthDp = viewportWidthDp,
        snack = snack,
        host = testHost(),
        destinationBadges = emptyMap(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        compactItems = NavDestination.COMPACT_ITEMS,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
        subscreenHeader = null,
    )

    @Test
    fun rlvaLockedScreenPlaceholderClearsFloatingDockAndCentersOnCompactPortrait() {
        val viewportWidth = 360.dp
        val viewportHeight = 600.dp
        var clearClicks = 0
        var disableClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.INVENTORY,
                        ),
                    ) {
                        RlvaLockedScreenPlaceholder(
                            title = "Inventory",
                            message = "Inventory access is currently restricted by an active RLVa session.",
                            onEmergencyClear = { clearClicks++ },
                            onDisableRlva = { disableClicks++ },
                            modifier = Modifier.testTag("rlva_locked_compact_test"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val clearBounds = composeRule.onNodeWithTag("rlva_locked_emergency_clear")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val disableBounds = composeRule.onNodeWithTag("rlva_locked_disable")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Emergency clear button bottom (${clearBounds.bottom}) must clear floating dock top (${dockBounds.top})",
            clearBounds.bottom.value <= dockBounds.top.value + 1.0f,
        )
        assertTrue(
            "Disable RLVa button bottom (${disableBounds.bottom}) must clear floating dock top (${dockBounds.top})",
            disableBounds.bottom.value <= dockBounds.top.value + 1.0f,
        )
        assertFalse(
            "Emergency clear button must not intersect floating dock",
            rectsIntersect(clearBounds, dockBounds),
        )
        assertFalse(
            "Disable RLVa button must not intersect floating dock",
            rectsIntersect(disableBounds, dockBounds),
        )

        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").performClick()
        composeRule.waitForIdle()

        assertEquals(1, clearClicks)
        assertEquals(1, disableClicks)
    }

    @Test
    fun rlvaLockedScreenPlaceholderScrollsButtonsAboveFloatingDockAtLargeFontScaleAndShortViewport() {
        val viewportWidth = 360.dp
        val viewportHeight = 520.dp
        var clearClicks = 0
        var disableClicks = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.INVENTORY,
                            ),
                        ) {
                            RlvaLockedScreenPlaceholder(
                                title = "Inventory",
                                message = "Inventory access is currently restricted by an active RLVa session. Use the emergency release controls below to clear restrictions or disable RLVa.",
                                onEmergencyClear = { clearClicks++ },
                                onDisableRlva = { disableClicks++ },
                                modifier = Modifier.testTag("rlva_locked_large_font_test"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performScrollTo()
        composeRule.waitForIdle()
        val clearBounds = composeRule.onNodeWithTag("rlva_locked_emergency_clear")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Scrolled emergency clear button bottom (${clearBounds.bottom}) must clear floating dock top (${dockBounds.top})",
            clearBounds.bottom.value <= dockBounds.top.value + 1.0f,
        )
        val _ = composeRule.onNodeWithTag("rlva_locked_emergency_clear").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rlva_locked_disable").performScrollTo()
        composeRule.waitForIdle()
        val disableBounds = composeRule.onNodeWithTag("rlva_locked_disable")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Scrolled disable RLVa button bottom (${disableBounds.bottom}) must clear floating dock top (${dockBounds.top})",
            disableBounds.bottom.value <= dockBounds.top.value + 1.0f,
        )
        val _ = composeRule.onNodeWithTag("rlva_locked_disable").performClick()
        composeRule.waitForIdle()

        assertEquals(1, clearClicks)
        assertEquals(1, disableClicks)
    }

    @Test
    fun rlvaLockedScreenPlaceholderClearsTopAndStartOverlayInsets() {
        val viewportWidth = 480.dp
        val viewportHeight = 420.dp
        val topInset = 72.dp
        val startInset = 88.dp
        val bottomInset = 64.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalShellOverlayInsets provides PaddingValues(
                        start = startInset,
                        top = topInset,
                        end = 0.dp,
                        bottom = bottomInset,
                    ),
                ) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        RlvaLockedScreenPlaceholder(
                            title = "World Map",
                            message = "World map access is currently restricted by an active RLVa session.",
                            onEmergencyClear = {},
                            onDisableRlva = {},
                            modifier = Modifier.testTag("rlva_locked_all_insets_test"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val clearBounds = composeRule.onNodeWithTag("rlva_locked_emergency_clear")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val disableBounds = composeRule.onNodeWithTag("rlva_locked_disable")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Emergency clear button left (${clearBounds.left}) must clear start overlay inset ($startInset)",
            clearBounds.left.value >= startInset.value - 1.0f,
        )
        assertTrue(
            "Emergency clear button top (${clearBounds.top}) must clear top overlay inset ($topInset)",
            clearBounds.top.value >= topInset.value - 1.0f,
        )
        assertTrue(
            "Disable RLVa button bottom (${disableBounds.bottom}) must clear bottom overlay inset (${viewportHeight - bottomInset})",
            disableBounds.bottom.value <= (viewportHeight - bottomInset).value + 1.0f,
        )
    }

    private fun rectsIntersect(a: DpRect, b: DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
}
