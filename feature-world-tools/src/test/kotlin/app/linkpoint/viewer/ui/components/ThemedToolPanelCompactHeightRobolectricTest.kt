package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.ScriptDebugConsoleSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedToolPanel] and [ThemedBottomSheet]
 * automatically unpin header and footer chrome into a unified vertical scroll container when
 * bounded remaining body height falls below [COMPACT_CHROME_MIN_BODY_HEIGHT_DP], while preserving
 * pinned headers and footers on tall viewports.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedToolPanelCompactHeightRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedToolPanelUnpinsHeaderAndFooterOnCompact320dpViewport() {
        var observedUnifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 220.dp)) {
                    ThemedToolPanel(
                        title = "Compact Tool Panel",
                        subtitle = "Unpins header and footer when remaining body height is below 72dp",
                        onClose = {},
                        closeTestTag = "compact_panel_close",
                        scrollableBody = true,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp)
                                    .testTag("compact_footer_cta"),
                            ) {
                                Text("Pinned Footer Action")
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("compact_panel"),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        Column(modifier = Modifier.fillMaxWidth()) {
                            repeat(6) { idx ->
                                Text(
                                    text = "Compact body row $idx",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .testTag("compact_body_row_$idx"),
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "Expected ThemedToolPanel to switch to unified vertical scroll when remaining body height < 72.dp",
            observedUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("compact_body_row_0").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("compact_footer_cta").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun themedToolPanelUnpinsOnLandscape360dpAt2xFontScale() {
        var observedUnifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 260.dp)) {
                        ThemedToolPanel(
                            title = "Large Font Landscape Panel",
                            subtitle = "Header and footer expand at 2.0x font scale",
                            onClose = {},
                            closeTestTag = "landscape_panel_close",
                            scrollableBody = true,
                            footer = {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("landscape_footer"),
                                ) {
                                    Text("Footer status summary line one")
                                    Text("Footer action summary line two")
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                            Text(
                                text = "Primary scrollable body content",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(96.dp)
                                    .testTag("landscape_body_content"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "Expected ThemedToolPanel to switch to unified vertical scroll at 2.0x font scale on landscape viewport",
            observedUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("landscape_body_content").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("landscape_footer").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun themedToolPanelPreservesPinnedHeaderAndFooterOnTallViewport() {
        var observedUnifiedScroll by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 720.dp)) {
                    ThemedToolPanel(
                        title = "Tall Viewport Panel",
                        subtitle = "Keeps header and footer pinned when ample vertical height exists",
                        onClose = {},
                        closeTestTag = "tall_panel_close",
                        scrollableBody = true,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .testTag("tall_footer_cta"),
                            ) {
                                Text("Always-Visible Footer")
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        Column(modifier = Modifier.fillMaxWidth()) {
                            repeat(20) { idx ->
                                Text(
                                    text = "Tall body item $idx",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("tall_body_item_$idx"),
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse(
            "Expected ThemedToolPanel to keep pinned header/footer on a 720dp tall viewport",
            observedUnifiedScroll,
        )
        val headerBoundsBefore = composeRule.onNodeWithText("Tall Viewport Panel").getUnclippedBoundsInRoot()
        val footerBoundsBefore = composeRule.onNodeWithTag("tall_footer_cta").getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("tall_footer_cta").assertIsDisplayed()

        // Scroll the body to the last item; pinned header and footer bounds must remain fixed.
        val _ = composeRule.onNodeWithTag("tall_body_item_19").performScrollTo().assertIsDisplayed()
        composeRule.waitForIdle()

        val headerBoundsAfter = composeRule.onNodeWithText("Tall Viewport Panel").getUnclippedBoundsInRoot()
        val footerBoundsAfter = composeRule.onNodeWithTag("tall_footer_cta").getUnclippedBoundsInRoot()
        assertEquals(headerBoundsBefore.top, headerBoundsAfter.top)
        assertEquals(footerBoundsBefore.top, footerBoundsAfter.top)
    }

    @Test
    fun themedToolPanelSupportsCompactHeightAdaptiveWithCustomInnerScroll() {
        var observedUnifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 220.dp)) {
                    ThemedToolPanel(
                        title = "Custom Body Panel",
                        subtitle = "Opt-in compactHeightScrollAdaptive with scrollableBody = false",
                        onClose = {},
                        scrollableBody = false,
                        compactHeightScrollAdaptive = true,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp)
                                    .testTag("custom_footer"),
                            ) {
                                Text("Custom Footer")
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        Text(
                            text = "Custom body",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(80.dp)
                                .testTag("custom_body"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "Expected scrollableBody=false + compactHeightScrollAdaptive=true to unpin on compact height",
            observedUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("custom_body").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("custom_footer").performScrollTo().assertIsDisplayed()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetUnpinsChromeOnCompactHeightViewport() {
        var observedUnifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 240.dp)) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Compact Bottom Sheet",
                        subtitle = "Unpins sheet header and footer on tight height",
                        scrollableBody = true,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp)
                                    .testTag("compact_sheet_footer"),
                            ) {
                                Text("Sheet Footer Action")
                            }
                        },
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .testTag("compact_sheet"),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        Text(
                            text = "Compact sheet body",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(80.dp)
                                .testTag("compact_sheet_body"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "Expected ThemedBottomSheet to unpin chrome into unified vertical scroll on compact height",
            observedUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("compact_sheet_body").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("compact_sheet_footer").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun themedToolPanelDefaultsToCompactHeightAdaptiveAndRespectsOptOut() {
        var defaultObserved by mutableStateOf(false)
        var optOutObserved by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 220.dp)) {
                    ThemedToolPanel(
                        title = "Default Adaptive Panel",
                        subtitle = "Defaults to compactHeightScrollAdaptive = true",
                        onClose = {},
                        scrollableBody = false,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp),
                            ) {
                                Text("Default Footer")
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        defaultObserved = LocalCompactChromeUnifiedScroll.current
                        Text("Default Body")
                    }
                }
                Box(modifier = Modifier.size(width = 320.dp, height = 220.dp)) {
                    ThemedToolPanel(
                        title = "Opt-Out Panel",
                        subtitle = "Explicitly opts out with compactHeightScrollAdaptive = false",
                        onClose = {},
                        scrollableBody = false,
                        compactHeightScrollAdaptive = false,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp),
                            ) {
                                Text("Opt-Out Footer")
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        optOutObserved = LocalCompactChromeUnifiedScroll.current
                        Text("Opt-Out Body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "Expected ThemedToolPanel to default compactHeightScrollAdaptive = true even when scrollableBody = false",
            defaultObserved,
        )
        assertFalse(
            "Expected explicit compactHeightScrollAdaptive = false to keep unified scroll disabled",
            optOutObserved,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetPaneTitleOverloadActivatesUnifiedScrollOnCompactHeightAndHonorsOptOut() {
        var compactObserved by mutableStateOf(false)
        var tallObserved by mutableStateOf(true)
        var optOutObserved by mutableStateOf(true)
        var showMode by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                when (showMode) {
                    0 -> Box(modifier = Modifier.size(width = 640.dp, height = 360.dp)) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            paneTitleText = "Compact Pane Sheet",
                            modifier = Modifier.heightIn(max = 300.dp),
                        ) {
                            compactObserved = LocalCompactChromeUnifiedScroll.current
                            Column(modifier = Modifier.fillMaxWidth()) {
                                repeat(8) { idx ->
                                    Text(
                                        text = "Pane item $idx",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("pane_item_$idx"),
                                    )
                                }
                            }
                        }
                    }

                    1 -> Box(modifier = Modifier.size(width = 412.dp, height = 840.dp)) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            paneTitleText = "Tall Pane Sheet",
                            modifier = Modifier.heightIn(max = 720.dp),
                        ) {
                            tallObserved = LocalCompactChromeUnifiedScroll.current
                            Text("Tall pane content")
                        }
                    }

                    else -> Box(modifier = Modifier.size(width = 640.dp, height = 360.dp)) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            paneTitleText = "Opt-Out Pane Sheet",
                            compactHeightScrollAdaptive = false,
                            modifier = Modifier.heightIn(max = 300.dp),
                        ) {
                            optOutObserved = LocalCompactChromeUnifiedScroll.current
                            Text("Opt-out pane content")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "Expected paneTitleText ThemedBottomSheet to activate unified scroll when bounded height < 480dp",
            compactObserved,
        )
        val _ = composeRule.onNodeWithTag("pane_item_7").performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle { showMode = 1 }
        composeRule.waitForIdle()
        assertFalse(
            "Expected paneTitleText ThemedBottomSheet to keep unified scroll disabled on tall viewports",
            tallObserved,
        )

        composeRule.runOnIdle { showMode = 2 }
        composeRule.waitForIdle()
        assertFalse(
            "Expected paneTitleText ThemedBottomSheet to honor compactHeightScrollAdaptive = false",
            optOutObserved,
        )
    }

    @Test
    fun clampHeightBoundsToViewportClampsMinAndMaxToAvailableHeight() {
        val clampedCompact = clampHeightBoundsToViewport(
            availableMaxHeight = 240.dp,
            minHeight = 320.dp,
            maxHeight = 620.dp,
        )
        assertEquals(240.dp, clampedCompact.first)
        assertEquals(240.dp, clampedCompact.second)

        val clampedTall = clampHeightBoundsToViewport(
            availableMaxHeight = 720.dp,
            minHeight = 320.dp,
            maxHeight = 620.dp,
        )
        assertEquals(320.dp, clampedTall.first)
        assertEquals(620.dp, clampedTall.second)

        val clampedMid = clampHeightBoundsToViewport(
            availableMaxHeight = 450.dp,
            minHeight = 320.dp,
            maxHeight = 620.dp,
        )
        assertEquals(320.dp, clampedMid.first)
        assertEquals(450.dp, clampedMid.second)
    }

    @Test
    fun resolveEffectiveCompactMinBodyHeightScalesWithFontScale() {
        assertEquals(
            232.dp,
            resolveEffectiveCompactMinBodyHeight(
                compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
                compactBodyHeaderReserve = 160.dp,
                fontScale = 1.0f,
            ),
        )
        assertEquals(
            348.dp,
            resolveEffectiveCompactMinBodyHeight(
                compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
                compactBodyHeaderReserve = 160.dp,
                fontScale = 1.5f,
            ),
        )
        assertEquals(
            464.dp,
            resolveEffectiveCompactMinBodyHeight(
                compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
                compactBodyHeaderReserve = 160.dp,
                fontScale = 2.0f,
            ),
        )
        // Font scales <= 1.0f and non-finite values preserve the unscaled threshold.
        assertEquals(
            232.dp,
            resolveEffectiveCompactMinBodyHeight(
                compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
                compactBodyHeaderReserve = 160.dp,
                fontScale = 0.85f,
            ),
        )
        assertEquals(
            232.dp,
            resolveEffectiveCompactMinBodyHeight(
                compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
                compactBodyHeaderReserve = 160.dp,
                fontScale = Float.NaN,
            ),
        )
    }

    @Test
    fun themedToolPanelUnpinsEarlyWhenCompactBodyHeaderReserveIsDeclared() {
        assertEquals(
            196.dp,
            resolveEffectiveCompactMinBodyHeight(
                compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
                compactBodyHeaderReserve = 124.dp,
            ),
        )

        var reservedUnifiedScroll by mutableStateOf(false)
        var unreservedUnifiedScroll by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // 220dp container - ~64dp header = ~156dp remaining body space:
                    // above default 72dp, but below 72dp + 124dp = 196dp.
                    Box(modifier = Modifier.size(width = 360.dp, height = 220.dp)) {
                        ThemedToolPanel(
                            title = "Reserved Header Panel",
                            onClose = {},
                            scrollableBody = false,
                            compactBodyHeaderReserve = 124.dp,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            reservedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                            Text("Reserved body")
                        }
                    }
                    Box(modifier = Modifier.size(width = 360.dp, height = 220.dp)) {
                        ThemedToolPanel(
                            title = "Default Header Panel",
                            onClose = {},
                            scrollableBody = false,
                            compactBodyHeaderReserve = 0.dp,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            unreservedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                            Text("Default body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Expected ThemedToolPanel with compactBodyHeaderReserve=124.dp to activate unified scroll at ~156dp body height",
            reservedUnifiedScroll,
        )
        assertFalse(
            "Expected ThemedToolPanel with compactBodyHeaderReserve=0.dp to stay pinned at ~156dp body height",
            unreservedUnifiedScroll,
        )
    }

    @Test
    fun themedToolPanelEmbeddedInFloaterSuppressesHeaderAndRendersInlineStatusRow() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 320.dp)) {
                    ThemedToolPanel(
                        title = "Suppressed Floater Title",
                        subtitle = "Live floater status",
                        subtitleTestTag = "embedded_floater_subtitle",
                        onClose = {},
                        closeTestTag = "embedded_floater_close",
                        headerActions = {
                            Text(
                                text = "PG",
                                modifier = Modifier.testTag("embedded_floater_action_badge"),
                            )
                        },
                        embeddedInFloater = true,
                        fillHeight = true,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("embedded_floater_panel"),
                    ) {
                        Text(
                            text = "Embedded floater body",
                            modifier = Modifier.testTag("embedded_floater_body"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Suppressed Floater Title").assertDoesNotExist()
        composeRule.onNodeWithTag("embedded_floater_close").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("tool_panel_embedded_status_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("embedded_floater_subtitle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("embedded_floater_action_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("embedded_floater_body").assertIsDisplayed()
    }

    @Test
    fun themedToolPanelEmbeddedInFloaterEmptyHeaderMeasuresBodyInNonFillHeightLayout() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 320.dp)) {
                    ThemedToolPanel(
                        title = "Suppressed Empty Header Title",
                        subtitle = null,
                        headerActions = null,
                        embeddedInFloater = true,
                        fillHeight = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("embedded_empty_header_panel"),
                    ) {
                        Text(
                            text = "Measured body content",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .testTag("embedded_empty_header_body"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Suppressed Empty Header Title").assertDoesNotExist()
        composeRule.onNodeWithTag("tool_panel_embedded_status_row").assertDoesNotExist()
        val bodyNode = composeRule.onNodeWithTag("embedded_empty_header_body")
        val _ = bodyNode.assertIsDisplayed()
        val bounds = bodyNode.getUnclippedBoundsInRoot()
        assertTrue("Expected body width > 0dp, got ${bounds.width}", bounds.width > 0.dp)
        assertTrue("Expected body height >= 64dp, got ${bounds.height}", bounds.height >= 64.dp)
    }

    @Test
    fun themedToolPanelEmbeddedInSheetPreservesHeaderAndCloseEvenWhenEmbeddedInFloater() {
        var closeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 320.dp)) {
                    ThemedToolPanel(
                        title = "Sheet Over Floater Title",
                        subtitle = "Sheet voice status",
                        onClose = { closeCount += 1 },
                        closeTestTag = "sheet_over_floater_close",
                        embeddedInSheet = true,
                        embeddedInFloater = true,
                        fillHeight = true,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("sheet_over_floater_panel"),
                    ) {
                        Text(
                            text = "Sheet body content",
                            modifier = Modifier.testTag("sheet_over_floater_body"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("tool_panel_chrome_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Sheet Over Floater Title").assertIsDisplayed()
        composeRule.onNodeWithTag("tool_panel_embedded_status_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("sheet_over_floater_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sheet_over_floater_close")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, closeCount)
    }

    @Test
    fun themedToolPanelNonCollapsiblePreservesTextFieldFocusAndIdentityAcrossCompactThreshold() {
        var containerHeight by mutableStateOf(640.dp)
        var observedUnifiedScroll by mutableStateOf(false)
        var mountCount = 0
        var disposeCount = 0
        var latestText = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = containerHeight)) {
                    ThemedToolPanel(
                        title = "Movable Slot Panel",
                        subtitle = "Transitions between custom Layout and unified scroll Column",
                        onClose = {},
                        scrollableBody = true,
                        fillHeight = false,
                        collapsible = false,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp),
                            ) {
                                Text("Footer Action")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        DisposableEffect(Unit) {
                            mountCount += 1
                            onDispose { disposeCount += 1 }
                        }
                        var value by remember { mutableStateOf("hello") }
                        latestText = value
                        TextField(
                            value = value,
                            onValueChange = { value = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("panel_non_collapsible_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Expected pinned mode at 640dp height", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)

        val input = composeRule.onNodeWithTag("panel_non_collapsible_input")
        val _ = input.performClick()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput(" world")
        composeRule.waitForIdle()
        assertEquals("hello world", latestText)

        composeRule.runOnIdle { containerHeight = 200.dp }
        composeRule.waitForIdle()
        assertTrue("Expected unified scroll when height shrinks to 200dp", observedUnifiedScroll)
        assertEquals("Body must not remount across Layout -> Column switch", 1, mountCount)
        assertEquals("Body must not dispose across Layout -> Column switch", 0, disposeCount)
        val _ = input.assertIsFocused()
        input.performTextInput("!")
        composeRule.waitForIdle()
        assertEquals("hello world!", latestText)

        composeRule.runOnIdle { containerHeight = 640.dp }
        composeRule.waitForIdle()
        assertFalse("Expected pinned mode after expanding back to 640dp", observedUnifiedScroll)
        assertEquals("Body must not remount across Column -> Layout switch", 1, mountCount)
        assertEquals("Body must not dispose across Column -> Layout switch", 0, disposeCount)
        val _ = input.assertIsFocused()
        assertEquals("hello world!", latestText)
    }

    @Test
    fun themedToolPanelFillHeightPreservesTextFieldFocusAndIdentityAcrossCompactThreshold() {
        var containerHeight by mutableStateOf(640.dp)
        var observedUnifiedScroll by mutableStateOf(false)
        var mountCount = 0
        var disposeCount = 0
        var latestText = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = containerHeight)) {
                    ThemedToolPanel(
                        title = "Fill Height Panel",
                        subtitle = "Persistent Column preserves focus on IME shrink",
                        onClose = {},
                        scrollableBody = true,
                        fillHeight = true,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp),
                            ) {
                                Text("Footer Action")
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        DisposableEffect(Unit) {
                            mountCount += 1
                            onDispose { disposeCount += 1 }
                        }
                        var value by remember { mutableStateOf("note") }
                        latestText = value
                        TextField(
                            value = value,
                            onValueChange = { value = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("panel_fill_height_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Expected pinned mode at 640dp height", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)

        val input = composeRule.onNodeWithTag("panel_fill_height_input")
        val _ = input.performClick()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput("pad")
        composeRule.waitForIdle()
        assertEquals("notepad", latestText)

        composeRule.runOnIdle { containerHeight = 200.dp }
        composeRule.waitForIdle()
        assertTrue("Expected unified scroll when fillHeight panel shrinks to 200dp", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = input.assertIsFocused()
        input.performTextInput("!")
        composeRule.waitForIdle()
        assertEquals("notepad!", latestText)

        composeRule.runOnIdle { containerHeight = 640.dp }
        composeRule.waitForIdle()
        assertFalse("Expected pinned mode after expanding back to 640dp", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = input.assertIsFocused()
        assertEquals("notepad!", latestText)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun titledThemedBottomSheetPreservesTextFieldFocusAndIdentityAcrossCompactThreshold() {
        var sheetMaxHeight by mutableStateOf(640.dp)
        var observedUnifiedScroll by mutableStateOf(false)
        var mountCount = 0
        var disposeCount = 0
        var latestText = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 720.dp)) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Search Sheet",
                        subtitle = "Backed by ThemedToolPanel",
                        scrollableBody = true,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp),
                            ) {
                                Text("Apply")
                            }
                        },
                        modifier = Modifier.heightIn(max = sheetMaxHeight),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        DisposableEffect(Unit) {
                            mountCount += 1
                            onDispose { disposeCount += 1 }
                        }
                        var value by remember { mutableStateOf("query") }
                        latestText = value
                        TextField(
                            value = value,
                            onValueChange = { value = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("titled_sheet_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Expected pinned chrome on 640dp sheet", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)

        val input = composeRule.onNodeWithTag("titled_sheet_input")
        val _ = input.performClick()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput(" text")
        composeRule.waitForIdle()
        assertEquals("query text", latestText)

        composeRule.runOnIdle { sheetMaxHeight = 210.dp }
        composeRule.waitForIdle()
        assertTrue("Expected unified scroll when titled sheet shrinks to 210dp", observedUnifiedScroll)
        assertEquals("Titled sheet body must not remount on compact shrink", 1, mountCount)
        assertEquals("Titled sheet body must not dispose on compact shrink", 0, disposeCount)
        val _ = input.assertIsFocused()
        input.performTextInput("!")
        composeRule.waitForIdle()
        assertEquals("query text!", latestText)

        composeRule.runOnIdle { sheetMaxHeight = 640.dp }
        composeRule.waitForIdle()
        assertFalse("Expected pinned chrome after titled sheet expands back to 640dp", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = input.assertIsFocused()
        assertEquals("query text!", latestText)
    }

    @Test
    fun themedToolPanelDynamicFillHeightTogglePreservesIdentityAndFocusUnderDefaultTheme() {
        assertDynamicFillHeightTogglePreservesIdentityAndFocus(layout = LayoutPacks.ALL.first())
    }

    @Test
    fun themedToolPanelDynamicFillHeightTogglePreservesIdentityAndFocusUnderLcarsTheme() {
        assertDynamicFillHeightTogglePreservesIdentityAndFocus(layout = LayoutPacks.LCARS)
    }

    private fun assertDynamicFillHeightTogglePreservesIdentityAndFocus(layout: LayoutPack) {
        var containerHeight by mutableStateOf(680.dp)
        var fillHeight by mutableStateOf(true)
        var headerMountCount = 0
        var headerDisposeCount = 0
        var bodyMountCount = 0
        var bodyDisposeCount = 0
        var footerMountCount = 0
        var footerDisposeCount = 0
        var latestText = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(modifier = Modifier.size(width = 360.dp, height = containerHeight)) {
                    ThemedToolPanel(
                        title = "Dynamic FillHeight Panel",
                        subtitle = "Preserves slot identity across fillHeight toggles",
                        onClose = {},
                        scrollableBody = !fillHeight,
                        fillHeight = fillHeight,
                        headerActions = {
                            DisposableEffect(Unit) {
                                headerMountCount += 1
                                onDispose { headerDisposeCount += 1 }
                            }
                            Text("Act")
                        },
                        footer = {
                            DisposableEffect(Unit) {
                                footerMountCount += 1
                                onDispose { footerDisposeCount += 1 }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp),
                            ) {
                                Text("Footer Action")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        DisposableEffect(Unit) {
                            bodyMountCount += 1
                            onDispose { bodyDisposeCount += 1 }
                        }
                        var value by remember { mutableStateOf("cmd") }
                        latestText = value
                        TextField(
                            value = value,
                            onValueChange = { value = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dynamic_fill_height_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("Header should mount once (${layout.key})", 1, headerMountCount)
        assertEquals("Header should not dispose (${layout.key})", 0, headerDisposeCount)
        assertEquals("Body should mount once (${layout.key})", 1, bodyMountCount)
        assertEquals("Body should not dispose (${layout.key})", 0, bodyDisposeCount)
        assertEquals("Footer should mount once (${layout.key})", 1, footerMountCount)
        assertEquals("Footer should not dispose (${layout.key})", 0, footerDisposeCount)

        val input = composeRule.onNodeWithTag("dynamic_fill_height_input")
        val _ = input.performClick()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput(" 1")
        composeRule.waitForIdle()
        assertEquals("cmd 1", latestText)

        composeRule.runOnIdle {
            containerHeight = 420.dp
            fillHeight = false
        }
        composeRule.waitForIdle()
        assertEquals("Header must not remount when fillHeight becomes false (${layout.key})", 1, headerMountCount)
        assertEquals("Header must not dispose when fillHeight becomes false (${layout.key})", 0, headerDisposeCount)
        assertEquals("Body must not remount when fillHeight becomes false (${layout.key})", 1, bodyMountCount)
        assertEquals("Body must not dispose when fillHeight becomes false (${layout.key})", 0, bodyDisposeCount)
        assertEquals("Footer must not remount when fillHeight becomes false (${layout.key})", 1, footerMountCount)
        assertEquals("Footer must not dispose when fillHeight becomes false (${layout.key})", 0, footerDisposeCount)
        val _ = input.assertIsFocused()
        input.performTextInput("2")
        composeRule.waitForIdle()
        assertEquals("cmd 12", latestText)

        composeRule.runOnIdle {
            containerHeight = 680.dp
            fillHeight = true
        }
        composeRule.waitForIdle()
        assertEquals("Header must not remount when fillHeight returns to true (${layout.key})", 1, headerMountCount)
        assertEquals("Header must not dispose when fillHeight returns to true (${layout.key})", 0, headerDisposeCount)
        assertEquals("Body must not remount when fillHeight returns to true (${layout.key})", 1, bodyMountCount)
        assertEquals("Body must not dispose when fillHeight returns to true (${layout.key})", 0, bodyDisposeCount)
        assertEquals("Footer must not remount when fillHeight returns to true (${layout.key})", 1, footerMountCount)
        assertEquals("Footer must not dispose when fillHeight returns to true (${layout.key})", 0, footerDisposeCount)
        val _ = input.assertIsFocused()
        input.performTextInput("3")
        composeRule.waitForIdle()
        assertEquals("cmd 123", latestText)
    }

    @Test
    fun panelSpineContainerPreservesIdentityAndFocusAcrossFillHeightTogglesForLcarsElbow() {
        assertPanelSpineContainerFillHeightTogglePreservesIdentityAndFocus(
            spine = PanelSpineStyle.LCARS_ELBOW,
            layout = LayoutPacks.LCARS,
        )
    }

    @Test
    fun panelSpineContainerPreservesIdentityAndFocusAcrossFillHeightTogglesForArtDecoRule() {
        assertPanelSpineContainerFillHeightTogglePreservesIdentityAndFocus(
            spine = PanelSpineStyle.ART_DECO_RULE,
            layout = LayoutPacks.ALL.first(),
        )
    }

    private fun assertPanelSpineContainerFillHeightTogglePreservesIdentityAndFocus(
        spine: PanelSpineStyle,
        layout: LayoutPack,
    ) {
        var fillHeight by mutableStateOf(true)
        var mountCount = 0
        var disposeCount = 0
        var latestText = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                val accent = MaterialTheme.colorScheme.primary
                Box(modifier = Modifier.size(width = 360.dp, height = 400.dp)) {
                    PanelSpineContainer(
                        spine = spine,
                        accentColor = accent,
                        fillHeight = fillHeight,
                        modifier = Modifier.testTag("spine_toggle_container"),
                    ) { contentModifier ->
                        Column(modifier = contentModifier.fillMaxWidth()) {
                            DisposableEffect(Unit) {
                                mountCount += 1
                                onDispose { disposeCount += 1 }
                            }
                            var value by remember { mutableStateOf("spine") }
                            latestText = value
                            TextField(
                                value = value,
                                onValueChange = { value = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(72.dp)
                                    .testTag("spine_toggle_input"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("Expected single mount for $spine", 1, mountCount)
        assertEquals("Expected zero disposes for $spine", 0, disposeCount)
        val fillBounds = composeRule.onNodeWithTag("spine_toggle_container").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected $spine container to fill bounded height (~400dp) when fillHeight=true, got ${fillBounds.height}",
            fillBounds.height >= 390.dp,
        )

        val input = composeRule.onNodeWithTag("spine_toggle_input")
        val _ = input.performClick()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput("-a")
        composeRule.waitForIdle()
        assertEquals("spine-a", latestText)

        composeRule.runOnIdle { fillHeight = false }
        composeRule.waitForIdle()
        assertEquals("panelColumn must not remount for $spine on fillHeight=false", 1, mountCount)
        assertEquals("panelColumn must not dispose for $spine on fillHeight=false", 0, disposeCount)
        val wrapBounds = composeRule.onNodeWithTag("spine_toggle_container").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected $spine container to wrap content (< 200dp) when fillHeight=false, got ${wrapBounds.height}",
            wrapBounds.height < 200.dp,
        )
        val _ = input.assertIsFocused()
        input.performTextInput("-b")
        composeRule.waitForIdle()
        assertEquals("spine-a-b", latestText)

        composeRule.runOnIdle { fillHeight = true }
        composeRule.waitForIdle()
        assertEquals("panelColumn must not remount for $spine on fillHeight=true", 1, mountCount)
        assertEquals("panelColumn must not dispose for $spine on fillHeight=true", 0, disposeCount)
        val restoredBounds = composeRule.onNodeWithTag("spine_toggle_container").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected $spine container to refill bounded height (~400dp) when fillHeight=true, got ${restoredBounds.height}",
            restoredBounds.height >= 390.dp,
        )
        val _ = input.assertIsFocused()
        input.performTextInput("-c")
        composeRule.waitForIdle()
        assertEquals("spine-a-b-c", latestText)
    }

    @Test
    fun scriptDebugConsoleSheetPreservesCommandInputFocusAcross600dpThresholdUnderDefaultTheme() {
        assertScriptDebugConsoleSheetFocusAcross600dpThreshold(layout = LayoutPacks.ALL.first())
    }

    @Test
    fun scriptDebugConsoleSheetPreservesCommandInputFocusAcross600dpThresholdUnderLcarsTheme() {
        assertScriptDebugConsoleSheetFocusAcross600dpThreshold(layout = LayoutPacks.LCARS)
    }

    private fun assertScriptDebugConsoleSheetFocusAcross600dpThreshold(layout: LayoutPack) {
        var viewportHeight by mutableStateOf(680.dp)
        val sentPayloads = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(modifier = Modifier.size(width = 380.dp, height = viewportHeight)) {
                    ScriptDebugConsoleSheet(
                        state = ScriptDebugState(),
                        selectedObjectId = null,
                        onSelectObjectTab = {},
                        canInspectObject = { false },
                        onInspectObject = {},
                        onMuteObject = { _, _ -> },
                        onClearObject = {},
                        onClearAll = {},
                        mirrorToLocalChat = false,
                        onToggleMirrorToLocalChat = {},
                        clearOnClose = false,
                        onToggleClearOnClose = {},
                        onClose = {},
                        onSendCommand = { _, payload, _ ->
                            sentPayloads += payload
                            true
                        },
                        canSendCommands = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val input = composeRule.onNodeWithTag("script_debug_command_input")
        val _ = input.performClick()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput("status")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("status")

        // Simulate soft keyboard shrinking available height below the 600dp unified-scroll threshold.
        composeRule.runOnIdle { viewportHeight = 460.dp }
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput(" check")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("status check")

        // Restore height above 600dp and verify focus and continued text input remain intact.
        composeRule.runOnIdle { viewportHeight = 680.dp }
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        input.performTextInput("!")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("status check!")

        val _ = composeRule.onNodeWithTag("script_debug_send_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("status check!"), sentPayloads)
    }
}
