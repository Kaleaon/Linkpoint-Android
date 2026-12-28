package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.data.navigationLayoutSettings
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsNavigationLayoutPanelComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hostUpdatesPresetsAndResetPersistAndEmitImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)

        host.applyNavigationLayoutPreset(NavigationLayoutPreset.EXPLORER)
        assertEquals(NavigationLayoutPreset.EXPLORER.toSettings(), host.navigationLayoutSettings.value)
        assertEquals(NavigationLayoutPreset.EXPLORER.toSettings(), host.prefs.navigationLayoutSettings)

        host.updateNavigationLayoutSettings { it.toggleHidden(NavigationLayoutSettings.KEY_OUTFITS) }
        assertTrue(host.navigationLayoutSettings.value.isHidden(NavigationLayoutSettings.KEY_OUTFITS))
        assertTrue(host.prefs.navigationLayoutSettings.isHidden(NavigationLayoutSettings.KEY_OUTFITS))

        host.resetNavigationLayoutSettings()
        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        assertEquals(NavigationLayoutSettings.DEFAULT, host.prefs.navigationLayoutSettings)
    }

    @Test
    fun panelExposes48dpControlsCustomActionsPoliteAnnouncementsPresetsSwapAndUndoReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        composeRule.setContent {
            val snackbarHost = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHost) {
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            SettingsNavigationLayoutPanel(
                                host = host,
                                accentColor = Color(0xFF3399FF),
                                collapsible = true,
                                expanded = true,
                                onToggleExpanded = {},
                                collapseToggleTestTag = "settings_nav_layout_header",
                            )
                        }
                        LinkpointSnackbarHost(
                            hostState = snackbarHost,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Verify all 13 rows render (including Groups), default labels match compact vs rail/overflow,
        // and protected destinations disable Hide while keeping >=48.dp targets.
        val compactStatus = app.getString(R.string.settings_nav_layout_status_compact_bar)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)

        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_inventory")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(compactStatus, substring = true)))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(moreHubStatus, substring = true)))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_visibility_groups")
            .performScrollTo()
            .assertIsEnabled()

        val worldVis = composeRule.onNodeWithTag("settings_nav_layout_visibility_world")
        val _ = worldVis.performScrollTo()
        val _ = worldVis.assertIsNotEnabled()
        val _ = worldVis.assertWidthIsAtLeast(48.dp)
        val _ = worldVis.assertHeightIsAtLeast(48.dp)

        val moreVis = composeRule.onNodeWithTag("settings_nav_layout_visibility_more")
        val _ = moreVis.performScrollTo()
        val _ = moreVis.assertIsNotEnabled()

        // Verify row CustomAccessibilityActions are registered
        val radarNode = composeRule.onNodeWithTag("settings_nav_layout_row_radar").fetchSemanticsNode()
        val customActions = radarNode.config.getOrElseNullable(SemanticsActions.CustomActions) { null }
        assertNotNull("Destination row must expose CustomAccessibilityAction entries", customActions)
        assertTrue(
            "Non-protected middle row must expose Move Up, Move Down, Swap, and Hide custom actions",
            (customActions?.size ?: 0) >= 4,
        )

        // Verify >=48.dp controls and Move Up behavior + polite live announcement
        // Default index of radar is 5; moving up places it at index 4 (swapping with inventory).
        val radarMoveUp = composeRule.onNodeWithTag("settings_nav_layout_move_up_radar")
        val _ = radarMoveUp.performScrollTo()
        val _ = radarMoveUp.assertWidthIsAtLeast(48.dp)
        val _ = radarMoveUp.assertHeightIsAtLeast(48.dp)
        val _ = radarMoveUp.assertIsEnabled()
        val _ = radarMoveUp.performClick()
        composeRule.waitForIdle()

        assertEquals(4, host.navigationLayoutSettings.value.destinationOrder.indexOf("radar"))
        assertEquals(5, host.navigationLayoutSettings.value.destinationOrder.indexOf("inventory"))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .assertTextContains("Radar", substring = true)

        // Verify Swap flow (Swap Radar at index 4 with Groups at index 6)
        val radarSwap = composeRule.onNodeWithTag("settings_nav_layout_swap_radar")
        val _ = radarSwap.performScrollTo()
        val _ = radarSwap.assertWidthIsAtLeast(48.dp)
        val _ = radarSwap.assertHeightIsAtLeast(48.dp)
        val _ = radarSwap.performClick()
        composeRule.waitForIdle()

        val groupsSwap = composeRule.onNodeWithTag("settings_nav_layout_swap_groups")
        val _ = groupsSwap.performScrollTo()
        val _ = groupsSwap.performClick()
        composeRule.waitForIdle()

        assertEquals(4, host.navigationLayoutSettings.value.destinationOrder.indexOf("groups"))
        assertEquals(6, host.navigationLayoutSettings.value.destinationOrder.indexOf("radar"))

        // Verify Hide/Show toggle on non-protected destination
        val parcelVis = composeRule.onNodeWithTag("settings_nav_layout_visibility_parcel")
        val _ = parcelVis.performScrollTo()
        val _ = parcelVis.assertIsEnabled()
        val _ = parcelVis.performClick()
        composeRule.waitForIdle()
        assertTrue(host.navigationLayoutSettings.value.isHidden("parcel"))

        // Verify Workflow Preset chip
        val socialPresetChip = composeRule.onNodeWithTag("settings_nav_layout_preset_social")
        val _ = socialPresetChip.performScrollTo()
        val _ = socialPresetChip.assertHeightIsAtLeast(48.dp)
        val _ = socialPresetChip.performClick()
        composeRule.waitForIdle()
        assertEquals(NavigationLayoutPreset.SOCIAL.toSettings(), host.navigationLayoutSettings.value)

        // Verify Reset with Undo snackbar restores prior snapshot
        val snapshotBeforeReset = host.navigationLayoutSettings.value
        assertFalse(snapshotBeforeReset.isDefault)

        val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.assertHeightIsAtLeast(48.dp)
        val _ = resetButton.assertIsEnabled()
        val _ = resetButton.performClick()
        composeRule.waitForIdle()

        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)

        val undoLabel = app.getString(R.string.shell_undo_action)
        val undoButton = composeRule.onNodeWithText(undoLabel)
        val _ = undoButton.assertIsDisplayed()
        val _ = undoButton.performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Tapping Undo must restore the pre-reset NavigationLayoutSettings snapshot",
            snapshotBeforeReset,
            host.navigationLayoutSettings.value,
        )
    }

    @Test
    fun compactSlotChipsAndLivePreviewUpdateImmediatelyAndHandleFewerVisibleItems() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(host)

        // Verify 4, 5, and 6 slot chips have >=48.dp touch targets and update state + preview
        for (slots in listOf(4, 5, 6)) {
            val chip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_$slots")
            val _ = chip.performScrollTo()
            val _ = chip.assertHeightIsAtLeast(48.dp)
            val _ = chip.performClick()
            composeRule.waitForIdle()

            assertEquals(slots, host.navigationLayoutSettings.value.compactPrimarySlots)
            assertEquals(slots, host.prefs.navigationLayoutSettings.compactPrimarySlots)
            val expectedAnnouncement = app.resources.getQuantityString(
                R.plurals.settings_nav_layout_announce_compact_slots,
                slots,
                slots,
            )
            val _ = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
                .assertTextEquals(expectedAnnouncement)

            val expectedPreviewKeys = host.navigationLayoutSettings.value.compactDestinationOrder()
            assertEquals(slots, expectedPreviewKeys.size)
            val _ = composeRule.onNodeWithTag("settings_nav_layout_compact_preview").performScrollTo()
            for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
                val expectedCount = if (key in expectedPreviewKeys) 1 else 0
                assertEquals(
                    "Preview item presence mismatch for $key at $slots slots",
                    expectedCount,
                    composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                        .fetchSemanticsNodes().size,
                )
            }
        }

        // Edge case: hide enough destinations that fewer than compactPrimarySlots remain visible
        val allHideable = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER
            .filterNot { NavigationLayoutSettings.isProtectedDestination(it) }
            .drop(1) // Leave 1 hideable + 2 protected = 3 visible (< 6 compactPrimarySlots)
        host.updateNavigationLayoutSettings { current ->
            allHideable.fold(current) { acc, key -> acc.withHidden(key, true) }
        }
        composeRule.waitForIdle()

        val reducedCompactOrder = host.navigationLayoutSettings.value.compactDestinationOrder()
        assertEquals(3, reducedCompactOrder.size)
        assertTrue(NavigationLayoutSettings.KEY_WORLD in reducedCompactOrder)
        assertTrue(NavigationLayoutSettings.KEY_MORE in reducedCompactOrder)
        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedCount = if (key in reducedCompactOrder) 1 else 0
            assertEquals(
                "Preview must omit hidden destinations without empty placeholders for $key",
                expectedCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }
    }

    @Test
    fun swapShowsExplicitStatusTextClearsOnSlotOrPresetChangeAndInlineFeedbackUpdatesLowerRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(host)

        val swapStatusLabel = app.getString(R.string.settings_nav_layout_status_swap_source)

        // Start swap on a protected row ("world") to verify explicit swap text overrides status
        val worldSwap = composeRule.onNodeWithTag("settings_nav_layout_swap_world")
        val _ = worldSwap.performScrollTo()
        val _ = worldSwap.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_world")
            .assertTextEquals(swapStatusLabel)

        // Changing compact slots must clear pendingSwapKey and restore normal status text
        val slots4Chip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_4")
        val _ = slots4Chip.performScrollTo()
        val _ = slots4Chip.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_world")
            .assertTextEquals(app.getString(R.string.settings_nav_layout_status_protected))

        // Start swap again, then verify preset change clears pendingSwapKey
        val _ = worldSwap.performScrollTo()
        val _ = worldSwap.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_world")
            .assertTextEquals(swapStatusLabel)

        val builderPreset = composeRule.onNodeWithTag("settings_nav_layout_preset_builder")
        val _ = builderPreset.performScrollTo()
        val _ = builderPreset.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_world")
            .assertTextEquals(app.getString(R.string.settings_nav_layout_status_protected))

        // Perform an action on a lower row ("mute_list") and verify inline row feedback renders
        // without adding a second LiveRegion polite announcer
        val muteMoveUp = composeRule.onNodeWithTag("settings_nav_layout_move_up_mute_list")
        val _ = muteMoveUp.performScrollTo()
        val _ = muteMoveUp.performClick()
        composeRule.waitForIdle()

        val inlineFeedback = composeRule.onNodeWithTag("settings_nav_layout_row_feedback_mute_list")
        val _ = inlineFeedback.performScrollTo()
        val _ = inlineFeedback.assertIsDisplayed()
        val _ = inlineFeedback.assertTextContains("Moved", substring = true)

        val inlineNode = inlineFeedback.fetchSemanticsNode()
        assertFalse(
            "Inline row feedback must not declare a duplicate LiveRegion",
            SemanticsProperties.LiveRegion in inlineNode.config,
        )
        val liveAnnouncerNode = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .fetchSemanticsNode()
        assertTrue(
            "settings_nav_layout_live_announcement must remain the polite LiveRegion announcer",
            SemanticsProperties.LiveRegion in liveAnnouncerNode.config,
        )
    }

    @Test
    fun resetUndoUpdatesLiveAnnouncementToRestoredMessage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(host)

        // Mutate layout so Reset is enabled
        val slots5Chip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_5")
        val _ = slots5Chip.performScrollTo()
        val _ = slots5Chip.performClick()
        composeRule.waitForIdle()
        assertEquals(5, host.navigationLayoutSettings.value.compactPrimarySlots)

        // Click Reset -> announcement shows reset message
        val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .assertTextEquals(app.getString(R.string.settings_nav_layout_reset_undo))

        // Click Undo -> restores 5 slots AND updates liveAnnouncement to restored message
        val undoLabel = app.getString(R.string.shell_undo_action)
        val undoButton = composeRule.onNodeWithText(undoLabel)
        val _ = undoButton.assertIsDisplayed()
        val _ = undoButton.performClick()
        composeRule.waitForIdle()

        assertEquals(5, host.navigationLayoutSettings.value.compactPrimarySlots)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .assertTextEquals(app.getString(R.string.settings_nav_layout_announce_reset_restored))
    }

    @Test
    fun wideRailModeShowsWidePreviewHidesCompactSlotsAndUpdatesRowStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(
            host = host,
            effectiveNavChrome = NavChrome.COMPACT_DOCK,
            useWideRail = true,
        )

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_wide_rail_preview_title))
            .assertIsDisplayed()
        assertEquals(
            "Compact slot chips must not render when wide rail is active",
            0,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size,
        )

        val expectedWideKeys = host.navigationLayoutSettings.value.wideDestinationOrder().toSet()
        assertEquals(6, expectedWideKeys.size)
        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedCount = if (key in expectedWideKeys) 1 else 0
            assertEquals(
                "Wide rail preview presence mismatch for $key",
                expectedCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }

        val wideRailStatus = app.getString(R.string.settings_nav_layout_status_wide_rail)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)
        val railOnlyStatus = app.getString(R.string.settings_nav_layout_status_rail_only)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_chat")
            .performScrollTo()
            .assertTextEquals(wideRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(wideRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_outfits")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        assertEquals(
            "Off-rail destinations in WIDE_RAIL mode must never display 'Wide rail & overflow'",
            0,
            composeRule.onAllNodes(hasText(railOnlyStatus)).fetchSemanticsNodes().size,
        )

        // Switching to SOCIAL preset keeps wide rail preview at 6 items and updates status labels.
        val socialPresetChip = composeRule.onNodeWithTag("settings_nav_layout_preset_social")
        val _ = socialPresetChip.performScrollTo()
        val _ = socialPresetChip.performClick()
        composeRule.waitForIdle()

        val socialWideKeys = NavigationLayoutPreset.SOCIAL.toSettings().wideDestinationOrder().toSet()
        assertEquals(6, socialWideKeys.size)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(wideRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        assertEquals(
            "Off-rail destinations in WIDE_RAIL mode under presets must never display 'Wide rail & overflow'",
            0,
            composeRule.onAllNodes(hasText(railOnlyStatus)).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun pivotChromeShowsPivotPreviewHidesCompactSlotsAndDistinguishesOverflowRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(
            host = host,
            effectiveNavChrome = NavChrome.TOP_PIVOT,
            useWideRail = false,
        )

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_pivot_preview_title))
            .assertIsDisplayed()
        assertEquals(
            "Compact slot chips must not render when pivot chrome is active",
            0,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size,
        )

        val expectedPivotKeys = NavDestination.COMPACT_PIVOT_ITEMS
            .map { NavigationLayoutSettings.normalizeKey(it.name) }
            .toSet()
        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedCount = if (key in expectedPivotKeys) 1 else 0
            assertEquals(
                "Pivot preview presence mismatch for $key",
                expectedCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }

        val pivotStatus = app.getString(R.string.settings_nav_layout_status_pivot_bar)
        val pivotOverflowStatus = app.getString(R.string.settings_nav_layout_status_pivot_overflow)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_radar")
            .performScrollTo()
            .assertTextEquals(pivotStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(pivotOverflowStatus)
    }

    @Test
    fun narrowCompactPreviewUsesShortLabelsWithFullTalkBackSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        // Default w411dp viewport inside panel padding yields < 400dp preview width,
        // where compactShortLabelRes ("Inv") fits without clipping while exposing full "Inventory".
        setPanelContent(
            host = host,
            effectiveNavChrome = NavChrome.COMPACT_DOCK,
            useWideRail = false,
            containerWidthDp = 390.dp,
        )

        val inventoryShortLabel = app.getString(NavDestination.INVENTORY.compactShortLabelRes)
        val inventoryFullLabel = app.getString(NavDestination.INVENTORY.labelRes)
        val previewItem = composeRule.onNodeWithTag("settings_nav_layout_compact_preview_item_inventory")
        val _ = previewItem.assertTextEquals(inventoryShortLabel)

        val itemNode = previewItem.fetchSemanticsNode()
        val contentDescriptions = itemNode.config.getOrNull(SemanticsProperties.ContentDescription)
        assertTrue(
            "Abbreviated compact preview item must expose full destination name for TalkBack (got $contentDescriptions)",
            contentDescriptions?.any { it == inventoryFullLabel } == true,
        )
    }

    @Test
    fun highFontScaleAndMonospacePackEnableHorizontalScrollWithFullLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        val monospaceLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }
        setPanelContent(
            host = host,
            effectiveNavChrome = NavChrome.BOTTOM_TERMINAL,
            useWideRail = false,
            layoutPack = monospaceLayout,
            fontScale = 1.75f,
        )

        val previewRowNode = composeRule.onNodeWithTag("settings_nav_layout_compact_preview_row")
            .fetchSemanticsNode()
        assertNotNull(
            "High font scale and monospace layout pack must trigger horizontal overflow scrolling",
            previewRowNode.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange),
        )

        val inventoryFullLabel = app.getString(NavDestination.INVENTORY.labelRes)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_compact_preview_item_inventory")
            .assertTextEquals(inventoryFullLabel)
    }

    @Test
    fun liveAnnouncementKeepsSinglePersistentPoliteNodeAcrossFirstEdit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(host)

        val initialNode = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .fetchSemanticsNode()
        assertEquals(
            "Initial live announcement node must declare LiveRegionMode.Polite",
            LiveRegionMode.Polite,
            initialNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        val radarMoveUp = composeRule.onNodeWithTag("settings_nav_layout_move_up_radar")
        val _ = radarMoveUp.performScrollTo()
        val _ = radarMoveUp.performClick()
        composeRule.waitForIdle()

        val afterFirstEditNode = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .fetchSemanticsNode()
        assertEquals(
            "First edit must update the same mounted polite live-region semantics node in place",
            initialNode.id,
            afterFirstEditNode.id,
        )
        assertEquals(
            "Live announcement node must retain LiveRegionMode.Polite after edit",
            LiveRegionMode.Polite,
            afterFirstEditNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )
        val descriptions = afterFirstEditNode.config.getOrNull(SemanticsProperties.ContentDescription)
        assertTrue(
            "Live announcement contentDescription must update on first edit (got $descriptions)",
            descriptions?.any { it.contains("Radar") } == true,
        )
    }

    private fun setPanelContent(
        host: app.linkpoint.viewer.ViewerHost,
        effectiveNavChrome: NavChrome = NavChrome.COMPACT_DOCK,
        useWideRail: Boolean = false,
        layoutPack: LayoutPack = LayoutPacks.DEFAULT,
        fontScale: Float? = null,
        containerWidthDp: Dp? = null,
    ) {
        composeRule.setContent {
            val snackbarHost = remember { SnackbarHostState() }
            val baseDensity = LocalDensity.current
            val resolvedDensity = if (fontScale != null) {
                Density(density = baseDensity.density, fontScale = fontScale)
            } else {
                baseDensity
            }
            CompositionLocalProvider(LocalDensity provides resolvedDensity) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHost) {
                        val rootModifier = if (containerWidthDp != null) {
                            Modifier.width(containerWidthDp)
                        } else {
                            Modifier.fillMaxSize()
                        }
                        Box(rootModifier) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                SettingsNavigationLayoutPanel(
                                    host = host,
                                    accentColor = Color(0xFF3399FF),
                                    collapsible = true,
                                    expanded = true,
                                    onToggleExpanded = {},
                                    collapseToggleTestTag = "settings_nav_layout_header",
                                    effectiveNavChrome = effectiveNavChrome,
                                    useWideRail = useWideRail,
                                )
                            }
                            LinkpointSnackbarHost(
                                hostState = snackbarHost,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }
}
