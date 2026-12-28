package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.ui.components.SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.computeSegmentedBarWidthsPx
import app.linkpoint.viewer.ui.components.segmentedSubViewLetterSpacing
import app.linkpoint.viewer.ui.components.shouldScrollSegmentedSubViewBar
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

/**
 * Behavioral regression tests for GitHub issue #853:
 * - Friends panel stacked header gives the own-name text full panel width on a single line
 *   with CONFERENCE and My Profile actions flowing underneath without overlap.
 * - [ThemedSegmentedSubViewBar] enables horizontal scrolling when the available panel width
 *   is under [SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP] (360.dp), even on wide windows.
 */
@RunWith(RobolectricTestRunner::class)
class FriendsHeaderAndSegmentedBarRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shouldScrollSegmentedSubViewBarUsesPanelWidthThresholdIndependentlyOfWindowWidth() {
        assertEquals(360.dp, SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP)

        // Narrow panel beside a nav rail on a wide window must scroll
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 840.dp,
                panelWidthDp = 300.dp,
                fontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 840.dp,
                panelWidthDp = 359.dp,
                fontScale = 1.0f,
            ),
        )

        // Panel at or above 360.dp keeps equal-weight non-scrolling layout for <= 3 tabs
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 840.dp,
                panelWidthDp = 360.dp,
                fontScale = 1.0f,
            ),
        )
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 840.dp,
                panelWidthDp = 420.dp,
                fontScale = 1.0f,
            ),
        )
        // Wide-tracked SegStyle.TEXT (Art Deco / RULE_RAIL) scrolls even on wide panels with <= 3 tabs,
        // while SegStyle.FILL ignores wideTrackedText.
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 840.dp,
                panelWidthDp = 420.dp,
                fontScale = 1.0f,
                wideTrackedText = true,
            ),
        )
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 840.dp,
                panelWidthDp = 420.dp,
                fontScale = 1.0f,
                wideTrackedText = true,
            ),
        )
    }

    @Test
    fun friendsHeaderStacksFullWidthSingleLineNameAboveFlowedActionsOnNarrowPanel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val panelWidth = 280.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(panelWidth).height(640.dp)) {
                    FriendsScreen(app.host)
                }
            }
        }

        val nameNode = composeRule.onNodeWithTag("friends_self_name_header")
        val conferenceNode = composeRule.onNodeWithTag("friends_conference_select_toggle")
        val profileNode = composeRule.onNodeWithTag("people_my_profile_button")

        val _ = nameNode.assertIsDisplayed()
        val _ = conferenceNode.assertIsDisplayed()
        val _ = profileNode.assertIsDisplayed()

        val nameBounds = nameNode.getUnclippedBoundsInRoot()
        val conferenceBounds = conferenceNode.getUnclippedBoundsInRoot()
        val profileBounds = profileNode.getUnclippedBoundsInRoot()

        // Name header spans the full panel width minus horizontal padding (24.dp), not ~1 char.
        assertTrue(
            "Expected own-name header to span panel width, was ${nameBounds.width}",
            nameBounds.width >= 240.dp,
        )
        // Name stays on a single line instead of wrapping one character per line.
        assertTrue(
            "Expected single-line own-name header height < 40.dp, was ${nameBounds.height}",
            nameBounds.height < 40.dp,
        )
        // Actions sit strictly below the name header without overlapping it.
        assertTrue(
            "Expected CONFERENCE chip below name header (chip top=${conferenceBounds.top}, name bottom=${nameBounds.bottom})",
            conferenceBounds.top >= nameBounds.bottom,
        )
        assertTrue(
            "Expected My Profile button below name header (button top=${profileBounds.top}, name bottom=${nameBounds.bottom})",
            profileBounds.top >= nameBounds.bottom,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun segmentedSubViewBarScrollsOnNarrowPanelAndFitsWithoutScrollOnWidePanel() {
        val entries = listOf(
            SubViewEntry(id = "all", label = "All Friends", shortLabel = "ALL"),
            SubViewEntry(id = "online", label = "Online", shortLabel = "ON"),
            SubViewEntry(id = "offline", label = "Offline", shortLabel = "OFF"),
        )
        var selected by mutableStateOf("all")
        var containerWidth by mutableStateOf(300.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(containerWidth)) {
                    ThemedSegmentedSubViewBar(
                        entries = entries,
                        selectedId = selected,
                        onSelect = { selected = it },
                        scrollable = false,
                    )
                }
            }
        }

        val horizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)

        // Under 360.dp panel width (even on an 840.dp window): bar enables horizontal scrolling.
        val _ = composeRule.onAllNodes(horizontalScrollMatcher).assertCountEquals(1)

        // Tab selection works while scrolling.
        val _ = composeRule.onNodeWithTag("subview_tab_online").performClick()
        composeRule.waitForIdle()
        assertEquals("online", selected)

        // At 480.dp panel width (>= 360.dp): equal-weight non-scrolling bar.
        containerWidth = 480.dp
        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(horizontalScrollMatcher).assertCountEquals(0)

        val _ = composeRule.onNodeWithTag("subview_tab_offline").performClick()
        composeRule.waitForIdle()
        assertEquals("offline", selected)
    }

    @Test
    fun segmentedSubViewLetterSpacingAppliesSwissTrackingAndPreservesOtherStyles() {
        // Swiss Grid: SegStyle.TEXT, uppercaseLabels = false, headerLetterSpacing = 0.2f
        assertEquals(
            0.2.sp,
            segmentedSubViewLetterSpacing(
                segStyle = LayoutPacks.SWISS.look.seg,
                uppercaseLabels = LayoutPacks.SWISS.uppercaseHeaders,
                headerLetterSpacing = LayoutPacks.SWISS.headerLetterSpacing,
            ),
        )
        // Zero headerLetterSpacing on lowercase SegStyle.TEXT stays 0.sp
        assertEquals(
            0.sp,
            segmentedSubViewLetterSpacing(
                segStyle = SegStyle.TEXT,
                uppercaseLabels = false,
                headerLetterSpacing = 0f,
            ),
        )
        // Uppercase SegStyle.TEXT with 0.0f headerLetterSpacing (Brutalist) resolves 0.sp;
        // positive headerLetterSpacing uppercase SegStyle.TEXT (Rule Rail) honors 1.4.sp directly.
        assertEquals(
            0.sp,
            segmentedSubViewLetterSpacing(
                segStyle = LayoutPacks.BRUTALIST.look.seg,
                uppercaseLabels = LayoutPacks.BRUTALIST.uppercaseHeaders,
                headerLetterSpacing = LayoutPacks.BRUTALIST.headerLetterSpacing,
            ),
        )
        assertEquals(
            1.4.sp,
            segmentedSubViewLetterSpacing(
                segStyle = LayoutPacks.RULE_RAIL.look.seg,
                uppercaseLabels = LayoutPacks.RULE_RAIL.uppercaseHeaders,
                headerLetterSpacing = LayoutPacks.RULE_RAIL.headerLetterSpacing,
            ),
        )
        // SegStyle.PIVOT (Metro) keeps -0.25.sp in standard mode and 0.sp in compact mode
        assertEquals(
            (-0.25).sp,
            segmentedSubViewLetterSpacing(
                segStyle = LayoutPacks.METRO.look.seg,
                uppercaseLabels = LayoutPacks.METRO.uppercaseHeaders,
                headerLetterSpacing = LayoutPacks.METRO.headerLetterSpacing,
                isCompactMetroPivot = false,
            ),
        )
        assertEquals(
            0.sp,
            segmentedSubViewLetterSpacing(
                segStyle = LayoutPacks.METRO.look.seg,
                uppercaseLabels = LayoutPacks.METRO.uppercaseHeaders,
                headerLetterSpacing = LayoutPacks.METRO.headerLetterSpacing,
                isCompactMetroPivot = true,
            ),
        )
        // SegStyle.FILL (Polished lowercase, Terminal uppercase) keeps 0.sp / 0.8.sp
        assertEquals(
            0.sp,
            segmentedSubViewLetterSpacing(
                segStyle = LayoutPacks.POLISHED.look.seg,
                uppercaseLabels = LayoutPacks.POLISHED.uppercaseHeaders,
                headerLetterSpacing = LayoutPacks.POLISHED.headerLetterSpacing,
            ),
        )
        assertEquals(
            0.8.sp,
            segmentedSubViewLetterSpacing(
                segStyle = LayoutPacks.TERMINAL.look.seg,
                uppercaseLabels = LayoutPacks.TERMINAL.uppercaseHeaders,
                headerLetterSpacing = LayoutPacks.TERMINAL.headerLetterSpacing,
            ),
        )
    }

    @Test
    fun swissGridSegmentedSubViewBarRendersSentenceCaseLabelsWithZeroPointTwoSpTracking() {
        val entries = listOf(
            SubViewEntry(id = "all", label = "All Friends", shortLabel = "ALL"),
            SubViewEntry(id = "online", label = "Online", shortLabel = "ON"),
        )
        var activeLayout by mutableStateOf(LayoutPacks.SWISS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                Box(Modifier.width(420.dp)) {
                    ThemedSegmentedSubViewBar(
                        entries = entries,
                        selectedId = "all",
                        onSelect = {},
                        scrollable = false,
                    )
                }
            }
        }

        val swissLabelNode = composeRule.onNodeWithText("All Friends", useUnmergedTree = true)
        val _ = swissLabelNode.assertIsDisplayed()
        val swissLayouts = mutableListOf<TextLayoutResult>()
        val swissAction = swissLabelNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(swissAction.action?.invoke(swissLayouts) == true)
        assertTrue(swissLayouts.isNotEmpty())
        assertEquals(0.2.sp, swissLayouts.first().layoutInput.style.letterSpacing)

        // Switching to Polished (SegStyle.FILL, uppercaseLabels = false, headerLetterSpacing = 0.2f) keeps 0.sp.
        activeLayout = LayoutPacks.POLISHED
        composeRule.waitForIdle()
        val polishedLabelNode = composeRule.onNodeWithText("All Friends", useUnmergedTree = true)
        val _ = polishedLabelNode.assertIsDisplayed()
        val polishedLayouts = mutableListOf<TextLayoutResult>()
        val polishedAction = polishedLabelNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(polishedAction.action?.invoke(polishedLayouts) == true)
        assertTrue(polishedLayouts.isNotEmpty())
        assertEquals(0.sp, polishedLayouts.first().layoutInput.style.letterSpacing)
        // Switching to Brutalist (SegStyle.TEXT, uppercaseLabels = true, headerLetterSpacing = 0.0f) renders 0.sp.
        activeLayout = LayoutPacks.BRUTALIST
        composeRule.waitForIdle()
        val brutalistLabelNode = composeRule.onNodeWithText("ALL FRIENDS", useUnmergedTree = true)
        val _ = brutalistLabelNode.assertIsDisplayed()
        val brutalistLayouts = mutableListOf<TextLayoutResult>()
        val brutalistAction = brutalistLabelNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(brutalistAction.action?.invoke(brutalistLayouts) == true)
        assertTrue(brutalistLayouts.isNotEmpty())
        assertEquals(0.sp, brutalistLayouts.first().layoutInput.style.letterSpacing)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun artDecoSegmentedSubViewBarHonorsWideTrackingAndScrollsWithoutEllipsizingOnWidePanel() {
        val entries = listOf(
            SubViewEntry(id = "all", label = "All Friends", shortLabel = "ALL"),
            SubViewEntry(id = "online", label = "Online", shortLabel = "ON"),
            SubViewEntry(id = "offline", label = "Offline", shortLabel = "OFF"),
        )
        var selected by mutableStateOf("all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                Box(Modifier.width(420.dp)) {
                    ThemedSegmentedSubViewBar(
                        entries = entries,
                        selectedId = selected,
                        onSelect = { selected = it },
                        scrollable = false,
                    )
                }
            }
        }

        val horizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        val _ = composeRule.onAllNodes(horizontalScrollMatcher).assertCountEquals(1)

        for (expectedLabel in listOf("ALL FRIENDS", "ONLINE", "OFFLINE")) {
            val labelNode = composeRule.onNodeWithText(expectedLabel, useUnmergedTree = true)
            val _ = labelNode.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            val action = labelNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            assertTrue(action.action?.invoke(layouts) == true)
            assertTrue(layouts.isNotEmpty())
            val layout = layouts.first()
            assertEquals(1.4.sp, layout.layoutInput.style.letterSpacing)
            assertEquals(1, layout.lineCount)
            assertFalse(
                "Art Deco segmented tab '$expectedLabel' must not ellipsize",
                layout.isLineEllipsized(0),
            )
            assertFalse(
                "Art Deco segmented tab '$expectedLabel' must not overflow vertically",
                layout.didOverflowHeight,
            )
            assertEquals(
                "Art Deco segmented tab '$expectedLabel' must render all characters without clipping",
                expectedLabel.length,
                layout.getLineEnd(0, visibleEnd = true),
            )
        }
    }

    @Test
    fun computeSegmentedBarWidthsPxHandlesEqualFitUnevenFitExactFitAndOverflow() {
        // Equal-fit (evenly divisible): all segments fit equal share and fill availableWidthPx.
        assertEquals(
            listOf(100, 100, 100),
            computeSegmentedBarWidthsPx(
                intrinsicWidthsPx = listOf(64, 64, 64),
                availableWidthPx = 310,
                spacingPx = 5,
            ),
        )

        // Equal-fit with remainder: distributes +1px to leading slots so total + spacing == availableWidthPx.
        val equalWithRemainder = computeSegmentedBarWidthsPx(
            intrinsicWidthsPx = listOf(64, 70, 80),
            availableWidthPx = 310,
            spacingPx = 4,
        )
        assertEquals(listOf(101, 101, 100), equalWithRemainder)
        assertEquals(310, equalWithRemainder.sum() + 4 * 2)

        // Uneven-fit: widest segment exceeds equal share, but combined intrinsics fit; leftover is distributed.
        val unevenFit = computeSegmentedBarWidthsPx(
            intrinsicWidthsPx = listOf(64, 64, 180),
            availableWidthPx = 358,
            spacingPx = 4,
        )
        assertEquals(listOf(78, 78, 194), unevenFit)
        assertEquals(358, unevenFit.sum() + 4 * 2)

        // Exact-fit: intrinsic widths + spacing already equal availableWidthPx.
        assertEquals(
            listOf(100, 120, 80),
            computeSegmentedBarWidthsPx(
                intrinsicWidthsPx = listOf(100, 120, 80),
                availableWidthPx = 308,
                spacingPx = 4,
            ),
        )

        // Overflow: total exceeds availableWidthPx -> return original intrinsic widths unchanged for scrolling.
        assertEquals(
            listOf(140, 140, 140),
            computeSegmentedBarWidthsPx(
                intrinsicWidthsPx = listOf(140, 140, 140),
                availableWidthPx = 300,
                spacingPx = 4,
            ),
        )

        // Edge cases: empty list and non-positive available width.
        assertEquals(
            emptyList<Int>(),
            computeSegmentedBarWidthsPx(
                intrinsicWidthsPx = emptyList(),
                availableWidthPx = 300,
                spacingPx = 4,
            ),
        )
        assertEquals(
            listOf(80, 90),
            computeSegmentedBarWidthsPx(
                intrinsicWidthsPx = listOf(80, 90),
                availableWidthPx = 0,
                spacingPx = 4,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun winampSegmentedBarsOn360dpPhoneFillTrayWidthWithoutEllipsizing() {
        val galleryEntries = listOf(
            SubViewEntry(id = "eq", label = "EQ"),
            SubViewEntry(id = "deck", label = "Deck"),
            SubViewEntry(id = "list", label = "Playlist"),
        )
        val winampPack = LayoutPacks.WINAMP
        val winampPalette = Palettes.byKey("winamp_classic")

        composeRule.setContent {
            LinkpointTheme(palette = winampPalette, layout = winampPack) {
                Column(
                    modifier = Modifier
                        .width(360.dp)
                        .padding(8.dp),
                ) {
                    ThemedSegmentedSubViewBar(
                        entries = galleryEntries,
                        selectedId = "eq",
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                        rowTestTag = "winamp_gallery_row",
                        testTagProvider = { "winamp_gallery_${it.id}" },
                    )
                    LoginModeToggleBar(
                        isOfflineMode = false,
                        onSelectLoginMode = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Both bars still have horizontal scroll attached under 360.dp panel width.
        val horizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        val _ = composeRule.onAllNodes(horizontalScrollMatcher).assertCountEquals(2)

        // EQ | DECK | PLAYLIST fills its sunken tray width instead of packing left.
        val galleryRowBounds = composeRule.onNodeWithTag("winamp_gallery_row").getUnclippedBoundsInRoot()
        val eqBounds = composeRule.onNodeWithTag("winamp_gallery_eq").getUnclippedBoundsInRoot()
        val deckBounds = composeRule.onNodeWithTag("winamp_gallery_deck").getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("winamp_gallery_list").getUnclippedBoundsInRoot()
        val galleryRightGap = galleryRowBounds.right - listBounds.right
        assertTrue(
            "Expected EQ | DECK | PLAYLIST to fill tray width (right gap=$galleryRightGap, row=$galleryRowBounds, last=$listBounds)",
            galleryRightGap <= 8.dp,
        )
        assertTrue(
            "Expected equal-width Winamp gallery segments (eq=${eqBounds.width}, deck=${deckBounds.width}, list=${listBounds.width})",
            abs(eqBounds.width.value - deckBounds.width.value) <= 2f &&
                abs(deckBounds.width.value - listBounds.width.value) <= 2f,
        )

        // GRID LOGIN | OFFLINE fills its tray width evenly.
        val gridBounds = composeRule.onNodeWithTag("login_mode_grid").getUnclippedBoundsInRoot()
        val offlineBounds = composeRule.onNodeWithTag("login_mode_offline").getUnclippedBoundsInRoot()
        val loginSpanWidth = offlineBounds.right - gridBounds.left
        assertTrue(
            "Expected GRID LOGIN | OFFLINE to fill tray width (span=$loginSpanWidth, grid=$gridBounds, offline=$offlineBounds)",
            loginSpanWidth >= galleryRowBounds.width - 16.dp,
        )
        assertTrue(
            "Expected equal-width LoginModeToggleBar segments (grid=${gridBounds.width}, offline=${offlineBounds.width})",
            abs(gridBounds.width.value - offlineBounds.width.value) <= 2f,
        )

        // Verify none of the labels ellipsize or clip.
        for (expectedLabel in listOf("EQ", "DECK", "PLAYLIST", "GRID LOGIN", "OFFLINE")) {
            val labelNode = composeRule.onNodeWithText(expectedLabel, useUnmergedTree = true)
            val _ = labelNode.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            val action = labelNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            assertTrue(action.action?.invoke(layouts) == true)
            assertTrue(layouts.isNotEmpty())
            val layout = layouts.first()
            assertEquals(1, layout.lineCount)
            assertFalse(
                "Winamp segmented tab '$expectedLabel' must not ellipsize",
                layout.isLineEllipsized(0),
            )
            assertEquals(
                "Winamp segmented tab '$expectedLabel' must render all characters without clipping",
                expectedLabel.length,
                layout.getLineEnd(0, visibleEnd = true),
            )
        }
    }
}
