package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Behavioral Robolectric Compose UI tests for Compact Dock ([NavChrome.COMPACT_DOCK])
 * across narrow phone bottom-dock, compact-height landscape, large font-scale horizontal
 * overflow, and wide tablet slim-rail viewports.
 */
@RunWith(RobolectricTestRunner::class)
class CompactDockShellComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun CompactDockFixture(
        isWide: Boolean,
        isCompactHeight: Boolean = false,
        isUltraCompactWidth: Boolean = false,
        highContrast: Boolean = false,
        palette: PaletteDef = Palettes.ALL.first { !it.light },
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
        destinationBadges: Map<NavDestination, Int> = mapOf(NavDestination.CHAT to 3),
        onThemeResolved: ((ColorScheme, ResolvedLook) -> Unit)? = null,
    ) {
        LinkpointTheme(
            palette = palette,
            layout = LayoutPacks.COMPACT,
            highContrastOverride = highContrast,
        ) {
            val resolvedScheme = MaterialTheme.colorScheme
            val resolvedLook = LocalLinkpointLook.current
            onThemeResolved?.invoke(resolvedScheme, resolvedLook)
            val state = ShellChromeState(
                title = "Local Chat",
                subtitle = "Ahern · 128, 128",
                balance = "L$ 1,250",
                isWide = isWide,
                isCompactHeight = isCompactHeight,
                isUltraCompactWidth = isUltraCompactWidth,
                snack = remember { SnackbarHostState() },
                host = testHost(),
                destinationBadges = destinationBadges,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = onSelect,
                // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                // geometry suites exercise the full 12-destination rail, so pin it explicitly.
                navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                layout = LocalLinkpointLayout.current,
                look = resolvedLook,
                packGeometry = LpLayoutModel.geometryFor("compact"),
            )
            LinkpointNavChromeShell(
                navChrome = NavChrome.COMPACT_DOCK,
                state = state,
            ) {
                Box(Modifier.fillMaxSize()) {
                    Text("Compact Dock body")
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpDisplaysBottomDockWithMinimumTouchTargetsAndTabSelection() {
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            var selected by remember { mutableStateOf(NavDestination.WORLD) }
            CompactDockFixture(
                isWide = false,
                selected = selected,
                onSelect = { dest ->
                    selected = dest
                    lastSelected = dest
                },
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_compact_topbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Local Chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ahern · 128, 128").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()

        assertTrue(
            "Compact bottom dock should exercise 5+ tabs (got ${NavDestination.COMPACT_ITEMS.size})",
            NavDestination.COMPACT_ITEMS.size >= 5,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.assertIsDisplayed()
            val bounds = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Compact tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "Compact tab ${dest.testTagKey} height (${bounds.height}) must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        val _ = composeRule.onNodeWithTag(chatTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        val _ = composeRule.onNodeWithTag(chatTabTag).assertIsSelected()

        val moreTabTag = "nav_tab_${NavDestination.MORE.testTagKey}"
        val _ = composeRule.onNodeWithTag(moreTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, lastSelected)
        val _ = composeRule.onNodeWithTag(moreTabTag).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhoneOverflowScrollsHorizontallyAndPreservesTouchTargetsUnderLargeFontScale() {
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                var selected by remember { mutableStateOf(NavDestination.WORLD) }
                CompactDockFixture(
                    isWide = false,
                    selected = selected,
                    onSelect = { dest ->
                        selected = dest
                        lastSelected = dest
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_compact_topbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Local Chat").assertIsDisplayed()
        composeRule.onNodeWithText("Ahern · 128, 128").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.performScrollTo()
            composeRule.waitForIdle()
            val bounds = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Scrollable compact tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "Scrollable compact tab ${dest.testTagKey} height (${bounds.height}) must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        val moreTabTag = "nav_tab_${NavDestination.MORE.testTagKey}"
        val _ = composeRule.onNodeWithTag(moreTabTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, lastSelected)
        val _ = composeRule.onNodeWithTag(moreTabTag).assertIsSelected()
    }

    @Test
    fun ultraCompactWidthCollapsesTopBarHeaderToSingleLine() {
        RuntimeEnvironment.setQualifiers("w320dp-h800dp")
        composeRule.setContent {
            var selected by remember { mutableStateOf(NavDestination.WORLD) }
            CompactDockFixture(
                isWide = false,
                isUltraCompactWidth = true,
                selected = selected,
                onSelect = { selected = it },
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_compact_topbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Local Chat").assertIsDisplayed()
        composeRule.onNodeWithText("Ahern · 128, 128").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()
    }

    @Test
    fun compactHeightLandscape360x440DisplaysBottomDockWithinViewport() {
        RuntimeEnvironment.setQualifiers("w360dp-h440dp")
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            var selected by remember { mutableStateOf(NavDestination.WORLD) }
            CompactDockFixture(
                isWide = false,
                selected = selected,
                onSelect = { dest ->
                    selected = dest
                    lastSelected = dest
                },
            )
        }
        composeRule.waitForIdle()

        val barNode = composeRule.onNodeWithTag("shell_compact_bar")
        val _ = barNode.assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()

        val barBounds = barNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact bottom dock bottom (${barBounds.bottom}) must stay within 440.dp height",
            barBounds.bottom <= 440.5.dp,
        )
        assertTrue(
            "Compact bottom dock height (${barBounds.height}) must leave room for viewport content",
            barBounds.height <= 96.dp,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Compact-height tab ${dest.testTagKey} height (${bounds.height}) must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        val inventoryTabTag = "nav_tab_${NavDestination.INVENTORY.testTagKey}"
        val _ = composeRule.onNodeWithTag(inventoryTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.INVENTORY, lastSelected)
        val _ = composeRule.onNodeWithTag(inventoryTabTag).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTablet1024dpDisplaysSlimRailWithAllDestinationsAndSelection() {
        var lastSelected = NavDestination.WORLD
        var resolvedChromeElevation = 0.dp

        composeRule.setContent {
            var selected by remember { mutableStateOf(NavDestination.WORLD) }
            CompactDockFixture(
                isWide = true,
                selected = selected,
                onSelect = { dest ->
                    selected = dest
                    lastSelected = dest
                },
            )
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.COMPACT,
            ) {
                val look = LocalLinkpointLook.current
                resolvedChromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
            }
        }
        composeRule.waitForIdle()

        val railNode = composeRule.onNodeWithTag("shell_compact_rail")
        val _ = railNode.assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_bar").assertDoesNotExist()

        assertTrue(
            "Compact Dock pack should resolve a positive chrome elevation (got $resolvedChromeElevation)",
            resolvedChromeElevation > 0.dp,
        )
        val railModifiers = railNode.fetchSemanticsNode().layoutInfo.getModifierInfo()
        val modifierDescriptors = railModifiers.map { info ->
            "${info.modifier.javaClass.simpleName}:${info.modifier}"
        }
        val shadowIndex = railModifiers.indexOfFirst { info ->
            val mod = info.modifier
            val className = mod.javaClass.name
            val text = mod.toString()
            (className.contains("GraphicsLayer") || className.contains("Shadow")) &&
                text.contains("shadowElevation=") &&
                !text.contains("shadowElevation=0.0")
        }
        val backgroundIndex = railModifiers.indexOfFirst { info ->
            info.modifier.javaClass.name.contains("Background")
        }
        assertTrue(
            "Compact Dock rail must apply a non-zero elevation shadow modifier (expected $resolvedChromeElevation, modifiers=$modifierDescriptors)",
            shadowIndex >= 0,
        )
        assertTrue(
            "Compact Dock rail must apply a surface background fill (modifiers=$modifierDescriptors)",
            backgroundIndex >= 0,
        )
        assertTrue(
            "Compact Dock rail shadow modifier (index=$shadowIndex) must precede background modifier (index=$backgroundIndex) so elevation shadow is not dropped (modifiers=$modifierDescriptors)",
            shadowIndex < backgroundIndex,
        )

        val compactGeometry = LpLayoutModel.geometryFor("compact")
        val expectedRailWidth = resolvePackRailBaseWidth(compactGeometry)
        val polishedRailWidth = resolvePackRailBaseWidth(LpLayoutModel.geometryFor("polished"))
        val railBounds = railNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact Dock rail width (${railBounds.width}) should match resolved pack contract ($expectedRailWidth)",
            railBounds.width >= expectedRailWidth - 2.dp && railBounds.width <= expectedRailWidth + 2.dp,
        )
        assertTrue(
            "Compact Dock rail (${railBounds.width}) must stay slimmer than standard polished rail ($polishedRailWidth)",
            railBounds.width < polishedRailWidth,
        )

        for (dest in NavDestination.ALL_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.assertExists()
            val _ = tabNode.performScrollTo()
            composeRule.waitForIdle()
            val bounds = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Wide rail tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "Wide rail tab ${dest.testTagKey} height (${bounds.height}) must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )

            val iconNode = composeRule.onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true)
            val labelNode = composeRule.onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true)
            val iconBounds = iconNode.getUnclippedBoundsInRoot()
            val labelBounds = labelNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Wide rail tab ${dest.testTagKey} must stack icon above label " +
                    "(icon bottom=${iconBounds.bottom}, label top=${labelBounds.top})",
                iconBounds.bottom <= labelBounds.top + 0.5.dp,
            )
            val iconCenterX = (iconBounds.left.value + iconBounds.right.value) / 2f
            val labelCenterX = (labelBounds.left.value + labelBounds.right.value) / 2f
            assertTrue(
                "Wide rail tab ${dest.testTagKey} icon ($iconCenterX dp) and label ($labelCenterX dp) " +
                    "must remain horizontally centered in a vertical Column",
                abs(iconCenterX - labelCenterX) <= 2f,
            )

            val textLayouts = mutableListOf<TextLayoutResult>()
            val labelSemantics = labelNode.fetchSemanticsNode()
            val resolvedLayout = labelSemantics.config[SemanticsActions.GetTextLayoutResult].action?.invoke(textLayouts) == true
            assertTrue(
                "Wide rail tab ${dest.testTagKey} must expose a TextLayoutResult",
                resolvedLayout && textLayouts.isNotEmpty(),
            )
            val textLayout = textLayouts.first()
            val maxTextWidthDp = with(composeRule.density) { textLayout.layoutInput.constraints.maxWidth.toDp() }
            assertTrue(
                "Wide rail tab ${dest.testTagKey} label maxWidth ($maxTextWidthDp) must be >= 50.dp (not crushed to ~38.dp)",
                maxTextWidthDp >= 50.dp,
            )
            assertEquals(
                "Compressed wide rail tab ${dest.testTagKey} label must render on a single line",
                1,
                textLayout.lineCount,
            )
        }

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        val _ = composeRule.onNodeWithTag(chatTabTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        val _ = composeRule.onNodeWithTag(chatTabTag).assertIsSelected()

        val mapTabTag = "nav_tab_${NavDestination.MAP.testTagKey}"
        val _ = composeRule.onNodeWithTag(mapTabTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, lastSelected)
        val _ = composeRule.onNodeWithTag(mapTabTag).assertIsSelected()
    }

    @Test
    fun wideCompactHeight840x412MergesHeaderIntoRailOmitsTopBarAndPreservesTouchTargets() {
        RuntimeEnvironment.setQualifiers("w840dp-h412dp")
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            var selected by remember { mutableStateOf(NavDestination.WORLD) }
            CompactDockFixture(
                isWide = true,
                isCompactHeight = true,
                selected = selected,
                onSelect = { dest ->
                    selected = dest
                    lastSelected = dest
                },
            )
        }
        composeRule.waitForIdle()

        val railNode = composeRule.onNodeWithTag("shell_compact_rail")
        val _ = railNode.assertIsDisplayed()
        val railFitMetrics = composeRule
            .onNode(
                SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey) and
                    hasAnyAncestor(hasTestTag("shell_compact_rail")),
            )
            .fetchSemanticsNode()
            .config[ShellRailFitMetricsKey]
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, railFitMetrics.headerHeight)
        assertEquals(653.dp, railFitMetrics.totalHeight)
        assertTrue(
            "Compact 412dp rail with merged header must require scroll",
            railFitMetrics.requiresScroll,
        )
        val headerNode = composeRule.onNodeWithTag("shell_compact_rail_header")
        val _ = headerNode.assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_topbar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_compact_bar").assertDoesNotExist()

        val headerBounds = headerNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail header width (${headerBounds.width}) must be >= 48.dp",
            headerBounds.width >= 47.5.dp,
        )
        assertTrue(
            "Merged rail header height (${headerBounds.height}) must be >= 48.dp",
            headerBounds.height >= 47.5.dp,
        )

        for (dest in NavDestination.ALL_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.assertExists()
            val _ = tabNode.performScrollTo()
            composeRule.waitForIdle()
            val bounds = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Wide compact-height rail tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "Wide compact-height rail tab ${dest.testTagKey} height (${bounds.height}) must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        val _ = composeRule.onNodeWithTag(chatTabTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        val _ = composeRule.onNodeWithTag(chatTabTag).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideCompressedRailAt2xFontScalePreservesBadgedTabHeightWithoutClipping() {
        val badgedDestinations = mapOf(
            NavDestination.WORLD to 99,
            NavDestination.CHAT to 3,
            NavDestination.INVENTORY to 120,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                var selected by remember { mutableStateOf(NavDestination.WORLD) }
                CompactDockFixture(
                    isWide = true,
                    selected = selected,
                    onSelect = { selected = it },
                    destinationBadges = badgedDestinations,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_compact_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_bar").assertDoesNotExist()

        val railFitMetrics = composeRule
            .onNode(
                SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey) and
                    hasAnyAncestor(hasTestTag("shell_compact_rail")),
            )
            .fetchSemanticsNode()
            .config[ShellRailFitMetricsKey]
        val expectedBadgedTabHeight = 4.dp + 18.dp +
            resolveShellTabBadgeClearance(fontScale = 2.0f, iconSize = 18.dp).top +
            SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT * 2.0f
        assertTrue(
            "Wide 768dp rail at 2.0x font scale must enter compression (got compressionPass=${railFitMetrics.compressionPass})",
            railFitMetrics.compressionPass > 0,
        )
        assertTrue(
            "Compressed rail itemHeight (${railFitMetrics.itemHeight}) at 2.0x must cover badged tab height ($expectedBadgedTabHeight)",
            railFitMetrics.itemHeight >= expectedBadgedTabHeight - 0.01.dp,
        )

        for (dest in badgedDestinations.keys) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.assertExists().performScrollTo()
            composeRule.waitForIdle()

            val tabBounds = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Badged rail tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp",
                tabBounds.width >= 47.5.dp,
            )
            assertTrue(
                "Badged rail tab ${dest.testTagKey} height (${tabBounds.height}) at 2.0x must be >= $expectedBadgedTabHeight",
                tabBounds.height >= expectedBadgedTabHeight - 0.5.dp,
            )

            val iconBounds = composeRule
                .onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val labelBounds = composeRule
                .onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Badged rail tab ${dest.testTagKey} icon top (${iconBounds.top}) must not clip above tab top (${tabBounds.top})",
                iconBounds.top >= tabBounds.top - 0.5.dp,
            )
            assertTrue(
                "Badged rail tab ${dest.testTagKey} icon bottom (${iconBounds.bottom}) must stay above label top (${labelBounds.top})",
                iconBounds.bottom <= labelBounds.top + 0.5.dp,
            )
            assertTrue(
                "Badged rail tab ${dest.testTagKey} label bottom (${labelBounds.bottom}) must not clip below tab bottom (${tabBounds.bottom})",
                labelBounds.bottom <= tabBounds.bottom + 0.5.dp,
            )
        }
    }

    @Test
    fun compactDockRailChromeBudgetAccountsForMergedHeaderAndClampsNegativeInputs() {
        val unmerged = resolveCompactDockRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 0.75.dp,
        )
        assertEquals(0.dp, unmerged.baseHeaderHeight)
        assertEquals(SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, unmerged.minHeaderHeight)
        assertEquals(0.dp, unmerged.extraFixedHeight)

        val merged = resolveCompactDockRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 0.75.dp,
        )
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, merged.baseHeaderHeight)
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, merged.minHeaderHeight)
        assertEquals(4.75.dp, merged.extraFixedHeight)

        val clampedMerged = resolveCompactDockRailChromeBudget(
            baseGap = (-3).dp,
            mergeHeaderIntoRail = true,
            dividerThickness = (-1).dp,
        )
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, clampedMerged.baseHeaderHeight)
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, clampedMerged.minHeaderHeight)
        assertEquals(0.dp, clampedMerged.extraFixedHeight)

        val compactMetrics = computeFitRailMetrics(
            availableHeight = 412.dp - 12.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = merged.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = merged.minHeaderHeight,
            extraFixedHeight = merged.extraFixedHeight,
        )
        assertTrue("Compact 412dp rail with merged header must require scroll", compactMetrics.requiresScroll)
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, compactMetrics.headerHeight)
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, compactMetrics.itemHeight)

        val boundaryWithMergedFloor = computeFitRailMetrics(
            availableHeight = 640.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = merged.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = merged.minHeaderHeight,
            extraFixedHeight = merged.extraFixedHeight,
        )
        assertTrue(
            "48dp merged header floor must keep requiresScroll true at 640dp",
            boundaryWithMergedFloor.requiresScroll,
        )
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, boundaryWithMergedFloor.headerHeight)
        assertEquals(652.75.dp, boundaryWithMergedFloor.totalHeight)

        val boundaryWithDefaultFloor = computeFitRailMetrics(
            availableHeight = 640.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = merged.baseHeaderHeight,
            baseGap = 4.dp,
            extraFixedHeight = merged.extraFixedHeight,
        )
        assertFalse(
            "Default 28dp header floor flips requiresScroll to false at 640dp",
            boundaryWithDefaultFloor.requiresScroll,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun liquidGlassKeypadModeOnNarrowViewportPinsStandardOverflowGutterAndChevronContrast() {
        val palette = Palettes.ALL.first { !it.light }
        lateinit var rootView: View
        lateinit var resolvedColorScheme: ColorScheme
        lateinit var resolvedLook: ResolvedLook

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalGlassEffectsEnabled provides true,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.LIQUID_GLASS,
                ) {
                    resolvedColorScheme = MaterialTheme.colorScheme
                    resolvedLook = LocalLinkpointLook.current
                    var selected by remember { mutableStateOf(NavDestination.WORLD) }
                    val state = ShellChromeState(
                        title = "Local Chat",
                        subtitle = "Ahern · 128, 128",
                        balance = "L$ 1,250",
                        isWide = false,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = testHost(),
                        destinationBadges = mapOf(NavDestination.CHAT to 3),
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selected,
                        onSelectDestination = { selected = it },
                        layout = LocalLinkpointLayout.current,
                        look = resolvedLook,
                        packGeometry = LpLayoutModel.geometryFor(LayoutPacks.LIQUID_GLASS.key),
                    )
                    LinkpointNavChromeShell(
                        navChrome = LayoutPacks.LIQUID_GLASS.navChrome,
                        state = state,
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Text("Liquid Glass Keypad Dock body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "Precondition: Liquid Glass look must inherit FROSTED surfaceTreatment",
            SurfaceTreatment.FROSTED,
            resolvedLook.surfaceTreatment,
        )
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()

        val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
        val _ = overflowEndNode.assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end_chevron").assertIsDisplayed()

        // Standard surfaceTreatment renders the opaque horizontal fade gradient Background modifier
        // on the overflow gutter rather than omitting it under frosted-mask mode.
        val endGutterModifiers = overflowEndNode.fetchSemanticsNode().layoutInfo.getModifierInfo()
        assertTrue(
            "CompactDockShell end overflow gutter must apply opaque horizontal fade gradient " +
                "even when Liquid Glass pack is active in keypad mode",
            endGutterModifiers.any { it.modifier.javaClass.name.contains("Background") },
        )

        // Verify the rendered chevron tint resolves via standard WCAG AA contrast enforcement
        // against the opaque surfaceContainerLow dock fill rather than liquidGlassForeground.
        val expectedStandardTint = resolveAdaptiveNavOverflowChevronTint(
            colorScheme = resolvedColorScheme,
            look = resolvedLook,
            surfaceTreatment = SurfaceTreatment.STANDARD,
            fadeColor = resolvedColorScheme.surfaceContainerLow,
            glassEnabled = true,
        )
        val expectedContrast = ColorContrast.contrastRatio(
            expectedStandardTint,
            resolvedColorScheme.surfaceContainerLow.copy(alpha = 1f),
        )
        assertTrue(
            "Standard overflow chevron tint contrast (${"%.2f".format(expectedContrast)}:1) " +
                "must meet WCAG AA non-text contrast (>= 3.0:1)",
            expectedContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
        )

        val chevronBitmap = captureNodeBitmap(rootView, "adaptive_nav_overflow_end_chevron")
        val dockBg = resolvedColorScheme.surfaceContainerLow.copy(alpha = 1f)
        var strongestChevronPixel = dockBg
        var maxDistFromBg = -1f
        for (y in 0 until chevronBitmap.height) {
            for (x in 0 until chevronBitmap.width) {
                val pixel = Color(chevronBitmap.getPixel(x, y))
                val dist = colorDistance(pixel, dockBg)
                if (dist > maxDistFromBg) {
                    maxDistFromBg = dist
                    strongestChevronPixel = pixel
                }
            }
        }
        val renderedContrast = ColorContrast.contrastRatio(strongestChevronPixel, dockBg)
        assertTrue(
            "Rendered overflow chevron pixel ($strongestChevronPixel) contrast against " +
                "surfaceContainerLow ($dockBg) was ${"%.2f".format(renderedContrast)}:1 (expected >= 3.0:1)",
            renderedContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
        )
        val distToStandardTint = colorDistance(strongestChevronPixel, expectedStandardTint)
        assertTrue(
            "Rendered overflow chevron pixel ($strongestChevronPixel) should match standard " +
                "WCAG-enforced tint ($expectedStandardTint, dist=$distToStandardTint)",
            distToStandardTint <= 0.15f,
        )

        // Scrolling to the end destination reveals the start overflow gutter, which must also
        // apply the opaque horizontal fade gradient.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").performScrollTo()
        composeRule.waitForIdle()
        val overflowStartNode = composeRule.onNodeWithTag("adaptive_nav_overflow_start")
        val _ = overflowStartNode.assertIsDisplayed()
        val startGutterModifiers = overflowStartNode.fetchSemanticsNode().layoutInfo.getModifierInfo()
        assertTrue(
            "CompactDockShell start overflow gutter must apply opaque horizontal fade gradient " +
                "after scrolling in keypad mode",
            startGutterModifiers.any { it.modifier.javaClass.name.contains("Background") },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactPhonePortraitHighContrastDividersRestore2dpThicknessAndMultiSurfaceContrast() {
        var highContrast by mutableStateOf(false)
        lateinit var rootView: View
        lateinit var resolvedScheme: ColorScheme
        lateinit var resolvedLook: ResolvedLook

        composeRule.setContent {
            rootView = LocalView.current
            CompactDockFixture(
                isWide = false,
                highContrast = highContrast,
                selected = NavDestination.WORLD,
                onSelect = {},
                onThemeResolved = { scheme, look ->
                    resolvedScheme = scheme
                    resolvedLook = look
                },
            )
        }
        composeRule.waitForIdle()

        // Standard mode: 1dp dividers meeting 3.0:1 chrome floor against surfaceContainerLow and background.
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_top_bar_divider",
            isVertical = false,
            expectedThicknessDp = 1f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_bottom_bar_divider",
            isVertical = false,
            expectedThicknessDp = 1f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )

        // High-contrast mode: 2dp dividers meeting 4.5:1 chrome floor against surfaceContainerLow and background.
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        assertTrue(
            "High-contrast chromeFloor (${resolvedLook.chromeFloor}) must be >= 4.5",
            resolvedLook.chromeFloor >= 4.5,
        )
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_top_bar_divider",
            isVertical = false,
            expectedThicknessDp = 2f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_bottom_bar_divider",
            isVertical = false,
            expectedThicknessDp = 2f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactWideTabletRailHighContrastDividersRestore2dpThicknessAndMultiSurfaceContrast() {
        var highContrast by mutableStateOf(false)
        lateinit var rootView: View
        lateinit var resolvedScheme: ColorScheme
        lateinit var resolvedLook: ResolvedLook

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                CompactDockFixture(
                    isWide = true,
                    isCompactHeight = false,
                    highContrast = highContrast,
                    selected = NavDestination.WORLD,
                    onSelect = {},
                    onThemeResolved = { scheme, look ->
                        resolvedScheme = scheme
                        resolvedLook = look
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_compact_rail_header_divider").assertDoesNotExist()
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_rail_edge_divider",
            isVertical = true,
            expectedThicknessDp = 1f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_top_bar_divider",
            isVertical = false,
            expectedThicknessDp = 1f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_rail_edge_divider",
            isVertical = true,
            expectedThicknessDp = 2f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_top_bar_divider",
            isVertical = false,
            expectedThicknessDp = 2f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactHeightMergedRailHighContrastDividersRestore2dpThicknessAndAvoidOverflow() {
        var highContrast by mutableStateOf(false)
        lateinit var rootView: View
        lateinit var resolvedScheme: ColorScheme
        lateinit var resolvedLook: ResolvedLook

        composeRule.setContent {
            rootView = LocalView.current
            CompactDockFixture(
                isWide = true,
                isCompactHeight = true,
                highContrast = highContrast,
                selected = NavDestination.WORLD,
                onSelect = {},
                onThemeResolved = { scheme, look ->
                    resolvedScheme = scheme
                    resolvedLook = look
                },
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_compact_topbar").assertDoesNotExist()
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_rail_header_divider",
            isVertical = false,
            expectedThicknessDp = 1f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_rail_edge_divider",
            isVertical = true,
            expectedThicknessDp = 1f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_rail_header_divider",
            isVertical = false,
            expectedThicknessDp = 2f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )
        assertDividerThicknessAndContrast(
            rootView = rootView,
            tag = "shell_compact_rail_edge_divider",
            isVertical = true,
            expectedThicknessDp = 2f,
            scheme = resolvedScheme,
            look = resolvedLook,
        )

        val railBounds = composeRule.onNodeWithTag("shell_compact_rail").getUnclippedBoundsInRoot()
        val headerDividerBounds = composeRule.onNodeWithTag("shell_compact_rail_header_divider").getUnclippedBoundsInRoot()
        val firstTabBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.ALL_ITEMS.first().testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail bottom (${railBounds.bottom}) must stay within 360.dp viewport",
            railBounds.bottom <= 360.5.dp,
        )
        assertTrue(
            "First rail tab top (${firstTabBounds.top}) must not overlap 2dp header divider bottom (${headerDividerBounds.bottom})",
            firstTabBounds.top >= headerDividerBounds.bottom - 0.5.dp,
        )
        assertTrue(
            "First rail tab height (${firstTabBounds.height}) must preserve 48dp touch target floor",
            firstTabBounds.height >= 47.5.dp,
        )
    }

    @Test
    fun resolveCompactDockActiveTabBorderColorMeetsChromeFloorAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val chromeFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
            val modeLabel = if (highContrast) "high-contrast (4.5:1)" else "standard (3.0:1)"
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT, highContrast = highContrast)
                val resolved = resolveCompactDockActiveTabBorderColor(
                    primary = cs.primary,
                    primaryContainer = cs.primaryContainer,
                    surfaceContainerLow = cs.surfaceContainerLow,
                    chromeFloor = chromeFloor,
                )
                if (resolved.alpha < 1f) {
                    failures += "${palette.key} [$modeLabel]: border must be opaque (alpha=${resolved.alpha})"
                    continue
                }
                val opaqueContainer = cs.primaryContainer.copy(alpha = 1f)
                val opaqueDock = cs.surfaceContainerLow.copy(alpha = 1f)
                val ratioVsContainer = ColorContrast.contrastRatio(resolved, opaqueContainer)
                val ratioVsDock = ColorContrast.contrastRatio(resolved, opaqueDock)
                if (ratioVsDock < chromeFloor - 0.01) {
                    failures += "${palette.key} [$modeLabel]: contrast vs surfaceContainerLow " +
                        "${"%.2f".format(ratioVsDock)}:1 < ${"%.1f".format(chromeFloor)}:1"
                }
                val l1 = ColorContrast.relativeLuminance(opaqueContainer)
                val l2 = ColorContrast.relativeLuminance(opaqueDock)
                val whiteMin = minOf(
                    ColorContrast.contrastRatio(Color.White, opaqueContainer),
                    ColorContrast.contrastRatio(Color.White, opaqueDock),
                )
                val blackMin = minOf(
                    ColorContrast.contrastRatio(Color.Black, opaqueContainer),
                    ColorContrast.contrastRatio(Color.Black, opaqueDock),
                )
                val midMax = sqrt((maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05))
                val maxDualAchievable = maxOf(whiteMin, blackMin, midMax)
                if (highContrast || maxDualAchievable >= chromeFloor + 0.05) {
                    if (ratioVsContainer < chromeFloor - 0.01) {
                        failures += "${palette.key} [$modeLabel]: contrast vs primaryContainer " +
                            "${"%.2f".format(ratioVsContainer)}:1 < ${"%.1f".format(chromeFloor)}:1 " +
                            "(maxDual=${"%.2f".format(maxDualAchievable)}:1)"
                    }
                } else {
                    val fillVsDock = ColorContrast.contrastRatio(opaqueContainer, opaqueDock)
                    if (fillVsDock < chromeFloor - 0.01) {
                        failures += "${palette.key} [$modeLabel]: primaryContainer vs surfaceContainerLow " +
                            "${"%.2f".format(fillVsDock)}:1 < ${"%.1f".format(chromeFloor)}:1"
                    }
                    val expectedFallbackMin = maxOf(whiteMin, blackMin)
                    if (minOf(ratioVsContainer, ratioVsDock) < expectedFallbackMin - 0.01) {
                        failures += "${palette.key} [$modeLabel]: fallback min contrast " +
                            "${"%.2f".format(minOf(ratioVsContainer, ratioVsDock))}:1 < " +
                            "sRGB optimum ${"%.2f".format(expectedFallbackMin)}:1"
                    }
                }
            }
        }

        assertTrue(
            "CompactDockShell active tab border failed chromeFloor contrast across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactBottomDockActiveTabRendersContrastBorderAndSemiBoldLabelDarkAndLight() {
        val palettes = listOf(
            Palettes.ALL.first { !it.light },
            Palettes.ALL.first { it.light },
        )
        var currentPalette by mutableStateOf(palettes.first())
        var highContrast by mutableStateOf(false)
        lateinit var rootView: View
        lateinit var resolvedScheme: ColorScheme
        lateinit var resolvedLook: ResolvedLook

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                CompactDockFixture(
                    isWide = false,
                    highContrast = highContrast,
                    palette = currentPalette,
                    selected = NavDestination.CHAT,
                    onSelect = {},
                    onThemeResolved = { scheme, look ->
                        resolvedScheme = scheme
                        resolvedLook = look
                    },
                )
            }
        }

        for (palette in palettes) {
            for (hc in listOf(false, true)) {
                composeRule.runOnUiThread {
                    currentPalette = palette
                    highContrast = hc
                }
                composeRule.waitForIdle()
                assertActiveTabBorderWeightAndTouchTargets(
                    rootView = rootView,
                    activeDest = NavDestination.CHAT,
                    inactiveDest = NavDestination.WORLD,
                    expectedBorderThicknessDp = if (hc) 2 else 1,
                    scheme = resolvedScheme,
                    look = resolvedLook,
                    contextLabel = "bottomDock/${palette.key}/hc=$hc",
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactStartRailActiveTabRendersContrastBorderAndSemiBoldLabelDarkAndLight() {
        val palettes = listOf(
            Palettes.ALL.first { !it.light },
            Palettes.ALL.first { it.light },
        )
        var currentPalette by mutableStateOf(palettes.first())
        var highContrast by mutableStateOf(false)
        lateinit var rootView: View
        lateinit var resolvedScheme: ColorScheme
        lateinit var resolvedLook: ResolvedLook

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                CompactDockFixture(
                    isWide = true,
                    isCompactHeight = false,
                    highContrast = highContrast,
                    palette = currentPalette,
                    selected = NavDestination.CHAT,
                    onSelect = {},
                    onThemeResolved = { scheme, look ->
                        resolvedScheme = scheme
                        resolvedLook = look
                    },
                )
            }
        }

        for (palette in palettes) {
            for (hc in listOf(false, true)) {
                composeRule.runOnUiThread {
                    currentPalette = palette
                    highContrast = hc
                }
                composeRule.waitForIdle()
                assertActiveTabBorderWeightAndTouchTargets(
                    rootView = rootView,
                    activeDest = NavDestination.CHAT,
                    inactiveDest = NavDestination.WORLD,
                    expectedBorderThicknessDp = if (hc) 2 else 1,
                    scheme = resolvedScheme,
                    look = resolvedLook,
                    contextLabel = "startRail/${palette.key}/hc=$hc",
                )
            }
        }
    }

    private fun assertActiveTabBorderWeightAndTouchTargets(
        rootView: View,
        activeDest: NavDestination,
        inactiveDest: NavDestination,
        expectedBorderThicknessDp: Int,
        scheme: ColorScheme,
        look: ResolvedLook,
        contextLabel: String,
    ) {
        val activeTag = "nav_tab_${activeDest.testTagKey}"
        val inactiveTag = "nav_tab_${inactiveDest.testTagKey}"

        // Touch target >= 48dp preserved on both active and inactive tabs.
        for (tag in listOf(activeTag, inactiveTag)) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "$contextLabel $tag width (${bounds.width}) must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "$contextLabel $tag height (${bounds.height}) must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        // FontWeight.SemiBold on active tab label vs FontWeight.Normal on inactive tab label.
        assertEquals(
            "$contextLabel active tab label should use FontWeight.SemiBold",
            FontWeight.SemiBold,
            tabLabelFontWeight(activeTag),
        )
        assertEquals(
            "$contextLabel inactive tab label should use FontWeight.Normal",
            FontWeight.Normal,
            tabLabelFontWeight(inactiveTag),
        )

        // Active tab renders contrast-clamped border at chromeRuleWidth (1dp standard, 2dp high-contrast).
        // Under Density(2f), 1dp = 2px and 2dp = 4px along the top center edge (away from rounded corners).
        val expectedBorderColor = resolveCompactDockActiveTabBorderColor(
            primary = scheme.primary,
            primaryContainer = scheme.primaryContainer,
            surfaceContainerLow = scheme.surfaceContainerLow,
            chromeFloor = look.chromeFloor,
        )
        val activeBitmap = captureNodeBitmap(rootView, activeTag)
        val midX = activeBitmap.width / 2
        val expectedBorderPx = expectedBorderThicknessDp * 2
        for (y in 0 until expectedBorderPx) {
            val sampled = Color(activeBitmap.getPixel(midX, y))
            assertTrue(
                "$contextLabel active tab border pixel at y=$y ($sampled) must match $expectedBorderColor",
                colorDistance(sampled, expectedBorderColor) <= 0.12f,
            )
            val vsContainer = ColorContrast.contrastRatio(sampled, scheme.primaryContainer.copy(alpha = 1f))
            val vsDock = ColorContrast.contrastRatio(sampled, scheme.surfaceContainerLow.copy(alpha = 1f))
            assertTrue(
                "$contextLabel border contrast vs primaryContainer (${"%.2f".format(vsContainer)}:1) must meet chromeFloor (${look.chromeFloor}:1)",
                vsContainer >= look.chromeFloor - 0.15,
            )
            assertTrue(
                "$contextLabel border contrast vs surfaceContainerLow (${"%.2f".format(vsDock)}:1) must meet chromeFloor (${look.chromeFloor}:1)",
                vsDock >= look.chromeFloor - 0.15,
            )
        }
        // Just inside the border (expectedBorderPx + 1) should be the primaryContainer fill, not border.
        val insideFillPixel = Color(activeBitmap.getPixel(midX, expectedBorderPx + 1))
        assertTrue(
            "$contextLabel pixel inside ${expectedBorderThicknessDp}dp border ($insideFillPixel) must match primaryContainer (${scheme.primaryContainer})",
            colorDistance(insideFillPixel, scheme.primaryContainer.copy(alpha = 1f)) <= 0.12f,
        )

        // Inactive tab must not draw the active border along its top edge.
        val inactiveBitmap = captureNodeBitmap(rootView, inactiveTag)
        val inactiveTopPixel = Color(inactiveBitmap.getPixel(inactiveBitmap.width / 2, 0))
        assertTrue(
            "$contextLabel inactive tab top pixel ($inactiveTopPixel) should match dock surface (${scheme.surfaceContainerLow})",
            colorDistance(inactiveTopPixel, scheme.surfaceContainerLow.copy(alpha = 1f)) <= 0.12f,
        )
    }

    private fun tabLabelFontWeight(tabTag: String): FontWeight? {
        val node = composeRule.onNodeWithTag(tabTag).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertNotNull("Expected GetTextLayoutResult on $tabTag", action)
        val _ = action!!.invoke(results)
        assertTrue("Expected non-empty TextLayoutResult on $tabTag", results.isNotEmpty())
        return results.first().layoutInput.style.fontWeight
    }

    private fun assertDividerThicknessAndContrast(
        rootView: View,
        tag: String,
        isVertical: Boolean,
        expectedThicknessDp: Float,
        scheme: ColorScheme,
        look: ResolvedLook,
    ) {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        val actualThickness = if (isVertical) bounds.width.value else bounds.height.value
        assertEquals(
            "$tag thickness should be ${expectedThicknessDp}dp",
            expectedThicknessDp,
            actualThickness,
            0.25f,
        )

        val expectedColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = look.headerDividerColor,
            backgrounds = listOf(scheme.surfaceContainerLow, scheme.background),
            minRatio = look.chromeFloor,
        )
        val bitmap = captureNodeBitmap(rootView, tag)
        val sampledPixel = Color(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
        assertTrue(
            "$tag sampled color ($sampledPixel) must match calibrated divider color ($expectedColor)",
            colorDistance(sampledPixel, expectedColor) <= 0.08f,
        )
        val contrastVsChrome = ColorContrast.contrastRatio(sampledPixel, scheme.surfaceContainerLow.copy(alpha = 1f))
        val contrastVsBg = ColorContrast.contrastRatio(sampledPixel, scheme.background.copy(alpha = 1f))
        assertTrue(
            "$tag contrast vs surfaceContainerLow (${"%.2f".format(contrastVsChrome)}:1) must meet chromeFloor (${look.chromeFloor}:1)",
            contrastVsChrome >= look.chromeFloor - 0.1,
        )
        assertTrue(
            "$tag contrast vs background (${"%.2f".format(contrastVsBg)}:1) must meet chromeFloor (${look.chromeFloor}:1)",
            contrastVsBg >= look.chromeFloor - 0.1,
        )
    }

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTablet1024dpNonWorldExpandsRailTo96dpAndKeepsWorldModeSlim() {
        verifyCompactDockWideTabletRailContract(viewportLabel = "1024x768")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wideTablet1280dpNonWorldExpandsRailTo96dpAndKeepsWorldModeSlim() {
        verifyCompactDockWideTabletRailContract(viewportLabel = "1280x800")
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun mediumWide840dpNonWorldPreservesSlim72dpRail() {
        composeRule.setContent {
            CompactDockFixture(
                isWide = true,
                selected = NavDestination.INVENTORY,
                onSelect = {},
            )
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_compact_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "840dp non-World Compact Dock rail must preserve slim 72dp base width",
            72f,
            railBounds.width.value,
            2f,
        )
    }

    private fun verifyCompactDockWideTabletRailContract(viewportLabel: String) {
        var selected by mutableStateOf(NavDestination.INVENTORY)
        composeRule.setContent {
            CompactDockFixture(
                isWide = true,
                selected = selected,
                onSelect = { selected = it },
            )
        }
        composeRule.waitForIdle()

        val polishedRailWidth = resolvePackRailBaseWidth(LpLayoutModel.geometryFor("polished"))
        val expandedRailBounds = composeRule.onNodeWithTag("shell_compact_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "[$viewportLabel] Compact Dock non-World rail must expand to 96dp",
            96f,
            expandedRailBounds.width.value,
            2f,
        )
        assertTrue(
            "[$viewportLabel] Compact Dock expanded rail (${expandedRailBounds.width}) must remain narrower than polished ($polishedRailWidth)",
            expandedRailBounds.width < polishedRailWidth,
        )

        for (dest in NavDestination.PRIMARY_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.performScrollTo()
            composeRule.waitForIdle()
            val labelNode = composeRule.onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true)
            val textLayouts = mutableListOf<TextLayoutResult>()
            val resolved = labelNode.fetchSemanticsNode()
                .config.getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
                ?.invoke(textLayouts) == true
            assertTrue("[$viewportLabel] Expected TextLayoutResult for ${dest.testTagKey}", resolved && textLayouts.isNotEmpty())
            assertLabelHasNoMidWordWrapOrEllipsis(
                context = "[$viewportLabel CompactDock ${dest.testTagKey}]",
                textLayout = textLayouts.first(),
            )
        }

        selected = NavDestination.WORLD
        composeRule.waitForIdle()
        val worldRailBounds = composeRule.onNodeWithTag("shell_compact_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "[$viewportLabel] Compact Dock World-mode rail must return to slim 72dp",
            72f,
            worldRailBounds.width.value,
            2f,
        )
    }

    private fun assertLabelHasNoMidWordWrapOrEllipsis(
        context: String,
        textLayout: TextLayoutResult,
    ) {
        val labelText = textLayout.layoutInput.text.text
        val maxWidthPx = textLayout.layoutInput.constraints.maxWidth.toFloat()
        for (line in 0 until textLayout.lineCount) {
            assertFalse(
                "$context label '$labelText' line $line must not ellipsize",
                textLayout.isLineEllipsized(line),
            )
            val lineWidthPx = textLayout.getLineRight(line) - textLayout.getLineLeft(line)
            assertTrue(
                "$context label '$labelText' line $line width ($lineWidthPx px) must fit within maxWidth ($maxWidthPx px)",
                lineWidthPx <= maxWidthPx + 0.5f,
            )
        }
        for (line in 0 until textLayout.lineCount - 1) {
            val lineEnd = textLayout.getLineEnd(line, visibleEnd = true)
            val breaksAtWordBoundary = (lineEnd > 0 && labelText[lineEnd - 1].isWhitespace()) ||
                (lineEnd < labelText.length && labelText[lineEnd].isWhitespace())
            assertTrue(
                "$context label '$labelText' must not wrap mid-word (line $line ends at index $lineEnd)",
                breaksAtWordBoundary,
            )
        }
    }

    private fun colorDistance(a: Color, b: Color): Float = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
}
