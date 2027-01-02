package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.LCARS_ELBOW_LABEL_MAX_FONT_SCALE
import app.linkpoint.viewer.ui.components.LcarsDecorativeLabelKey
import app.linkpoint.viewer.ui.components.LcarsDecorativeTextLayoutKey
import app.linkpoint.viewer.ui.components.LcarsElbowHeader
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.resolveLcarsElbowReservedLeadingWidth
import app.linkpoint.viewer.ui.components.resolveLcarsWorldBadgeReservedWidth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LcarsWorldFrameAndPillsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
        railItems: List<NavDestination> = NavDestination.ALL_ITEMS,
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
        navLayout = NavigationLayoutProjection(
            compactItems = NavDestination.COMPACT_ITEMS,
            wideItems = railItems,
            pivotItems = NavDestination.COMPACT_PIVOT_ITEMS,
        ),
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
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTabletWorldMode_slimRailFits3dWorldLabelWithoutVisualOverflow() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            selected = NavDestination.WORLD,
                            onSelect = {},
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
        val unobstructedFraction = (worldBounds.width.value * worldBounds.height.value) / (1024f * 768f)

        assertTrue("Wide LCARS rail width (${railBounds.width}) must preserve 76.dp contract", railBounds.width in 74.dp..78.dp)
        assertTrue(
            "Wide 1024x768 world unobstructed fraction ($unobstructedFraction) must meet >= 0.858",
            unobstructedFraction >= 0.858f && unobstructedFraction >= LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION,
        )
        val _ = composeRule.onNodeWithTag("shell_lcars_elbow_header").assertExists()

        val worldLabelNode = composeRule.onNodeWithText("3D WORLD", useUnmergedTree = true).fetchSemanticsNode()
        val layoutResults = mutableListOf<TextLayoutResult>()
        val getTextLayoutAction = worldLabelNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertNotNull("3D WORLD rail label must expose GetTextLayoutResult", getTextLayoutAction)
        assertTrue("GetTextLayoutResult must succeed for 3D WORLD rail label", getTextLayoutAction!!.invoke(layoutResults))
        assertTrue("Expected at least one TextLayoutResult for 3D WORLD rail label", layoutResults.isNotEmpty())
        val layoutResult = layoutResults.first()
        assertEquals("3D WORLD slim-rail label must stay single-line", 1, layoutResult.lineCount)
        assertFalse("3D WORLD slim-rail label must not visually overflow inside 76.dp rail", layoutResult.hasVisualOverflow)

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "lcars_tablet_1024dp_world_slim_rail",
            surfaceDisplayName = "LCARS Tablet 1024dp World Slim Rail",
            configName = "w1024dp-h768dp-land",
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            fontScale = 1.0f,
        )
        val worldLabelOverflows = violations.filter {
            it.rule.id == "text_visual_overflow" && it.nodeDescriptor.contains("3D WORLD")
        }
        assertTrue(
            "Expected zero text_visual_overflow violations on 3D WORLD, got:\n" +
                worldLabelOverflows.joinToString("\n") { it.formatMessage() },
            worldLabelOverflows.isEmpty(),
        )
    }

    @Test
    fun compactLcarsPillColors_meetWcagAaContrastAcrossAllPalettes() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        assertEquals(64, Palettes.ALL.size)
        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                val mode = if (highContrast) "hc" else "aa"
                val cs = buildLinkpointColorScheme(palette, lcarsLayout, highContrast = highContrast)
                val lcars = resolveLcarsChromeColors(cs)

                assertTrue(
                    "Active LCARS pill contrast failed for palette ${palette.key} ($mode)",
                    ColorContrast.contrastRatio(lcars.activePrimaryBlock.foreground, lcars.activePrimaryBlock.background) >=
                        ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Active LCARS pill background vs rail backdrop failed 3.0:1 for palette ${palette.key} ($mode)",
                    ColorContrast.contrastRatio(lcars.activePrimaryBlock.background, cs.background) >=
                        ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active LCARS pill border must be opaque for palette ${palette.key} ($mode)",
                    lcars.activePrimaryBlock.borderColor.alpha == 1f,
                )
                assertTrue(
                    "Active LCARS pill border vs active background failed 3.0:1 for palette ${palette.key} ($mode)",
                    ColorContrast.contrastRatio(lcars.activePrimaryBlock.borderColor, lcars.activePrimaryBlock.background) >=
                        ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active LCARS pill border vs rail backdrop failed 3.0:1 for palette ${palette.key} ($mode)",
                    ColorContrast.contrastRatio(lcars.activePrimaryBlock.borderColor, cs.background) >=
                        ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active LCARS pill border vs bar surface failed 3.0:1 for palette ${palette.key} ($mode)",
                    ColorContrast.contrastRatio(lcars.activePrimaryBlock.borderColor, cs.surface) >=
                        ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active LCARS pill vs inactive slot 3 failed 3.0:1 for palette ${palette.key} ($mode)",
                    ColorContrast.contrastRatio(lcars.activePrimaryBlock.background, lcars.inactivePrimaryBlocks[3].background) >=
                        ColorContrast.WCAG_AA_CHROME,
                )

                lcars.inactivePrimaryBlocks.forEachIndexed { idx, block ->
                    assertTrue(
                        "Inactive LCARS pill #$idx background must be opaque for palette ${palette.key} ($mode)",
                        block.background.alpha == 1f,
                    )
                    assertTrue(
                        "Inactive LCARS pill #$idx vs background failed 3.0:1 for palette ${palette.key} ($mode)",
                        ColorContrast.contrastRatio(block.background, cs.background) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "Inactive LCARS pill #$idx vs surface failed 3.0:1 for palette ${palette.key} ($mode)",
                        ColorContrast.contrastRatio(block.background, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "Inactive LCARS pill #$idx fg contrast failed for palette ${palette.key} ($mode)",
                        ColorContrast.contrastRatio(block.foreground, block.background) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Inactive LCARS pill #$idx code contrast failed for palette ${palette.key} ($mode)",
                        ColorContrast.contrastRatio(block.codeColor, block.background) >= ColorContrast.WCAG_AA_TEXT,
                    )
                }

                assertTrue(
                    "Active LCARS sub-view pill vs background failed 3.0:1 for palette ${palette.key} ($mode)",
                    ColorContrast.contrastRatio(lcars.activeSubViewBlock.background, cs.background) >=
                        ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active LCARS sub-view pill vs inactive sub-view pill failed 3.0:1 for palette ${palette.key} ($mode)",
                    ColorContrast.contrastRatio(lcars.activeSubViewBlock.background, lcars.inactiveSubViewBlock.background) >=
                        ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Inactive LCARS sub-view border vs background failed 3.0:1 for palette ${palette.key} ($mode)",
                    lcars.inactiveSubViewBlock.borderColor.alpha == 1f &&
                        ColorContrast.contrastRatio(lcars.inactiveSubViewBlock.borderColor, cs.background) >=
                        ColorContrast.WCAG_AA_CHROME,
                )
                for (block in listOf(lcars.activeSubViewBlock, lcars.inactiveSubViewBlock)) {
                    assertTrue(
                        "LCARS sub-view fg contrast failed for palette ${palette.key} ($mode)",
                        ColorContrast.contrastRatio(block.foreground, block.background) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "LCARS sub-view code contrast failed for palette ${palette.key} ($mode)",
                        ColorContrast.contrastRatio(block.codeColor, block.background) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "LCARS sub-view badge fg contrast failed for palette ${palette.key} ($mode)",
                        ColorContrast.contrastRatio(block.badgeForeground, block.badgeBackground) >=
                            ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun compactLcarsBarPrimaryPills_showNonColorActiveIndicatorAndFontWeightShiftOnlyOnSelected() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selected by mutableStateOf(NavDestination.CHAT)

        fun tabFontWeight(dest: NavDestination): FontWeight? {
            val node = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertNotNull("Expected GetTextLayoutResult on nav_tab_${dest.testTagKey}", action)
            val _ = action!!.invoke(results)
            assertTrue("Expected text layout on nav_tab_${dest.testTagKey}", results.isNotEmpty())
            return results.first().layoutInput.style.fontWeight
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = lcarsLayout) {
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

        for (dest in NavDestination.COMPACT_ITEMS) {
            if (dest == NavDestination.CHAT) {
                val _ = composeRule.onNodeWithTag("lcars_nav_${dest.testTagKey}_active_indicator", useUnmergedTree = true).assertExists()
                assertEquals(FontWeight.Bold, tabFontWeight(dest))
            } else {
                composeRule.onNodeWithTag("lcars_nav_${dest.testTagKey}_active_indicator", useUnmergedTree = true).assertDoesNotExist()
                assertEquals(FontWeight.Medium, tabFontWeight(dest))
            }
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Compact tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp", bounds.width >= 48.dp)
            assertTrue("Compact tab ${dest.testTagKey} height (${bounds.height}) must be >= 48.dp", bounds.height >= 48.dp)
        }

        // Switching to WORLD moves the indicator bar and Bold weight to WORLD.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()

        for (dest in NavDestination.COMPACT_ITEMS) {
            if (dest == NavDestination.WORLD) {
                val _ = composeRule.onNodeWithTag("lcars_nav_${dest.testTagKey}_active_indicator", useUnmergedTree = true).assertExists()
                assertEquals(FontWeight.Bold, tabFontWeight(dest))
            } else {
                composeRule.onNodeWithTag("lcars_nav_${dest.testTagKey}_active_indicator", useUnmergedTree = true).assertDoesNotExist()
                assertEquals(FontWeight.Medium, tabFontWeight(dest))
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsRailPrimaryPills_showNonColorActiveIndicatorInTwoRowAndCompactSingleRow() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selected by mutableStateOf(NavDestination.CHAT)
        var compactHeight by mutableStateOf(false)

        fun tabFontWeight(dest: NavDestination): FontWeight? {
            val node = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertNotNull("Expected GetTextLayoutResult on nav_tab_${dest.testTagKey}", action)
            val _ = action!!.invoke(results)
            assertTrue("Expected text layout on nav_tab_${dest.testTagKey}", results.isNotEmpty())
            return results.first().layoutInput.style.fontWeight
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = lcarsLayout) {
                Box(Modifier.size(width = 1024.dp, height = if (compactHeight) 360.dp else 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            isCompactHeight = compactHeight,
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

        val sampled = listOf(NavDestination.CHAT, NavDestination.FRIENDS, NavDestination.MAP)
        // Standard two-row rail layout: CHAT active, FRIENDS and MAP inactive.
        for (dest in sampled) {
            if (dest == NavDestination.CHAT) {
                val _ = composeRule.onNodeWithTag("lcars_nav_${dest.testTagKey}_active_indicator", useUnmergedTree = true).assertExists()
                assertEquals(FontWeight.Bold, tabFontWeight(dest))
            } else {
                composeRule.onNodeWithTag("lcars_nav_${dest.testTagKey}_active_indicator", useUnmergedTree = true).assertDoesNotExist()
                assertEquals(FontWeight.Medium, tabFontWeight(dest))
            }
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Rail tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp", bounds.width >= 48.dp)
            assertTrue("Rail tab ${dest.testTagKey} height (${bounds.height}) must be >= 48.dp", bounds.height >= 48.dp)
        }

        // Switching to MAP moves indicator bar and Bold weight to MAP.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()

        for (dest in sampled) {
            if (dest == NavDestination.MAP) {
                val _ = composeRule.onNodeWithTag("lcars_nav_${dest.testTagKey}_active_indicator", useUnmergedTree = true).assertExists()
                assertEquals(FontWeight.Bold, tabFontWeight(dest))
            } else {
                composeRule.onNodeWithTag("lcars_nav_${dest.testTagKey}_active_indicator", useUnmergedTree = true).assertDoesNotExist()
                assertEquals(FontWeight.Medium, tabFontWeight(dest))
            }
        }

        // Compact single-row rail height still renders the active indicator bar on MAP only.
        composeRule.runOnUiThread { compactHeight = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lcars_nav_${NavDestination.MAP.testTagKey}_active_indicator", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("lcars_nav_${NavDestination.CHAT.testTagKey}_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(FontWeight.Bold, tabFontWeight(NavDestination.MAP))
        assertEquals(FontWeight.Medium, tabFontWeight(NavDestination.CHAT))
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsSubViewPills_showNonColorActiveIndicatorAndPreserveTouchTargets() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        fun labelFontWeight(subId: String): FontWeight? {
            val node = composeRule.onNodeWithTag("lcars_subview_chat_$subId").fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertNotNull("Expected GetTextLayoutResult on lcars_subview_chat_$subId", action)
            val _ = action!!.invoke(results)
            assertTrue("Expected at least one text layout on lcars_subview_chat_$subId", results.isNotEmpty())
            return results.first().layoutInput.style.fontWeight
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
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

        // Initially "local" is selected: leading accent bar and Bold label appear only on "local".
        val _ = composeRule.onNodeWithTag("lcars_subview_chat_local_active_indicator", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("lcars_subview_chat_im_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("lcars_subview_chat_group_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(FontWeight.Bold, labelFontWeight("local"))
        assertEquals(FontWeight.Medium, labelFontWeight("im"))
        assertEquals(FontWeight.Medium, labelFontWeight("group"))

        for (subId in listOf("local", "im", "group")) {
            val subBounds = composeRule.onNodeWithTag("lcars_subview_chat_$subId").getUnclippedBoundsInRoot()
            assertTrue("Sub-view $subId width (${subBounds.width}) must be >= 48.dp", subBounds.width >= 48.dp)
            assertTrue("Sub-view $subId height (${subBounds.height}) must be >= 48.dp", subBounds.height >= 48.dp)
        }

        // Switching to "im" moves the leading accent bar and Bold label weight to "im".
        val _ = composeRule.onNodeWithTag("lcars_subview_chat_im").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lcars_subview_chat_local_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("lcars_subview_chat_im_active_indicator", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("lcars_subview_chat_group_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(FontWeight.Medium, labelFontWeight("local"))
        assertEquals(FontWeight.Bold, labelFontWeight("im"))
        assertEquals(FontWeight.Medium, labelFontWeight("group"))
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

            val badgeNode = composeRule.onNodeWithTag("shell_lcars_rail_badge").fetchSemanticsNode()
            val badgeTextLayout = requireNotNull(badgeNode.config.getOrNull(LcarsDecorativeTextLayoutKey)) {
                "LCARS-47 badge must expose non-spoken LcarsDecorativeTextLayoutKey"
            }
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
        val expectedMergedHeight = LcarsChromeTokens.Default.railMergedBadgeHeight +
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
    fun lcarsRailBaseHeaderHeight_scalesWithFontScaleAndLargeTypeInFitRailMetrics() {
        val header10 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = 1.0f,
            labelSmallLineHeightSp = 16f,
        )
        val header15 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = 1.5f,
            labelSmallLineHeightSp = 16f,
        )
        val header20 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = 2.0f,
            labelSmallLineHeightSp = 16f,
        )
        val largeType15 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = 1.5f,
            labelSmallLineHeightSp = 22f,
        )
        val largeType20 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = 2.0f,
            labelSmallLineHeightSp = 22f,
        )
        assertEquals(72.dp, header10)
        assertEquals(78.dp, header15)
        assertEquals(78.dp, header20)
        assertEquals(86.dp, largeType15)
        assertEquals(86.dp, largeType20)
        assertEquals(
            0.dp,
            resolveLcarsRailBaseHeaderHeight(
                mergeHeaderIntoRail = false,
                effectiveFontScale = 2.0f,
                labelSmallLineHeightSp = 22f,
            ),
        )

        // At 680dp available height with 12 primary items (min 48dp each = 576dp) and 2dp min gap (24dp),
        // fixed 72dp would fit at 672dp without scrolling, whereas 80dp..100dp scaled headers exceed 680dp
        // and must trigger scroll fallback cleanly rather than locking clipped heights.
        for ((label, scaledHeader, fontScale) in listOf(
            Triple("1.5x standard", header15, 1.5f),
            Triple("2.0x standard", header20, 2.0f),
            Triple("1.5x Large Type", largeType15, 1.5f),
            Triple("2.0x Large Type", largeType20, 2.0f),
        )) {
            val metrics = computeFitRailMetrics(
                availableHeight = 680.dp,
                itemCount = NavDestination.ALL_ITEMS.size,
                subItemCount = 0,
                baseItemHeight = 58.dp,
                baseSubItemHeight = 48.dp,
                baseHeaderHeight = scaledHeader,
                baseGap = 3.dp,
                primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                primarySubItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                minHeaderHeight = scaledHeader,
                secondaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                secondarySubItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                extraFixedHeight = 0.dp,
                fontScale = fontScale,
            )
            assertEquals(
                "$label merged header must reserve its full scaled height",
                scaledHeader,
                metrics.headerHeight,
            )
            assertTrue(
                "$label at 680dp must enable scrolling instead of clipping bottom items",
                metrics.requiresScroll,
            )
            assertTrue(
                "$label rail items must preserve 48dp touch target floor",
                metrics.itemHeight >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsMergedWorldRailAtLargeTypeAndHighFontScale_reservesScaledBadgeAndEnablesScrollWithoutClipping() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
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
                                selected = NavDestination.WORLD,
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

        val badgeBounds = composeRule.onNodeWithTag("shell_lcars_rail_badge").getUnclippedBoundsInRoot()
        val triggerBounds = composeRule.onNodeWithTag("shell_rail_header_actions_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Merged LCARS 47 badge under 2.0x + Large Type must expand past 20dp (was ${badgeBounds.height})",
            badgeBounds.height > LcarsChromeTokens.Default.railMergedBadgeHeight,
        )
        assertTrue(
            "Merged LCARS header trigger must preserve 48dp minimum touch target (was ${triggerBounds.height})",
            triggerBounds.height >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
        )
        val railScrollNodes = composeRule.onAllNodes(
            hasScrollAction() and hasAnyAncestor(hasTestTag("shell_lcars_rail")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "World-mode merged LCARS rail at 2.0x + Large Type must expose scroll action instead of clipping bottom items",
            railScrollNodes.isNotEmpty(),
        )
    }

    @Test
    fun lcarsTerminatorMinLabelHeightAndStyle_capFontScaleAcrossNormalAndLargeType() {
        // Normal labelSmall (16.sp lineHeight) + 3.dp top/bottom padding
        assertEquals(22.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 1.0f, labelSmallLineHeightSp = 16f))
        assertEquals(28.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 1.5f, labelSmallLineHeightSp = 16f))
        assertEquals(28.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 2.0f, labelSmallLineHeightSp = 16f))

        // Large Type labelSmall (22.sp lineHeight) + 3.dp top/bottom padding
        assertEquals(28.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 1.0f, labelSmallLineHeightSp = 22f))
        assertEquals(36.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 1.5f, labelSmallLineHeightSp = 22f))
        assertEquals(36.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 2.0f, labelSmallLineHeightSp = 22f))

        // Guard non-finite / sub-1f fontScale and non-positive lineHeightSp
        assertEquals(22.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = Float.NaN, labelSmallLineHeightSp = 16f))
        assertEquals(22.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = Float.POSITIVE_INFINITY, labelSmallLineHeightSp = 16f))
        assertEquals(22.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 0.5f, labelSmallLineHeightSp = 16f))
        assertEquals(22.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 1.0f, labelSmallLineHeightSp = 0f))
        assertEquals(22.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 1.0f, labelSmallLineHeightSp = -4f))
        assertEquals(22.dp, resolveLcarsTerminatorMinLabelHeight(effectiveFontScale = 1.0f, labelSmallLineHeightSp = Float.NaN))

        // Style helper: normal (11.sp / 16.sp) and Large Type (14.sp / 22.sp)
        val normalBase = TextStyle(fontSize = 11.sp, lineHeight = 16.sp)
        val largeTypeBase = TextStyle(fontSize = 14.sp, lineHeight = 22.sp)

        assertEquals(normalBase, resolveLcarsTerminatorLabelStyle(normalBase, fontScale = 1.0f))
        assertEquals(largeTypeBase, resolveLcarsTerminatorLabelStyle(largeTypeBase, fontScale = 1.0f))
        assertEquals(normalBase, resolveLcarsTerminatorLabelStyle(normalBase, fontScale = 0.75f))
        assertEquals(normalBase, resolveLcarsTerminatorLabelStyle(normalBase, fontScale = Float.NaN))

        val normal15 = resolveLcarsTerminatorLabelStyle(normalBase, fontScale = 1.5f)
        assertEquals(11f * (LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 1.5f), normal15.fontSize.value, 0.01f)
        assertEquals(16f * (LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 1.5f), normal15.lineHeight.value, 0.01f)

        val normal20 = resolveLcarsTerminatorLabelStyle(normalBase, fontScale = 2.0f)
        assertEquals(11f * (LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 2.0f), normal20.fontSize.value, 0.01f)
        assertEquals(16f * (LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 2.0f), normal20.lineHeight.value, 0.01f)

        val largeType15 = resolveLcarsTerminatorLabelStyle(largeTypeBase, fontScale = 1.5f)
        assertEquals(14f * (LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 1.5f), largeType15.fontSize.value, 0.01f)
        assertEquals(22f * (LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 1.5f), largeType15.lineHeight.value, 0.01f)

        val largeType20 = resolveLcarsTerminatorLabelStyle(largeTypeBase, fontScale = 2.0f)
        assertEquals(14f * (LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 2.0f), largeType20.fontSize.value, 0.01f)
        assertEquals(22f * (LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 2.0f), largeType20.lineHeight.value, 0.01f)
        assertTrue(
            "Effective scaled line height at Large Type 2.0x must fit within 42.dp inner terminator box",
            largeType20.lineHeight.value * 2.0f <=
                (LcarsChromeTokens.Default.terminatorMaxHeight - LcarsChromeTokens.Default.terminatorVerticalPadding * 2).value,
        )

        val unspecifiedStyle = TextStyle(fontSize = TextUnit.Unspecified, lineHeight = TextUnit.Unspecified)
        val unspecifiedCapped = resolveLcarsTerminatorLabelStyle(unspecifiedStyle, fontScale = 2.0f)
        assertEquals(TextUnit.Unspecified, unspecifiedCapped.fontSize)
        assertEquals(TextUnit.Unspecified, unspecifiedCapped.lineHeight)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsLowerSpineTerminator_capsFontScaleAtLargeType2xWithoutVerticalOverflow() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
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
                                selected = NavDestination.WORLD,
                                onSelect = {},
                                railItems = listOf(NavDestination.WORLD, NavDestination.CHAT, NavDestination.MAP),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val terminatorNode = composeRule.onNodeWithTag("shell_lcars_lower_spine_terminator").fetchSemanticsNode()
        assertEquals("47-OK", terminatorNode.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(terminatorNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        assertTrue(terminatorNode.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty())
        val terminatorLayout = requireNotNull(terminatorNode.config.getOrNull(LcarsDecorativeTextLayoutKey)) {
            "47-OK terminator must expose non-spoken LcarsDecorativeTextLayoutKey"
        }
        assertEquals("47-OK terminator must stay single-line", 1, terminatorLayout.lineCount)
        assertFalse(
            "47-OK terminator must not overflow vertically at Large Type 2.0x",
            terminatorLayout.didOverflowHeight,
        )
        assertFalse(
            "47-OK terminator must not ellipsize at Large Type 2.0x",
            terminatorLayout.isLineEllipsized(0),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsLowerSpineTerminator_fallsBackToPlainCapWhenBelowDynamicHeightThreshold() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        // With 3 rail items (3 * 58dp + 2 * 3dp = 180dp) and non-world elbow header (~54dp),
        // a 264dp viewport leaves ~25dp of uncompressed slack below the rail: above the legacy
        // 18dp threshold, yet below the 36dp Large Type 2.0x minimum label height, so the
        // terminator must fall back to the plain colored cap box instead of clipping 47-OK.
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = lcarsLayout,
                    largeTypeEnabled = true,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 264.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = true,
                                viewportWidthDp = 1024.dp,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                                railItems = listOf(NavDestination.WORLD, NavDestination.CHAT, NavDestination.MAP),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_lcars_rail").assertExists()
        composeRule.onNodeWithTag("shell_lcars_lower_spine_terminator").assertDoesNotExist()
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
            NavDestination.CHAT to "01-CHT",
            NavDestination.FRIENDS to "02-FRN",
            NavDestination.RADAR to "03-RDR",
            NavDestination.GROUPS to "04-GRP",
            NavDestination.MAP to "05-MAP",
            NavDestination.WORLD to "06-WRL",
            NavDestination.INVENTORY to "07-INV",
            NavDestination.OUTFITS to "08-OTF",
            NavDestination.OBJECTS to "09-OBJ",
            NavDestination.PARCEL to "10-PRC",
            NavDestination.TRANSACTIONS to "11-L$",
            NavDestination.MUTE_LIST to "12-MUT",
            NavDestination.MORE to "13-SYS",
        )
        for ((dest, code) in expectedCodes) {
            assertEquals("Expected LCARS destination code mapping for ${dest.name}", code, lcarsCodeFor(dest))
            val node = composeRule.onNodeWithTag("lcars_rail_code_${dest.testTagKey}", useUnmergedTree = true).assertExists(
                "Expected LCARS rail numeric code '$code' to be visible in $context",
            ).fetchSemanticsNode()
            assertNull(
                "Expected decorative LCARS code '$code' to be excluded from TalkBack semantics in $context",
                node.config.getOrNull(SemanticsProperties.Text),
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
        val subCodeNode = composeRule
            .onNodeWithTag("lcars_subview_chat_local_code", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertEquals("01", subCodeNode.config.getOrNull(LcarsDecorativeLabelKey))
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
        composeRule.onNodeWithTag("lcars_subview_chat_local_code", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("lcars_subview_chat_im_code", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("lcars_subview_chat_group_code", useUnmergedTree = true).assertDoesNotExist()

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

    private fun dispatchWindowInsets(
        view: View,
        navBottomPx: Int = 0,
        imeBottomPx: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    fun resolveShellCompactHeightPolicy_suppressesRailOnlyForSeparatingTabletopPosture() {
        val wideNormal = ShellCompactHeightPolicy(
            isCompactHeight = false,
            useStartRail = true,
            hideBottomBar = true,
            collapseHeaderToSingleLine = false,
            mergeHeaderIntoRail = false,
        )

        assertEquals(
            wideNormal,
            resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 840.dp,
                posture = WindowPostureState.FLAT,
            ),
        )

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 400, top = 0, right = 420, bottom = 800),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        assertEquals(
            wideNormal,
            resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 840.dp,
                posture = bookPosture,
            ),
        )

        val nonSeparatingTabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 840, bottom = 410),
            isSeparating = false,
            occlusionType = FoldingFeature.OcclusionType.NONE,
            foldState = FoldingFeature.State.FLAT,
        )
        assertEquals(
            wideNormal,
            resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 840.dp,
                posture = nonSeparatingTabletop,
            ),
        )

        for (occlusion in listOf(FoldingFeature.OcclusionType.FULL, FoldingFeature.OcclusionType.NONE)) {
            val tabletop = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 840, bottom = 410),
                isSeparating = true,
                occlusionType = occlusion,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            val normalResolved = resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 840.dp,
                posture = tabletop,
            )
            assertFalse("Tabletop ($occlusion) must disable start rail", normalResolved.useStartRail)
            assertFalse("Tabletop ($occlusion) must show bottom bar", normalResolved.hideBottomBar)
            assertFalse("Tabletop ($occlusion) normal height keeps full compact header", normalResolved.collapseHeaderToSingleLine)
            assertFalse("Tabletop ($occlusion) must not merge header into rail", normalResolved.mergeHeaderIntoRail)

            val compactResolved = resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = true,
                windowWidthDp = 840.dp,
                posture = tabletop,
            )
            assertFalse("Compact tabletop ($occlusion) must disable start rail", compactResolved.useStartRail)
            assertFalse("Compact tabletop ($occlusion) must show bottom bar", compactResolved.hideBottomBar)
            assertTrue("Compact tabletop ($occlusion) must collapse header to single line", compactResolved.collapseHeaderToSingleLine)
            assertFalse("Compact tabletop ($occlusion) must not merge header into rail", compactResolved.mergeHeaderIntoRail)
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun wideTabletopPosture_suppressesRailClearOfHingePropagatesPolicyAndRestoresOnFlat() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var selected by mutableStateOf(NavDestination.CHAT)
        var observedPolicy: ShellCompactHeightPolicy? = null
        var observedRailHostedKey: String? = "UNSET"
        lateinit var hostView: View
        var densityScale = 1f

        composeRule.setContent {
            hostView = LocalView.current
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(LocalWindowPosture provides posture) {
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
                            observedPolicy = LocalShellCompactHeightPolicy.current
                            observedRailHostedKey = LocalLcarsRailHostedSubViewKey.current
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hingeTopDp = 390.dp
        val hingeBottomDp = 410.dp
        val hingeBoundsPx = HingeBoundsPx(
            left = 0,
            top = (hingeTopDp.value * densityScale).toInt(),
            right = (840f * densityScale).toInt(),
            bottom = (hingeBottomDp.value * densityScale).toInt(),
        )

        for (occlusion in listOf(FoldingFeature.OcclusionType.FULL, FoldingFeature.OcclusionType.NONE)) {
            composeRule.runOnUiThread {
                posture = WindowPostureState(
                    kind = DevicePostureKind.TABLETOP,
                    hingeBoundsPx = hingeBoundsPx,
                    isSeparating = true,
                    occlusionType = occlusion,
                    foldState = FoldingFeature.State.HALF_OPENED,
                )
            }
            composeRule.waitForIdle()

            assertTrue(
                "Tabletop ($occlusion) must omit shell_lcars_rail",
                composeRule.onAllNodesWithTag("shell_lcars_rail").fetchSemanticsNodes().isEmpty(),
            )
            val barBounds = composeRule.onNodeWithTag("shell_lcars_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "Tabletop ($occlusion) shell_lcars_bar top (${barBounds.top}) must stay clear below horizontal hinge ($hingeBottomDp)",
                barBounds.top >= hingeBottomDp,
            )
            for (dest in NavDestination.COMPACT_ITEMS) {
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "Tabletop ($occlusion) tab ${dest.testTagKey} top (${tabBounds.top}) must not intersect hinge ($hingeBottomDp)",
                    tabBounds.top >= hingeBottomDp,
                )
            }
            val viewportBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
            assertTrue(
                "Tabletop ($occlusion) viewport must span full width without start rail (left=${viewportBounds.left})",
                viewportBounds.left <= 16.dp,
            )
            val policy = observedPolicy
            assertNotNull("LocalShellCompactHeightPolicy must be provided in tabletop ($occlusion)", policy)
            assertFalse("LocalShellCompactHeightPolicy.useStartRail must be false in tabletop ($occlusion)", policy!!.useStartRail)
            assertFalse("LocalShellCompactHeightPolicy.hideBottomBar must be false in tabletop ($occlusion)", policy.hideBottomBar)
            assertNull("LocalLcarsRailHostedSubViewKey must be null when rail is suppressed ($occlusion)", observedRailHostedKey)
        }

        // Opening IME in tabletop keeps shell_lcars_bar hidden and applies IME padding once.
        val imeHeightDp = 280.dp
        val imeBottomPx = (imeHeightDp.value * densityScale).toInt()
        composeRule.runOnUiThread {
            dispatchWindowInsets(hostView, imeBottomPx = imeBottomPx)
        }
        composeRule.waitForIdle()

        assertTrue(
            "shell_lcars_bar must remain hidden when IME is visible in tabletop mode",
            composeRule.onAllNodesWithTag("shell_lcars_bar").fetchSemanticsNodes().isEmpty(),
        )
        val imeViewportBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
        val expectedImeBottom = 800.dp - imeHeightDp
        assertTrue(
            "Tabletop content bottom (${imeViewportBounds.bottom}) must clear IME once without double padding (expected ~$expectedImeBottom)",
            abs((imeViewportBounds.bottom - expectedImeBottom).value) <= 12f,
        )

        // Closing IME and returning to FLAT restores the wide elbow header and start rail.
        composeRule.runOnUiThread {
            dispatchWindowInsets(hostView, imeBottomPx = 0)
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()

        val restoredRailBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Returning to FLAT must restore wide LCARS start rail (width=${restoredRailBounds.width})",
            restoredRailBounds.width >= 74.dp,
        )
        assertTrue(
            "Returning to FLAT must hide shell_lcars_bar",
            composeRule.onAllNodesWithTag("shell_lcars_bar").fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("shell_lcars_elbow_header").assertExists()
        val restoredViewportBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
        assertTrue(
            "Returning to FLAT must shift viewport beside start rail (left=${restoredViewportBounds.left})",
            restoredViewportBounds.left >= restoredRailBounds.right,
        )
        assertTrue(
            "Returning to FLAT must restore LocalShellCompactHeightPolicy.useStartRail == true",
            observedPolicy?.useStartRail == true,
        )
        assertNotNull(
            "Returning to FLAT on CHAT must restore LocalLcarsRailHostedSubViewKey",
            observedRailHostedKey,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun wideTabletopPosture_suppressesStartRailAcrossAllNavChromeVariants() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val railTags = listOf(
            "shell_polished_rail",
            "shell_terminal_rail",
            "shell_lcars_rail",
            "shell_metro_rail",
            "shell_rule_rail_rail",
            "shell_press_rail",
            "shell_orbital_rail",
            "shell_compact_rail",
        )
        var activeChrome by mutableStateOf(NavChrome.entries.first())
        var observedPolicy: ShellCompactHeightPolicy? = null

        composeRule.setContent {
            val densityScale = LocalDensity.current.density
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = (390f * densityScale).toInt(),
                    right = (840f * densityScale).toInt(),
                    bottom = (410f * densityScale).toInt(),
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            val packForChrome = LayoutPacks.ALL.firstOrNull { it.navChrome == activeChrome }
                ?: LayoutPacks.DEFAULT.copy(navChrome = activeChrome)
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = packForChrome) {
                    Box(Modifier.size(width = 840.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                isWide = true,
                                viewportWidthDp = 840.dp,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                            ).copy(layout = packForChrome),
                        ) {
                            observedPolicy = LocalShellCompactHeightPolicy.current
                            Box(Modifier.fillMaxSize().testTag("tabletop_all_shells_viewport"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (chrome in NavChrome.entries) {
            composeRule.runOnUiThread {
                observedPolicy = null
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            for (railTag in railTags) {
                val railNodes = composeRule.onAllNodesWithTag(railTag, useUnmergedTree = true).fetchSemanticsNodes()
                assertTrue(
                    "Wide TABLETOP (840dp) for $chrome must suppress '$railTag'",
                    railNodes.isEmpty(),
                )
            }
            observedPolicy?.let { policy ->
                assertFalse(
                    "Wide TABLETOP (840dp) for $chrome must keep LocalShellCompactHeightPolicy.useStartRail=false",
                    policy.useStartRail,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun compactHeightNarrowBookPosture673dp_suppressesRailPreservesHingeSplitAndShellConsistency() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val viewportWidth = 673.dp
        val viewportHeight = 420.dp
        val hingeCenterDp = 336.5.dp
        var activeChrome by mutableStateOf(NavChrome.LCARS_SPLIT_FRAME)
        var observedPolicy: ShellCompactHeightPolicy? = null
        var observedLeadingPaneSpanDp: Dp? = null

        composeRule.setContent {
            val densityScale = LocalDensity.current.density
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = (332f * densityScale).toInt(),
                    top = 0,
                    right = (341f * densityScale).toInt(),
                    bottom = (viewportHeight.value * densityScale).toInt(),
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            val isWide = shouldUseWideNavChrome(availWidthDp = viewportWidth.value, posture = bookPosture)
            val packForChrome = LayoutPacks.ALL.firstOrNull { it.navChrome == activeChrome }
                ?: LayoutPacks.DEFAULT.copy(navChrome = activeChrome)
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = packForChrome) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                isWide = isWide,
                                isCompactHeight = true,
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.WORLD,
                                onSelect = {},
                            ).copy(layout = packForChrome),
                        ) {
                            observedPolicy = LocalShellCompactHeightPolicy.current
                            var containerOrigin by remember { mutableStateOf(Offset.Zero) }
                            var containerWidthPx by remember { mutableFloatStateOf(0f) }
                            var containerHeightPx by remember { mutableFloatStateOf(0f) }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { coords ->
                                        containerOrigin = coords.positionInWindow()
                                        containerWidthPx = coords.size.width.toFloat()
                                        containerHeightPx = coords.size.height.toFloat()
                                    },
                            ) {
                                FoldableTwoPaneScaffold(
                                    splitMode = SplitCockpitMode.BOOK,
                                    posture = bookPosture,
                                    containerOriginInWindow = containerOrigin,
                                    containerWidthPx = containerWidthPx,
                                    containerHeightPx = containerHeightPx,
                                    showSecondary = true,
                                    primaryContent = { paneModifier ->
                                        observedLeadingPaneSpanDp = LocalFoldableLeadingPaneSpanDp.current
                                        Box(paneModifier.testTag("narrow_book_primary_pane"))
                                    },
                                    secondaryContent = { paneModifier ->
                                        Box(paneModifier.testTag("narrow_book_secondary_pane"))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // LCARS: suppresses start rail, keeps compact bottom bar, and aligns FoldableTwoPaneScaffold to physical hinge.
        assertTrue(
            "673dp compact-height BOOK LCARS must omit shell_lcars_rail",
            composeRule.onAllNodesWithTag("shell_lcars_rail", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("shell_lcars_bar").assertExists()
        assertEquals(
            ShellCompactHeightPolicy(
                isCompactHeight = true,
                useStartRail = false,
                hideBottomBar = false,
                collapseHeaderToSingleLine = true,
                mergeHeaderIntoRail = false,
            ),
            observedPolicy,
        )
        val lcarsLeadingSpan = observedLeadingPaneSpanDp
        assertNotNull("673dp compact-height BOOK LCARS must align to physical hinge (not 50/50 fallback)", lcarsLeadingSpan)
        assertTrue(
            "673dp compact-height BOOK leading pane ($lcarsLeadingSpan) must be >= ${BOOK_MIN_PANE_WIDTH_DP}.dp",
            lcarsLeadingSpan!! >= BOOK_MIN_PANE_WIDTH_DP.dp,
        )
        val lcarsHingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val lcarsHingeCenterDp = (lcarsHingeBounds.left + lcarsHingeBounds.right) * 0.5f
        assertTrue(
            "LCARS hinge spacer center ($lcarsHingeCenterDp) must align to physical hinge center ($hingeCenterDp)",
            abs((lcarsHingeCenterDp - hingeCenterDp).value) <= 2f,
        )

        // Metro Pivot: suppresses start rail and mounts compact bottom appbar without mixed chrome.
        composeRule.runOnUiThread {
            observedPolicy = null
            observedLeadingPaneSpanDp = null
            activeChrome = NavChrome.TOP_PIVOT
        }
        composeRule.waitForIdle()

        assertTrue(
            "673dp compact-height BOOK Metro Pivot must omit shell_metro_rail",
            composeRule.onAllNodesWithTag("shell_metro_rail", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("shell_metro_appbar").assertExists()
        observedPolicy?.let { policy ->
            assertFalse("673dp compact-height BOOK Metro Pivot must keep useStartRail=false", policy.useStartRail)
            assertFalse("673dp compact-height BOOK Metro Pivot must keep hideBottomBar=false", policy.hideBottomBar)
            assertFalse("673dp compact-height BOOK Metro Pivot must keep mergeHeaderIntoRail=false", policy.mergeHeaderIntoRail)
        }
        val metroLeadingSpan = observedLeadingPaneSpanDp
        assertNotNull("673dp compact-height BOOK Metro Pivot must align to physical hinge (not 50/50 fallback)", metroLeadingSpan)
        assertTrue(
            "673dp compact-height BOOK Metro Pivot leading pane ($metroLeadingSpan) must be >= ${BOOK_MIN_PANE_WIDTH_DP}.dp",
            metroLeadingSpan!! >= BOOK_MIN_PANE_WIDTH_DP.dp,
        )

        // All 21 NavChrome shells suppress start rails consistently on 673dp compact-height BOOK viewports.
        val railTags = listOf(
            "shell_polished_rail",
            "shell_terminal_rail",
            "shell_lcars_rail",
            "shell_metro_rail",
            "shell_rule_rail_rail",
            "shell_press_rail",
            "shell_orbital_rail",
            "shell_compact_rail",
            "shell_cyberpunk_rail",
        )
        for (chrome in NavChrome.entries) {
            composeRule.runOnUiThread {
                observedPolicy = null
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            for (railTag in railTags) {
                val railNodes = composeRule.onAllNodesWithTag(railTag, useUnmergedTree = true).fetchSemanticsNodes()
                assertTrue(
                    "673dp compact-height BOOK for $chrome must suppress '$railTag'",
                    railNodes.isEmpty(),
                )
            }
            observedPolicy?.let { policy ->
                assertFalse(
                    "673dp compact-height BOOK for $chrome must keep LocalShellCompactHeightPolicy.useStartRail=false",
                    policy.useStartRail,
                )
                assertFalse(
                    "673dp compact-height BOOK for $chrome must keep LocalShellCompactHeightPolicy.hideBottomBar=false",
                    policy.hideBottomBar,
                )
                assertFalse(
                    "673dp compact-height BOOK for $chrome must keep LocalShellCompactHeightPolicy.mergeHeaderIntoRail=false",
                    policy.mergeHeaderIntoRail,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideFlatViewportWithIme_shrinksLcarsRailActivatesOverflowAndAvoidsDoubleContentPadding() {
        runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selected by mutableStateOf(NavDestination.WORLD)
        lateinit var hostView: View
        var densityScale = 1f

        composeRule.setContent {
            hostView = LocalView.current
            densityScale = LocalDensity.current.density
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

        val navBottomDp = 24.dp
        val navBottomPx = (navBottomDp.value * densityScale).toInt()
        composeRule.runOnUiThread {
            dispatchWindowInsets(hostView, navBottomPx = navBottomPx, imeBottomPx = 0)
        }
        composeRule.waitForIdle()

        val railBeforeIme = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
        val viewportBeforeIme = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()

        val imeHeightDp = 340.dp
        val imeBottomPx = (imeHeightDp.value * densityScale).toInt()
        composeRule.runOnUiThread {
            dispatchWindowInsets(hostView, navBottomPx = navBottomPx, imeBottomPx = imeBottomPx)
        }
        composeRule.waitForIdle()

        val railWithIme = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
        val viewportWithIme = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
        val expectedEffectiveImeDelta = imeHeightDp - navBottomDp
        val actualRailDelta = railBeforeIme.height - railWithIme.height

        assertTrue(
            "LCARS rail height must shrink by effective IME delta (~$expectedEffectiveImeDelta), got delta=$actualRailDelta (before=${railBeforeIme.height}, after=${railWithIme.height})",
            abs((actualRailDelta - expectedEffectiveImeDelta).value) <= 6f,
        )
        assertTrue(
            "LCARS rail bottom (${railWithIme.bottom}) must stay above IME top (${768.dp - imeHeightDp})",
            railWithIme.bottom <= 768.dp - imeHeightDp + 2.dp,
        )
        assertTrue(
            "Content viewport bottom (${viewportWithIme.bottom}) must align with rail bottom (${railWithIme.bottom}) without double IME padding",
            abs((viewportWithIme.bottom - railWithIme.bottom).value) <= 6f,
        )
        val actualViewportDelta = viewportBeforeIme.height - viewportWithIme.height
        assertTrue(
            "Content viewport height must shrink once by ~$expectedEffectiveImeDelta (no double IME padding), got delta=$actualViewportDelta",
            abs((actualViewportDelta - expectedEffectiveImeDelta).value) <= 6f,
        )

        // ScrollableShellRail must activate bottom overflow control when IME shrinks the rail.
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()

        // Scrolling via the bottom overflow control brings 12-SYS (last rail item) within rail bounds and clickable.
        var clicks = 0
        while (
            clicks < 12 &&
            composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()
        ) {
            val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
            composeRule.waitForIdle()
            clicks++
        }
        assertTrue("Expected at least one bottom overflow scroll step", clicks > 0)

        val lastDest = NavDestination.ALL_ITEMS.last()
        val lastTabBounds = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Last LCARS rail tab (${lastDest.testTagKey}, bottom=${lastTabBounds.bottom}) must be scrolled into visible rail bounds (${railWithIme.bottom})",
            lastTabBounds.top >= railWithIme.top - 1.dp && lastTabBounds.bottom <= railWithIme.bottom + 2.dp,
        )
        val _ = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals("Tapping scrolled 12-SYS tab must select ${lastDest.name}", lastDest, selected)
    }

    @Test
    fun resolveLcarsWorldChromePolicy_coversAllFormFactorsBoundariesAndKeypadMode() {
        // 360x800 phone: projected area 86.28% >= 85%, keeps top header + bottom bar in World and non-World.
        val phone360 = resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = false, windowWidthDp = 360.dp)
        assertEquals(
            LcarsWorldChromePolicy(mergeHeaderIntoRail = false, collapseTopBarIntoBottomBar = false),
            resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = phone360,
                lcarsViewportWidth = 360.dp,
                lcarsViewportHeight = 800.dp,
            ),
        )

        // Mid-height phones (360x560, 360x640, 412x640): projected area 80.88%-83.25% < 85%,
        // collapse top bar into bottom bar in World, keep top bar when IME hides bottom bar, restore on non-World.
        for ((width, height) in listOf(360.dp to 560.dp, 360.dp to 640.dp, 412.dp to 640.dp)) {
            val midPhone = resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = false, windowWidthDp = width)
            val worldPolicy = resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = midPhone,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
            )
            assertFalse("$width x $height World must not merge into rail", worldPolicy.mergeHeaderIntoRail)
            assertTrue("$width x $height World must collapse top bar into bottom bar", worldPolicy.collapseTopBarIntoBottomBar)
            assertTrue("$width x $height World must omit top bar", worldPolicy.omitTopBar)
            val imePolicy = resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = midPhone,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
                bottomBarAvailable = false,
            )
            assertFalse("$width x $height World with IME must keep top bar", imePolicy.omitTopBar)
            val chatPolicy = resolveLcarsWorldChromePolicy(
                isWorldMode = false,
                compactPolicy = midPhone,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
            )
            assertFalse("$width x $height non-World must restore top bar", chatPolicy.omitTopBar)
        }

        // 320x533 compact-height phone: collapses top bar into bottom bar in World, restores in non-World.
        val phone320 = resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = true, windowWidthDp = 320.dp)
        val phone320World = resolveLcarsWorldChromePolicy(
            isWorldMode = true,
            compactPolicy = phone320,
            lcarsViewportWidth = 320.dp,
            lcarsViewportHeight = 533.dp,
        )
        assertFalse(phone320World.mergeHeaderIntoRail)
        assertTrue(phone320World.collapseTopBarIntoBottomBar)
        assertTrue(phone320World.omitTopBar)
        // The IME hides the bottom bar. Keep the compact top header available for global actions.
        val phone320WithIme = resolveLcarsWorldChromePolicy(
            isWorldMode = true,
            compactPolicy = phone320,
            lcarsViewportWidth = 320.dp,
            lcarsViewportHeight = 533.dp,
            bottomBarAvailable = false,
        )
        assertFalse(phone320WithIme.collapseTopBarIntoBottomBar)
        assertFalse(phone320WithIme.omitTopBar)
        assertFalse(
            resolveLcarsWorldChromePolicy(
                isWorldMode = false,
                compactPolicy = phone320,
                lcarsViewportWidth = 320.dp,
                lcarsViewportHeight = 533.dp,
            ).omitTopBar,
        )

        // 640x360 compact landscape: merges header into start rail in both World and non-World.
        val land640 = resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = true, windowWidthDp = 640.dp)
        assertTrue(
            resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = land640,
                lcarsViewportWidth = 640.dp,
                lcarsViewportHeight = 360.dp,
            ).mergeHeaderIntoRail,
        )
        assertTrue(
            resolveLcarsWorldChromePolicy(
                isWorldMode = false,
                compactPolicy = land640,
                lcarsViewportWidth = 640.dp,
                lcarsViewportHeight = 360.dp,
            ).mergeHeaderIntoRail,
        )

        // Tabletop foldables (673x600, 800x600, 840x673): posture suppresses start rail so vertical
        // chrome never crosses the hinge; projected area 82.51%-84.44% < 85% collapses top bar into bottom bar.
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 290, right = 840, bottom = 310),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        for ((width, height) in listOf(673.dp to 600.dp, 800.dp to 600.dp, 840.dp to 673.dp)) {
            val tabletopCompact = resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = width,
                posture = tabletopPosture,
            )
            assertFalse("Tabletop $width x $height must suppress start rail", tabletopCompact.useStartRail)
            val worldPolicy = resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = tabletopCompact,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
            )
            assertFalse("Tabletop $width x $height must not merge into rail", worldPolicy.mergeHeaderIntoRail)
            assertTrue("Tabletop $width x $height World must collapse into bottom bar", worldPolicy.collapseTopBarIntoBottomBar)
            assertFalse(
                "Tabletop $width x $height World with IME must keep top bar",
                resolveLcarsWorldChromePolicy(
                    isWorldMode = true,
                    compactPolicy = tabletopCompact,
                    lcarsViewportWidth = width,
                    lcarsViewportHeight = height,
                    bottomBarAvailable = false,
                ).omitTopBar,
            )
            assertFalse(
                "Tabletop $width x $height non-World must restore top bar",
                resolveLcarsWorldChromePolicy(
                    isWorldMode = false,
                    compactPolicy = tabletopCompact,
                    lcarsViewportWidth = width,
                    lcarsViewportHeight = height,
                ).omitTopBar,
            )
        }

        // Narrower and short wide tablets: projected area < 85% merges header into rail in World, restores on non-World.
        for ((width, height) in listOf(720.dp to 1024.dp, 840.dp to 720.dp, 960.dp to 600.dp, 1024.dp to 600.dp)) {
            val wideTablet = resolveShellCompactHeightPolicy(isWide = true, isCompactHeight = false, windowWidthDp = width)
            val worldPolicy = resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = wideTablet,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
            )
            assertTrue("$width x $height World mode must merge header into rail", worldPolicy.mergeHeaderIntoRail)
            assertFalse("$width x $height World mode must not collapse into bottom bar", worldPolicy.collapseTopBarIntoBottomBar)
            assertFalse(
                "$width x $height non-World mode must restore top header",
                resolveLcarsWorldChromePolicy(
                    isWorldMode = false,
                    compactPolicy = wideTablet,
                    lcarsViewportWidth = width,
                    lcarsViewportHeight = height,
                ).omitTopBar,
            )
        }

        // 1024x768 tablet at 1.0x (76dp rail -> 85.82% >= 85%) preserves top LcarsElbowHeader,
        // while 1.5x Large Type (114dp rail -> 82.35% < 85%) merges header into rail.
        val tablet1024 = resolveShellCompactHeightPolicy(isWide = true, isCompactHeight = false, windowWidthDp = 1024.dp)
        assertFalse(
            "1024x768 at 1.0x World mode must keep LcarsElbowHeader",
            resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = tablet1024,
                lcarsViewportWidth = 1024.dp,
                lcarsViewportHeight = 768.dp,
                railWidth = 76.dp,
            ).omitTopBar,
        )
        val tablet1024LargeType = resolveLcarsWorldChromePolicy(
            isWorldMode = true,
            compactPolicy = tablet1024,
            lcarsViewportWidth = 1024.dp,
            lcarsViewportHeight = 768.dp,
            railWidth = computeAdaptiveRailWidth(baseWidth = 76.dp, fontScale = 1.5f, windowWidthDp = 1024.dp),
        )
        assertTrue("1024x768 at 1.5x World mode must merge header into rail", tablet1024LargeType.mergeHeaderIntoRail)
        assertFalse(
            "1024x768 at 1.5x non-World mode must restore top header",
            resolveLcarsWorldChromePolicy(
                isWorldMode = false,
                compactPolicy = tablet1024,
                lcarsViewportWidth = 1024.dp,
                lcarsViewportHeight = 768.dp,
                railWidth = computeAdaptiveRailWidth(baseWidth = 76.dp, fontScale = 1.5f, windowWidthDp = 1024.dp),
            ).omitTopBar,
        )

        // Exact area-budget boundary transition: with 84dp horizontal chrome and 50dp top bar on 1000dp width,
        // projected fraction = (916 * (h - 50)) / (1000 * h) >= 0.85 iff h >= 45800 / 66 = 693.94dp.
        val boundaryTablet = resolveShellCompactHeightPolicy(isWide = true, isCompactHeight = false, windowWidthDp = 1000.dp)
        assertTrue(
            "1000x693dp (84.99%) must merge header into rail",
            resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = boundaryTablet,
                lcarsViewportWidth = 1000.dp,
                lcarsViewportHeight = 693.dp,
            ).mergeHeaderIntoRail,
        )
        assertFalse(
            "1000x694dp (85.00%) must keep top header",
            resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = boundaryTablet,
                lcarsViewportWidth = 1000.dp,
                lcarsViewportHeight = 694.dp,
            ).omitTopBar,
        )

        // Non-positive container height safely falls back to compactPolicy.isCompactHeight without NaN/crash.
        assertFalse(
            resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = phone360,
                lcarsViewportWidth = 360.dp,
                lcarsViewportHeight = 0.dp,
            ).omitTopBar,
        )

        // Keypad mode at 320x533 never switches to a start rail.
        val keypad320 = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 320.dp,
            keypadActive = true,
        )
        assertFalse(keypad320.useStartRail)
        assertFalse(
            resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = keypad320,
                lcarsViewportWidth = 320.dp,
                lcarsViewportHeight = 533.dp,
            ).mergeHeaderIntoRail,
        )
    }

    @Test
    fun resolveLcarsWorldMaxRailWidth_andFontScaledBarHeights_enforceBudgetAcrossScales() {
        // World rail budget ceiling keeps spineWidth + railGap(4dp) + frameHorizontalPadding*2(4dp) <= 15% width.
        assertEquals(76.dp, resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 560.dp))
        assertEquals(88.dp, resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 640.dp))
        assertEquals(100.dp, resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 720.dp))
        assertEquals(112.dp, resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 800.dp))
        assertEquals(136.dp, resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 960.dp))
        assertEquals(145.dp, resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 1024.dp))
        assertEquals(SHELL_ADAPTIVE_RAIL_MAX_WIDTH, resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 1280.dp))
        // Never shrinks below 48.dp even on narrow viewports.
        assertEquals(48.dp, resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 320.dp))

        // On 640dp landscape, World rail stays 76dp at 1.0x and caps at 88dp across 1.3x..2.0x,
        // while non-World keeps the default 148dp adaptive ceiling.
        val maxWorld640 = resolveLcarsWorldMaxRailWidth(lcarsViewportWidth = 640.dp)
        assertEquals(76.dp, computeAdaptiveRailWidth(baseWidth = 76.dp, fontScale = 1.0f, windowWidthDp = 640.dp, maxWidth = maxWorld640))
        assertEquals(88.dp, computeAdaptiveRailWidth(baseWidth = 76.dp, fontScale = 1.3f, windowWidthDp = 640.dp, maxWidth = maxWorld640))
        assertEquals(88.dp, computeAdaptiveRailWidth(baseWidth = 76.dp, fontScale = 1.5f, windowWidthDp = 640.dp, maxWidth = maxWorld640))
        assertEquals(88.dp, computeAdaptiveRailWidth(baseWidth = 76.dp, fontScale = 2.0f, windowWidthDp = 640.dp, maxWidth = maxWorld640))
        assertEquals(148.dp, computeAdaptiveRailWidth(baseWidth = 76.dp, fontScale = 2.0f, windowWidthDp = 640.dp))

        // Bar height estimates preserve 1.0x/1.3x base geometry tokens and include the 3dp active indicator at >= 1.5x.
        assertEquals(50.dp, resolveLcarsWorldTopBarHeight(toolbarHeight = 48.dp, panelGap = 4.dp, isCompactHeight = false, effectiveFontScale = 1.0f))
        assertEquals(48.dp, resolveLcarsWorldTopBarHeight(toolbarHeight = 48.dp, panelGap = 4.dp, isCompactHeight = true, effectiveFontScale = 1.0f))
        assertEquals(52.dp, resolveLcarsWorldBottomBarHeight(dockBarHeight = 48.dp, effectiveFontScale = 1.0f))
        assertEquals(52.dp, resolveLcarsWorldBottomBarHeight(dockBarHeight = 48.dp, effectiveFontScale = 1.3f))
        assertEquals(53.dp, resolveLcarsWorldBottomBarHeight(dockBarHeight = 48.dp, effectiveFontScale = 1.5f))
        val topBar175x = resolveLcarsWorldTopBarHeight(toolbarHeight = 48.dp, panelGap = 4.dp, isCompactHeight = false, effectiveFontScale = 1.75f)
        val bottomBar175x = resolveLcarsWorldBottomBarHeight(dockBarHeight = 48.dp, effectiveFontScale = 1.75f)
        assertEquals(53.dp, topBar175x)
        assertEquals(57.dp, bottomBar175x)
        val topBar2x = resolveLcarsWorldTopBarHeight(toolbarHeight = 48.dp, panelGap = 4.dp, isCompactHeight = false, effectiveFontScale = 2.0f)
        val bottomBar2x = resolveLcarsWorldBottomBarHeight(dockBarHeight = 48.dp, effectiveFontScale = 2.0f)
        assertEquals(58.dp, topBar2x)
        assertEquals(61.dp, bottomBar2x)
        assertEquals(
            58.dp,
            resolveLcarsWorldBottomBarHeight(
                dockBarHeight = 48.dp,
                effectiveFontScale = 2.0f,
                activeIndicatorHeight = (-4).dp,
            ),
        )

        // Density-scaled token parameters scale world top/bottom bar heights and clamp invalid values safely.
        val compactTokens = LookResolver.lcarsTokensFor(LayoutPacks.LCARS.copy(densityProfile = DensityProfile.COMPACT))
        val comfortableTokens = LookResolver.lcarsTokensFor(LayoutPacks.LCARS.copy(densityProfile = DensityProfile.COMFORTABLE))
        val compactTop2x = resolveLcarsWorldTopBarHeight(
            toolbarHeight = 48.dp,
            panelGap = 4.dp,
            isCompactHeight = false,
            effectiveFontScale = 2.0f,
            topBarVerticalPadding = compactTokens.worldTopBarVerticalPadding,
        )
        val comfortableTop2x = resolveLcarsWorldTopBarHeight(
            toolbarHeight = 48.dp,
            panelGap = 4.dp,
            isCompactHeight = false,
            effectiveFontScale = 2.0f,
            topBarVerticalPadding = comfortableTokens.worldTopBarVerticalPadding,
        )
        assertTrue("COMPACT top bar ($compactTop2x) < STANDARD ($topBar2x)", compactTop2x < topBar2x)
        assertTrue("STANDARD top bar ($topBar2x) < COMFORTABLE ($comfortableTop2x)", topBar2x < comfortableTop2x)
        assertEquals(
            50.dp,
            resolveLcarsWorldTopBarHeight(
                toolbarHeight = 48.dp,
                panelGap = 4.dp,
                isCompactHeight = false,
                effectiveFontScale = 2.0f,
                topBarVerticalPadding = (-10).dp,
            ),
        )
        assertEquals(
            50.dp,
            resolveLcarsWorldTopBarHeight(
                toolbarHeight = 48.dp,
                panelGap = 4.dp,
                isCompactHeight = false,
                effectiveFontScale = 2.0f,
                topBarVerticalPadding = Float.NaN.dp,
            ),
        )

        val compactBottom2x = resolveLcarsWorldBottomBarHeight(
            dockBarHeight = 48.dp,
            effectiveFontScale = 2.0f,
            tabIconSize = compactTokens.compactNavTabIconSize,
        )
        val comfortableBottom2x = resolveLcarsWorldBottomBarHeight(
            dockBarHeight = 48.dp,
            effectiveFontScale = 2.0f,
            tabIconSize = comfortableTokens.compactNavTabIconSize,
        )
        assertTrue("COMPACT bottom bar ($compactBottom2x) < STANDARD ($bottomBar2x)", compactBottom2x < bottomBar2x)
        assertTrue("STANDARD bottom bar ($bottomBar2x) < COMFORTABLE ($comfortableBottom2x)", bottomBar2x < comfortableBottom2x)
        assertEquals(
            52.dp,
            resolveLcarsWorldBottomBarHeight(
                dockBarHeight = 48.dp,
                effectiveFontScale = 2.0f,
                tabIconSize = (-8).dp,
            ),
        )
        assertEquals(
            52.dp,
            resolveLcarsWorldBottomBarHeight(
                dockBarHeight = 48.dp,
                effectiveFontScale = 2.0f,
                tabIconSize = Float.NaN.dp,
            ),
        )

        // Boundary 360x762 at 1.75x collapses top bar into bottom bar in World mode and keeps top bar when IME hides bottom bar.
        val phone360Policy = resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = false, windowWidthDp = 360.dp)
        val world360x762At175x = resolveLcarsWorldChromePolicy(
            isWorldMode = true,
            compactPolicy = phone360Policy,
            lcarsViewportWidth = 360.dp,
            lcarsViewportHeight = 762.dp,
            topBarHeight = topBar175x,
            bottomBarHeight = bottomBar175x,
        )
        assertTrue("360x762 at 1.75x collapses top bar into bottom bar", world360x762At175x.collapseTopBarIntoBottomBar)
        val ime360x762At175x = resolveLcarsWorldChromePolicy(
            isWorldMode = true,
            compactPolicy = phone360Policy,
            lcarsViewportWidth = 360.dp,
            lcarsViewportHeight = 762.dp,
            topBarHeight = topBar175x,
            bottomBarHeight = bottomBar175x,
            bottomBarAvailable = false,
        )
        assertFalse("360x762 at 1.75x with IME keeps top bar", ime360x762At175x.omitTopBar)

        // Portrait phones (360x780, 412x732, and 2.0x boundary heights 360x826, 412x819) collapse top bar into bottom bar at 2.0x in World mode,
        // keep top bar when IME hides bottom bar, and restore top bar on non-World tabs.
        for ((width, height) in listOf(360.dp to 780.dp, 412.dp to 732.dp, 360.dp to 826.dp, 412.dp to 819.dp)) {
            val phonePolicy = resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = false, windowWidthDp = width)
            val world1x = resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = phonePolicy,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
                topBarHeight = resolveLcarsWorldTopBarHeight(48.dp, 4.dp, false, effectiveFontScale = 1.0f),
                bottomBarHeight = resolveLcarsWorldBottomBarHeight(48.dp, effectiveFontScale = 1.0f),
            )
            assertFalse("$width x $height at 1.0x keeps top bar", world1x.omitTopBar)
            val world2x = resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = phonePolicy,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
                topBarHeight = topBar2x,
                bottomBarHeight = bottomBar2x,
            )
            assertTrue("$width x $height at 2.0x collapses top bar into bottom bar", world2x.collapseTopBarIntoBottomBar)
            val ime2x = resolveLcarsWorldChromePolicy(
                isWorldMode = true,
                compactPolicy = phonePolicy,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
                topBarHeight = topBar2x,
                bottomBarHeight = bottomBar2x,
                bottomBarAvailable = false,
            )
            assertFalse("$width x $height at 2.0x with IME keeps top bar", ime2x.omitTopBar)
            val nonWorld2x = resolveLcarsWorldChromePolicy(
                isWorldMode = false,
                compactPolicy = phonePolicy,
                lcarsViewportWidth = width,
                lcarsViewportHeight = height,
                topBarHeight = topBar2x,
                bottomBarHeight = bottomBar2x,
            )
            assertFalse("$width x $height at 2.0x non-World restores top bar", nonWorld2x.omitTopBar)
        }
    }

    @Test
    fun resolveLcarsWorldBadgeReservedWidth_scalesWithFontAndIntegratesWithBalanceFolding() {
        val base1x = resolveLcarsWorldBadgeReservedWidth(
            badgeHorizontalPadding = 8.dp,
            panelGap = 4.dp,
            effectiveFontScale = 1.0f,
        )
        assertEquals(16.dp + LcarsChromeTokens.Default.worldBadgeBaseTextWidth + 4.dp, base1x)

        val largeType13x = resolveLcarsWorldBadgeReservedWidth(
            badgeHorizontalPadding = 8.dp,
            panelGap = 4.dp,
            effectiveFontScale = 1.3f,
        )
        assertEquals(98.dp, largeType13x)
        assertTrue("1.3x reserved badge width ($largeType13x) must exceed 1.0x ($base1x)", largeType13x > base1x)

        // Reserved badge width plateaus at LCARS_ELBOW_LABEL_MAX_FONT_SCALE (1.35f) rather than growing to 2.0f.
        val cap135x = resolveLcarsWorldBadgeReservedWidth(
            badgeHorizontalPadding = 8.dp,
            panelGap = 4.dp,
            effectiveFontScale = LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
        )
        val scale15x = resolveLcarsWorldBadgeReservedWidth(
            badgeHorizontalPadding = 8.dp,
            panelGap = 4.dp,
            effectiveFontScale = 1.5f,
        )
        val scale20x = resolveLcarsWorldBadgeReservedWidth(
            badgeHorizontalPadding = 8.dp,
            panelGap = 4.dp,
            effectiveFontScale = 2.0f,
        )
        assertEquals(101.dp, cap135x)
        assertEquals("1.5x reserved badge width must plateau at 1.35x cap", cap135x, scale15x)
        assertEquals("2.0x reserved badge width must plateau at 1.35x cap", cap135x, scale20x)

        // Larger measured label width takes precedence over the font-scaled floor.
        val measuredWide = resolveLcarsWorldBadgeReservedWidth(
            badgeHorizontalPadding = 8.dp,
            panelGap = 4.dp,
            effectiveFontScale = 1.0f,
            measuredLabelWidth = 74.dp,
        )
        assertEquals(94.dp, measuredWide)

        // Negative or non-finite inputs clamp safely.
        val sanitized = resolveLcarsWorldBadgeReservedWidth(
            badgeHorizontalPadding = (-4).dp,
            panelGap = (-2).dp,
            effectiveFontScale = Float.NaN,
            measuredLabelWidth = (-10).dp,
        )
        assertEquals(LcarsChromeTokens.Default.worldBadgeBaseTextWidth, sanitized)

        // Compact 360dp folds balance at both 1.0x and 1.3x when badge width is reserved.
        assertTrue(
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 360,
                fontScale = 1.0f,
                reservedLeadingWidthDp = base1x.value,
            ),
        )
        assertTrue(
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 360,
                fontScale = 1.3f,
                largeTypeEnabled = true,
                reservedLeadingWidthDp = largeType13x.value,
            ),
        )

        // Wider compact phones (e.g. 450dp) keep balance inline at 1.0x and fold at 1.3x.
        assertFalse(
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 450,
                fontScale = 1.0f,
                reservedLeadingWidthDp = base1x.value,
            ),
        )
        assertTrue(
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 450,
                fontScale = 1.3f,
                largeTypeEnabled = true,
                reservedLeadingWidthDp = largeType13x.value,
            ),
        )

        // Ultra-compact (< 360dp) still folds with 0.dp reserved width (badge omitted).
        assertTrue(
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 320,
                fontScale = 1.0f,
                reservedLeadingWidthDp = 0f,
            ),
        )
    }

    @Test
    fun compactWorldHeader360x800dp_atDefaultAndLargeType_foldsBalanceAndPreservesTitleWidthAndTouchTargets() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var fontScaleOverride by mutableFloatStateOf(1.0f)
        var largeTypeOverride by mutableStateOf(false)
        var balanceClicks = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScaleOverride),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = lcarsLayout,
                    largeTypeEnabled = largeTypeOverride,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                                onSelect = {},
                                viewportWidthDp = 360.dp,
                            ).copy(
                                onOpenBalance = { balanceClicks++ },
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }

        for ((scale, largeType) in listOf(1.0f to false, 1.3f to true)) {
            composeRule.runOnUiThread {
                fontScaleOverride = scale
                largeTypeOverride = largeType
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()

            assertTrue(
                "Compact World LCARS title slot width (${titleSlotBounds.width}) must stay >= 120.dp at 360x800dp (${scale}x)",
                titleSlotBounds.width >= 120.dp,
            )
            assertTrue(
                "Compact World LCARS title slot right (${titleSlotBounds.right}) must not overlap mute button (${muteBounds.left}) at ${scale}x",
                titleSlotBounds.right <= muteBounds.left + 1.dp,
            )
            assertTrue("Mute button width (${muteBounds.width}) >= 48.dp at ${scale}x", muteBounds.width >= 47.5.dp)
            assertTrue("Mute button height (${muteBounds.height}) >= 48.dp at ${scale}x", muteBounds.height >= 47.5.dp)
            assertTrue("Overflow button width (${moreBounds.width}) >= 48.dp at ${scale}x", moreBounds.width >= 47.5.dp)
            assertTrue("Overflow button height (${moreBounds.height}) >= 48.dp at ${scale}x", moreBounds.height >= 47.5.dp)

            val clicksBefore = balanceClicks
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Tapping folded account_hub_balance_button in compact World LCARS at ${scale}x must invoke onOpenBalance",
                clicksBefore + 1,
                balanceClicks,
            )
        }
    }

    @Test
    fun compactNonWorldElbowHeader420And480dp_foldsBalanceAtNarrowAndScaledWidthsWithoutOverlap() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var viewportWidthOverride by mutableStateOf(420.dp)
        var fontScaleOverride by mutableFloatStateOf(1.0f)
        var largeTypeOverride by mutableStateOf(false)
        var balanceClicks = 0

        RuntimeEnvironment.setQualifiers("w480dp-h800dp-port")
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScaleOverride),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = lcarsLayout,
                    largeTypeEnabled = largeTypeOverride,
                ) {
                    Box(Modifier.size(width = viewportWidthOverride, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = false,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                                viewportWidthDp = viewportWidthOverride,
                            ).copy(
                                onOpenBalance = { balanceClicks++ },
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }

        // 420dp non-world elbow header reserves ~90dp (76dp spine + 10dp inner radius + 4dp gap),
        // leaving ~330dp (< 360dp) so balance folds into overflow at both 1.0x and 1.3x Large Type.
        for ((scale, largeType) in listOf(1.0f to false, 1.3f to true)) {
            composeRule.runOnUiThread {
                viewportWidthOverride = 420.dp
                fontScaleOverride = scale
                largeTypeOverride = largeType
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_lcars_elbow_header").assertExists()
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()

            assertTrue(
                "Compact non-world LCARS title slot width (${titleSlotBounds.width}) must stay >= 120.dp at 420dp (${scale}x)",
                titleSlotBounds.width >= 120.dp,
            )
            assertTrue(
                "Compact non-world LCARS title slot right (${titleSlotBounds.right}) must not overlap mute button (${muteBounds.left}) at 420dp (${scale}x)",
                titleSlotBounds.right <= muteBounds.left + 1.dp,
            )
            assertTrue("Mute button width (${muteBounds.width}) >= 48.dp at 420dp (${scale}x)", muteBounds.width >= 47.5.dp)
            assertTrue("Mute button height (${muteBounds.height}) >= 48.dp at 420dp (${scale}x)", muteBounds.height >= 47.5.dp)
            assertTrue("Overflow button width (${moreBounds.width}) >= 48.dp at 420dp (${scale}x)", moreBounds.width >= 47.5.dp)
            assertTrue("Overflow button height (${moreBounds.height}) >= 48.dp at 420dp (${scale}x)", moreBounds.height >= 47.5.dp)

            val clicksBefore = balanceClicks
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Tapping folded account_hub_balance_button in 420dp non-world LCARS at ${scale}x must invoke onOpenBalance",
                clicksBefore + 1,
                balanceClicks,
            )
        }

        // 480dp non-world elbow header leaves ~390dp (>= 360dp): keeps balance pill inline at 1.0x,
        // and folds balance into overflow at 1.3x + Large Type.
        composeRule.runOnUiThread {
            viewportWidthOverride = 480.dp
            fontScaleOverride = 1.0f
            largeTypeOverride = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_lcars_elbow_header").assertExists()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        val title480Bounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
        val hub480Bounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
        val mute480Bounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
        assertTrue(
            "480dp non-world LCARS title right (${title480Bounds.right}) must not overlap sound button (${mute480Bounds.left})",
            title480Bounds.right <= mute480Bounds.left + 1.dp,
        )
        assertTrue(
            "480dp non-world LCARS sound button right (${mute480Bounds.right}) must not overlap Account Hub button (${hub480Bounds.left})",
            mute480Bounds.right <= hub480Bounds.left + 1.dp,
        )
        val inlineClicksBefore = balanceClicks
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Tapping Account Hub balance entry in 480dp non-world LCARS at 1.0x must invoke onOpenBalance",
            inlineClicksBefore + 1,
            balanceClicks,
        )

        composeRule.runOnUiThread {
            viewportWidthOverride = 480.dp
            fontScaleOverride = 1.3f
            largeTypeOverride = true
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        val scaledTitle480Bounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
        val scaledMute480Bounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
        assertTrue(
            "480dp non-world LCARS title right (${scaledTitle480Bounds.right}) must not overlap mute button (${scaledMute480Bounds.left}) at 1.3x Large Type",
            scaledTitle480Bounds.right <= scaledMute480Bounds.left + 1.dp,
        )
        val foldedClicksBefore = balanceClicks
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
        val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Tapping folded account_hub_balance_button in 480dp non-world LCARS at 1.3x Large Type must invoke onOpenBalance",
            foldedClicksBefore + 1,
            balanceClicks,
        )
    }

    @Test
    fun wideLcarsLowerSpineTerminator_adaptsOrHidesWithoutVerticalClippingAtHighFontScales() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var fontScaleOverride by mutableFloatStateOf(1.0f)
        var largeTypeOverride by mutableStateOf(false)
        var activeDensity = 1f

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            activeDensity = baseDensity.density
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScaleOverride),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = lcarsLayout,
                    largeTypeEnabled = largeTypeOverride,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = true,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                                viewportWidthDp = 1024.dp,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }

        for ((scale, largeType) in listOf(
            1.0f to false,
            1.5f to false,
            2.0f to false,
            2.0f to true,
        )) {
            composeRule.runOnUiThread {
                fontScaleOverride = scale
                largeTypeOverride = largeType
            }
            composeRule.waitForIdle()

            val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
            val terminatorNodes = composeRule
                .onAllNodesWithTag("shell_lcars_lower_spine_terminator", useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (scale == 1.0f && !largeType) {
                assertEquals(
                    "Expected shell_lcars_lower_spine_terminator to be rendered at 1.0x on 1024x768dp tablet",
                    1,
                    terminatorNodes.size,
                )
            }
            if (terminatorNodes.isNotEmpty()) {
                val terminatorNode = terminatorNodes.first()
                val terminatorBounds = composeRule
                    .onNodeWithTag("shell_lcars_lower_spine_terminator", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Terminator height (${terminatorBounds.height}) must be positive at ${scale}x (largeType=$largeType)",
                    terminatorBounds.height > 0.dp,
                )
                assertTrue(
                    "Terminator top (${terminatorBounds.top}) must stay inside rail top (${railBounds.top}) at ${scale}x (largeType=$largeType)",
                    terminatorBounds.top >= railBounds.top - 1.dp,
                )
                assertTrue(
                    "Terminator bottom (${terminatorBounds.bottom}) must stay inside rail bottom (${railBounds.bottom}) at ${scale}x (largeType=$largeType)",
                    terminatorBounds.bottom <= railBounds.bottom + 1.dp,
                )
                val terminatorLayout = requireNotNull(terminatorNode.config.getOrNull(LcarsDecorativeTextLayoutKey)) {
                    "47-OK terminator must expose non-spoken LcarsDecorativeTextLayoutKey"
                }
                assertFalse(
                    "47-OK terminator text must not overflow vertically at ${scale}x (largeType=$largeType)",
                    terminatorLayout.didOverflowHeight,
                )
                val requiredTextHeightDp = (terminatorLayout.size.height / activeDensity).dp
                assertTrue(
                    "47-OK terminator bounds height (${terminatorBounds.height}) must fit rendered text height ($requiredTextHeightDp) at ${scale}x (largeType=$largeType)",
                    terminatorBounds.height >= requiredTextHeightDp - 1.dp,
                )
            }
        }
    }

    @Test
    fun resolveLcarsElbowReservedLeadingWidth_handlesVisibilityAndClampsNegatives() {
        assertEquals(
            "Hidden leading elbow must reserve 0.dp",
            0.dp,
            resolveLcarsElbowReservedLeadingWidth(
                showLeadingElbow = false,
                effectiveSpineWidth = 78.dp,
                effectiveOverhang = 18.dp,
                gap = 4.dp,
            ),
        )
        assertEquals(
            "Visible leading elbow must sum effectiveSpineWidth + effectiveOverhang + gap",
            89.dp,
            resolveLcarsElbowReservedLeadingWidth(
                showLeadingElbow = true,
                effectiveSpineWidth = 76.dp,
                effectiveOverhang = 9.dp,
                gap = 4.dp,
            ),
        )
        assertEquals(
            "Wide world elbow with 0.dp overhang must sum effectiveSpineWidth + gap",
            80.dp,
            resolveLcarsElbowReservedLeadingWidth(
                showLeadingElbow = true,
                effectiveSpineWidth = 76.dp,
                effectiveOverhang = 0.dp,
                gap = 4.dp,
            ),
        )
        assertEquals(
            "Negative inputs must clamp to 0.dp",
            18.dp,
            resolveLcarsElbowReservedLeadingWidth(
                showLeadingElbow = true,
                effectiveSpineWidth = (-10).dp,
                effectiveOverhang = 18.dp,
                gap = (-4).dp,
            ),
        )
        assertEquals(
            "All negative inputs must clamp to 0.dp",
            0.dp,
            resolveLcarsElbowReservedLeadingWidth(
                showLeadingElbow = true,
                effectiveSpineWidth = (-10).dp,
                effectiveOverhang = (-9).dp,
                gap = (-4).dp,
            ),
        )

        // On a 448dp phone at 1.0x, static 81.4dp stays inline (366.6 >= 360), while expanded 89dp folds (359 < 360).
        val staticCompactWidth = resolveLcarsElbowReservedLeadingWidth(
            showLeadingElbow = true,
            effectiveSpineWidth = 68.4.dp,
            effectiveOverhang = 9.0.dp,
            gap = 4.dp,
        )
        assertFalse(
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 448,
                fontScale = 1.0f,
                reservedLeadingWidthDp = staticCompactWidth.value,
            ),
        )
        val expandedCompactWidth = resolveLcarsElbowReservedLeadingWidth(
            showLeadingElbow = true,
            effectiveSpineWidth = 76.dp,
            effectiveOverhang = 9.0.dp,
            gap = 4.dp,
        )
        assertTrue(
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 448,
                fontScale = 1.0f,
                reservedLeadingWidthDp = expandedCompactWidth.value,
            ),
        )
    }

    @Test
    fun lcarsElbowHeader_reportsExactResolvedLeadingWidthToHeaderContentAcrossModes() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var wideNonWorldSlotWidth = 0.dp
        var wideWorldSlotWidth = 0.dp
        var hiddenElbowSlotWidth = (-1).dp
        var expectedOverhang = 0.dp
        var expectedWideInnerRadius = 0.dp
        var expectedPanelGap = 0.dp
        var expectedWideSpine = 0.dp

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                val lcars = LocalLinkpointLook.current.lcars
                val packGeometry = LpLayoutModel.geometryFor(LocalLinkpointLayout.current.key)
                expectedOverhang = lcars.elbowOverhang
                expectedWideInnerRadius = lcars.elbowInnerRadius
                expectedPanelGap = packGeometry.panelGapDp.dp
                expectedWideSpine = lcars.compactSpineWidth
                androidx.compose.foundation.layout.Column(modifier = Modifier.width(640.dp)) {
                    LcarsElbowHeader(
                        spineWidth = expectedWideSpine,
                        barHeight = lcars.sweepBarHeight,
                        outerRadius = lcars.elbowOuterRadius,
                        innerRadius = lcars.elbowInnerRadius,
                        gap = expectedPanelGap,
                        elbowOverhang = lcars.elbowOverhang,
                        showSweepBar = true,
                        showLeadingElbow = true,
                        elbowLabel = "LCARS-47",
                        modifier = Modifier.testTag("wide_non_world_elbow"),
                    ) { reservedLeadingWidth ->
                        wideNonWorldSlotWidth = reservedLeadingWidth
                        Box(Modifier.size(width = 40.dp, height = 24.dp).testTag("wide_non_world_content"))
                    }
                    LcarsElbowHeader(
                        spineWidth = expectedWideSpine,
                        barHeight = lcars.worldSweepBarHeight,
                        outerRadius = lcars.worldElbowOuterRadius,
                        innerRadius = lcars.worldElbowInnerRadius,
                        gap = expectedPanelGap,
                        elbowOverhang = 0.dp,
                        showSweepBar = false,
                        showLeadingElbow = true,
                        elbowLabel = "LCARS-47",
                        modifier = Modifier.testTag("wide_world_elbow"),
                    ) { reservedLeadingWidth ->
                        wideWorldSlotWidth = reservedLeadingWidth
                        Box(Modifier.size(width = 40.dp, height = 24.dp).testTag("wide_world_content"))
                    }
                    LcarsElbowHeader(
                        spineWidth = expectedWideSpine,
                        barHeight = lcars.compactSweepBarHeight,
                        outerRadius = lcars.compactElbowOuterRadius,
                        innerRadius = lcars.compactElbowInnerRadius,
                        gap = expectedPanelGap,
                        elbowOverhang = lcars.compactElbowInnerRadius,
                        showSweepBar = true,
                        showLeadingElbow = false,
                        elbowLabel = "LCARS-47",
                        modifier = Modifier.testTag("hidden_elbow"),
                    ) { reservedLeadingWidth ->
                        hiddenElbowSlotWidth = reservedLeadingWidth
                        Box(Modifier.size(width = 40.dp, height = 24.dp).testTag("hidden_elbow_content"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val wideNonWorldBounds = composeRule.onNodeWithTag("wide_non_world_elbow").getUnclippedBoundsInRoot()
        val wideNonWorldContentBounds = composeRule.onNodeWithTag("wide_non_world_content").getUnclippedBoundsInRoot()
        val wideNonWorldRenderedLeading = wideNonWorldContentBounds.left - wideNonWorldBounds.left
        assertEquals(
            "Wide non-world slot width ($wideNonWorldSlotWidth) must match rendered leading width ($wideNonWorldRenderedLeading)",
            wideNonWorldRenderedLeading.value,
            wideNonWorldSlotWidth.value,
            1.0f,
        )
        assertTrue(
            "Wide non-world slot width ($wideNonWorldSlotWidth) must include elbowOverhang ($expectedOverhang) rather than elbowInnerRadius ($expectedWideInnerRadius)",
            wideNonWorldSlotWidth >= expectedWideSpine + expectedOverhang + expectedPanelGap - 0.1.dp,
        )

        val wideWorldBounds = composeRule.onNodeWithTag("wide_world_elbow").getUnclippedBoundsInRoot()
        val wideWorldContentBounds = composeRule.onNodeWithTag("wide_world_content").getUnclippedBoundsInRoot()
        val wideWorldRenderedLeading = wideWorldContentBounds.left - wideWorldBounds.left
        assertEquals(
            "Wide world slot width ($wideWorldSlotWidth) must match rendered leading width ($wideWorldRenderedLeading)",
            wideWorldRenderedLeading.value,
            wideWorldSlotWidth.value,
            1.0f,
        )
        assertEquals(
            "Wide non-world and wide world leading widths must differ by exactly elbowOverhang ($expectedOverhang)",
            expectedOverhang.value,
            (wideNonWorldSlotWidth - wideWorldSlotWidth).value,
            0.1f,
        )

        assertEquals(
            "Hidden leading elbow must report 0.dp to headerContent",
            0.dp,
            hiddenElbowSlotWidth,
        )
    }

    private fun verifyCompactNonWorldLcarsHeader(
        widthDp: Int,
        destinations: List<NavDestination>,
        requireFoldAtDefaultScale: Boolean,
        requireFoldAtLargeType: Boolean,
    ) {
        RuntimeEnvironment.setQualifiers("w${widthDp}dp-h800dp-port")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var fontScaleOverride by mutableFloatStateOf(1.0f)
        var largeTypeOverride by mutableStateOf(false)
        var selectedDestination by mutableStateOf(destinations.first())
        var balanceClicks = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScaleOverride),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = lcarsLayout,
                    largeTypeEnabled = largeTypeOverride,
                ) {
                    Box(Modifier.size(width = widthDp.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = false,
                                selected = selectedDestination,
                                onSelect = { selectedDestination = it },
                                viewportWidthDp = widthDp.dp,
                            ).copy(
                                onOpenBalance = { balanceClicks++ },
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }

        for (destination in destinations) {
            for ((scale, largeType) in listOf(1.0f to false, 1.3f to true)) {
                composeRule.runOnUiThread {
                    selectedDestination = destination
                    fontScaleOverride = scale
                    largeTypeOverride = largeType
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("shell_lcars_elbow_header").assertExists()
                val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
                val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
                val moreBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()

                val requireFold = if (largeType) requireFoldAtLargeType else requireFoldAtDefaultScale
                val balancePillNodes = composeRule.onAllNodesWithTag("topbar_balance_pill").fetchSemanticsNodes()
                if (requireFold) {
                    assertTrue(
                        "Compact non-world LCARS $destination at ${widthDp}dp (${scale}x) must fold topbar_balance_pill into overflow",
                        balancePillNodes.isEmpty(),
                    )
                }

                if (balancePillNodes.isEmpty()) {
                    val clicksBefore = balanceClicks
                    val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
                    composeRule.waitForIdle()
                    val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
                    val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
                    composeRule.waitForIdle()
                    assertEquals(
                        "Tapping folded account_hub_balance_button for $destination at ${widthDp}dp (${scale}x) must invoke onOpenBalance",
                        clicksBefore + 1,
                        balanceClicks,
                    )
                } else {
                    val balanceBounds = composeRule.onNodeWithTag("topbar_balance_pill").getUnclippedBoundsInRoot()
                    assertTrue(
                        "Compact non-world LCARS $destination title slot right (${titleSlotBounds.right}) must not overlap inline balance pill (${balanceBounds.left}) at ${widthDp}dp (${scale}x)",
                        titleSlotBounds.right <= balanceBounds.left + 1.dp,
                    )
                }

                assertTrue(
                    "Compact non-world LCARS $destination title slot width (${titleSlotBounds.width}) must stay >= 120.dp at ${widthDp}dp (${scale}x)",
                    titleSlotBounds.width >= 120.dp,
                )
                assertTrue(
                    "Compact non-world LCARS $destination title slot right (${titleSlotBounds.right}) must not overlap mute button (${muteBounds.left}) at ${widthDp}dp (${scale}x)",
                    titleSlotBounds.right <= muteBounds.left + 1.dp,
                )
                assertTrue("Mute button width (${muteBounds.width}) >= 48.dp at ${widthDp}dp (${scale}x)", muteBounds.width >= 47.5.dp)
                assertTrue("Mute button height (${muteBounds.height}) >= 48.dp at ${widthDp}dp (${scale}x)", muteBounds.height >= 47.5.dp)
                assertTrue("Overflow button width (${moreBounds.width}) >= 48.dp at ${widthDp}dp (${scale}x)", moreBounds.width >= 47.5.dp)
                assertTrue("Overflow button height (${moreBounds.height}) >= 48.dp at ${widthDp}dp (${scale}x)", moreBounds.height >= 47.5.dp)
            }
        }
    }

    @Test
    fun compactNonWorldLcarsHeader420dp_atDefaultAndLargeType_foldsBalanceAndPreservesTitleWidthAndTouchTargets() {
        verifyCompactNonWorldLcarsHeader(
            widthDp = 420,
            destinations = listOf(NavDestination.CHAT),
            requireFoldAtDefaultScale = true,
            requireFoldAtLargeType = true,
        )
    }

    @Test
    fun compactNonWorldLcarsHeader448dp_atDefaultAndLargeType_preservesTitleWidthAndTouchTargetsAcrossDestinations() {
        verifyCompactNonWorldLcarsHeader(
            widthDp = 448,
            destinations = listOf(NavDestination.CHAT, NavDestination.FRIENDS, NavDestination.INVENTORY, NavDestination.MORE),
            requireFoldAtDefaultScale = false,
            requireFoldAtLargeType = true,
        )
    }

    @Test
    fun compactNonWorldLcarsHeader480dp_atDefaultAndLargeType_preservesTitleWidthAndTouchTargets() {
        verifyCompactNonWorldLcarsHeader(
            widthDp = 480,
            destinations = listOf(NavDestination.CHAT),
            requireFoldAtDefaultScale = false,
            requireFoldAtLargeType = false,
        )
    }

    @Test
    fun wideLcarsHeader_nonWorldAndWorld_rendersElbowAndPreservesActions() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land-xhdpi")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = lcarsLayout,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            selected = selectedDestination,
                            onSelect = { selectedDestination = it },
                            viewportWidthDp = 1024.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                    }
                }
            }
        }

        for (destination in listOf(NavDestination.CHAT, NavDestination.WORLD)) {
            composeRule.runOnUiThread { selectedDestination = destination }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_lcars_elbow_header").assertExists()
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            val balanceBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
            assertTrue(
                "Wide $destination LCARS title slot (${titleSlotBounds.width}) must stay >= 120.dp",
                titleSlotBounds.width >= 120.dp,
            )
            assertTrue(
                "Wide $destination LCARS title slot right (${titleSlotBounds.right}) must not overlap Account Hub button (${balanceBounds.left})",
                titleSlotBounds.right <= balanceBounds.left + 1.dp,
            )
        }
    }

    @Test
    fun resolveLcarsEffectiveNavBarWidth_subtractsCollapsedOverflowTriggerAndEndPadding() {
        assertEquals(
            327.dp,
            resolveLcarsEffectiveNavBarWidth(
                viewportWidth = 380.dp,
                collapseTopBarIntoBottomBar = true,
                barHorizontalPadding = 5.dp,
            ),
        )
        assertEquals(
            347.dp,
            resolveLcarsEffectiveNavBarWidth(
                viewportWidth = 400.dp,
                collapseTopBarIntoBottomBar = true,
                barHorizontalPadding = 5.dp,
            ),
        )
        assertEquals(
            359.dp,
            resolveLcarsEffectiveNavBarWidth(
                viewportWidth = 412.dp,
                collapseTopBarIntoBottomBar = true,
                barHorizontalPadding = 5.dp,
            ),
        )
        assertEquals(
            400.dp,
            resolveLcarsEffectiveNavBarWidth(
                viewportWidth = 400.dp,
                collapseTopBarIntoBottomBar = false,
                barHorizontalPadding = 5.dp,
            ),
        )
    }

    private fun assertTabLabelUnclipped(label: String, context: String) {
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
            "'$label' must not ellipsize in $context (size=${layout.size}, lineRight=${layout.getLineRight(0)})",
            layout.isLineEllipsized(0),
        )
        assertFalse(
            "'$label' must not overflow height in $context (size=${layout.size}, height=${layout.multiParagraph.height})",
            layout.didOverflowHeight,
        )
        assertTrue(
            "'$label' painted lineRight (${layout.getLineRight(0)}) must fit within width (${layout.size.width}) in $context",
            layout.getLineRight(0) <= layout.size.width + 0.5f,
        )
    }

    @Test
    fun collapsedLcarsBottomBar_at400dp_scrollsWithUnclippedFullLabelsThrough130xFontScale() {
        RuntimeEnvironment.setQualifiers("w400dp-h533dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val fontScaleState = androidx.compose.runtime.mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides androidx.compose.ui.unit.Density(
                    density = baseDensity.density,
                    fontScale = fontScaleState.floatValue,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                    Box(Modifier.size(width = 400.dp, height = 533.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                                onSelect = {},
                                isCompactHeight = true,
                                viewportWidthDp = 400.dp,
                            ).copy(host = host),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.15f, 1.30f)) {
            composeRule.runOnUiThread { fontScaleState.floatValue = scale }
            composeRule.waitForIdle()
            val _ = composeRule.onNode(
                hasScrollAction() and hasAnyAncestor(hasTestTag("shell_lcars_bar")),
            ).assertExists()
            for (dest in NavDestination.COMPACT_ITEMS) {
                val fullLabel = app.getString(dest.labelRes).uppercase()
                assertTabLabelUnclipped(fullLabel, "400dp collapsed LCARS World @ ${scale}x")
            }
        }
    }

    @Test
    fun collapsedLcarsBottomBar_at440dpDefaultFont_alignsShortLabelAndTalkBackSemantics() {
        RuntimeEnvironment.setQualifiers("w440dp-h533dp-port")
        RuntimeEnvironment.setFontScale(1.0f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                Box(Modifier.size(width = 440.dp, height = 533.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = false,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                            isCompactHeight = true,
                            viewportWidthDp = 440.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
        assertEquals(
            "440dp collapsed LCARS bar (effective 387dp < 400dp) must render short INV label at 1.0x",
            listOf(app.getString(NavDestination.INVENTORY.compactShortLabelRes).uppercase()),
            inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertEquals(
            "440dp collapsed LCARS bar must preserve full Inventory TalkBack description when showing INV",
            listOf(app.getString(NavDestination.INVENTORY.labelRes)),
            inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertTabLabelUnclipped(
            app.getString(NavDestination.INVENTORY.compactShortLabelRes).uppercase(),
            "440dp collapsed LCARS World @ 1.0x",
        )
    }

    private fun verifyBookPostureLcarsTopHeaderClamped(
        viewportWidthInt: Int,
        viewportHeightInt: Int,
        hingeWidthDp: Float = 16f,
        startCutoutDp: Float = 24f,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-port")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val hingeLeftDp = viewportWidthInt * 0.5f - hingeWidthDp * 0.5f
        val hingeRightDp = viewportWidthInt * 0.5f + hingeWidthDp * 0.5f
        var selected by mutableStateOf(NavDestination.WORLD)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        lateinit var hostView: View

        fun assertInsideLeadingPane(
            label: String,
            bounds: DpRect,
            dir: LayoutDirection,
            expectedStartInsetDp: Float = 0f,
            toleranceDp: Float = 1.5f,
        ) {
            if (dir == LayoutDirection.Ltr) {
                assertTrue(
                    "$label ($bounds) must respect LTR start inset >= $expectedStartInsetDp and stay clear of hinge ($hingeLeftDp)",
                    bounds.left.value >= expectedStartInsetDp - toleranceDp &&
                        bounds.right.value <= hingeLeftDp + toleranceDp,
                )
            } else {
                val maxRight = viewportWidthInt.toFloat() - expectedStartInsetDp
                assertTrue(
                    "$label ($bounds) must stay clear of hinge ($hingeRightDp) and respect RTL start inset <= $maxRight",
                    bounds.left.value >= hingeRightDp - toleranceDp &&
                        bounds.right.value <= maxRight + toleranceDp,
                )
            }
        }

        try {
            composeRule.setContent {
                hostView = LocalView.current
                val density = LocalDensity.current.density
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = (hingeLeftDp * density).toInt(),
                        top = 0,
                        right = (hingeRightDp * density).toInt(),
                        bottom = (viewportHeightInt * density).toInt(),
                    ),
                )
                val isWide = shouldUseWideNavChrome(
                    availWidthDp = viewportWidthInt.toFloat(),
                    posture = bookPosture,
                )
                assertFalse("${viewportWidthInt}dp BOOK posture must keep compact nav mode", isWide)
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalLayoutDirection provides layoutDirection,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = isWide,
                                selected = selected,
                                onSelect = { selected = it },
                                viewportWidthDp = viewportWidthInt.dp,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }

            val density = composeRule.density.density
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                for (cutoutDp in listOf(0f, startCutoutDp)) {
                    composeRule.runOnUiThread {
                        layoutDirection = dir
                        val cutoutPx = (cutoutDp * density).toInt()
                        val cutoutInsets = if (dir == LayoutDirection.Ltr) {
                            Insets.of(cutoutPx, 0, 0, 0)
                        } else {
                            Insets.of(0, 0, cutoutPx, 0)
                        }
                        val insets = WindowInsetsCompat.Builder()
                            .setInsets(WindowInsetsCompat.Type.displayCutout(), cutoutInsets)
                            .build()
                        val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
                    }

                    for (dest in listOf(NavDestination.WORLD, NavDestination.CHAT)) {
                        composeRule.runOnUiThread { selected = dest }
                        composeRule.waitForIdle()

                        val headerTag = if (dest == NavDestination.WORLD) {
                            "shell_lcars_world_header"
                        } else {
                            "shell_lcars_elbow_header"
                        }
                        val labelPrefix = "${viewportWidthInt}x$viewportHeightInt BOOK $dir cutout=${cutoutDp}dp $dest"
                        composeRule.onNodeWithTag("shell_lcars_rail").assertDoesNotExist()
                        val headerBounds = composeRule.onNodeWithTag(headerTag, useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        assertInsideLeadingPane(
                            label = "$labelPrefix $headerTag",
                            bounds = headerBounds,
                            dir = dir,
                            expectedStartInsetDp = cutoutDp,
                        )
                        val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot", useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        assertInsideLeadingPane(
                            label = "$labelPrefix shell_header_title_slot",
                            bounds = titleBounds,
                            dir = dir,
                            expectedStartInsetDp = cutoutDp,
                        )
                        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
                        val overflowBounds = composeRule.onNodeWithTag("topbar_account_hub_button", useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        assertInsideLeadingPane(
                            label = "$labelPrefix topbar_account_hub_button",
                            bounds = overflowBounds,
                            dir = dir,
                            expectedStartInsetDp = cutoutDp,
                        )
                    }

                    runBlocking { host.errorRecoveryManager.setOnlineStatus(false) }
                    composeRule.waitForIdle()
                    val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    assertInsideLeadingPane(
                        label = "${viewportWidthInt}x$viewportHeightInt BOOK $dir cutout=${cutoutDp}dp error_recovery_banner",
                        bounds = bannerBounds,
                        dir = dir,
                        expectedStartInsetDp = cutoutDp,
                    )
                    runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
                    composeRule.waitForIdle()
                }
            }
        } finally {
            runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        }
    }

    @Test
    fun bookPosture673x841_clampsLcarsTopHeaderToLeadingPane_worldAndNonWorld_ltrAndRtl_withStartCutout() {
        verifyBookPostureLcarsTopHeaderClamped(
            viewportWidthInt = 673,
            viewportHeightInt = 841,
        )
    }

    @Test
    fun bookPosture720x800_clampsLcarsTopHeaderToLeadingPane_worldAndNonWorld_ltrAndRtl_withStartCutout() {
        verifyBookPostureLcarsTopHeaderClamped(
            viewportWidthInt = 720,
            viewportHeightInt = 800,
        )
    }

    private fun exactCircularCapInsetDp(
        cornerRadiusDp: Float,
        containerHeightDp: Float,
        verticalOffsetFromEdgeDp: Float,
    ): Float {
        if (cornerRadiusDp <= 0f || containerHeightDp <= 0f) return 0f
        val r = minOf(cornerRadiusDp, containerHeightDp / 2f)
        val v = verticalOffsetFromEdgeDp.coerceIn(0f, r)
        val span = sqrt((v * (2f * r - v)).toDouble()).toFloat()
        return (r - span).coerceAtLeast(0f)
    }

    @Test
    fun lcarsRailIconsLabelsAndSubViews_clearTrailingSemicircularClipCurve() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val lcarsLayout = LayoutPacks.LCARS

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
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

        for (dest in listOf(NavDestination.CHAT, NavDestination.WORLD, NavDestination.FRIENDS)) {
            val pillNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val pillBounds = pillNode.getUnclippedBoundsInRoot()
            assertTrue("Rail pill ${dest.testTagKey} width must be >= 48.dp", pillBounds.width >= 48.dp)
            assertTrue("Rail pill ${dest.testTagKey} height must be >= 48.dp", pillBounds.height >= 48.dp)

            val iconBounds = composeRule
                .onNodeWithTag("lcars_rail_icon_${dest.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val iconVerticalClearance = minOf(
                (iconBounds.top - pillBounds.top).value,
                (pillBounds.bottom - iconBounds.bottom).value,
            )
            val iconRequiredInset = exactCircularCapInsetDp(
                cornerRadiusDp = 999f,
                containerHeightDp = pillBounds.height.value,
                verticalOffsetFromEdgeDp = iconVerticalClearance,
            )
            val iconActualTrailingInset = (pillBounds.right - iconBounds.right).value
            assertTrue(
                "Rail icon ${dest.testTagKey} trailing inset ($iconActualTrailingInset dp) must clear semicircular arc ($iconRequiredInset dp)",
                iconActualTrailingInset + 0.5f >= iconRequiredInset,
            )

            val labelNode = composeRule.onNode(
                hasAnyAncestor(hasTestTag("nav_tab_${dest.testTagKey}")) and
                    androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
                useUnmergedTree = true,
            )
            val labelBounds = labelNode.getUnclippedBoundsInRoot()
            val labelVerticalClearance = minOf(
                (labelBounds.top - pillBounds.top).value,
                (pillBounds.bottom - labelBounds.bottom).value,
            )
            val labelRequiredInset = exactCircularCapInsetDp(
                cornerRadiusDp = 999f,
                containerHeightDp = pillBounds.height.value,
                verticalOffsetFromEdgeDp = labelVerticalClearance,
            )
            val labelActualTrailingInset = (pillBounds.right - labelBounds.right).value
            assertTrue(
                "Rail label ${dest.testTagKey} trailing inset ($labelActualTrailingInset dp) must clear semicircular arc ($labelRequiredInset dp)",
                labelActualTrailingInset + 0.5f >= labelRequiredInset,
            )
        }

        val subEntries = host.subViews.entriesFor("CHAT")
        assertTrue("Expected CHAT sub-views to be registered for LCARS rail verification", subEntries.isNotEmpty())
        for (entry in subEntries) {
            val tileTag = "lcars_subview_chat_${entry.id}"
            val tileBounds = composeRule.onNodeWithTag(tileTag).getUnclippedBoundsInRoot()
            assertTrue("Sub-view $tileTag height must be >= 48.dp", tileBounds.height >= 48.dp)
            if (entry.code.isNotBlank()) {
                val codeBounds = composeRule
                    .onNodeWithTag("${tileTag}_code", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val codeVerticalClearance = minOf(
                    (codeBounds.top - tileBounds.top).value,
                    (tileBounds.bottom - codeBounds.bottom).value,
                )
                val codeRequiredInset = exactCircularCapInsetDp(
                    cornerRadiusDp = 999f,
                    containerHeightDp = tileBounds.height.value,
                    verticalOffsetFromEdgeDp = codeVerticalClearance,
                )
                val codeActualTrailingInset = (tileBounds.right - codeBounds.right).value
                assertTrue(
                    "Sub-view code ${entry.id} trailing inset ($codeActualTrailingInset dp) must clear semicircular arc ($codeRequiredInset dp)",
                    codeActualTrailingInset + 0.5f >= codeRequiredInset,
                )
            }
        }
    }

    @Test
    fun lcarsMergedWorldRailBadge_clearsWorldBadgeArcAcross1x15x2xFontScales() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        RuntimeEnvironment.setQualifiers("w800dp-h480dp-land")
        val lcarsLayout = LayoutPacks.LCARS
        val activeFontScale = mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = activeFontScale.floatValue,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                    Box(Modifier.size(width = 800.dp, height = 480.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = true,
                                viewportWidthDp = 800.dp,
                                selected = NavDestination.WORLD,
                                onSelect = {},
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                        }
                    }
                }
            }
        }

        val density = composeRule.density
        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnUiThread { activeFontScale.floatValue = scale }
            composeRule.waitForIdle()

            val badgeNode = composeRule.onNodeWithTag("shell_lcars_rail_badge")
            val badgeBounds = badgeNode.getUnclippedBoundsInRoot()
            val semanticsNode = badgeNode.fetchSemanticsNode()
            val textLayout = semanticsNode.config.getOrNull(LcarsDecorativeTextLayoutKey)
            assertNotNull("Expected LcarsDecorativeTextLayoutKey on shell_lcars_rail_badge at ${scale}x", textLayout)
            val layout = textLayout!!
            assertFalse("Badge text must not visually overflow at ${scale}x", layout.hasVisualOverflow)

            val textWidthDp = with(density) { layout.size.width.toDp().value }
            val textHeightDp = with(density) { layout.size.height.toDp().value }
            val badgeHeightDp = badgeBounds.height.value
            val badgeWidthDp = badgeBounds.width.value
            val verticalClearanceDp = ((badgeHeightDp - textHeightDp) / 2f).coerceAtLeast(0f)
            val requiredLeadingInsetDp = exactCircularCapInsetDp(
                cornerRadiusDp = lcarsLayout.cornerMedium.value,
                containerHeightDp = badgeHeightDp,
                verticalOffsetFromEdgeDp = verticalClearanceDp,
            )
            // Text is centered inside the padded badge (start >= chordInset, end = 4.dp), so its
            // left edge is at least startPadding + (innerWidth - textWidth) / 2 >= startPadding.
            val expectedStartPad = LookResolver.resolveRoundedCapHorizontalInset(
                cornerRadius = lcarsLayout.cornerMedium,
                containerHeight = badgeBounds.height,
                verticalPadding = LcarsChromeTokens.Default.railMergedBadgeVerticalPadding,
            ).value.coerceAtLeast(4f)
            val centeredLeftDp = expectedStartPad + ((badgeWidthDp - expectedStartPad - 4f - textWidthDp) / 2f).coerceAtLeast(0f)
            assertTrue(
                "Badge text left ($centeredLeftDp dp) at ${scale}x must clear 22dp worldBadgeShape arc ($requiredLeadingInsetDp dp)",
                centeredLeftDp + 0.5f >= requiredLeadingInsetDp,
            )
            assertTrue(
                "Capped badge height ($badgeHeightDp dp) at ${scale}x must stay compact (<= 30dp)",
                badgeHeightDp <= 30f,
            )
        }
    }

    @Test
    fun lcarsCompactBottomBar_clearsSemicircularClipAndEntersScrollableModeWhenNarrow() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        val lcarsLayout = LayoutPacks.LCARS
        var viewportWidth by mutableStateOf(360.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = false,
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

        // 1. At 360dp phone width, chord-safe trailing padding exceeds single-row slot budget,
        //    so shell_lcars_bar must automatically enter scrollable mode.
        val narrowScrollNodes = composeRule.onAllNodes(
            hasScrollAction() and hasAnyAncestor(hasTestTag("shell_lcars_bar")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "Narrow 360dp LCARS bottom bar must switch to scrollable mode when chord-safe padding exceeds single-row width",
            narrowScrollNodes.isNotEmpty(),
        )

        // 2. Verify tabs on wide compact bar (540dp) fit without clipping against the semicircular end-cap.
        composeRule.runOnUiThread { viewportWidth = 540.dp }
        composeRule.waitForIdle()

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabTag = "nav_tab_${dest.testTagKey}"
            val tabBounds = composeRule.onNodeWithTag(tabTag).getUnclippedBoundsInRoot()
            assertTrue("Compact tab $tabTag width must be >= 48.dp", tabBounds.width >= 48.dp)
            assertTrue("Compact tab $tabTag height must be >= 48.dp", tabBounds.height >= 48.dp)

            val labelText = app.getString(dest.labelRes).uppercase()
            val labelBounds = composeRule.onNode(
                hasAnyAncestor(hasTestTag(tabTag)) and androidx.compose.ui.test.hasText(labelText),
                useUnmergedTree = true,
            ).getUnclippedBoundsInRoot()
            val labelVerticalClearance = minOf(
                (labelBounds.top - tabBounds.top).value,
                (tabBounds.bottom - labelBounds.bottom).value,
            )
            val requiredInset = exactCircularCapInsetDp(
                cornerRadiusDp = 999f,
                containerHeightDp = tabBounds.height.value,
                verticalOffsetFromEdgeDp = labelVerticalClearance,
            )
            val actualTrailingInset = (tabBounds.right - labelBounds.right).value
            assertTrue(
                "Compact tab ${dest.testTagKey} label trailing inset ($actualTrailingInset dp) must clear semicircular arc ($requiredInset dp)",
                actualTrailingInset + 0.5f >= requiredInset,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideAndWorldElbowSpineWidthMatchesStartRailAcrossFontScalesAndLargeType() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val activeFontScale = mutableFloatStateOf(1.0f)
        var largeTypeEnabled by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = activeFontScale.floatValue,
                ),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = lcarsLayout,
                    largeTypeEnabled = largeTypeEnabled,
                ) {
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
        }

        val configs = listOf(
            Triple(1.0f, false, "1.0x"),
            Triple(1.35f, false, "1.35x"),
            Triple(1.5f, false, "1.5x"),
            Triple(2.0f, false, "2.0x"),
            Triple(1.0f, true, "1.0x+LargeType"),
            Triple(1.5f, true, "1.5x+LargeType"),
            Triple(2.0f, true, "2.0x+LargeType"),
        )
        for (dest in listOf(NavDestination.CHAT, NavDestination.WORLD)) {
            for ((scale, largeType, label) in configs) {
                composeRule.runOnUiThread {
                    selected = dest
                    activeFontScale.floatValue = scale
                    largeTypeEnabled = largeType
                }
                composeRule.waitForIdle()

                val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
                val elbowLabelNodes = composeRule
                    .onAllNodesWithTag("shell_lcars_elbow_label", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                if (elbowLabelNodes.isNotEmpty()) {
                    val elbowLabelBounds = composeRule
                        .onNodeWithTag("shell_lcars_elbow_label", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    val elbowHorizontalPad =
                        LookResolver.lcarsTokensFor(LayoutPacks.LCARS).elbowLabelHorizontalPadding.value
                    val elbowEffectiveSpineWidthDp =
                        elbowLabelBounds.width.value + (elbowHorizontalPad * 2f)
                    val elbowSpineRightDp =
                        elbowLabelBounds.right.value + elbowHorizontalPad
                    assertEquals(
                        "[$dest $label] Elbow vertical spine width (${elbowEffectiveSpineWidthDp}dp) must match start rail width (${railBounds.width})",
                        railBounds.width.value,
                        elbowEffectiveSpineWidthDp,
                        0.5f,
                    )
                    assertEquals(
                        "[$dest $label] Elbow vertical spine right edge (${elbowSpineRightDp}dp) must align flush with start rail right edge (${railBounds.right})",
                        railBounds.right.value,
                        elbowSpineRightDp,
                        0.5f,
                    )
                } else {
                    // World mode merged header into rail to preserve 85% unobstructed viewport budget.
                    assertEquals("Top elbow may only be omitted when World mode merges header into rail", NavDestination.WORLD, dest)
                    val _ = composeRule.onNodeWithTag("shell_lcars_rail_badge").assertExists()
                }
                if (dest == NavDestination.WORLD) {
                    val viewportBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
                    val horizontalChromeFraction = 1f - (viewportBounds.width.value / 1024f)
                    assertTrue(
                        "[WORLD $label] Horizontal chrome fraction ($horizontalChromeFraction) must stay within 15% budget",
                        horizontalChromeFraction <= (1f - LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION) + 0.002f,
                    )
                }
            }
        }
    }

    @Test
    fun lcarsRailBaseHeaderHeight_plateausAt135xFontScale() {
        val header135 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
            labelSmallLineHeightSp = 16f,
        )
        val header150 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = 1.5f,
            labelSmallLineHeightSp = 16f,
        )
        val header200 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = 2.0f,
            labelSmallLineHeightSp = 16f,
        )
        assertEquals("1.5x merged rail header height must plateau at 1.35x cap", header135, header150)
        assertEquals("2.0x merged rail header height must plateau at 1.35x cap", header135, header200)

        val largeType135 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
            labelSmallLineHeightSp = 22f,
        )
        val largeType200 = resolveLcarsRailBaseHeaderHeight(
            mergeHeaderIntoRail = true,
            effectiveFontScale = 2.0f,
            labelSmallLineHeightSp = 22f,
        )
        assertEquals("Large Type 2.0x merged rail header height must plateau at 1.35x cap", largeType135, largeType200)
    }

    @Test
    fun compactWorldHeaderBadgeAt2xFontScaleStaysBoundedWithoutCrowdingActions() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val activeFontScale = mutableFloatStateOf(1.35f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = activeFontScale.floatValue,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                    Box(Modifier.size(width = 411.dp, height = 891.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = false,
                                viewportWidthDp = 411.dp,
                                selected = NavDestination.WORLD,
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

        val badgeMatcher = SemanticsMatcher.expectValue(LcarsDecorativeLabelKey, "LCARS-47")
        val badge135Bounds = composeRule.onNode(badgeMatcher, useUnmergedTree = true).getUnclippedBoundsInRoot()

        composeRule.runOnUiThread { activeFontScale.floatValue = 2.0f }
        composeRule.waitForIdle()

        val badge200Node = composeRule.onNode(badgeMatcher, useUnmergedTree = true)
        val badge200Bounds = badge200Node.getUnclippedBoundsInRoot()
        assertEquals(
            "Compact World header LCARS-47 badge width at 2.0x (${badge200Bounds.width}) must plateau at 1.35x (${badge135Bounds.width})",
            badge135Bounds.width.value,
            badge200Bounds.width.value,
            1.0f,
        )
        assertTrue(
            "Compact World header LCARS-47 badge width (${badge200Bounds.width}) must stay bounded well below 140dp at 2.0x",
            badge200Bounds.width < 120.dp,
        )
        val badgeLayout = requireNotNull(
            badge200Node.fetchSemanticsNode().config.getOrNull(LcarsDecorativeTextLayoutKey),
        ) { "Expected LcarsDecorativeTextLayoutKey on compact World header badge" }
        assertEquals("Compact World header badge must stay single-line at 2.0x", 1, badgeLayout.lineCount)
        assertFalse("Compact World header badge must not clip horizontally at 2.0x", badgeLayout.hasVisualOverflow)
        assertFalse("Compact World header badge must not overflow vertically at 2.0x", badgeLayout.didOverflowHeight)

        val soundButtonBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
        val accountHubBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Header sound action (${soundButtonBounds.left}) must remain clear of compact World badge (${badge200Bounds.right})",
            soundButtonBounds.left >= badge200Bounds.right,
        )
        assertTrue(
            "Header account action (${accountHubBounds.left}) must remain clear of compact World badge (${badge200Bounds.right})",
            accountHubBounds.left >= badge200Bounds.right,
        )
        assertTrue("Header sound action width must remain >= 48.dp", soundButtonBounds.width >= 48.dp)
        assertTrue("Header sound action height must remain >= 48.dp", soundButtonBounds.height >= 48.dp)
        assertTrue("Header account action width must remain >= 48.dp", accountHubBounds.width >= 48.dp)
        assertTrue("Header account action height must remain >= 48.dp", accountHubBounds.height >= 48.dp)
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun slimRail48To60dp_terminatorAndMergedBadgeStaySingleLineAndWithinBounds() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val activeFontScale = mutableFloatStateOf(1.0f)
        var targetSpineWidth by mutableStateOf(48.dp)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = activeFontScale.floatValue,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                    val cs = androidx.compose.material3.MaterialTheme.colorScheme
                    val slimState = makeState(
                        isWide = true,
                        viewportWidthDp = 440.dp,
                        selected = NavDestination.WORLD,
                        onSelect = {},
                        railItems = NavDestination.ALL_ITEMS.take(6),
                    )
                    val look = slimState.look
                    val lcars = look.lcars
                    val packGeometry = slimState.packGeometry
                    val compactPolicy = rememberShellCompactHeightPolicy(slimState)
                    val worldChromePolicy = LcarsWorldChromePolicy(
                        mergeHeaderIntoRail = true,
                        collapseTopBarIntoBottomBar = false,
                    )
                    val ctx = LcarsSplitFrameContext(
                        state = slimState,
                        cs = cs,
                        look = look,
                        lcars = lcars,
                        packGeometry = packGeometry,
                        panelGap = packGeometry.panelGapDp.dp,
                        dockBarHeight = packGeometry.dockBarHeightDp.dp,
                        chromeBorder = look.panelBorder,
                        chromeRuleWidth = 0.dp,
                        chromeElevation = 0.dp,
                        isWorldMode = true,
                        spineWidth = targetSpineWidth,
                        navShape = look.navIndicatorShape,
                        spacingUnit = slimState.layout.spacingUnit,
                        listSpacing = look.listSpacing,
                        lcarsColors = resolveLcarsChromeColors(cs, highContrast = look.highContrast),
                        compactPolicy = compactPolicy,
                        useWideLcarsFrame = true,
                        showCompactBottomBar = false,
                        mergeHeaderIntoRail = true,
                        omitTopBar = true,
                        frameHorizontalPadding = lcars.worldHeaderHorizontalPadding,
                        lcarsViewportWidth = 440.dp,
                        bookLeadingPaneWidthDp = null,
                        lcarsStartInsetDp = 0.dp,
                        worldChromePolicy = worldChromePolicy,
                    )
                    Box(Modifier.size(width = 120.dp, height = 1120.dp)) {
                        LcarsStartRailSpine(ctx = ctx, resolvedRailSubViews = null)
                    }
                }
            }
        }

        // Verify slim merged rails at 48dp and 60dp across 1.0x, 1.5x, and 2.0x font scales.
        for (railWidth in listOf(48.dp, 60.dp)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    targetSpineWidth = railWidth
                    activeFontScale.floatValue = scale
                }
                composeRule.waitForIdle()

                val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
                assertEquals(
                    "Expected slim rail width $railWidth (actual=${railBounds.width})",
                    railWidth.value,
                    railBounds.width.value,
                    0.5f,
                )

                val badgeNode = composeRule.onNodeWithTag("shell_lcars_rail_badge")
                val badgeBounds = badgeNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "Slim rail badge width (${badgeBounds.width}) must stay within rail width (${railBounds.width})",
                    badgeBounds.width <= railBounds.width + 0.5.dp,
                )
                val badgeLayout = requireNotNull(
                    badgeNode.fetchSemanticsNode().config.getOrNull(LcarsDecorativeTextLayoutKey),
                ) { "Expected LcarsDecorativeTextLayoutKey on slim rail badge" }
                assertEquals("Slim rail badge must stay single-line at ${scale}x", 1, badgeLayout.lineCount)
                val badgeTextHeightDp = with(composeRule.density) { badgeLayout.size.height.toDp() }
                assertTrue(
                    "Slim rail badge text height ($badgeTextHeightDp) must fit inside badge height (${badgeBounds.height}) at ${scale}x",
                    badgeTextHeightDp <= badgeBounds.height + 0.5.dp,
                )

                val terminatorNode = composeRule
                    .onNodeWithTag("shell_lcars_lower_spine_terminator", useUnmergedTree = true)
                val terminatorBounds = terminatorNode.getUnclippedBoundsInRoot()
                val terminatorLayout = requireNotNull(
                    terminatorNode.fetchSemanticsNode().config.getOrNull(LcarsDecorativeTextLayoutKey),
                ) { "Expected LcarsDecorativeTextLayoutKey on 47-OK terminator" }
                assertEquals(
                    "47-OK lower-spine terminator must stay single-line in ${railBounds.width} slim rail at ${scale}x",
                    1,
                    terminatorLayout.lineCount,
                )
                val terminatorTextHeightDp = with(composeRule.density) { terminatorLayout.size.height.toDp() }
                assertTrue(
                    "47-OK terminator text height ($terminatorTextHeightDp) must fit inside bounds (${terminatorBounds.height}) at ${scale}x",
                    terminatorTextHeightDp <= terminatorBounds.height + 0.5.dp,
                )
                val terminatorMaxHeight = LcarsChromeTokens.Default.terminatorMaxHeight
                assertTrue(
                    "47-OK terminator height (${terminatorBounds.height}) must not exceed terminatorMaxHeight ($terminatorMaxHeight)",
                    terminatorBounds.height <= terminatorMaxHeight + 0.5.dp,
                )
                assertTrue(
                    "47-OK terminator bottom (${terminatorBounds.bottom}) must stay inside rail bottom (${railBounds.bottom})",
                    terminatorBounds.bottom <= railBounds.bottom + 1.dp,
                )
            }
        }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LcarsWorldViewportMatrixRobolectricTest(
    private val spec: ViewportCase,
) {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    data class ViewportCase(
        val name: String,
        val widthDp: Dp,
        val heightDp: Dp,
        val qualifiers: String,
        val isWide: Boolean,
        val isCompactHeight: Boolean,
        val isUltraCompactWidth: Boolean,
        val expectMergeHeaderIntoRail: Boolean,
        val expectCollapseIntoBottomBar: Boolean,
        val expectTopHeaderRestoredOnChat: Boolean,
        val fontScale: Float = 1.0f,
        val expectScrollableBottomBar: Boolean = false,
        val tabletopPosture: Boolean = false,
    ) {
        val expectOmitTopBar: Boolean
            get() = expectMergeHeaderIntoRail || expectCollapseIntoBottomBar

        override fun toString(): String = name
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun viewports(): List<Array<Any>> = listOf(
            arrayOf(
                ViewportCase(
                    name = "360x800dp",
                    widthDp = 360.dp,
                    heightDp = 800.dp,
                    qualifiers = "w360dp-h800dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "640x360dp",
                    widthDp = 640.dp,
                    heightDp = 360.dp,
                    qualifiers = "w640dp-h360dp-land",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = false,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "1024x768dp",
                    widthDp = 1024.dp,
                    heightDp = 768.dp,
                    qualifiers = "w1024dp-h768dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "320x533dp",
                    widthDp = 320.dp,
                    heightDp = 533.dp,
                    qualifiers = "w320dp-h533dp-port",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = true,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "380x533dp",
                    widthDp = 380.dp,
                    heightDp = 533.dp,
                    qualifiers = "w380dp-h533dp-port",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.0f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "380x533dp-font115",
                    widthDp = 380.dp,
                    heightDp = 533.dp,
                    qualifiers = "w380dp-h533dp-port",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.15f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "380x533dp-font130",
                    widthDp = 380.dp,
                    heightDp = 533.dp,
                    qualifiers = "w380dp-h533dp-port",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.30f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "412x533dp",
                    widthDp = 412.dp,
                    heightDp = 533.dp,
                    qualifiers = "w412dp-h533dp-port",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.0f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "412x533dp-font115",
                    widthDp = 412.dp,
                    heightDp = 533.dp,
                    qualifiers = "w412dp-h533dp-port",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.15f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "412x533dp-font130",
                    widthDp = 412.dp,
                    heightDp = 533.dp,
                    qualifiers = "w412dp-h533dp-port",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.30f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "720x1024dp",
                    widthDp = 720.dp,
                    heightDp = 1024.dp,
                    qualifiers = "w720dp-h1024dp-port",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "840x720dp",
                    widthDp = 840.dp,
                    heightDp = 720.dp,
                    qualifiers = "w840dp-h720dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "720x560dp",
                    widthDp = 720.dp,
                    heightDp = 560.dp,
                    qualifiers = "w720dp-h560dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "360x560dp",
                    widthDp = 360.dp,
                    heightDp = 560.dp,
                    qualifiers = "w360dp-h560dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "360x640dp",
                    widthDp = 360.dp,
                    heightDp = 640.dp,
                    qualifiers = "w360dp-h640dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "412x640dp",
                    widthDp = 412.dp,
                    heightDp = 640.dp,
                    qualifiers = "w412dp-h640dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "673x600dp-tabletop",
                    widthDp = 673.dp,
                    heightDp = 600.dp,
                    qualifiers = "w673dp-h600dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    tabletopPosture = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "800x600dp-tabletop",
                    widthDp = 800.dp,
                    heightDp = 600.dp,
                    qualifiers = "w800dp-h600dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    tabletopPosture = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "840x673dp-tabletop",
                    widthDp = 840.dp,
                    heightDp = 673.dp,
                    qualifiers = "w840dp-h673dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    tabletopPosture = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "960x600dp",
                    widthDp = 960.dp,
                    heightDp = 600.dp,
                    qualifiers = "w960dp-h600dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "1024x600dp",
                    widthDp = 1024.dp,
                    heightDp = 600.dp,
                    qualifiers = "w1024dp-h600dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "1024x768dp-1.5x",
                    widthDp = 1024.dp,
                    heightDp = 768.dp,
                    qualifiers = "w1024dp-h768dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.5f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "640x360dp-1.3x",
                    widthDp = 640.dp,
                    heightDp = 360.dp,
                    qualifiers = "w640dp-h360dp-land",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = false,
                    fontScale = 1.3f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "640x360dp-1.5x",
                    widthDp = 640.dp,
                    heightDp = 360.dp,
                    qualifiers = "w640dp-h360dp-land",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = false,
                    fontScale = 1.5f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "640x360dp-2.0x",
                    widthDp = 640.dp,
                    heightDp = 360.dp,
                    qualifiers = "w640dp-h360dp-land",
                    isWide = false,
                    isCompactHeight = true,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = false,
                    fontScale = 2.0f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "720x1024dp-1.5x",
                    widthDp = 720.dp,
                    heightDp = 1024.dp,
                    qualifiers = "w720dp-h1024dp-port",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.5f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "720x1024dp-2.0x",
                    widthDp = 720.dp,
                    heightDp = 1024.dp,
                    qualifiers = "w720dp-h1024dp-port",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "800x1280dp-1.5x",
                    widthDp = 800.dp,
                    heightDp = 1280.dp,
                    qualifiers = "w800dp-h1280dp-port",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.5f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "800x1280dp-2.0x",
                    widthDp = 800.dp,
                    heightDp = 1280.dp,
                    qualifiers = "w800dp-h1280dp-port",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "960x600dp-1.5x",
                    widthDp = 960.dp,
                    heightDp = 600.dp,
                    qualifiers = "w960dp-h600dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.5f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "960x600dp-2.0x",
                    widthDp = 960.dp,
                    heightDp = 600.dp,
                    qualifiers = "w960dp-h600dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "1024x768dp-2.0x",
                    widthDp = 1024.dp,
                    heightDp = 768.dp,
                    qualifiers = "w1024dp-h768dp-land",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = true,
                    expectCollapseIntoBottomBar = false,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "360x780dp-2.0x",
                    widthDp = 360.dp,
                    heightDp = 780.dp,
                    qualifiers = "w360dp-h780dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "412x732dp-2.0x",
                    widthDp = 412.dp,
                    heightDp = 732.dp,
                    qualifiers = "w412dp-h732dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "360x762dp-1.75x",
                    widthDp = 360.dp,
                    heightDp = 762.dp,
                    qualifiers = "w360dp-h762dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 1.75f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "360x826dp-2.0x",
                    widthDp = 360.dp,
                    heightDp = 826.dp,
                    qualifiers = "w360dp-h826dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "412x819dp-2.0x",
                    widthDp = 412.dp,
                    heightDp = 819.dp,
                    qualifiers = "w412dp-h819dp-port",
                    isWide = false,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                    expectScrollableBottomBar = true,
                ),
            ),
            arrayOf(
                ViewportCase(
                    name = "720x799dp-tabletop-2.0x",
                    widthDp = 720.dp,
                    heightDp = 799.dp,
                    qualifiers = "w720dp-h799dp-port",
                    isWide = true,
                    isCompactHeight = false,
                    isUltraCompactWidth = false,
                    expectMergeHeaderIntoRail = false,
                    expectCollapseIntoBottomBar = true,
                    expectTopHeaderRestoredOnChat = true,
                    fontScale = 2.0f,
                    tabletopPosture = true,
                ),
            ),
        )
    }

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldViewportMatrix_meetsBudgetTouchTargetsActionsBannerAndHeaderRestoration() {
        RuntimeEnvironment.setQualifiers(spec.qualifiers)
        RuntimeEnvironment.setFontScale(spec.fontScale)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.networkMonitor.setOnlineStatus(true)
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var selected by mutableStateOf(NavDestination.WORLD)

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                val posture = if (spec.tabletopPosture) {
                    val hingeMidPx = ((spec.heightDp.value * 0.5f) * baseDensity.density).toInt()
                    val hingeHalfPx = (10f * baseDensity.density).toInt()
                    WindowPostureState(
                        kind = DevicePostureKind.TABLETOP,
                        hingeBoundsPx = HingeBoundsPx(
                            left = 0,
                            top = (hingeMidPx - hingeHalfPx).coerceAtLeast(0),
                            right = (spec.widthDp.value * baseDensity.density).toInt(),
                            bottom = hingeMidPx + hingeHalfPx,
                        ),
                        isSeparating = true,
                        occlusionType = FoldingFeature.OcclusionType.FULL,
                        foldState = FoldingFeature.State.HALF_OPENED,
                    )
                } else {
                    WindowPostureState.FLAT
                }
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalDensity provides Density(density = baseDensity.density, fontScale = spec.fontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                        Box(Modifier.size(width = spec.widthDp, height = spec.heightDp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.LCARS_SPLIT_FRAME,
                                state = ShellChromeState(
                                    title = "Welcome Island",
                                    subtitle = "Welcome Island · 128,128",
                                    balance = "L$1,250",
                                    isWide = spec.isWide,
                                    isCompactHeight = spec.isCompactHeight,
                                    isUltraCompactWidth = spec.isUltraCompactWidth,
                                    viewportWidthDp = spec.widthDp,
                                    snack = SnackbarHostState(),
                                    host = host,
                                    onOpenBalance = {},
                                    onOpenMyProfile = {},
                                    onOpenAppearance = {},
                                    onLogout = {},
                                    selectedDestination = selected,
                                    onSelectDestination = { selected = it },
                                    layout = LocalLinkpointLayout.current,
                                    look = LocalLinkpointLook.current,
                                    packGeometry = LpLayoutModel.geometryFor("lcars"),
                                ),
                            ) {
                                Box(Modifier.fillMaxSize().testTag("lcars_test_viewport"))
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // 1. Unobstructed World viewport >= 85.0%
            val worldBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
            val unobstructedFraction =
                (worldBounds.width.value * worldBounds.height.value) / (spec.widthDp.value * spec.heightDp.value)
            assertTrue(
                "[${spec.name}] Unobstructed World viewport ($unobstructedFraction) must meet >= ${LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION} " +
                    "(world=${worldBounds.width}x${worldBounds.height}, top=${worldBounds.top}, bottom=${worldBounds.bottom})",
                unobstructedFraction >= LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION,
            )

            // 2. Chrome placement, >= 48.dp touch targets, and global header actions
            if (spec.expectMergeHeaderIntoRail) {
                composeRule.onNodeWithTag("shell_lcars_elbow_header").assertDoesNotExist()
                composeRule.onNodeWithTag("shell_lcars_bar").assertDoesNotExist()
                assertTrue(
                    "[${spec.name}] Top chrome (${worldBounds.top}) must be omitted when header merges into rail",
                    worldBounds.top <= 0.5.dp,
                )
                val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
                val worldMaxRailWidth = resolveLcarsWorldMaxRailWidth(
                    lcarsViewportWidth = spec.widthDp,
                    railGap = 4.dp,
                    frameHorizontalPadding = 2.dp,
                )
                val expectedRailWidth = computeAdaptiveRailWidth(
                    baseWidth = 76.dp,
                    fontScale = spec.fontScale,
                    windowWidthDp = spec.widthDp,
                    maxWidth = worldMaxRailWidth,
                )
                assertTrue(
                    "[${spec.name}] Slim World rail width (${railBounds.width}) must stay near $expectedRailWidth",
                    railBounds.width in (expectedRailWidth - 2.dp)..(expectedRailWidth + 2.dp),
                )
                assertTrue(
                    "[${spec.name}] World rail width (${railBounds.width}) must stay within 15% budget ceiling ($worldMaxRailWidth)",
                    railBounds.width <= worldMaxRailWidth + 0.5.dp,
                )
                val badgeBounds = composeRule.onNodeWithTag("shell_lcars_rail_badge").getUnclippedBoundsInRoot()
                assertTrue(
                    "[${spec.name}] LCARS-47 badge must sit inside rail",
                    badgeBounds.left >= railBounds.left - 0.5.dp && badgeBounds.right <= railBounds.right + 0.5.dp,
                )
                val triggerBounds = composeRule.onNodeWithTag("shell_rail_header_actions_button").getUnclippedBoundsInRoot()
                assertTrue("[${spec.name}] Rail trigger width (${triggerBounds.width}) >= 48.dp", triggerBounds.width >= 48.dp)
                assertTrue("[${spec.name}] Rail trigger height (${triggerBounds.height}) >= 48.dp", triggerBounds.height >= 48.dp)

                for (dest in listOf(NavDestination.CHAT, NavDestination.FRIENDS, NavDestination.WORLD)) {
                    val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                    assertTrue("[${spec.name}] Rail tab ${dest.testTagKey} width (${tabBounds.width}) >= 48.dp", tabBounds.width >= 48.dp)
                    assertTrue("[${spec.name}] Rail tab ${dest.testTagKey} height (${tabBounds.height}) >= 48.dp", tabBounds.height >= 48.dp)
                }

                val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertExists()
                val _ = composeRule.onNodeWithTag("topbar_notifications_menu_item").assertExists()
                val _ = composeRule.onNodeWithTag("topbar_appearance_button").assertExists()
                val _ = composeRule.onNodeWithTag("topbar_my_profile_button").assertExists()
                val _ = composeRule.onNodeWithTag("topbar_logout_button").assertExists()
            } else if (spec.expectCollapseIntoBottomBar) {
                composeRule.onNodeWithTag("shell_lcars_rail").assertDoesNotExist()
                composeRule.onNodeWithTag("shell_lcars_elbow_header").assertDoesNotExist()
                composeRule.onNodeWithTag("shell_header_title_slot").assertDoesNotExist()
                assertTrue(
                    "[${spec.name}] Top chrome (${worldBounds.top}) must be omitted in compact-height World mode",
                    worldBounds.top <= 0.5.dp,
                )
                val barBounds = composeRule.onNodeWithTag("shell_lcars_bar").getUnclippedBoundsInRoot()
                if (spec.fontScale <= 1.0f) {
                    assertTrue("[${spec.name}] Bottom bar height (${barBounds.height}) must be <= 52.dp", barBounds.height <= 52.5.dp)
                }

                val triggerBounds = composeRule.onNodeWithTag("shell_lcars_bar_header_actions_button").getUnclippedBoundsInRoot()
                assertTrue("[${spec.name}] Bottom bar trigger width (${triggerBounds.width}) >= 48.dp", triggerBounds.width >= 48.dp)
                assertTrue("[${spec.name}] Bottom bar trigger height (${triggerBounds.height}) >= 48.dp", triggerBounds.height >= 48.dp)
                assertTrue(
                    "[${spec.name}] Bottom bar trigger (${triggerBounds.right}) must fit within viewport (${spec.widthDp})",
                    triggerBounds.right <= spec.widthDp + 0.5.dp,
                )

                if (spec.expectScrollableBottomBar) {
                    val _ = composeRule.onNode(
                        hasScrollAction() and hasAnyAncestor(hasTestTag("shell_lcars_bar")),
                    ).assertExists()
                }

                for (dest in NavDestination.COMPACT_ITEMS) {
                    val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                    assertTrue("[${spec.name}] Compact tab ${dest.testTagKey} width (${tabBounds.width}) >= 48.dp", tabBounds.width >= 48.dp)
                    assertTrue("[${spec.name}] Compact tab ${dest.testTagKey} height (${tabBounds.height}) >= 48.dp", tabBounds.height >= 48.dp)
                    if (spec.expectScrollableBottomBar) {
                        val expectedLabel = app.getString(dest.labelRes).uppercase()
                        val textNode = composeRule.onNodeWithText(expectedLabel, useUnmergedTree = true).fetchSemanticsNode()
                        val results = mutableListOf<TextLayoutResult>()
                        val action = textNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                        assertTrue("[${spec.name}] Expected GetTextLayoutResult on '$expectedLabel'", action != null)
                        assertTrue("[${spec.name}] Expected TextLayoutResult for '$expectedLabel'", action!!.invoke(results))
                        val layout = results.first()
                        assertEquals("[${spec.name}] '$expectedLabel' must stay single-line", 1, layout.lineCount)
                        assertFalse("[${spec.name}] '$expectedLabel' must not ellipsize", layout.isLineEllipsized(0))
                        assertFalse("[${spec.name}] '$expectedLabel' must not overflow height", layout.didOverflowHeight)
                        assertTrue(
                            "[${spec.name}] '$expectedLabel' painted lineRight (${layout.getLineRight(0)}) must fit within width (${layout.size.width})",
                            layout.getLineRight(0) <= layout.size.width + 0.5f,
                        )
                    }
                }

                val _ = composeRule.onNodeWithTag("shell_lcars_bar_header_actions_button").performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertExists()
                val _ = composeRule.onNodeWithTag("topbar_notifications_menu_item").assertExists()
                val _ = composeRule.onNodeWithTag("topbar_appearance_button").assertExists()
                val _ = composeRule.onNodeWithTag("topbar_my_profile_button").assertExists()
                val _ = composeRule.onNodeWithTag("topbar_logout_button").assertExists()
            } else {
                // Top bar remains visible (360x800dp and 1024x768dp)
                if (spec.isWide) {
                    val _ = composeRule.onNodeWithTag("shell_lcars_elbow_header").assertExists()
                    for (dest in listOf(NavDestination.CHAT, NavDestination.WORLD, NavDestination.FRIENDS)) {
                        val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                        assertTrue("[${spec.name}] Rail tab ${dest.testTagKey} width (${tabBounds.width}) >= 48.dp", tabBounds.width >= 48.dp)
                        assertTrue("[${spec.name}] Rail tab ${dest.testTagKey} height (${tabBounds.height}) >= 48.dp", tabBounds.height >= 48.dp)
                    }
                    val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
                    composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
                } else {
                    val _ = composeRule.onNodeWithTag("shell_lcars_bar").assertExists()
                    for (dest in NavDestination.COMPACT_ITEMS) {
                        val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                        assertTrue("[${spec.name}] Compact tab ${dest.testTagKey} width (${tabBounds.width}) >= 48.dp", tabBounds.width >= 48.dp)
                        assertTrue("[${spec.name}] Compact tab ${dest.testTagKey} height (${tabBounds.height}) >= 48.dp", tabBounds.height >= 48.dp)
                    }
                    composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
                    val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
                    composeRule.waitForIdle()
                    val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
                    val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
                    composeRule.waitForIdle()
                }
            }

            // 3. Offline ErrorRecoveryBanner visibility when top bar is omitted (and also when present)
            runBlocking { host.errorRecoveryManager.setOnlineStatus(false) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("error_recovery_banner").assertExists()
            runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
            composeRule.waitForIdle()

            // 4. Switching from WORLD to CHAT restores the top header on compact and tablet viewports
            composeRule.runOnUiThread { selected = NavDestination.CHAT }
            composeRule.waitForIdle()
            val chatBounds = composeRule.onNodeWithTag("lcars_test_viewport").getUnclippedBoundsInRoot()
            if (spec.expectTopHeaderRestoredOnChat) {
                assertTrue(
                    "[${spec.name}] Switching to CHAT must restore taller top chrome (${chatBounds.top} > ${worldBounds.top})",
                    chatBounds.top > worldBounds.top,
                )
                if (spec.isWide && !spec.tabletopPosture) {
                    val _ = composeRule.onNodeWithTag("shell_lcars_elbow_header").assertExists()
                } else {
                    val _ = composeRule.onNodeWithTag("shell_header_title_slot").assertExists()
                    composeRule.onNodeWithTag("shell_lcars_bar_header_actions_button").assertDoesNotExist()
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        }
    }
}
