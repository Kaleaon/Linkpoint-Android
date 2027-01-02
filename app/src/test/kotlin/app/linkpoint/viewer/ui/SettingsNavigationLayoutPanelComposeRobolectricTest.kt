package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.KEY_COMPACT_GROUPS_SLOT
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.compactGroupsSlot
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
import java.util.UUID
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
class SettingsNavigationLayoutPanelComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

        // Verify all 12 rows render (including Groups, excluding Radar), default labels match
        // compact vs rail/overflow, and protected destinations disable Hide while keeping >=48.dp targets.
        val compactStatus = app.getString(R.string.settings_nav_layout_status_compact_bar)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)

        assertEquals(
            "Radar must not render as a navigation layout row",
            0,
            composeRule.onAllNodesWithTag("settings_nav_layout_row_radar").fetchSemanticsNodes().size,
        )
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_map")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(compactStatus, substring = true)))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_inventory")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(moreHubStatus, substring = true)))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_outfits")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(moreHubStatus, substring = true)))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(moreHubStatus, substring = true)))
        val visibleState = app.getString(R.string.settings_nav_layout_status_visible)
        val hiddenState = app.getString(FeatureSettingsR.string.settings_nav_layout_status_hidden)
        val protectedState = app.getString(R.string.settings_nav_layout_status_protected)
        val swapSourceState = app.getString(R.string.settings_nav_layout_status_swap_source)

        val groupsVis = composeRule.onNodeWithTag("settings_nav_layout_visibility_groups")
        val _ = groupsVis.performScrollTo()
        val _ = groupsVis.assertIsEnabled()
        val _ = groupsVis.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = groupsVis.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, visibleState),
        )

        val worldVis = composeRule.onNodeWithTag("settings_nav_layout_visibility_world")
        val _ = worldVis.performScrollTo()
        val _ = worldVis.assertIsNotEnabled()
        val _ = worldVis.assertWidthIsAtLeast(48.dp)
        val _ = worldVis.assertHeightIsAtLeast(48.dp)
        val _ = worldVis.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = worldVis.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, protectedState),
        )

        val moreVis = composeRule.onNodeWithTag("settings_nav_layout_visibility_more")
        val _ = moreVis.performScrollTo()
        val _ = moreVis.assertIsNotEnabled()
        val _ = moreVis.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = moreVis.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, protectedState),
        )

        // Verify row spoken labels and CustomAccessibilityActions are registered
        val groupsLabel = app.getString(NavDestination.GROUPS.labelRes)
        val groupsRow = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, 6, groupsLabel)),
            ),
        )
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, moreHubStatus),
        )
        val groupsNode = groupsRow.fetchSemanticsNode()
        val customActions = groupsNode.config.getOrElseNullable(SemanticsActions.CustomActions) { null }
        assertNotNull("Destination row must expose CustomAccessibilityAction entries", customActions)
        assertTrue(
            "Non-protected middle row must expose Move Up, Move Down, Swap, and Hide custom actions",
            (customActions?.size ?: 0) >= 4,
        )

        // Verify >=48.dp controls and Move Up behavior + polite live announcement
        // Default index of groups is 5; moving up places it at index 4 (swapping with inventory).
        val groupsMoveUp = composeRule.onNodeWithTag("settings_nav_layout_move_up_groups")
        val _ = groupsMoveUp.performScrollTo()
        val _ = groupsMoveUp.assertWidthIsAtLeast(48.dp)
        val _ = groupsMoveUp.assertHeightIsAtLeast(48.dp)
        val _ = groupsMoveUp.assertIsEnabled()
        val _ = groupsMoveUp.performClick()
        composeRule.waitForIdle()

        assertEquals(4, host.navigationLayoutSettings.value.destinationOrder.indexOf("groups"))
        assertEquals(5, host.navigationLayoutSettings.value.destinationOrder.indexOf("inventory"))
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, 5, groupsLabel)),
            ),
        )
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, moreHubStatus),
        )
        val _ = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .assertTextContains("Groups", substring = true)

        // Verify Swap flow (Swap Groups at index 4 with Outfits at index 6)
        val groupsSwap = composeRule.onNodeWithTag("settings_nav_layout_swap_groups")
        val _ = groupsSwap.performScrollTo()
        val _ = groupsSwap.assertWidthIsAtLeast(48.dp)
        val _ = groupsSwap.assertHeightIsAtLeast(48.dp)
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        val _ = groupsSwap.performClick()
        composeRule.waitForIdle()
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = groupsSwap.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, swapSourceState),
        )
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, swapSourceState),
        )

        val outfitsSwap = composeRule.onNodeWithTag("settings_nav_layout_swap_outfits")
        val _ = outfitsSwap.performScrollTo()
        val _ = outfitsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = outfitsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        val _ = outfitsSwap.performClick()
        composeRule.waitForIdle()

        assertEquals(4, host.navigationLayoutSettings.value.destinationOrder.indexOf("outfits"))
        assertEquals(6, host.navigationLayoutSettings.value.destinationOrder.indexOf("groups"))
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, 7, groupsLabel)),
            ),
        )
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, moreHubStatus),
        )
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))

        // Verify Hide/Show toggle on non-protected destination
        val parcelLabel = app.getString(NavDestination.PARCEL.labelRes)
        val parcelIndex = host.navigationLayoutSettings.value.destinationOrder.indexOf("parcel")
        val parcelRow = composeRule.onNodeWithTag("settings_nav_layout_row_parcel")
        val parcelVis = composeRule.onNodeWithTag("settings_nav_layout_visibility_parcel")
        val _ = parcelVis.performScrollTo()
        val _ = parcelVis.assertIsEnabled()
        val _ = parcelVis.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = parcelVis.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, visibleState),
        )
        val _ = parcelRow.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, parcelIndex + 1, parcelLabel)),
            ),
        )
        val _ = parcelRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, moreHubStatus),
        )
        val _ = parcelVis.performClick()
        composeRule.waitForIdle()
        assertTrue(host.navigationLayoutSettings.value.isHidden("parcel"))
        val _ = parcelVis.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = parcelVis.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, hiddenState),
        )
        val _ = parcelRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, hiddenState),
        )
        val _ = parcelVis.performClick()
        composeRule.waitForIdle()
        assertFalse(host.navigationLayoutSettings.value.isHidden("parcel"))
        val _ = parcelVis.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = parcelVis.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, visibleState),
        )
        val _ = parcelRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, moreHubStatus),
        )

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
        val slots6Chip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_6")
        val _ = slots6Chip.performScrollTo()
        val _ = slots6Chip.performClick()
        composeRule.waitForIdle()
        assertEquals(6, host.navigationLayoutSettings.value.compactPrimarySlots)

        // Click Reset -> announcement shows reset message
        val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .assertTextEquals(app.getString(R.string.settings_nav_layout_reset_undo))

        // Click Undo -> restores 6 slots AND updates liveAnnouncement to restored message
        val undoLabel = app.getString(R.string.shell_undo_action)
        val undoButton = composeRule.onNodeWithText(undoLabel)
        val _ = undoButton.assertIsDisplayed()
        val _ = undoButton.performClick()
        composeRule.waitForIdle()

        assertEquals(6, host.navigationLayoutSettings.value.compactPrimarySlots)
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
            chromeMode = RenderedNavChromeMode.START_RAIL,
        )

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_wide_rail_preview_title))
            .assertIsDisplayed()
        assertEquals(
            "Compact slot chips must not render when wide rail is active",
            0,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size,
        )

        val expectedWideKeys = host.navigationLayoutSettings.value.wideDestinationOrder().toSet()
        assertEquals(NavigationLayoutSettings.WIDE_PRIMARY_SLOTS, expectedWideKeys.size)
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
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(wideRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_outfits")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        assertEquals(
            "WIDE_RAIL mode must never label off-rail destinations as Wide rail & overflow",
            0,
            composeRule.onAllNodes(hasText(railOnlyStatus)).fetchSemanticsNodes().size,
        )

        // Applying a non-default preset still projects a 6-slot wide rail slice, promoting Groups
        // onto the rail while keeping Outfits in More hub.
        val socialPresetChip = composeRule.onNodeWithTag("settings_nav_layout_preset_social")
        val _ = socialPresetChip.performScrollTo()
        val _ = socialPresetChip.performClick()
        composeRule.waitForIdle()

        val socialWideKeys = host.navigationLayoutSettings.value.wideDestinationOrder().toSet()
        assertEquals(NavigationLayoutSettings.WIDE_PRIMARY_SLOTS, socialWideKeys.size)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_compact_preview").performScrollTo()
        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedCount = if (key in socialWideKeys) 1 else 0
            assertEquals(
                "Social preset wide rail preview presence mismatch for $key",
                expectedCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(wideRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_outfits")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        assertEquals(
            "WIDE_RAIL mode must never label off-rail destinations as Wide rail & overflow after preset",
            0,
            composeRule.onAllNodes(hasText(railOnlyStatus)).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun pivotChromeShowsPivotPreviewAndSlotChipsAndDistinguishesOverflowRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.PIVOT_ONLY,
        )

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_pivot_preview_title))
            .assertIsDisplayed()
        assertEquals(
            "Slot chips must render when pivot chrome is active",
            1,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size,
        )

        val expectedPivotKeys = NavigationLayoutProjection.DEFAULT.pivotItems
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
        val pivotOnlyStatus = app.getString(R.string.settings_nav_layout_status_pivot_only)
        val pivotOverflowStatus = app.getString(R.string.settings_nav_layout_status_pivot_overflow)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_chat")
            .performScrollTo()
            .assertTextEquals(pivotStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(pivotOnlyStatus)
        for (nonWideKey in listOf("groups", "outfits", "objects", "parcel", "transactions", "mute_list")) {
            val _ = composeRule.onNodeWithTag("settings_nav_layout_status_$nonWideKey")
                .performScrollTo()
                .assertTextEquals(moreHubStatus)
        }

        // Across Social, Builder, and Explorer presets at default 5 slots, the 5th pivot destination
        // is excluded from wideItems and must display "Pivot bar only".
        val presetFifthPivotCases = listOf(
            NavigationLayoutPreset.SOCIAL to NavigationLayoutSettings.KEY_MAP,
            NavigationLayoutPreset.BUILDER to NavigationLayoutSettings.KEY_CHAT,
            NavigationLayoutPreset.EXPLORER to NavigationLayoutSettings.KEY_FRIENDS,
        )
        for ((preset, fifthPivotKey) in presetFifthPivotCases) {
            val presetChip = composeRule.onNodeWithTag("settings_nav_layout_preset_${preset.key}")
            val _ = presetChip.performScrollTo()
            val _ = presetChip.performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("settings_nav_layout_status_$fifthPivotKey")
                .performScrollTo()
                .assertTextEquals(pivotOnlyStatus)
        }

        val defaultPresetChip = composeRule.onNodeWithTag("settings_nav_layout_preset_default")
        val _ = defaultPresetChip.performScrollTo()
        val _ = defaultPresetChip.performClick()
        composeRule.waitForIdle()

        // Changing compact slots in PIVOT_ONLY updates compactPrimarySlots and pivot preview
        val slots4Chip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_4")
        val _ = slots4Chip.performScrollTo()
        val _ = slots4Chip.performClick()
        composeRule.waitForIdle()

        assertEquals(4, host.navigationLayoutSettings.value.compactPrimarySlots)
        val updatedPivotKeys = host.navigationLayoutSettings.value.toProjection().pivotItems
            .map { NavigationLayoutSettings.normalizeKey(it.name) }
            .toSet()
        assertEquals(4, updatedPivotKeys.size)
        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedCount = if (key in updatedPivotKeys) 1 else 0
            assertEquals(
                "Updated pivot preview presence mismatch for $key at 4 slots",
                expectedCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }

        // At 4 slots, both Inventory and Groups are excluded from pivotItems and wideItems ("More hub").
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
    }

    @Test
    fun dualPivotAndCompactModeShowsSeparateTopAndBottomPreviewsAndSlotChips() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
        )

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_top_pivot_preview_title))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_bottom_bar_preview_title))
            .assertIsDisplayed()
        assertEquals(
            "DUAL_PIVOT_AND_COMPACT must not render the single Pivot Preview title",
            0,
            composeRule.onAllNodes(hasText(app.getString(R.string.settings_nav_layout_pivot_preview_title)))
                .fetchSemanticsNodes().size,
        )
        for (slots in listOf(4, 5, 6)) {
            assertEquals(
                "Slot chip $slots must render in DUAL_PIVOT_AND_COMPACT mode",
                1,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_$slots")
                    .fetchSemanticsNodes().size,
            )
        }

        val projection = host.navigationLayoutSettings.value.toProjection()
        val expectedPivotKeys = projection.pivotItems
            .map { NavigationLayoutSettings.normalizeKey(it.name) }
            .toSet()
        val expectedCompactKeys = projection.compactItems
            .map { NavigationLayoutSettings.normalizeKey(it.name) }
            .toSet()

        assertEquals(5, expectedPivotKeys.size)
        assertTrue(NavigationLayoutSettings.KEY_INVENTORY in expectedPivotKeys)
        assertFalse(NavigationLayoutSettings.KEY_MORE in expectedPivotKeys)
        assertEquals(5, expectedCompactKeys.size)
        assertTrue(NavigationLayoutSettings.KEY_MORE in expectedCompactKeys)
        assertFalse(NavigationLayoutSettings.KEY_INVENTORY in expectedCompactKeys)

        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedPivotCount = if (key in expectedPivotKeys) 1 else 0
            assertEquals(
                "Top pivot preview mismatch for $key at 6 slots",
                expectedPivotCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_top_pivot_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
            val expectedCompactCount = if (key in expectedCompactKeys) 1 else 0
            assertEquals(
                "Bottom bar preview mismatch for $key at 6 slots",
                expectedCompactCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_bottom_bar_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }

        val dualBarsAndRailStatus = app.getString(R.string.settings_nav_layout_status_dual_bars_and_rail)
        val topPivotAndRailStatus = app.getString(R.string.settings_nav_layout_status_top_pivot_and_rail)
        val topPivotOnlyStatus = app.getString(R.string.settings_nav_layout_status_top_pivot_only)
        val pivotOverflowStatus = app.getString(R.string.settings_nav_layout_status_pivot_overflow)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)

        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_chat")
            .performScrollTo()
            .assertTextEquals(dualBarsAndRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(dualBarsAndRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(topPivotOnlyStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_outfits")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)

        // At 6 slots, Groups enters top pivot while Outfits stays in More hub.
        val slots6Chip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_6")
        val _ = slots6Chip.performScrollTo()
        val _ = slots6Chip.performClick()
        composeRule.waitForIdle()

        val projection6 = host.navigationLayoutSettings.value.toProjection()
        val pivotKeys6 = projection6.pivotItems.map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()
        val compactKeys6 = projection6.compactItems.map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()
        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            assertEquals(
                "Top pivot preview mismatch for $key at 6 slots",
                if (key in pivotKeys6) 1 else 0,
                composeRule.onAllNodesWithTag("settings_nav_layout_top_pivot_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
            assertEquals(
                "Bottom bar preview mismatch for $key at 6 slots",
                if (key in compactKeys6) 1 else 0,
                composeRule.onAllNodesWithTag("settings_nav_layout_bottom_bar_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(dualBarsAndRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(topPivotOnlyStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_outfits")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)

        // Reducing to 4 slots keeps Map in top pivot & wide rail (off bottom bar),
        // and moves Inventory and Groups to More hub.
        val slots4Chip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_4")
        val _ = slots4Chip.performScrollTo()
        val _ = slots4Chip.performClick()
        composeRule.waitForIdle()

        val projection4 = host.navigationLayoutSettings.value.toProjection()
        val pivotKeys4 = projection4.pivotItems.map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()
        val compactKeys4 = projection4.compactItems.map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()
        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            assertEquals(
                "Top pivot preview mismatch for $key at 4 slots",
                if (key in pivotKeys4) 1 else 0,
                composeRule.onAllNodesWithTag("settings_nav_layout_top_pivot_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
            assertEquals(
                "Bottom bar preview mismatch for $key at 4 slots",
                if (key in compactKeys4) 1 else 0,
                composeRule.onAllNodesWithTag("settings_nav_layout_bottom_bar_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_chat")
            .performScrollTo()
            .assertTextEquals(dualBarsAndRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(topPivotAndRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
    }

    @Test
    fun legacyCompactGroupsSlotReflectedInPreviewAndSupportsResetWithUndo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()
        host.setCompactGroupsSlot("MAP")

        assertTrue(host.navigationLayoutSettings.value.isDefault)
        assertEquals("MAP", host.compactGroupsSlot.value)

        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
        )

        val expectedLegacyKeys = host.navigationLayoutSettings.value
            .toProjection(compactGroupsSlot = "MAP")
            .compactItems
            .map { NavigationLayoutSettings.normalizeKey(it.name) }
            .toSet()
        assertTrue("Legacy slot override must surface Groups in compact bar", NavigationLayoutSettings.KEY_GROUPS in expectedLegacyKeys)
        assertFalse("Legacy slot override must displace Map from compact bar", NavigationLayoutSettings.KEY_MAP in expectedLegacyKeys)

        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedCount = if (key in expectedLegacyKeys) 1 else 0
            assertEquals(
                "Legacy compactGroupsSlot preview mismatch for $key",
                expectedCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }

        val customLabel = app.getString(FeatureSettingsR.string.settings_nav_layout_preset_custom)
        val expectedSubtitle = app.resources.getQuantityString(
            R.plurals.settings_nav_layout_panel_subtitle,
            NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.size,
            NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.size,
            NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.size,
            customLabel,
        )
        val _ = composeRule.onNodeWithText(expectedSubtitle)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_preset_default")
            .performScrollTo()
            .assertIsNotSelected()

        val groupsLabel = app.getString(NavDestination.GROUPS.labelRes)
        val mapLabel = app.getString(NavDestination.MAP.labelRes)
        val expectedGroupsRowTitle = app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, 3, groupsLabel)
        val expectedMapRowTitle = app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, 6, mapLabel)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(expectedGroupsRowTitle)))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_map")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(expectedMapRowTitle)))

        val compactStatus = app.getString(R.string.settings_nav_layout_status_compact_bar)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(compactStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)

        // Reset must be enabled even when NavigationLayoutSettings is DEFAULT if compactGroupsSlot is set
        val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.assertIsEnabled()
        val _ = resetButton.performClick()
        composeRule.waitForIdle()

        assertEquals("", host.compactGroupsSlot.value)
        assertEquals("", host.prefs.compactGroupsSlot)
        assertEquals(
            "Reset must remove Groups from default compact preview",
            0,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_groups")
                .fetchSemanticsNodes().size,
        )
        assertEquals(
            "Reset must restore Map to default compact preview",
            1,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_map")
                .fetchSemanticsNodes().size,
        )

        // Undo must restore the legacy compactGroupsSlot override after restoring previousLayout
        val undoLabel = app.getString(R.string.shell_undo_action)
        val undoButton = composeRule.onNodeWithText(undoLabel)
        val _ = undoButton.assertIsDisplayed()
        val _ = undoButton.performClick()
        composeRule.waitForIdle()

        assertEquals("MAP", host.compactGroupsSlot.value)
        assertEquals("MAP", host.prefs.compactGroupsSlot)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_live_announcement")
            .assertTextEquals(app.getString(R.string.settings_nav_layout_announce_reset_restored))
        assertEquals(
            "Undo must restore Groups in compact preview",
            1,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_groups")
                .fetchSemanticsNodes().size,
        )
    }

    @Test
    fun unrelatedEditorEditPreservesLegacyCompactGroupsSlotAndClearsLegacyKey() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()
        host.setCompactGroupsSlot("INVENTORY")

        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
        )

        val parcelVis = composeRule.onNodeWithTag("settings_nav_layout_visibility_parcel")
        val _ = parcelVis.performScrollTo()
        val _ = parcelVis.performClick()
        composeRule.waitForIdle()

        assertEquals(4, host.navigationLayoutSettings.value.destinationOrder.indexOf(NavigationLayoutSettings.KEY_GROUPS))
        assertEquals(5, host.navigationLayoutSettings.value.destinationOrder.indexOf(NavigationLayoutSettings.KEY_INVENTORY))
        assertTrue(host.navigationLayoutSettings.value.isHidden(NavigationLayoutSettings.KEY_PARCEL))
        assertEquals("", host.compactGroupsSlot.value)
        assertEquals("", host.prefs.compactGroupsSlot)
    }

    @Test
    fun upgradeLaunchResetAndUndoRestoresMigratedLayoutWithoutResurrectingLegacyKey() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sp = app.getSharedPreferences(
            "settings_nav_layout_upgrade_undo_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().putString(KEY_COMPACT_GROUPS_SLOT, "INVENTORY").commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val upgradeHost = ViewerHost(app, prefs)
        try {
            val expectedMigrated = NavigationLayoutSettings.DEFAULT.swap(
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_GROUPS,
            )
            assertEquals(expectedMigrated, upgradeHost.navigationLayoutSettings.value)
            assertEquals("", upgradeHost.compactGroupsSlot.value)
            assertFalse(sp.contains(KEY_COMPACT_GROUPS_SLOT))

            setPanelContent(
                host = upgradeHost,
                chromeMode = RenderedNavChromeMode.COMPACT_BAR,
            )

            val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
            val _ = resetButton.performScrollTo()
            val _ = resetButton.assertIsEnabled()
            val _ = resetButton.performClick()
            composeRule.waitForIdle()

            assertEquals(NavigationLayoutSettings.DEFAULT, upgradeHost.navigationLayoutSettings.value)
            val _ = composeRule.onNodeWithTag("settings_nav_layout_preset_default")
                .performScrollTo()
                .assertIsSelected()

            val undoLabel = app.getString(R.string.shell_undo_action)
            val undoButton = composeRule.onNodeWithText(undoLabel)
            val _ = undoButton.assertIsDisplayed()
            val _ = undoButton.performClick()
            composeRule.waitForIdle()

            assertEquals(expectedMigrated, upgradeHost.navigationLayoutSettings.value)
            assertEquals("", upgradeHost.compactGroupsSlot.value)
            assertEquals("", prefs.compactGroupsSlot)
            assertFalse(
                "Undo after upgrade launch must not resurrect KEY_COMPACT_GROUPS_SLOT",
                sp.contains(KEY_COMPACT_GROUPS_SLOT),
            )
        } finally {
            upgradeHost.close()
        }
    }

    @Test
    fun dualPivotAndCompactChromeModeMatchesPivotAndCompactStripsWhilePreservingVisibleUnion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
        )

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_top_pivot_preview_title))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_bottom_bar_preview_title))
            .assertIsDisplayed()
        assertEquals(
            "Compact slot chips must render when dual pivot + compact chrome is active",
            1,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size,
        )

        val projection = host.navigationLayoutSettings.value.toProjection()
        val expectedPivotKeys = projection.pivotItems
            .map { NavigationLayoutSettings.normalizeKey(it.name) }
            .toSet()
        val expectedCompactKeys = projection.compactItems
            .map { NavigationLayoutSettings.normalizeKey(it.name) }
            .toSet()
        val visibleUnion = resolveVisibleNavDestinations(
            navLayout = projection,
            chromeMode = RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
        )
        assertEquals(
            "resolveVisibleNavDestinations must keep the union of pivotItems and compactItems for MoreScreen recovery",
            (projection.pivotItems + projection.compactItems).distinct(),
            visibleUnion,
        )

        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            assertEquals(
                "Dual mode top pivot preview presence mismatch for $key",
                if (key in expectedPivotKeys) 1 else 0,
                composeRule.onAllNodesWithTag("settings_nav_layout_top_pivot_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
            assertEquals(
                "Dual mode bottom bar preview presence mismatch for $key",
                if (key in expectedCompactKeys) 1 else 0,
                composeRule.onAllNodesWithTag("settings_nav_layout_bottom_bar_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }

        val dualBarsAndRailStatus = app.getString(R.string.settings_nav_layout_status_dual_bars_and_rail)
        val topPivotOnlyStatus = app.getString(R.string.settings_nav_layout_status_top_pivot_only)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(dualBarsAndRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(topPivotOnlyStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_outfits")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
    }

    @Test
    fun compactBarRenderedChromeModeOverrideRestoresCompactSlotsAndCompactStatusOnPivotTheme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
        )

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_compact_preview_title))
            .assertIsDisplayed()
        assertEquals(
            "Compact slot chips must render when RenderedNavChromeMode.COMPACT_BAR is active",
            1,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size,
        )

        val projection = host.navigationLayoutSettings.value.toProjection()
        val expectedCompactKeys = resolveVisibleNavDestinations(
            navLayout = projection,
            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
        ).map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()

        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedCount = if (key in expectedCompactKeys) 1 else 0
            assertEquals(
                "Compact bar preview presence mismatch for $key",
                expectedCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }

        val compactStatus = app.getString(R.string.settings_nav_layout_status_compact_bar)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(compactStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
    }

    @Test
    fun desktopWorkspaceModeShowsNoticeSavedPreviewAndSavedRowStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.DESKTOP_WORKSPACE,
        )

        val _ = composeRule.onNodeWithTag("settings_nav_layout_desktop_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_desktop_notice_title))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_desktop_notice_body))
            .assertIsDisplayed()

        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_nav_layout_saved_preview_title))
            .assertIsDisplayed()
        assertEquals(
            "Desktop Workspace must not display active Wide Rail Preview title",
            0,
            composeRule.onAllNodes(
                hasText(app.getString(R.string.settings_nav_layout_wide_rail_preview_title)),
            ).fetchSemanticsNodes().size,
        )

        assertEquals(
            "Compact slot chips must stay editable in DESKTOP_WORKSPACE for saved non-desktop layouts",
            1,
            composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size,
        )

        val defaultCompactKeys = host.navigationLayoutSettings.value.toProjection().compactItems
            .map { NavigationLayoutSettings.normalizeKey(it.name) }
            .toSet()
        for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
            val expectedCount = if (key in defaultCompactKeys) 1 else 0
            assertEquals(
                "Saved preview presence mismatch for $key in DESKTOP_WORKSPACE",
                expectedCount,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                    .fetchSemanticsNodes().size,
            )
        }

        val savedCompactStatus = app.getString(R.string.settings_nav_layout_status_saved_compact_bar)
        val savedCompactOnlyStatus = app.getString(R.string.settings_nav_layout_status_saved_compact_bar_only)
        val savedWideRailStatus = app.getString(R.string.settings_nav_layout_status_saved_wide_rail)
        val savedMoreHubStatus = app.getString(R.string.settings_nav_layout_status_saved_more_hub)
        val activeWideRailStatus = app.getString(R.string.settings_nav_layout_status_wide_rail)

        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_chat")
            .performScrollTo()
            .assertTextEquals(savedCompactStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(savedCompactStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(savedMoreHubStatus)
        assertEquals(
            "DESKTOP_WORKSPACE must not display active Wide rail row badges",
            0,
            composeRule.onAllNodes(hasText(activeWideRailStatus)).fetchSemanticsNodes().size,
        )

        // Switching saved compact slots to 4 moves Map from saved compact & rail to saved wide rail.
        val fourSlotsChip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_4")
        val _ = fourSlotsChip.performScrollTo()
        val _ = fourSlotsChip.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(savedWideRailStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(savedMoreHubStatus)

        // Switching saved compact slots to 6 puts Inventory in the 6th compact slot only (outside the 5-slot wide rail).
        val sixSlotsChip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_6")
        val _ = sixSlotsChip.performScrollTo()
        val _ = sixSlotsChip.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_chat")
            .performScrollTo()
            .assertTextEquals(savedCompactStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(savedCompactStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(savedCompactOnlyStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(savedMoreHubStatus)
    }

    @Test
    fun renderedNavChromeModeAlignsPreviewCompactSlotsAndRowStatusAcrossAllFourModes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()
        val projection = NavigationLayoutSettings.DEFAULT.toProjection()

        val wideRailStatus = app.getString(R.string.settings_nav_layout_status_wide_rail)
        val compactBarStatus = app.getString(R.string.settings_nav_layout_status_compact_bar)
        val compactBarOnlyStatus = app.getString(R.string.settings_nav_layout_status_compact_bar_only)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)
        val pivotStatus = app.getString(R.string.settings_nav_layout_status_pivot_bar)
        val pivotOnlyStatus = app.getString(R.string.settings_nav_layout_status_pivot_only)
        val dualBarsAndRailStatus = app.getString(R.string.settings_nav_layout_status_dual_bars_and_rail)
        val topPivotOnlyStatus = app.getString(R.string.settings_nav_layout_status_top_pivot_only)

        data class ModeCase(
            val chromeMode: RenderedNavChromeMode,
            val expectCompactSlotChips: Boolean,
            val mapStatus: String,
            val groupsStatus: String,
            val outfitsStatus: String,
        )

        val cases = listOf(
            ModeCase(
                chromeMode = RenderedNavChromeMode.START_RAIL,
                expectCompactSlotChips = false,
                mapStatus = wideRailStatus,
                groupsStatus = moreHubStatus,
                outfitsStatus = moreHubStatus,
            ),
            ModeCase(
                chromeMode = RenderedNavChromeMode.COMPACT_BAR,
                expectCompactSlotChips = true,
                mapStatus = compactBarStatus,
                groupsStatus = moreHubStatus,
                outfitsStatus = moreHubStatus,
            ),
            ModeCase(
                chromeMode = RenderedNavChromeMode.PIVOT_ONLY,
                expectCompactSlotChips = true,
                mapStatus = pivotStatus,
                groupsStatus = pivotOnlyStatus,
                outfitsStatus = moreHubStatus,
            ),
            ModeCase(
                chromeMode = RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
                expectCompactSlotChips = true,
                mapStatus = dualBarsAndRailStatus,
                groupsStatus = topPivotOnlyStatus,
                outfitsStatus = moreHubStatus,
            ),
        )

        var activeChromeMode by mutableStateOf(RenderedNavChromeMode.START_RAIL)
        composeRule.setContent {
            val snackbarHost = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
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
                                chromeMode = activeChromeMode,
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

        for (case in cases) {
            composeRule.runOnUiThread {
                activeChromeMode = case.chromeMode
            }
            composeRule.waitForIdle()

            val expectedKeys = resolveVisibleNavDestinations(
                navLayout = projection,
                chromeMode = case.chromeMode,
            ).map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()

            assertEquals(
                "Compact slot chips visibility mismatch for ${case.chromeMode}",
                if (case.expectCompactSlotChips) 1 else 0,
                composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4")
                    .fetchSemanticsNodes().size,
            )

            if (case.chromeMode == RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT) {
                val expectedPivotKeys = projection.pivotItems
                    .map { NavigationLayoutSettings.normalizeKey(it.name) }
                    .toSet()
                val expectedCompactKeys = projection.compactItems
                    .map { NavigationLayoutSettings.normalizeKey(it.name) }
                    .toSet()
                for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
                    assertEquals(
                        "Top pivot preview presence mismatch for $key in ${case.chromeMode}",
                        if (key in expectedPivotKeys) 1 else 0,
                        composeRule.onAllNodesWithTag("settings_nav_layout_top_pivot_preview_item_$key")
                            .fetchSemanticsNodes().size,
                    )
                    assertEquals(
                        "Bottom bar preview presence mismatch for $key in ${case.chromeMode}",
                        if (key in expectedCompactKeys) 1 else 0,
                        composeRule.onAllNodesWithTag("settings_nav_layout_bottom_bar_preview_item_$key")
                            .fetchSemanticsNodes().size,
                    )
                }
            } else {
                for (key in NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER) {
                    val expectedCount = if (key in expectedKeys) 1 else 0
                    assertEquals(
                        "Preview presence mismatch for $key in ${case.chromeMode}",
                        expectedCount,
                        composeRule.onAllNodesWithTag("settings_nav_layout_compact_preview_item_$key")
                            .fetchSemanticsNodes().size,
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
                .performScrollTo()
                .assertTextEquals(case.mapStatus)
            val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
                .performScrollTo()
                .assertTextEquals(case.groupsStatus)
            val _ = composeRule.onNodeWithTag("settings_nav_layout_status_outfits")
                .performScrollTo()
                .assertTextEquals(case.outfitsStatus)
        }

        // At 6 compact slots in COMPACT_BAR mode, slots 1..5 stay in compact & rail while slot 6 (Inventory) is compact-bar-only.
        composeRule.runOnUiThread {
            activeChromeMode = RenderedNavChromeMode.COMPACT_BAR
        }
        composeRule.waitForIdle()
        val sixSlotsChip = composeRule.onNodeWithTag("settings_nav_layout_compact_slots_6")
        val _ = sixSlotsChip.performScrollTo()
        val _ = sixSlotsChip.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_chat")
            .performScrollTo()
            .assertTextEquals(compactBarStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_map")
            .performScrollTo()
            .assertTextEquals(compactBarStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_inventory")
            .performScrollTo()
            .assertTextEquals(compactBarOnlyStatus)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            .performScrollTo()
            .assertTextEquals(moreHubStatus)
    }

    @Test
    fun narrowCompactPreviewUsesShortLabelsWithFullTalkBackSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()
        host.updateNavigationLayoutSettings { it.withCompactPrimarySlots(NavigationLayoutSettings.MAX_COMPACT_PRIMARY_SLOTS) }

        // Default w411dp viewport inside panel padding yields < 400dp preview width,
        // where compactShortLabelRes ("Inv") fits without clipping while exposing full "Inventory".
        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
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
        host.updateNavigationLayoutSettings { it.withCompactPrimarySlots(NavigationLayoutSettings.MAX_COMPACT_PRIMARY_SLOTS) }

        val monospaceLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }
        setPanelContent(
            host = host,
            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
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

        val groupsMoveUp = composeRule.onNodeWithTag("settings_nav_layout_move_up_groups")
        val _ = groupsMoveUp.performScrollTo()
        val _ = groupsMoveUp.performClick()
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
            descriptions?.any { it.contains("Groups") } == true,
        )
    }

    @Test
    fun repeatedMoveUpKeepsFocusOnMovedDestinationAndHandsOffToMoveDownAtTopBoundary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        val initialOrder = host.navigationLayoutSettings.value.destinationOrder
        val targetKey = initialOrder[2]
        val displacedKey = initialOrder[1]

        setPanelContent(host)

        val moveUpButton = composeRule.onNodeWithTag("settings_nav_layout_move_up_$targetKey")
        val _ = moveUpButton.performScrollTo()
        val _ = moveUpButton.requestFocus().assertIsFocused()

        // First move: index 2 -> 1; focus must follow the keyed destination row rather than staying on slot 2.
        val _ = moveUpButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, host.navigationLayoutSettings.value.destinationOrder.indexOf(targetKey))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_$targetKey").assertIsFocused()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_$displacedKey").assertIsNotFocused()

        // Second move: index 1 -> 0; Move Up disables at index 0 and hands focus off to Move Down.
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_$targetKey")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(0, host.navigationLayoutSettings.value.destinationOrder.indexOf(targetKey))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_$targetKey").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_down_$targetKey").assertIsFocused()
    }

    @Test
    fun repeatedMoveDownKeepsFocusOnMovedDestinationAndHandsOffToMoveUpAtBottomBoundary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        val initialOrder = host.navigationLayoutSettings.value.destinationOrder
        val lastIndex = initialOrder.lastIndex
        val targetKey = initialOrder[lastIndex - 2]
        val displacedKey = initialOrder[lastIndex - 1]

        setPanelContent(host)

        val moveDownButton = composeRule.onNodeWithTag("settings_nav_layout_move_down_$targetKey")
        val _ = moveDownButton.performScrollTo()
        val _ = moveDownButton.requestFocus().assertIsFocused()

        // First move: lastIndex - 2 -> lastIndex - 1; focus must follow the keyed destination row.
        val _ = moveDownButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(lastIndex - 1, host.navigationLayoutSettings.value.destinationOrder.indexOf(targetKey))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_down_$targetKey").assertIsFocused()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_down_$displacedKey").assertIsNotFocused()

        // Second move: lastIndex - 1 -> lastIndex; Move Down disables and hands focus off to Move Up.
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_down_$targetKey")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(lastIndex, host.navigationLayoutSettings.value.destinationOrder.indexOf(targetKey))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_down_$targetKey").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_$targetKey").assertIsFocused()
    }

    @Test
    fun unfocusedTouchTapAtBoundaryDoesNotStealFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        val targetKey = host.navigationLayoutSettings.value.destinationOrder[1]

        setPanelContent(host)

        val moveUpButton = composeRule.onNodeWithTag("settings_nav_layout_move_up_$targetKey")
        val _ = moveUpButton.performScrollTo()
        val _ = moveUpButton.assertIsNotFocused()
        val _ = moveUpButton.performClick()
        composeRule.waitForIdle()

        assertEquals(0, host.navigationLayoutSettings.value.destinationOrder.indexOf(targetKey))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_$targetKey").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_down_$targetKey").assertIsNotFocused()
    }

    @Test
    fun boundaryHandoffFallsBackToRowContainerWhenBothMoveButtonsDisable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            var index by remember { mutableIntStateOf(1) }
            var totalCount by remember { mutableIntStateOf(2) }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NavigationLayoutDestinationRow(
                    key = NavigationLayoutSettings.KEY_GROUPS,
                    index = index,
                    totalCount = totalCount,
                    destination = NavDestination.GROUPS,
                    destinationLabel = "Groups",
                    isHidden = false,
                    isProtected = false,
                    chromeMode = RenderedNavChromeMode.COMPACT_BAR,
                    isInPivot = false,
                    isInCompactBar = true,
                    isInWideRail = true,
                    isSwapSource = false,
                    pendingSwapSourceLabel = null,
                    inlineFeedback = null,
                    onMoveUp = {
                        index = 0
                        totalCount = 1
                    },
                    onMoveDown = {},
                    onSwapClick = {},
                    onToggleHidden = {},
                )
            }
        }
        composeRule.waitForIdle()

        val moveUpButton = composeRule.onNodeWithTag("settings_nav_layout_move_up_groups")
        val _ = moveUpButton.requestFocus().assertIsFocused()
        val _ = moveUpButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_groups").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_down_groups").assertIsNotEnabled()
        val groupsRow = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
        val _ = groupsRow.assertIsFocused()
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, 1, "Groups")),
            ),
        )
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                app.getString(R.string.settings_nav_layout_status_compact_bar),
            ),
        )
    }

    @Test
    fun focusedResetHandsOffFocusToDefaultPresetChipWhenResetDisables() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()
        host.applyNavigationLayoutPreset(NavigationLayoutPreset.SOCIAL)

        setPanelContent(host)

        val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.assertIsEnabled()
        val _ = resetButton.requestFocus().assertIsFocused()

        val _ = resetButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_reset").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_preset_default").assertIsFocused()
    }

    @Test
    fun unfocusedTouchTapOnResetDoesNotStealFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()
        host.applyNavigationLayoutPreset(NavigationLayoutPreset.SOCIAL)

        setPanelContent(host)

        val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.assertIsEnabled()
        val _ = resetButton.assertIsNotFocused()

        val _ = resetButton.performClick()
        composeRule.waitForIdle()

        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_reset").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_preset_default").assertIsNotFocused()
        val firstKey = NavigationLayoutSettings.DEFAULT.destinationOrder.first()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_down_$firstKey").assertIsNotFocused()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_swap_$firstKey").assertIsNotFocused()
    }

    @Test
    fun focusedResetWhenButtonStaysEnabledDoesNotStealFocus() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        NavigationLayoutEditorContent(
                            settings = NavigationLayoutPreset.SOCIAL.toSettings(),
                            onMoveUp = {},
                            onMoveDown = {},
                            onSwap = { _, _ -> },
                            onToggleHidden = {},
                            onSelectCompactSlots = {},
                            onSelectPreset = {},
                            onReset = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.assertIsEnabled()
        val _ = resetButton.requestFocus().assertIsFocused()

        val _ = resetButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_nav_layout_reset").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_preset_default").assertIsNotFocused()
    }

    @Test
    fun focusedResetWithNullSnackbarHostHandsOffFocusSafely() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()
        host.applyNavigationLayoutPreset(NavigationLayoutPreset.EXPLORER)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides null) {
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
                            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val resetButton = composeRule.onNodeWithTag("settings_nav_layout_reset")
        val _ = resetButton.performScrollTo()
        val _ = resetButton.assertIsEnabled()
        val _ = resetButton.requestFocus().assertIsFocused()

        val _ = resetButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)
        val _ = composeRule.onNodeWithTag("settings_nav_layout_reset").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_nav_layout_preset_default").assertIsFocused()
    }

    @Test
    fun highFontScaleCompactDestinationRowWrapsTextWithoutClipping48dpActions() {
        var fontScale by mutableFloatStateOf(1.75f)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val scaledDensity = Density(density = baseDensity.density, fontScale = fontScale)
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        NavigationLayoutDestinationRow(
                            key = NavigationLayoutSettings.KEY_GROUPS,
                            index = 1,
                            totalCount = 4,
                            destination = NavDestination.GROUPS,
                            destinationLabel = "Groups & Communities Directory",
                            isHidden = false,
                            isProtected = false,
                            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
                            isInPivot = false,
                            isInCompactBar = true,
                            isInWideRail = true,
                            isSwapSource = true,
                            pendingSwapSourceLabel = null,
                            inlineFeedback = null,
                            onMoveUp = {},
                            onMoveDown = {},
                            onSwapClick = {},
                            onToggleHidden = {},
                        )
                    }
                }
            }
        }

        for (scale in listOf(1.75f, 2.0f)) {
            fontScale = scale
            composeRule.waitForIdle()

            val titleLayouts = mutableListOf<TextLayoutResult>()
            val _ = composeRule.onNodeWithText("2. Groups & Communities Directory")
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                    val _ = action(titleLayouts)
                }
            assertTrue(
                "Title must produce a TextLayoutResult at fontScale=$scale",
                titleLayouts.isNotEmpty(),
            )
            val titleLayout = titleLayouts.first()
            assertEquals(
                "Title must allow 2 lines at fontScale=$scale",
                2,
                titleLayout.layoutInput.maxLines,
            )
            assertTrue(
                "Title must enable softWrap at fontScale=$scale",
                titleLayout.layoutInput.softWrap,
            )
            assertEquals(
                "Title must use ellipsis overflow at fontScale=$scale",
                TextOverflow.Ellipsis,
                titleLayout.layoutInput.overflow,
            )

            val statusNode = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
            val statusLayouts = mutableListOf<TextLayoutResult>()
            val _ = statusNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                val _ = action(statusLayouts)
            }
            assertTrue(
                "Status text must produce a TextLayoutResult at fontScale=$scale",
                statusLayouts.isNotEmpty(),
            )
            val statusLayout = statusLayouts.first()
            assertEquals(
                "Status text must allow 2 lines at fontScale=$scale",
                2,
                statusLayout.layoutInput.maxLines,
            )
            assertTrue(
                "Status text must enable softWrap at fontScale=$scale",
                statusLayout.layoutInput.softWrap,
            )
            assertEquals(
                "Status text must use ellipsis overflow at fontScale=$scale",
                TextOverflow.Ellipsis,
                statusLayout.layoutInput.overflow,
            )

            val rowBounds = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
                .fetchSemanticsNode()
                .boundsInRoot
            val statusBounds = statusNode.fetchSemanticsNode().boundsInRoot

            val actionTags = listOf(
                "settings_nav_layout_move_up_groups",
                "settings_nav_layout_move_down_groups",
                "settings_nav_layout_swap_groups",
                "settings_nav_layout_visibility_groups",
            )
            for (tag in actionTags) {
                val button = composeRule.onNodeWithTag(tag)
                val _ = button.assertIsDisplayed()
                val _ = button.assertWidthIsAtLeast(48.dp)
                val _ = button.assertHeightIsAtLeast(48.dp)
                val buttonBounds = button.fetchSemanticsNode().boundsInRoot
                assertTrue(
                    "Action $tag must sit below wrapped status text at fontScale=$scale (buttonTop=${buttonBounds.top}, statusBottom=${statusBounds.bottom})",
                    buttonBounds.top >= statusBounds.bottom - 1f,
                )
                assertTrue(
                    "Action $tag must not be clipped by row bounds at fontScale=$scale (button=$buttonBounds, row=$rowBounds)",
                    buttonBounds.left >= rowBounds.left - 1f &&
                        buttonBounds.right <= rowBounds.right + 1f &&
                        buttonBounds.bottom <= rowBounds.bottom + 1f,
                )
            }
        }
    }

    @Test
    fun swapCancelClearsSwapButtonStateDescriptionWithoutToggleSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(host)

        val swapSourceState = app.getString(R.string.settings_nav_layout_status_swap_source)
        val groupsSwap = composeRule.onNodeWithTag("settings_nav_layout_swap_groups")
        val _ = groupsSwap.performScrollTo()
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))

        val _ = groupsSwap.performClick()
        composeRule.waitForIdle()
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = groupsSwap.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, swapSourceState),
        )

        val _ = groupsSwap.performScrollTo()
        val _ = groupsSwap.performClick()
        composeRule.waitForIdle()
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = groupsSwap.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun destinationRowHidesDuplicateTitleAndStatusTextFromAccessibility() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        setPanelContent(host)

        val groupsLabel = app.getString(NavDestination.GROUPS.labelRes)
        val expectedTitle = app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, 6, groupsLabel)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)

        val groupsRow = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
        val _ = groupsRow.performScrollTo()
        val _ = groupsRow.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(expectedTitle)),
        )
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, moreHubStatus),
        )
        val customActions = groupsRow.fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsActions.CustomActions) { null }
        assertNotNull("Destination row must keep CustomAccessibilityActions", customActions)
        assertTrue("Destination row must expose all 4 custom actions", (customActions?.size ?: 0) >= 4)

        val _ = groupsRow.assert(hasAnyDescendant(hasText(moreHubStatus, substring = true)))

        val titleNode = composeRule.onNodeWithText(expectedTitle)
        val _ = titleNode.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        val titleLayouts = mutableListOf<TextLayoutResult>()
        val _ = titleNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            val _ = action(titleLayouts)
        }
        assertTrue("Hidden title Text must still expose GetTextLayoutResult", titleLayouts.isNotEmpty())

        val statusNode = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
        val _ = statusNode.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        val _ = statusNode.assertTextEquals(moreHubStatus)
        val statusLayouts = mutableListOf<TextLayoutResult>()
        val _ = statusNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            val _ = action(statusLayouts)
        }
        assertTrue("Hidden status Text must still expose GetTextLayoutResult", statusLayouts.isNotEmpty())

        val actionTags = listOf(
            "settings_nav_layout_move_up_groups",
            "settings_nav_layout_move_down_groups",
            "settings_nav_layout_swap_groups",
            "settings_nav_layout_visibility_groups",
        )
        for (tag in actionTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
        }

        // Trigger inline feedback on the row and verify it remains visible to accessibility.
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_groups")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val inlineFeedback = composeRule.onNodeWithTag("settings_nav_layout_row_feedback_groups")
        val _ = inlineFeedback.performScrollTo()
        val _ = inlineFeedback.assertIsDisplayed()
        val _ = inlineFeedback.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
    }

    private fun setPanelContent(
        host: app.linkpoint.viewer.ViewerHost,
        chromeMode: RenderedNavChromeMode = RenderedNavChromeMode.COMPACT_BAR,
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
                                    chromeMode = chromeMode,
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
