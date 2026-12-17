package app.linkpoint.viewer.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric Compose layout tests verifying:
 * 1. Under the Press layout pack (`measure = 520.dp`), primary content columns on
 *    `SettingsScreen`, `MoreScreen`, `InventoryScreen`, `GroupsScreen`, `OutfitsAppearanceScreen`,
 *    `BlockedListScreen`, and `TransactionsScreen` are constrained to `<= 520.dp` on a `1024.dp`
 *    viewport.
 * 2. `NotecardReaderSheet` and `AppearancePicker` adapt across `412.dp`, `720.dp`, and `1024.dp`
 *    breakpoints.
 * 3. `NonWorldSplitHost` renders a 56/44 split on `>= 840.dp` flat viewports and foldable `BOOK`
 *    postures, hosting detail panes on detail destinations and a switchable Radar/Map pane on
 *    other destinations.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class ResponsiveLayoutsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }

    private fun assertNodeWidthAtMost(tag: String, maxWidthDp: Float) {
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val measuredWidth = bounds.width.value
        assertTrue(
            "Expected node '$tag' width ($measuredWidth dp) to be > 0 and <= $maxWidthDp dp",
            measuredWidth > 0f && measuredWidth <= maxWidthDp + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsSettingsScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("settings_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsMoreScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                MoreScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("more_menu_list", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsInventoryScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                InventoryScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("inventory_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsGroupsScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                GroupsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("groups_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsOutfitsScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                OutfitsAppearanceScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("outfits_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsBlockedListScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                BlockedListScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("blocked_list_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsTransactionsScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                TransactionsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("transactions_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun notecardReaderRendersAsBottomSheetAt412dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-1",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun notecardReaderRendersAs480dpTrailingSideSheetAt720dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-1",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_trailing_side_sheet", 480f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun notecardReaderRendersAs560dpCenteredModalAt1024dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-1",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_centered_modal", 560f)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun appearancePickerRendersAsBottomSheetAt412dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun appearancePickerRendersAs720dpTrailingSheetAt720dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_trailing_side_sheet", 720f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun appearancePickerRendersAs860dpCenteredModalAt1024dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_centered_modal", 860f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHostRenders56To44SplitAndCyclesPersistentRadarMapPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedMode = PersistentSidePaneMode.BOTH
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var paneMode by remember { mutableStateOf(PersistentSidePaneMode.BOTH) }
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.MORE,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    paneMode = paneMode,
                    onCyclePaneMode = {
                        paneMode = paneMode.next()
                        observedMode = paneMode
                    },
                    onSelectPaneMode = {
                        paneMode = it
                        observedMode = it
                    },
                ) {
                    Text("Primary More Pane")
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val primaryWidth = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot().width.value
        val secondaryWidth = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot().width.value
        val ratio = primaryWidth / (primaryWidth + secondaryWidth)
        assertTrue("Expected ~0.56 primary ratio, got $ratio", ratio in 0.52f..0.60f)

        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertExists()
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()

        val modeChip = composeRule.onNodeWithTag("persistent_pane_mode_chip")
        val _ = modeChip.assertWidthIsAtLeast(48.dp)
        val _ = modeChip.assertHeightIsAtLeast(48.dp)

        // Cycle BOTH -> RADAR
        val _ = modeChip.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.RADAR, observedMode)
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertExists()

        // Cycle RADAR -> MAP
        val _ = modeChip.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.MAP, observedMode)
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun nonWorldSplitHostRendersDetailPaneWithHingeSpacerInBookPosture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 720f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                    ) {
                        Text("Inventory Primary")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists()
        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
    }
}
