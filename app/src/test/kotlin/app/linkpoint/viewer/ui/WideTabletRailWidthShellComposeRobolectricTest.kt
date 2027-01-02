package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WideTabletRailWidthShellComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun orbitalLayout() = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }

    private fun intersects(a: DpRect, b: DpRect, toleranceDp: Float = 1f): Boolean {
        val overlapX = minOf(a.right.value, b.right.value) - maxOf(a.left.value, b.left.value)
        val overlapY = minOf(a.bottom.value, b.bottom.value) - maxOf(a.top.value, b.top.value)
        return overlapX > toleranceDp && overlapY > toleranceDp
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTablet1024dpNonWorldExpandsLiquidGlassRailTo104dpAndKeepsWorldModeSlim() {
        verifyLiquidGlassWideTabletRailContract(viewportLabel = "1024x768")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wideTablet1280dpNonWorldExpandsLiquidGlassRailTo104dpAndKeepsWorldModeSlim() {
        verifyLiquidGlassWideTabletRailContract(viewportLabel = "1280x800")
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun mediumWide840dpNonWorldPreservesSlim72dpLiquidGlassRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Inventory",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.INVENTORY,
                        onSelectDestination = {},
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "840dp non-World Liquid Glass rail must preserve slim 72dp base width",
            72f,
            railBounds.width.value,
            2f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTablet1024dpNonWorldExpandsOrbitalRailTo104dpAndKeepsWorldModeSlim() {
        verifyOrbitalWideTabletRailContract(viewportLabel = "1024x768")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wideTablet1280dpNonWorldExpandsOrbitalRailTo104dpAndKeepsWorldModeSlim() {
        verifyOrbitalWideTabletRailContract(viewportLabel = "1280x800")
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun mediumWide840dpNonWorldPreservesSlim68dpOrbitalRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.ORBITAL_HUD,
                    state = ShellChromeState(
                        title = "Inventory",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.INVENTORY,
                        onSelectDestination = {},
                        layout = orbitalLayout(),
                    ),
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "840dp non-World Orbital rail must preserve slim 68dp base width",
            68f,
            railBounds.width.value,
            2f,
        )
    }

    private fun verifyLiquidGlassWideTabletRailContract(viewportLabel: String) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.INVENTORY)
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = if (selected == NavDestination.WORLD) "World" else "Inventory",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selected,
                        onSelectDestination = { selected = it },
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    measuredOverlayInsets = LocalShellOverlayInsets.current
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val expandedRailBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "[$viewportLabel] Liquid Glass non-World rail must expand to 104dp",
            104f,
            expandedRailBounds.width.value,
            2f,
        )
        val expandedStartInset = measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr)
        assertTrue(
            "[$viewportLabel] Liquid Glass overlay start inset ($expandedStartInset) must clear expanded rail right (${expandedRailBounds.right})",
            expandedStartInset.value >= expandedRailBounds.right.value - 1f,
        )

        assertPrimaryNavLabelsFitWithoutWrapOrEllipsis(
            viewportLabel = viewportLabel,
            shellLabel = "LiquidGlass",
        )

        selected = NavDestination.WORLD
        composeRule.waitForIdle()
        val worldRailBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "[$viewportLabel] Liquid Glass World-mode rail must return to slim 72dp",
            72f,
            worldRailBounds.width.value,
            2f,
        )
        val worldStartInset = measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr)
        assertTrue(
            "[$viewportLabel] Liquid Glass World overlay start inset ($worldStartInset) must clear slim rail right (${worldRailBounds.right})",
            worldStartInset.value >= worldRailBounds.right.value - 1f,
        )
    }

    private fun verifyOrbitalWideTabletRailContract(viewportLabel: String) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.INVENTORY)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.ORBITAL_HUD,
                    state = ShellChromeState(
                        title = if (selected == NavDestination.WORLD) "World" else "Inventory",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selected,
                        onSelectDestination = { selected = it },
                        layout = orbitalLayout(),
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("orbital_wide_tablet_content"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expandedRailBounds = composeRule.onNodeWithTag("shell_orbital_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "[$viewportLabel] Orbital non-World rail must expand to 104dp",
            104f,
            expandedRailBounds.width.value,
            2f,
        )

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "[$viewportLabel] Orbital canopy ($canopyBounds) must clear expanded rail ($expandedRailBounds)",
            !intersects(canopyBounds, expandedRailBounds) &&
                canopyBounds.left.value >= expandedRailBounds.right.value - 1f,
        )

        assertPrimaryNavLabelsFitWithoutWrapOrEllipsis(
            viewportLabel = viewportLabel,
            shellLabel = "Orbital",
        )

        selected = NavDestination.WORLD
        composeRule.waitForIdle()
        val worldRailBounds = composeRule.onNodeWithTag("shell_orbital_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "[$viewportLabel] Orbital World-mode rail must return to slim 68dp",
            68f,
            worldRailBounds.width.value,
            2f,
        )
        val worldCanopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "[$viewportLabel] Orbital World canopy ($worldCanopyBounds) must clear slim rail ($worldRailBounds)",
            !intersects(worldCanopyBounds, worldRailBounds) &&
                worldCanopyBounds.left.value >= worldRailBounds.right.value - 1f,
        )
    }

    private fun assertPrimaryNavLabelsFitWithoutWrapOrEllipsis(
        viewportLabel: String,
        shellLabel: String,
    ) {
        for (dest in NavDestination.PRIMARY_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.performScrollTo()
            composeRule.waitForIdle()
            val textLayouts = mutableListOf<TextLayoutResult>()
            val resolved = tabNode.fetchSemanticsNode()
                .config.getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
                ?.invoke(textLayouts) == true
            assertTrue(
                "[$viewportLabel] Expected TextLayoutResult for ${dest.testTagKey}",
                resolved && textLayouts.isNotEmpty(),
            )
            val labelLayout = textLayouts.last()
            val labelText = labelLayout.layoutInput.text.text
            val maxWidthPx = labelLayout.layoutInput.constraints.maxWidth.toFloat()
            assertFalse(
                "[$viewportLabel $shellLabel ${dest.testTagKey}] label '$labelText' must not overflow vertically",
                labelLayout.didOverflowHeight,
            )
            for (line in 0 until labelLayout.lineCount) {
                assertFalse(
                    "[$viewportLabel $shellLabel ${dest.testTagKey}] label '$labelText' line $line must not ellipsize",
                    labelLayout.isLineEllipsized(line),
                )
                val lineWidthPx = labelLayout.getLineRight(line) - labelLayout.getLineLeft(line)
                assertTrue(
                    "[$viewportLabel $shellLabel ${dest.testTagKey}] label '$labelText' line $line width ($lineWidthPx px) must fit within maxWidth ($maxWidthPx px)",
                    lineWidthPx <= maxWidthPx + 0.5f,
                )
            }
            for (line in 0 until labelLayout.lineCount - 1) {
                val lineEnd = labelLayout.getLineEnd(line, visibleEnd = true)
                val breaksAtWordBoundary = (lineEnd > 0 && labelText[lineEnd - 1].isWhitespace()) ||
                    (lineEnd < labelText.length && labelText[lineEnd].isWhitespace())
                assertTrue(
                    "[$viewportLabel $shellLabel ${dest.testTagKey}] label '$labelText' must not wrap mid-word",
                    breaksAtWordBoundary,
                )
            }
        }
    }
}
