package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Compose Robolectric tests verifying hinge occlusion gating in [FoldableTwoPaneScaffold] and
 * shared [LocalBookSplitCollapsed] width synchronization across `BOOK` shell chrome.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldableCollapsedHingeOcclusionComposeRobolectricTest {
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

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun collapsedBook_occludingHingeStaysBoundedToLeadingPaneAndPreservesSlotIdentity() {
        val occludingBookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        var showSecondary by mutableStateOf(false)
        var primaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        var observedLeadingSpanDp: Dp? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides occludingBookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.BOOK,
                        posture = occludingBookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        showSecondary = showSecondary,
                        trailingHorizontalRail = {
                            Box(
                                modifier = Modifier
                                    .width(48.dp)
                                    .fillMaxHeight()
                                    .testTag("occluding_book_trailing_rail"),
                            )
                        },
                        primaryContent = { paneModifier ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            primaryTokens += token
                            observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            Box(
                                modifier = paneModifier
                                    .testTag("occluding_book_primary_pane")
                                    .clickable { clicks++ },
                            ) {
                                Text("clicks:$clicks", modifier = Modifier.testTag("occluding_book_primary_count"))
                            }
                        },
                        secondaryContent = { paneModifier ->
                            Box(modifier = paneModifier.testTag("occluding_book_secondary_pane"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialToken = primaryTokens.first()
        val _ = composeRule.onNodeWithTag("occluding_book_primary_pane").performClick()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("occluding_book_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")

        // Collapsed occluding BOOK: renders posture_hinge_spacer and bounds primary to leading pane.
        val collapsedPrimary = composeRule.onNodeWithTag("occluding_book_primary_pane").getUnclippedBoundsInRoot()
        val collapsedSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val collapsedRail = composeRule.onNodeWithTag("occluding_book_trailing_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected secondary pane omitted when occluding BOOK is collapsed",
            composeRule.onAllNodesWithTag("occluding_book_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertNotNull("Expected non-null LocalFoldableLeadingPaneSpanDp on occluding BOOK", observedLeadingSpanDp)
        assertEquals(500f, observedLeadingSpanDp!!.value, 2f)
        assertEquals(0f, collapsedPrimary.left.value, 1f)
        assertEquals(500f, collapsedPrimary.right.value, 2f)
        assertEquals(500f, collapsedSpacer.left.value, 2f)
        assertEquals(524f, collapsedSpacer.right.value, 2f)
        assertEquals(1024f, collapsedRail.right.value, 2f)

        // Expand and re-collapse without disposing movablePrimary.
        composeRule.runOnIdle { showSecondary = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("occluding_book_secondary_pane").assertIsDisplayed()
        composeRule.runOnIdle { showSecondary = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("occluding_book_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")
        assertEquals("Primary slot must never dispose across occluding BOOK collapse/expand", 0, primaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialToken, token)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun collapsedTabletop_occludingVsNonOccludingControlsSpanLayoutClassAndOverlayInsets() {
        val baseHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val occludingTabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = baseHinge,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        val flexibleTabletop = occludingTabletop.copy(occlusionType = FoldingFeature.OcclusionType.NONE)
        var posture by mutableStateOf(occludingTabletop)
        var showTrailingBar by mutableStateOf(false)
        var primaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        var observedLayoutClass: WindowLayoutClass? = null
        var observedLeadingSpanDp: Dp? = null
        var observedOverlayInsets: PaddingValues? = null

        composeRule.setContent {
            val parentLayoutClass = classifyWindowLayout(600f, 800f, posture)
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides parentLayoutClass,
                LocalShellOverlayInsets provides PaddingValues(top = 20.dp, bottom = 92.dp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        showSecondary = false,
                        trailingTabletopBar = if (showTrailingBar) {
                            { Box(Modifier.fillMaxWidth().height(48.dp).testTag("tabletop_restore_bar")) }
                        } else {
                            null
                        },
                        primaryContent = { paneModifier ->
                            val token = remember { Any() }
                            primaryTokens += token
                            observedLayoutClass = LocalWindowLayoutClass.current
                            observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                            observedOverlayInsets = LocalShellOverlayInsets.current
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            Box(paneModifier.testTag("tabletop_collapsed_primary"))
                        },
                        secondaryContent = { paneModifier ->
                            Box(paneModifier.testTag("tabletop_collapsed_secondary"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialToken = primaryTokens.first()

        // 1. Occluding collapsed TABLETOP without trailing bar: hinge-bounded above 390dp, 0dp bottom inset.
        val occludingPrimaryBounds = composeRule.onNodeWithTag("tabletop_collapsed_primary").getUnclippedBoundsInRoot()
        val occludingHingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(0f, occludingPrimaryBounds.top.value, 1f)
        assertEquals(390f, occludingPrimaryBounds.bottom.value, 1.5f)
        assertEquals(390f, occludingHingeBounds.top.value, 1.5f)
        assertEquals(410f, occludingHingeBounds.bottom.value, 1.5f)
        assertEquals(390f, requireNotNull(observedLayoutClass).heightDp, 1.5f)
        assertEquals(390f, requireNotNull(observedLeadingSpanDp).value, 1.5f)
        assertEquals(0.dp, requireNotNull(observedOverlayInsets).calculateBottomPadding())

        // 2. Non-occluding collapsed TABLETOP without trailing bar: full 800dp span, parentLayoutClass, null span, 92dp bottom inset.
        composeRule.runOnIdle { posture = flexibleTabletop }
        composeRule.waitForIdle()
        assertTrue(
            "Expected posture_hinge_spacer omitted on non-occluding collapsed TABLETOP",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        val flexibleNoBarBounds = composeRule.onNodeWithTag("tabletop_collapsed_primary").getUnclippedBoundsInRoot()
        assertEquals(0f, flexibleNoBarBounds.top.value, 1f)
        assertEquals(800f, flexibleNoBarBounds.bottom.value, 2f)
        assertEquals(800f, requireNotNull(observedLayoutClass).heightDp, 1.5f)
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp when non-occluding TABLETOP expands full height", observedLeadingSpanDp)
        assertEquals(92.dp, requireNotNull(observedOverlayInsets).calculateBottomPadding())

        // 3. Non-occluding collapsed TABLETOP with trailing bar: expands above bar, parentLayoutClass, null span, 0dp bottom inset on top pane.
        composeRule.runOnIdle { showTrailingBar = true }
        composeRule.waitForIdle()
        assertTrue(
            "Expected posture_hinge_spacer omitted on non-occluding collapsed TABLETOP with bar",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        val flexibleWithBarBounds = composeRule.onNodeWithTag("tabletop_collapsed_primary").getUnclippedBoundsInRoot()
        val restoreBarBounds = composeRule.onNodeWithTag("tabletop_restore_bar").getUnclippedBoundsInRoot()
        assertEquals(0f, flexibleWithBarBounds.top.value, 1f)
        assertTrue(
            "Expected non-occluding collapsed TABLETOP primary (${flexibleWithBarBounds.bottom}) to expand past 410dp hinge",
            flexibleWithBarBounds.bottom.value > 600f,
        )
        assertTrue(
            "Expected primary bottom (${flexibleWithBarBounds.bottom}) to meet restore bar top (${restoreBarBounds.top})",
            flexibleWithBarBounds.bottom.value <= restoreBarBounds.top.value + 1.5f,
        )
        assertEquals(800f, requireNotNull(observedLayoutClass).heightDp, 1.5f)
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp when non-occluding TABLETOP expands above bar", observedLeadingSpanDp)
        assertEquals(0.dp, requireNotNull(observedOverlayInsets).calculateBottomPadding())

        assertEquals("Primary slot must never dispose across tabletop occlusion transitions", 0, primaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialToken, token)
        }
    }

    @Composable
    private fun makeShellState(
        pack: LayoutPack,
        viewportWidthDp: Dp,
        selectedDestination: NavDestination = NavDestination.CHAT,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$1,250",
        isWide = false,
        isCompactHeight = false,
        viewportWidthDp = viewportWidthDp,
        splitMode = SplitCockpitMode.BOOK,
        isSplitCockpitOpen = false,
        snack = remember { SnackbarHostState() },
        host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selectedDestination,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
    )

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun bookShellChrome_unclampsWhenNonOccludingBookSplitCollapsedAndStaysClampedWhenOccludingOrExpanded() {
        val flexibleBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 352, top = 0, right = 368, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.NONE,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        val occludingBook = flexibleBook.copy(occlusionType = FoldingFeature.OcclusionType.FULL)
        var posture by mutableStateOf(flexibleBook)
        var bookSplitCollapsed by mutableStateOf(false)
        var activeShell by mutableStateOf("BOTTOM_BAR")

        var observedBookWidthDp: Dp? = null
        var observedSubViewMaxWidthDp: Dp? = null
        var observedLeadingPaneDockOnly: Boolean? = null

        val orbitalPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }
        val liquidGlassPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.LIQUID_GLASS }
        val polishedGlassPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalBookSplitCollapsed provides bookSplitCollapsed,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = when (activeShell) {
                        "ORBITAL" -> orbitalPack
                        "LIQUID" -> liquidGlassPack
                        "POLISHED" -> polishedGlassPack
                        else -> LayoutPacks.ALL.first()
                    },
                ) {
                    observedBookWidthDp = rememberBookLeadingPaneWidthDp(viewportWidthDp = 720.dp)
                    observedSubViewMaxWidthDp = rememberSubViewBarBookMaxWidthDp(useStartRail = false)
                    when (activeShell) {
                        "BOTTOM_BAR" -> {
                            ShellBottomBarContainer(
                                minHeight = 56.dp,
                                color = MaterialTheme.colorScheme.surface,
                                containerModifier = Modifier.testTag("test_book_bottom_bar"),
                            ) {
                                Text("Bottom Bar")
                            }
                        }

                        "ORBITAL" -> {
                            OrbitalHudShell(
                                state = makeShellState(
                                    pack = orbitalPack,
                                    viewportWidthDp = 720.dp,
                                    selectedDestination = NavDestination.WORLD,
                                ),
                                content = {
                                    observedLeadingPaneDockOnly = LocalShellLeadingPaneBottomDock.current
                                    Box(Modifier.fillMaxSize())
                                },
                            )
                        }

                        "LIQUID" -> {
                            LiquidGlassShell(
                                state = makeShellState(pack = liquidGlassPack, viewportWidthDp = 720.dp),
                                content = {
                                    observedLeadingPaneDockOnly = LocalShellLeadingPaneBottomDock.current
                                    Box(Modifier.fillMaxSize())
                                },
                            )
                        }

                        "POLISHED" -> {
                            PolishedGlassShell(
                                state = makeShellState(pack = polishedGlassPack, viewportWidthDp = 720.dp),
                                content = {
                                    observedLeadingPaneDockOnly = LocalShellLeadingPaneBottomDock.current
                                    Box(Modifier.fillMaxSize())
                                },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Flexible BOOK expanded (bookSplitCollapsed = false): clamped to 352dp leading pane.
        assertEquals(352f, requireNotNull(observedBookWidthDp).value, 1.5f)
        assertEquals(352f, requireNotNull(observedSubViewMaxWidthDp).value, 1.5f)
        val clampedBottomBar = composeRule.onNodeWithTag("test_book_bottom_bar").getUnclippedBoundsInRoot()
        assertEquals(352f, clampedBottomBar.width.value, 2f)

        // 2. Flexible BOOK collapsed (bookSplitCollapsed = true): unclamped to full 720dp width.
        composeRule.runOnIdle { bookSplitCollapsed = true }
        composeRule.waitForIdle()
        assertNull("Expected null rememberBookLeadingPaneWidthDp when non-occluding BOOK is collapsed", observedBookWidthDp)
        assertNull("Expected null rememberSubViewBarBookMaxWidthDp when non-occluding BOOK is collapsed", observedSubViewMaxWidthDp)
        val unclampedBottomBar = composeRule.onNodeWithTag("test_book_bottom_bar").getUnclippedBoundsInRoot()
        assertEquals(720f, unclampedBottomBar.width.value, 2f)

        // 3. Occluding BOOK collapsed (bookSplitCollapsed = true, OcclusionType.FULL): stays clamped to 352dp.
        composeRule.runOnIdle { posture = occludingBook }
        composeRule.waitForIdle()
        assertEquals(352f, requireNotNull(observedBookWidthDp).value, 1.5f)
        assertEquals(352f, requireNotNull(observedSubViewMaxWidthDp).value, 1.5f)
        val occludingBottomBar = composeRule.onNodeWithTag("test_book_bottom_bar").getUnclippedBoundsInRoot()
        assertEquals(352f, occludingBottomBar.width.value, 2f)

        // 4. Verify OrbitalHudShell, LiquidGlassShell, and PolishedGlassShell sync LocalShellLeadingPaneBottomDock.
        for (shellKey in listOf("ORBITAL", "LIQUID", "POLISHED")) {
            composeRule.runOnIdle {
                activeShell = shellKey
                posture = flexibleBook
                bookSplitCollapsed = false
            }
            composeRule.waitForIdle()
            assertTrue(
                "$shellKey must clamp bottom dock when flexible BOOK is expanded",
                observedLeadingPaneDockOnly == true,
            )

            composeRule.runOnIdle { bookSplitCollapsed = true }
            composeRule.waitForIdle()
            assertFalse(
                "$shellKey must unclamp bottom dock when flexible BOOK is collapsed",
                observedLeadingPaneDockOnly == true,
            )

            composeRule.runOnIdle { posture = occludingBook }
            composeRule.waitForIdle()
            assertTrue(
                "$shellKey must keep bottom dock clamped when occluding BOOK is collapsed",
                observedLeadingPaneDockOnly == true,
            )
        }
    }
}
