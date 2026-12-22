package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LcarsWorldFrameAndPillsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor("lcars"),
    )

    @Test
    fun compactPhoneWorldMode_meetsUnobstructedFloorAndRestoresHeaderOnNonWorld() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val worldBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
        val topChrome = worldBounds.top
        val bottomChrome = 800.dp - worldBounds.bottom
        val horizontalChrome = 360.dp - worldBounds.width
        val unobstructedFraction = (worldBounds.width.value * worldBounds.height.value) / (360f * 800f)

        assertTrue("Compact world top chrome ($topChrome) must be <= 50.dp", topChrome <= 50.dp)
        val barBounds = composeRule.onNodeWithTag("shell_lcars_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact world bottom chrome ($bottomChrome; bar=${barBounds.height}) must be <= 52.dp",
            bottomChrome <= 52.dp,
        )
        assertTrue("Compact world horizontal chrome ($horizontalChrome) must be <= 4.dp", horizontalChrome <= 4.dp)
        assertTrue(
            "Compact 360x800 world unobstructed fraction ($unobstructedFraction) must meet >= 0.86 (target 86.3%)",
            unobstructedFraction >= 0.86f && unobstructedFraction >= LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION,
        )

        val _ = composeRule.onNodeWithTag("shell_lcars_bar").assertExists()
        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Compact tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("Compact tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48.dp", tabBounds.height >= 48.dp)
        }

        // Switching to a non-world destination restores the full dual-row LCARS header.
        composeRule.runOnUiThread { selected = NavDestination.CHAT }
        composeRule.waitForIdle()

        val chatBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
        assertTrue(
            "Non-world compact header (${chatBounds.top}) must restore taller chrome than world mode ($topChrome)",
            chatBounds.top > topChrome,
        )
        val _ = composeRule.onNodeWithTag("shell_lcars_bar").assertExists()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTabletWorldMode_meetsUnobstructedFloorPreservesRailAndRestoresHeaderOnNonWorld() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val worldBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
        val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
        val topChrome = worldBounds.top
        val horizontalChrome = 1024.dp - worldBounds.width
        val unobstructedFraction = (worldBounds.width.value * worldBounds.height.value) / (1024f * 768f)

        assertTrue("Wide LCARS rail width (${railBounds.width}) must preserve 76.dp contract", railBounds.width in 74.dp..78.dp)
        assertTrue("Wide world top chrome ($topChrome) must be <= 50.dp", topChrome <= 50.dp)
        assertTrue("Wide world horizontal chrome ($horizontalChrome) must be <= 84.dp", horizontalChrome <= 84.dp)
        assertTrue(
            "Wide 1024x768 world unobstructed fraction ($unobstructedFraction) must meet >= 0.858 (target 85.8%)",
            unobstructedFraction >= 0.858f && unobstructedFraction >= LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION,
        )

        for (dest in listOf(NavDestination.CHAT, NavDestination.WORLD, NavDestination.FRIENDS)) {
            val railTabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Wide rail tab ${dest.testTagKey} width (${railTabBounds.width}) must be >= 48.dp", railTabBounds.width >= 48.dp)
            assertTrue("Wide rail tab ${dest.testTagKey} height (${railTabBounds.height}) must be >= 48.dp", railTabBounds.height >= 48.dp)
        }

        // Switching to a non-world destination restores the full wide elbow header.
        composeRule.runOnUiThread { selected = NavDestination.CHAT }
        composeRule.waitForIdle()

        val chatBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
        assertTrue(
            "Non-world wide elbow header (${chatBounds.top}) must restore taller chrome than world mode ($topChrome)",
            chatBounds.top > topChrome,
        )
    }

    @Test
    fun compactLcarsPillColors_meetWcagAaContrastAcrossAllPalettes() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, lcarsLayout)
            val blockColors = listOf(cs.primary, cs.secondary, cs.tertiary, cs.primaryContainer, cs.secondary, cs.tertiary)
            val blockOnColors =
                listOf(cs.onPrimary, cs.onSecondary, cs.onTertiary, cs.onPrimaryContainer, cs.onSecondary, cs.onTertiary)

            val activeFg = ColorContrast.bestOnColor(
                container = cs.onBackground,
                preferred = cs.background,
                alternate = cs.scrim,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Active LCARS pill contrast failed for palette ${palette.key}",
                ColorContrast.contrastRatio(activeFg, cs.onBackground) >= ColorContrast.WCAG_AA_TEXT,
            )

            blockColors.forEachIndexed { idx, bg ->
                val fg = ColorContrast.bestOnColor(
                    container = bg,
                    preferred = blockOnColors[idx],
                    alternate = cs.scrim,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Inactive LCARS pill #$idx contrast failed for palette ${palette.key}",
                    ColorContrast.contrastRatio(fg, bg) >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }
}
