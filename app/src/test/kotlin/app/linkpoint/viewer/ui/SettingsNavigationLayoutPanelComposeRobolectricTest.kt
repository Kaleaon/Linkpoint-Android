package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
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
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.data.navigationLayoutSettings
import app.linkpoint.viewer.theme.LinkpointTheme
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
        val railOnlyStatus = app.getString(R.string.settings_nav_layout_status_rail_only)

        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_inventory")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(compactStatus, substring = true)))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_radar")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(railOnlyStatus, substring = true)))
        val _ = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
            .performScrollTo()
            .assert(hasAnyDescendant(hasText(railOnlyStatus, substring = true)))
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

    private fun setPanelContent(host: app.linkpoint.viewer.ViewerHost) {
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
    }
}
