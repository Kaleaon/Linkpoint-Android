package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.ui.components.SEGMENTED_OPTION_ICON_SIZE_DP
import app.linkpoint.viewer.ui.components.SegmentedOptionWidthSpec
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.computeSegmentedSelectorWidthBudgetDp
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SegmentedScrollAndAdaptiveDialogRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleRestartRecord(id: String = "alert:restart:adaptive"): NotificationRecord = NotificationRecord(
        id = id,
        category = NotificationCategory.ALERTS,
        kind = NotificationKind.SIMULATOR_ALERT,
        title = "Simulator Alert",
        body = "This region will restart shortly. Teleport to a safe region before the timer expires.",
        timestampMs = 1_000_000L,
        status = NotificationStatus.UNREAD,
        sessionBound = true,
    )

    private fun sampleRestartState(): RegionRestartState = RegionRestartState(
        regionName = "Caledon Oxbridge",
        restartAtMs = 1_000_000L + 180_000L,
        rawMessage = "This region will restart shortly.",
        notificationId = "alert:restart:adaptive",
        updatedAtMs = 1_000_000L,
    )

    private fun sampleLandmarks(): List<RegionRestartLandmarkOption> = listOf(
        RegionRestartLandmarkOption(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Bay City Harbor",
            isFavorite = true,
        ),
    )

    private fun assertTextNotEllipsized(label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = composeRule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
        val getTextLayoutResult = node.config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected text layout action for '$label'", getTextLayoutResult.action?.invoke(layouts) == true)
        assertTrue("Expected text layout result for '$label'", layouts.isNotEmpty())
        val layout = layouts.first()
        assertEquals("Expected single-line layout for '$label'", 1, layout.lineCount)
        assertFalse(
            "Expected '$label' to render without ellipsis",
            layout.isLineEllipsized(0),
        )
        assertFalse(
            "Expected '$label' to render without vertical overflow",
            layout.didOverflowHeight,
        )
        assertEquals(
            "Expected '$label' to render all characters without clipping",
            label.length,
            layout.getLineEnd(0, visibleEnd = true),
        )
    }

    @Test
    fun computeSegmentedSelectorWidthBudgetIncludesIconPromptBadgeAndSpacing() {
        val withoutExtras = computeSegmentedSelectorWidthBudgetDp(
            optionSpecs = listOf(
                SegmentedOptionWidthSpec(textWidthDp = 40.dp),
                SegmentedOptionWidthSpec(textWidthDp = 80.dp),
                SegmentedOptionWidthSpec(textWidthDp = 30.dp),
            ),
            segStyle = SegStyle.FILL,
            isPipBoy = false,
            innerPadding = 4.dp,
            itemSpacing = 4.dp,
            horizontalItemPad = 12.dp,
            compactSpacing = 4.dp,
        )
        // maxSegment = 24 + 80 + 1 = 105; total = 8 + 8 + 315 = 331.dp
        assertEquals(331.dp, withoutExtras)

        val withIconAndBadge = computeSegmentedSelectorWidthBudgetDp(
            optionSpecs = listOf(
                SegmentedOptionWidthSpec(textWidthDp = 40.dp, hasIcon = true),
                SegmentedOptionWidthSpec(textWidthDp = 80.dp, hasIcon = true, badgeWidthDp = 22.dp),
                SegmentedOptionWidthSpec(textWidthDp = 30.dp, hasIcon = true),
            ),
            segStyle = SegStyle.FILL,
            isPipBoy = false,
            innerPadding = 4.dp,
            itemSpacing = 4.dp,
            horizontalItemPad = 12.dp,
            compactSpacing = 4.dp,
        )
        // maxSegment adds icon (18 + 4 = 22) + badge (4 + 22 = 26) = +48 per slot -> +144 total
        assertEquals(
            withoutExtras + (SEGMENTED_OPTION_ICON_SIZE_DP + 4.dp + 4.dp + 22.dp) * 3,
            withIconAndBadge,
        )

        val withPipBoyPrompt = computeSegmentedSelectorWidthBudgetDp(
            optionSpecs = listOf(
                SegmentedOptionWidthSpec(textWidthDp = 40.dp),
                SegmentedOptionWidthSpec(textWidthDp = 80.dp),
                SegmentedOptionWidthSpec(textWidthDp = 30.dp),
            ),
            segStyle = SegStyle.FILL,
            isPipBoy = true,
            innerPadding = 0.dp,
            itemSpacing = 0.dp,
            horizontalItemPad = 10.dp,
            compactSpacing = 4.dp,
            pipBoyPromptWidthDp = 14.dp,
        )
        // maxSegment = 20 + 14 + 80 + 1 = 115; total = 345.dp
        assertEquals(345.dp, withPipBoyPrompt)
    }

    @Test
    fun shouldScrollSegmentedSubViewBarRespectsContentWidthBudgetAndPipBoyChrome() {
        // Content budget exceeding panel width forces scroll even for 3 tabs on 412dp phone at 1.0x
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 412.dp,
                panelWidthDp = 380.dp,
                fontScale = 1.0f,
                contentWidthBudgetDp = 396.dp,
            ),
        )
        // Content budget fitting inside panel width keeps equal-width slots
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 480.dp,
                panelWidthDp = 480.dp,
                fontScale = 1.0f,
                contentWidthBudgetDp = 340.dp,
            ),
        )
        // Pip-Boy chrome uses content budget instead of SegStyle.PIVOT / wideTrackedText auto-scroll
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 480.dp,
                panelWidthDp = 480.dp,
                fontScale = 1.0f,
                wideTrackedText = true,
                isPipBoy = true,
                contentWidthBudgetDp = 360.dp,
            ),
        )
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.TEXT,
                windowWidthDp = 480.dp,
                panelWidthDp = 380.dp,
                fontScale = 1.0f,
                wideTrackedText = false,
                isPipBoy = true,
                contentWidthBudgetDp = 410.dp,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun gridSplashAndInventoryLinkThreeTabBarsScrollWithoutEllipsisOn360dpPhone() {
        val horizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(328.dp)) {
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(value = "splash", label = "Splash", icon = Icons.Filled.Public, testTag = "gs_splash"),
                            ThemedSegmentedOption(value = "dest", label = "Destinations", icon = LinkpointIcons.World.Compass, testTag = "gs_dest"),
                            ThemedSegmentedOption(value = "info", label = "Info", icon = LinkpointIcons.Status.Info, testTag = "gs_info"),
                        ),
                        selectedValue = "splash",
                        onSelect = {},
                        compact = true,
                    )
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(value = "find", label = "Find Links (12)", testTag = "ilm_find"),
                            ThemedSegmentedOption(value = "replace", label = "Replace", testTag = "ilm_replace"),
                            ThemedSegmentedOption(value = "broken", label = "Broken Links (4)", testTag = "ilm_broken"),
                        ),
                        selectedValue = "find",
                        onSelect = {},
                        compact = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(horizontalScrollMatcher).assertCountEquals(2)
        assertTextNotEllipsized("Destinations")
        assertTextNotEllipsized("Broken Links (4)")
    }

    @Test
    fun profileExtrasAndBuildAlignThreeTabBarsRenderUnclippedAt130PercentFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Column(modifier = Modifier.width(380.dp)) {
                        ThemedSegmentedSelector(
                            options = listOf(
                                ThemedSegmentedOption(value = "about", label = "About", icon = LinkpointIcons.Status.Info, testTag = "prof_about"),
                                ThemedSegmentedOption(value = "classifieds", label = "Classifieds", icon = LinkpointIcons.Comms.GroupNotice, testTag = "prof_classifieds"),
                                ThemedSegmentedOption(value = "notes", label = "Notes", icon = LinkpointIcons.Action.RenameAnnotate, testTag = "prof_notes"),
                            ),
                            selectedValue = "about",
                            onSelect = {},
                            compact = true,
                        )
                        ThemedSegmentedSelector(
                            options = listOf(
                                ThemedSegmentedOption(value = "flush", label = "Flush", testTag = "align_flush"),
                                ThemedSegmentedOption(value = "stack", label = "Stack", testTag = "align_stack"),
                                ThemedSegmentedOption(value = "distribute", label = "Distribute", testTag = "align_distribute"),
                            ),
                            selectedValue = "flush",
                            onSelect = {},
                            compact = true,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTextNotEllipsized("Classifieds")
        assertTextNotEllipsized("Distribute")
    }

    @Test
    fun pipBoyThreeTabBarAccountsForPromptPrefixAndTrackingWithoutClipping() {
        val horizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                Box(modifier = Modifier.width(360.dp)) {
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(value = "splash", label = "Splash", icon = Icons.Filled.Public, testTag = "pb_splash"),
                            ThemedSegmentedOption(value = "dest", label = "Destinations", icon = LinkpointIcons.World.Compass, testTag = "pb_dest"),
                            ThemedSegmentedOption(value = "info", label = "Info", icon = LinkpointIcons.Status.Info, testTag = "pb_info"),
                        ),
                        selectedValue = "dest",
                        onSelect = {},
                        compact = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(horizontalScrollMatcher).assertCountEquals(1)
        assertTextNotEllipsized("DESTINATIONS")
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun shortThreeTabBarKeepsEqualWeightNonScrollingSlotsOnWidePanel() {
        val horizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.width(480.dp)) {
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(value = "flush", label = "Flush", testTag = "wide_flush"),
                            ThemedSegmentedOption(value = "stack", label = "Stack", testTag = "wide_stack"),
                            ThemedSegmentedOption(value = "distribute", label = "Distribute", testTag = "wide_distribute"),
                        ),
                        selectedValue = "flush",
                        onSelect = {},
                        compact = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(horizontalScrollMatcher).assertCountEquals(0)
        val flushWidth = composeRule.onNodeWithTag("wide_flush").getUnclippedBoundsInRoot().width
        val stackWidth = composeRule.onNodeWithTag("wide_stack").getUnclippedBoundsInRoot().width
        val distWidth = composeRule.onNodeWithTag("wide_distribute").getUnclippedBoundsInRoot().width
        assertTrue(
            "Expected equal-width slots (flush=$flushWidth, stack=$stackWidth, dist=$distWidth)",
            kotlin.math.abs((flushWidth - stackWidth).value) <= 2f &&
                kotlin.math.abs((stackWidth - distWidth).value) <= 2f,
        )
    }

    @Test
    fun themedSegmentedSelectorMeasuresSafelyInsideIntrinsicSizeMinParent() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Column(modifier = Modifier.width(IntrinsicSize.Min).height(IntrinsicSize.Min)) {
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(value = "a", label = "Alpha", testTag = "intrinsic_a"),
                            ThemedSegmentedOption(value = "b", label = "Beta", testTag = "intrinsic_b"),
                            ThemedSegmentedOption(value = "c", label = "Gamma", testTag = "intrinsic_c"),
                        ),
                        selectedValue = "a",
                        onSelect = {},
                        compact = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("intrinsic_a").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("intrinsic_b").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("intrinsic_c").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun systemDialogQueueBadgeKeepsPositiveWidthAndButtonsStackAt150And200PercentFontScale() {
        var fontScale by mutableFloatStateOf(1.5f)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RegionRestartEvacuationSheet(
                        record = sampleRestartRecord("alert:restart:scale:$fontScale"),
                        restartState = sampleRestartState(),
                        landmarks = sampleLandmarks(),
                        queueSize = 4,
                        onTeleportToLandmark = {},
                        onTeleportHome = {},
                        onStay = {},
                        onDismiss = {},
                    )
                }
            }
        }

        for (scale in listOf(1.5f, 2.0f)) {
            fontScale = scale
            composeRule.waitForIdle()
            val badgeBounds = composeRule.onNodeWithTag("system_dialog_queue_badge")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected system_dialog_queue_badge to keep positive width at ${scale}x, was ${badgeBounds.width}",
                badgeBounds.width > 18.dp,
            )

            val homeNode = composeRule.onNodeWithTag("region_restart_teleport_home")
            val stayNode = composeRule.onNodeWithTag("region_restart_stay")
            val _ = stayNode
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = homeNode.assertHeightIsAtLeast(48.dp)

            val homeBounds = homeNode.getUnclippedBoundsInRoot()
            val stayBounds = stayNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected landmark secondary actions to stack vertically at ${scale}x (home.bottom=${homeBounds.bottom}, stay.top=${stayBounds.top})",
                stayBounds.top >= homeBounds.bottom,
            )
            assertTrue(
                "Expected stacked buttons to match full width at ${scale}x (home=${homeBounds.width}, stay=${stayBounds.width})",
                kotlin.math.abs((homeBounds.width - stayBounds.width).value) <= 2f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun systemDialogQueueBadgeAndNonLandmarkButtonsStackAt200PercentFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RegionRestartEvacuationSheet(
                        record = sampleRestartRecord("alert:restart:2x"),
                        restartState = sampleRestartState(),
                        landmarks = emptyList(),
                        queueSize = 5,
                        onTeleportToLandmark = {},
                        onTeleportHome = {},
                        onStay = {},
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val badgeBounds = composeRule.onNodeWithTag("system_dialog_queue_badge")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected system_dialog_queue_badge positive width at 2.0x, was ${badgeBounds.width}",
            badgeBounds.width > 18.dp,
        )

        val stayNode = composeRule.onNodeWithTag("region_restart_stay")
        val dismissNode = composeRule.onNodeWithTag("region_restart_dismiss")
        val _ = dismissNode
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = stayNode.assertHeightIsAtLeast(48.dp)
        val stayBounds = stayNode.getUnclippedBoundsInRoot()
        val dismissBounds = dismissNode.getUnclippedBoundsInRoot()

        assertTrue(
            "Expected non-landmark secondary actions to stack vertically at 2.0x (stay.bottom=${stayBounds.bottom}, dismiss.top=${dismissBounds.top})",
            dismissBounds.top >= stayBounds.bottom,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun regionRestartEvacuationButtonsStackVerticallyOn320dpPhone() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                RegionRestartEvacuationSheet(
                    record = sampleRestartRecord("alert:restart:320dp"),
                    restartState = sampleRestartState(),
                    landmarks = sampleLandmarks(),
                    queueSize = 3,
                    onTeleportToLandmark = {},
                    onTeleportHome = {},
                    onStay = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val homeNode = composeRule.onNodeWithTag("region_restart_teleport_home")
        val stayNode = composeRule.onNodeWithTag("region_restart_stay")
        val _ = stayNode
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = homeNode.assertHeightIsAtLeast(48.dp)
        val homeBounds = homeNode.getUnclippedBoundsInRoot()
        val stayBounds = stayNode.getUnclippedBoundsInRoot()

        assertTrue(
            "Expected buttons to stack vertically on 320dp phone (home.bottom=${homeBounds.bottom}, stay.top=${stayBounds.top})",
            stayBounds.top >= homeBounds.bottom,
        )
    }
}
