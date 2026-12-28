package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedToolPanel] and [ThemedBottomSheet]
 * automatically unpin header and footer chrome into a unified vertical scroll container when
 * bounded remaining body height falls below [COMPACT_CHROME_MIN_BODY_HEIGHT_DP], while preserving
 * pinned headers and footers on tall viewports.
 */
@RunWith(RobolectricTestRunner::class)
class ThemedToolPanelCompactHeightRobolectricTest {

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
    fun themedToolPanelNonCollapsibleRetainsTextFieldFocusAndStateAcrossCompactHeightTransition() {
        var containerHeight by mutableStateOf(420.dp)
        var observedUnifiedScroll by mutableStateOf(false)
        var observedText = ""
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = containerHeight)) {
                    ThemedToolPanel(
                        title = "Non-Collapsible Panel",
                        subtitle = "Switches between custom Layout and unified scroll Column",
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
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        DisposableEffect(Unit) {
                            mountCount++
                            onDispose { disposeCount++ }
                        }
                        var text by remember { mutableStateOf("") }
                        observedText = text
                        TextField(
                            value = text,
                            onValueChange = {
                                text = it
                                observedText = it
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("panel_non_collapsible_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Expected pinned Layout mode at 420dp height", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)

        val _ = composeRule.onNodeWithTag("panel_non_collapsible_input").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("panel_non_collapsible_input").assertIsFocused()
        composeRule.onNodeWithTag("panel_non_collapsible_input").performTextInput("alpha")
        composeRule.waitForIdle()
        assertEquals("alpha", observedText)

        // Shrink height so remaining body height drops below COMPACT_CHROME_MIN_BODY_HEIGHT_DP.
        composeRule.runOnIdle { containerHeight = 200.dp }
        composeRule.waitForIdle()

        assertTrue("Expected unified scroll mode at 200dp height", observedUnifiedScroll)
        assertEquals("Panel body must not remount across Layout -> Column transition", 1, mountCount)
        assertEquals("Panel body must not dispose across Layout -> Column transition", 0, disposeCount)
        val _ = composeRule.onNodeWithTag("panel_non_collapsible_input").assertIsFocused()
        composeRule.onNodeWithTag("panel_non_collapsible_input").performTextInput("-beta")
        composeRule.waitForIdle()
        assertEquals("alpha-beta", observedText)

        // Expand back to pinned Layout mode and verify focus and state stay intact.
        composeRule.runOnIdle { containerHeight = 420.dp }
        composeRule.waitForIdle()
        assertFalse("Expected pinned Layout mode again at 420dp height", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("panel_non_collapsible_input").assertIsFocused()
        assertEquals("alpha-beta", observedText)
    }

    @Test
    fun themedToolPanelFillHeightRetainsTextFieldFocusAndStateAcrossCompactHeightTransition() {
        var containerHeight by mutableStateOf(420.dp)
        var observedUnifiedScroll by mutableStateOf(false)
        var observedText = ""
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = containerHeight)) {
                    ThemedToolPanel(
                        title = "Fill-Height Panel",
                        subtitle = "Uses persistent Column across shouldUnpinChrome transitions",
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
                            mountCount++
                            onDispose { disposeCount++ }
                        }
                        var text by remember { mutableStateOf("") }
                        observedText = text
                        TextField(
                            value = text,
                            onValueChange = {
                                text = it
                                observedText = it
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("panel_fill_height_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Expected pinned Column mode at 420dp height", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)

        val _ = composeRule.onNodeWithTag("panel_fill_height_input").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("panel_fill_height_input").assertIsFocused()
        composeRule.onNodeWithTag("panel_fill_height_input").performTextInput("one")
        composeRule.waitForIdle()
        assertEquals("one", observedText)

        composeRule.runOnIdle { containerHeight = 200.dp }
        composeRule.waitForIdle()

        assertTrue("Expected unified scroll mode at 200dp height", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("panel_fill_height_input").assertIsFocused()
        composeRule.onNodeWithTag("panel_fill_height_input").performTextInput("-two")
        composeRule.waitForIdle()
        assertEquals("one-two", observedText)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun titledThemedBottomSheetRetainsTextFieldFocusAndStateAcrossCompactHeightTransition() {
        var sheetMaxHeight by mutableStateOf(460.dp)
        var observedUnifiedScroll by mutableStateOf(false)
        var observedText = ""
        var mountCount = 0
        var disposeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 520.dp)) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Titled Input Sheet",
                        subtitle = "Backed by ThemedToolPanel",
                        scrollableBody = true,
                        footer = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp),
                            ) {
                                Text("Sheet Submit")
                            }
                        },
                        modifier = Modifier.heightIn(max = sheetMaxHeight),
                    ) {
                        observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        DisposableEffect(Unit) {
                            mountCount++
                            onDispose { disposeCount++ }
                        }
                        var text by remember { mutableStateOf("") }
                        observedText = text
                        TextField(
                            value = text,
                            onValueChange = {
                                text = it
                                observedText = it
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("titled_sheet_ime_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Expected titled ThemedBottomSheet to stay pinned at 460dp", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)

        val _ = composeRule.onNodeWithTag("titled_sheet_ime_input").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("titled_sheet_ime_input").assertIsFocused()
        composeRule.onNodeWithTag("titled_sheet_ime_input").performTextInput("sheet")
        composeRule.waitForIdle()
        assertEquals("sheet", observedText)

        composeRule.runOnIdle { sheetMaxHeight = 200.dp }
        composeRule.waitForIdle()

        assertTrue("Expected titled ThemedBottomSheet to activate unified scroll at 200dp", observedUnifiedScroll)
        assertEquals(1, mountCount)
        assertEquals(0, disposeCount)
        val _ = composeRule.onNodeWithTag("titled_sheet_ime_input").assertIsFocused()
        composeRule.onNodeWithTag("titled_sheet_ime_input").performTextInput(" ok")
        composeRule.waitForIdle()
        assertEquals("sheet ok", observedText)
    }
}
