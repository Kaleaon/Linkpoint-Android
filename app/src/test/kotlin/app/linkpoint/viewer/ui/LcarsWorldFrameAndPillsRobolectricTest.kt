package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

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
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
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

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsElbowAndRailStartX_alignAcrossAllDensityProfilesInWorldAndNonWorldModes() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val baseLcars = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var activeDensity by mutableStateOf(DensityProfile.COMPACT)
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val layout = baseLcars.copy(densityProfile = activeDensity)
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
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

        for (density in DensityProfile.entries) {
            for (dest in listOf(NavDestination.WORLD, NavDestination.CHAT)) {
                composeRule.runOnUiThread {
                    activeDensity = density
                    selected = dest
                }
                composeRule.waitForIdle()

                val elbowBounds = composeRule.onNodeWithTag("shell_lcars_elbow_header").getUnclippedBoundsInRoot()
                val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
                val deltaDp = abs(elbowBounds.left.value - railBounds.left.value)
                assertTrue(
                    "LCARS elbow start (${elbowBounds.left}) must match rail start (${railBounds.left}) " +
                        "within 0.5.dp for density=$density dest=$dest (delta=${deltaDp}dp)",
                    deltaDp <= 0.5f,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun narrowLandscape640x360_mergesHeaderIntoRailExposesAllActionsAndMeets85PercentViewport() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selected by mutableStateOf(NavDestination.WORLD)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                    Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = 640.dp,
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

            // Top bar and bottom bar are omitted; header merges into the active LCARS start rail.
            composeRule.onNodeWithTag("shell_lcars_elbow_header").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shell_lcars_bar").assertDoesNotExist()

            val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
            val mergedHeaderBounds = composeRule.onNodeWithTag("shell_compact_rail_header").getUnclippedBoundsInRoot()
            val badgeBounds = composeRule.onNodeWithTag("shell_lcars_rail_badge").getUnclippedBoundsInRoot()
            assertTrue(
                "Merged rail header (${mergedHeaderBounds.left}..${mergedHeaderBounds.right}) must sit inside rail (${railBounds.left}..${railBounds.right})",
                mergedHeaderBounds.left >= railBounds.left - 0.5.dp && mergedHeaderBounds.right <= railBounds.right + 0.5.dp,
            )
            assertTrue(
                "LCARS-47 badge (${badgeBounds.left}..${badgeBounds.right}) must sit inside rail (${railBounds.left}..${railBounds.right})",
                badgeBounds.left >= railBounds.left - 0.5.dp && badgeBounds.right <= railBounds.right + 0.5.dp,
            )
            assertTrue(
                "Stacked LCARS-47 badge width (${badgeBounds.width}) must span full slim rail width (>= 68.dp) instead of being crushed beside trigger",
                badgeBounds.width >= 68.dp,
            )

            val badgeTextNode = composeRule.onNodeWithText("LCARS-47", useUnmergedTree = true).fetchSemanticsNode()
            val textLayouts = mutableListOf<TextLayoutResult>()
            val getTextLayoutAction = badgeTextNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue(
                "LCARS-47 badge text must expose GetTextLayoutResult",
                getTextLayoutAction?.invoke(textLayouts) == true && textLayouts.isNotEmpty(),
            )
            val badgeTextLayout = textLayouts.first()
            assertEquals("LCARS-47 badge text must stay single-line", 1, badgeTextLayout.lineCount)
            assertFalse(
                "LCARS-47 badge text must not ellipsize or overflow in 76dp stacked rail header " +
                    "(badgeWidth=${badgeBounds.width}, railWidth=${railBounds.width}, " +
                    "didOverflowHeight=${badgeTextLayout.didOverflowHeight}, " +
                    "isLineEllipsized=${badgeTextLayout.isLineEllipsized(0)}, " +
                    "layoutWidthPx=${badgeTextLayout.size.width}, lineRightPx=${badgeTextLayout.getLineRight(0)})",
                badgeTextLayout.isLineEllipsized(0) ||
                    badgeTextLayout.didOverflowHeight ||
                    badgeTextLayout.getLineRight(0) > badgeTextLayout.size.width.toFloat() + 0.5f,
            )
            assertEquals(
                "All characters of LCARS-47 must remain visible without truncation",
                "LCARS-47".length,
                badgeTextLayout.getLineEnd(0, visibleEnd = true),
            )

            val triggerBounds = composeRule.onNodeWithTag("shell_rail_header_actions_button").getUnclippedBoundsInRoot()
            assertTrue("Rail header trigger width (${triggerBounds.width}) must be >= 48.dp", triggerBounds.width >= 48.dp)
            assertTrue("Rail header trigger height (${triggerBounds.height}) must be >= 48.dp", triggerBounds.height >= 48.dp)
            assertTrue(
                "LCARS-47 badge bottom (${badgeBounds.bottom}) must stack above overflow trigger top (${triggerBounds.top})",
                badgeBounds.bottom <= triggerBounds.top + 0.5.dp,
            )

            val worldBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
            val unobstructedFraction = (worldBounds.width.value * worldBounds.height.value) / (640f * 360f)
            assertTrue(
                "Narrow landscape 640x360 world unobstructed fraction ($unobstructedFraction) must meet >= 0.85",
                unobstructedFraction >= 0.85f,
            )

            // Opening the merged rail header overflow exposes all 5 global header actions.
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertExists()
            val _ = composeRule.onNodeWithTag("topbar_notifications_menu_item").assertExists()
            val _ = composeRule.onNodeWithTag("topbar_appearance_button").assertExists()
            val _ = composeRule.onNodeWithTag("topbar_my_profile_button").assertExists()
            val _ = composeRule.onNodeWithTag("topbar_logout_button").assertExists()

            // ErrorRecoveryBanner remains visible via ShellCompactMergedHeaderContent when offline.
            runBlocking { host.errorRecoveryManager.setOnlineStatus(false) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("error_recovery_banner").assertExists()
        } finally {
            runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        }
    }

    @Test
    fun lcarsRailBaseHeaderHeight_reservesMergedHeaderInFitRailMetrics() {
        val expectedMergedHeight = LCARS_RAIL_MERGED_BADGE_HEIGHT +
            SHELL_COMPACT_RAIL_HEADER_STACK_GAP +
            SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT
        val mergedHeight = resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail = true)
        val unmergedHeight = resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail = false)
        assertEquals(expectedMergedHeight, mergedHeight)
        assertEquals(0.dp, unmergedHeight)

        val metrics = computeFitRailMetrics(
            availableHeight = 720.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            subItemCount = 0,
            baseItemHeight = 58.dp,
            baseSubItemHeight = 48.dp,
            baseHeaderHeight = mergedHeight,
            baseGap = 3.dp,
            primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            primarySubItemMinHeight = 36.dp,
            minHeaderHeight = mergedHeight,
            secondaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            secondarySubItemMinHeight = SHELL_FIT_RAIL_DENSE_MIN_HEIGHT,
            extraFixedHeight = 22.dp,
        )
        assertEquals(expectedMergedHeight, metrics.headerHeight)
        assertFalse("12 items + stacked merged header must fit within 720dp without scrolling", metrics.requiresScroll)
        assertTrue(
            "Solved rail totalHeight (${metrics.totalHeight}) must fit within 720.dp without clipping",
            metrics.totalHeight <= 720.5.dp,
        )

        val compactLandscapeMetrics = computeFitRailMetrics(
            availableHeight = 360.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            subItemCount = 0,
            baseItemHeight = 58.dp,
            baseSubItemHeight = 48.dp,
            baseHeaderHeight = mergedHeight,
            baseGap = 3.dp,
            primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            primarySubItemMinHeight = 36.dp,
            minHeaderHeight = mergedHeight,
            secondaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            secondarySubItemMinHeight = SHELL_FIT_RAIL_DENSE_MIN_HEIGHT,
            extraFixedHeight = 0.dp,
        )
        assertEquals(
            "Compact landscape rail must preserve stacked merged header height without clipping",
            expectedMergedHeight,
            compactLandscapeMetrics.headerHeight,
        )
        assertTrue(
            "Compact landscape 360dp rail with 12 items + stacked header must enable scrolling cleanly",
            compactLandscapeMetrics.requiresScroll,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun keypadModeAt640x360_keepsSingleLineHeaderAndBottomBar() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val keypadPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 640.dp,
            keypadActive = true,
        )
        assertFalse("Keypad mode must keep useStartRail = false", keypadPolicy.useStartRail)
        assertTrue("Keypad mode must keep collapseHeaderToSingleLine = true", keypadPolicy.collapseHeaderToSingleLine)
        assertEquals(0.dp, resolveLcarsRailBaseHeaderHeight(keypadPolicy.useStartRail && keypadPolicy.isCompactHeight))

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                    Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = 640.dp,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_lcars_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_compact_rail_header").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertExists()
        val _ = composeRule.onNodeWithTag("shell_header_title_slot").assertExists()
    }

    private fun assertSingleLineNoOverflow(label: String, context: String) {
        val node = composeRule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected GetTextLayoutResult semantics action on '$label' ($context)", action != null)
        assertTrue("Expected TextLayoutResult to populate for '$label' ($context)", action!!.invoke(results))
        assertTrue("Expected at least one TextLayoutResult for '$label' ($context)", results.isNotEmpty())
        val layout = results.first()
        assertEquals(
            "'$label' must render on a single line in $context",
            1,
            layout.lineCount,
        )
        assertFalse(
            "'$label' must not overflow width in $context (size=${layout.size}, lineRight=${layout.getLineRight(0)}, bounds=${node.boundsInRoot})",
            layout.didOverflowWidth,
        )
        assertFalse(
            "'$label' must not have visual overflow or ellipsis in $context (size=${layout.size}, lineRight=${layout.getLineRight(0)}, bounds=${node.boundsInRoot})",
            layout.hasVisualOverflow,
        )
    }

    private fun assertAllLcarsNumericCodesVisible(context: String) {
        val expectedCodes = listOf(
            "01-CHT",
            "02-FRN",
            "03-RDR",
            "04-MAP",
            "05-WRL",
            "06-INV",
            "07-OTF",
            "08-OBJ",
            "09-PRC",
            "10-L$",
            "11-MUT",
            "12-SYS",
        )
        for (code in expectedCodes) {
            val _ = composeRule.onNodeWithText(code, useUnmergedTree = true).assertExists(
                "Expected LCARS rail numeric code '$code' to be visible in $context",
            )
        }
    }

    @Test
    fun shouldUseCompactSingleRowLcarsRailItem_gatesOnHeightAndFontScale() {
        assertFalse("58.dp at 1.0x must stay two-row", shouldUseCompactSingleRowLcarsRailItem(58.dp, 1.0f))
        assertFalse("56.dp at 1.0x must stay two-row", shouldUseCompactSingleRowLcarsRailItem(56.dp, 1.0f))
        assertFalse("48.dp at 1.0x must stay two-row", shouldUseCompactSingleRowLcarsRailItem(48.dp, 1.0f))
        assertFalse("44.dp at 1.0x must stay two-row", shouldUseCompactSingleRowLcarsRailItem(44.dp, 1.0f))
        assertTrue("43.dp at 1.0x must collapse to single-row", shouldUseCompactSingleRowLcarsRailItem(43.dp, 1.0f))
        assertTrue(
            "Pass 4 dense 30.dp must collapse to single-row",
            shouldUseCompactSingleRowLcarsRailItem(SHELL_FIT_RAIL_DENSE_MIN_HEIGHT, 1.0f),
        )
        assertTrue("48.dp at 1.5x font scale must collapse to single-row", shouldUseCompactSingleRowLcarsRailItem(48.dp, 1.5f))
        assertFalse("56.dp at 1.5x font scale can stay two-row", shouldUseCompactSingleRowLcarsRailItem(56.dp, 1.5f))
        assertTrue("58.dp at 2.0x font scale must collapse to single-row", shouldUseCompactSingleRowLcarsRailItem(58.dp, 2.0f))
        assertTrue(
            "48.dp with Large Type 22sp line height at 1.35x effective font scale must collapse to single-row",
            shouldUseCompactSingleRowLcarsRailItem(48.dp, 1.35f, baseLineHeightSp = 22f),
        )
        assertTrue(
            "58.dp with Large Type 22sp line height at 1.35x effective font scale must collapse to single-row",
            shouldUseCompactSingleRowLcarsRailItem(58.dp, 1.35f, baseLineHeightSp = 22f),
        )
        assertFalse(
            "64.dp with Large Type 22sp line height at 1.35x effective font scale can stay two-row",
            shouldUseCompactSingleRowLcarsRailItem(64.dp, 1.35f, baseLineHeightSp = 22f),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTablet1024x768_preservesLcarsCodesAndSingleLineLabelsInWorldAndChatModes() {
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
                            viewportWidthDp = 1024.dp,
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

        // 1024x768 World mode (76.dp slim rail)
        val worldRailBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
        assertTrue("World LCARS rail width (${worldRailBounds.width}) must stay 76.dp", worldRailBounds.width in 74.dp..78.dp)
        val worldBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
        val unobstructedFraction = (worldBounds.width.value * worldBounds.height.value) / (1024f * 768f)
        assertTrue(
            "World 1024x768 unobstructed viewport ($unobstructedFraction) must meet >= 0.858",
            unobstructedFraction >= 0.858f,
        )
        assertAllLcarsNumericCodesVisible("1024x768 World mode")
        for (label in listOf("FRIENDS", "OUTFITS", "OBJECTS")) {
            assertSingleLineNoOverflow(label, "1024x768 World mode (76.dp rail)")
        }
        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("World rail tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("World rail tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48.dp", tabBounds.height >= 48.dp)
        }

        // 1024x768 Chat mode (132.dp wide tablet rail with inline sub-views open)
        composeRule.runOnUiThread { selected = NavDestination.CHAT }
        composeRule.waitForIdle()

        val chatRailBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
        assertTrue("Chat LCARS rail width (${chatRailBounds.width}) must stay 132.dp", chatRailBounds.width in 130.dp..134.dp)
        assertAllLcarsNumericCodesVisible("1024x768 Chat mode")
        for (label in listOf("FRIENDS", "OUTFITS", "OBJECTS")) {
            assertSingleLineNoOverflow(label, "1024x768 Chat mode (132.dp rail)")
        }
        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Chat rail tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("Chat rail tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48.dp", tabBounds.height >= 48.dp)
        }
        for (subId in listOf("local", "im", "group")) {
            val subBounds = composeRule.onNodeWithTag("lcars_subview_chat_$subId").getUnclippedBoundsInRoot()
            assertTrue("Chat sub-view $subId width (${subBounds.width}) must be >= 48.dp", subBounds.width >= 48.dp)
            assertTrue("Chat sub-view $subId height (${subBounds.height}) must be >= 48.dp", subBounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithText("01", useUnmergedTree = true).assertExists()
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun wide840x800_preservesSlimLcarsRailCodesAndSingleLineLabels() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                Box(Modifier.size(width = 840.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            viewportWidthDp = 840.dp,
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

        val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
        assertTrue("840x800 LCARS rail width (${railBounds.width}) must stay 76.dp", railBounds.width in 74.dp..78.dp)
        assertAllLcarsNumericCodesVisible("840x800 wide Chat mode")
        for (label in listOf("FRIENDS", "OUTFITS", "OBJECTS")) {
            assertSingleLineNoOverflow(label, "840x800 wide Chat mode (76.dp rail)")
        }
        // All 12 primary tabs and all active inline sub-views must stay >= 48.dp while sub-views are open.
        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("840x800 Chat rail tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("840x800 Chat rail tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48.dp", tabBounds.height >= 48.dp)
        }
        for (subId in listOf("local", "im", "group")) {
            val subBounds = composeRule.onNodeWithTag("lcars_subview_chat_$subId").getUnclippedBoundsInRoot()
            assertTrue("840x800 Chat sub-view $subId width (${subBounds.width}) must be >= 48.dp", subBounds.width >= 48.dp)
            assertTrue("840x800 Chat sub-view $subId height (${subBounds.height}) must be >= 48.dp", subBounds.height >= 48.dp)
        }
        // Slim 76.dp rails omit inline sub-view numeric code suffixes ("01", "02", "03") to prevent crowding.
        composeRule.onNodeWithText("01", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("02", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("03", useUnmergedTree = true).assertDoesNotExist()

        // Switching to WORLD (no inline sub-views) keeps all 12 rail tabs >= 48.dp touch targets.
        composeRule.runOnUiThread { selected = NavDestination.WORLD }
        composeRule.waitForIdle()

        assertAllLcarsNumericCodesVisible("840x800 wide World mode")
        for (label in listOf("FRIENDS", "OUTFITS", "OBJECTS")) {
            assertSingleLineNoOverflow(label, "840x800 wide World mode (76.dp rail)")
        }
        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("840x800 rail tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("840x800 rail tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48.dp", tabBounds.height >= 48.dp)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun splitScreen600dpAndLandscape640x360_keep48dpFloorsAndShowOverflowCue() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var viewportWidth by mutableStateOf(600.dp)
        var viewportHeight by mutableStateOf(600.dp)
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 600x600dp split-screen pane with Chat inline sub-views open
        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("600dp split-screen tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("600dp split-screen tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48.dp", tabBounds.height >= 48.dp)
        }
        for (subId in listOf("local", "im", "group")) {
            val subBounds = composeRule.onNodeWithTag("lcars_subview_chat_$subId").getUnclippedBoundsInRoot()
            assertTrue("600dp split-screen sub-view $subId width (${subBounds.width}) must be >= 48.dp", subBounds.width >= 48.dp)
            assertTrue("600dp split-screen sub-view $subId height (${subBounds.height}) must be >= 48.dp", subBounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()

        // 640x360dp landscape phone with merged rail and Chat inline sub-views open
        composeRule.runOnUiThread {
            viewportWidth = 640.dp
            viewportHeight = 360.dp
            isWide = false
            isCompactHeight = true
        }
        composeRule.waitForIdle()

        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("640x360 landscape tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("640x360 landscape tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48.dp", tabBounds.height >= 48.dp)
        }
        for (subId in listOf("local", "im", "group")) {
            val subBounds = composeRule.onNodeWithTag("lcars_subview_chat_$subId").getUnclippedBoundsInRoot()
            assertTrue("640x360 landscape sub-view $subId width (${subBounds.width}) must be >= 48.dp", subBounds.width >= 48.dp)
            assertTrue("640x360 landscape sub-view $subId height (${subBounds.height}) must be >= 48.dp", subBounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun largeTypeMode_collapses48dpLcarsTabsToSingleRowWithoutVerticalClipping() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = lcarsLayout,
                largeTypeEnabled = true,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            viewportWidthDp = 1024.dp,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // In Large Type mode at 1.0x system font scale, currentEffectiveFontScale() (1.35f) + 22sp line height
        // must collapse 48dp tabs to single-row layout (omitting stacked numeric codes) without clipping.
        composeRule.onNodeWithText("01-CHT", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("02-FRN", useUnmergedTree = true).assertDoesNotExist()
        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Large Type tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("Large Type tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48.dp", tabBounds.height >= 48.dp)
        }
        for (label in listOf("CHAT", "FRIENDS", "OBJECTS")) {
            val node = composeRule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue("Expected GetTextLayoutResult semantics action on '$label' in Large Type mode", action != null)
            assertTrue("Expected TextLayoutResult to populate for '$label' in Large Type mode", action!!.invoke(results))
            val layout = results.first()
            assertEquals("'$label' must render on 1 line in Large Type single-row mode", 1, layout.lineCount)
            assertFalse("'$label' must not clip vertically in Large Type mode", layout.didOverflowHeight)
        }
    }
}
