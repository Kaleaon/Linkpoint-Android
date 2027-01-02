package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TrashBlockedAction
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GesturesScreenComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val filterDispatcher = UnconfinedTestDispatcher()

    private fun sampleData(): Pair<List<ActiveGesture>, List<InventoryItem>> {
        val waveId = UUID.randomUUID()
        val spinId = UUID.randomUUID()
        val clapId = UUID.randomUUID()
        val active = listOf(
            ActiveGesture(
                itemId = waveId,
                assetId = UUID.randomUUID(),
                name = "Dance Wave",
                trigger = "/wave",
                replaceWith = "waves enthusiastically",
                steps = listOf(GestureStep.Chat("Hi!")),
                loaded = true,
            ),
            ActiveGesture(
                itemId = spinId,
                assetId = UUID.randomUUID(),
                name = "Dance Spin",
                trigger = "/spin",
                steps = listOf(GestureStep.Chat("Spinning!")),
                loaded = true,
            ),
        )
        val inv = listOf(
            InventoryItem(
                id = waveId,
                parentId = UUID.randomUUID(),
                name = "Dance Wave",
                assetType = InventoryActionLogic.ASSET_GESTURE,
                invType = 20,
                description = "",
                assetId = active[0].assetId,
            ),
            InventoryItem(
                id = clapId,
                parentId = UUID.randomUUID(),
                name = "Quiet Clap",
                assetType = InventoryActionLogic.ASSET_GESTURE,
                invType = 20,
                description = "Gentle applause",
                assetId = UUID.randomUUID(),
            ),
        )
        return active to inv
    }

    @Test
    fun searchBarAndActiveOnlyChipFilterGestures() {
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val spinId = active[1].itemId
        val clapId = inv[1].id

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        // Both active and inventory rows are initially shown
        val _ = composeRule.onNodeWithTag("gesture_active_row_$waveId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gesture_active_row_$spinId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_$clapId")
        val _ = composeRule.onNodeWithTag("gesture_inv_row_$clapId").assertIsDisplayed()

        // Search by trigger "/spin" filters to Dance Spin only
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("gestures_controls")
        composeRule.onNodeWithTag("gestures_search_input").performTextInput("/spin")
        composeRule.mainClock.advanceTimeBy(150L)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gesture_active_row_$spinId").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("gesture_active_row_$waveId").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("gesture_inv_row_$clapId").fetchSemanticsNodes().isEmpty())

        // Clear search restores all items
        val _ = composeRule.onNodeWithTag("gestures_search_clear").performClick()
        composeRule.mainClock.advanceTimeBy(150L)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_$clapId")
        val _ = composeRule.onNodeWithTag("gesture_inv_row_$clapId").assertIsDisplayed()

        // Tap Active only chip hides inactive inventory gestures
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("gestures_controls")
        val _ = composeRule.onNodeWithTag("gestures_filter_active_only").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("gesture_inv_row_$clapId").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("gesture_active_row_$waveId").assertIsDisplayed()
    }

    @Test
    fun longPressMultiSelectAndBulkBarInvokeBatchCallbacks() {
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val spinId = active[1].itemId
        val clapId = inv[1].id

        var activatedBatch: Set<UUID>? = null
        var deactivatedBatch: Set<UUID>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    onActivateBatch = { activatedBatch = it },
                    onDeactivateBatch = { deactivatedBatch = it },
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        // Long-press enters selection mode with waveId selected
        val _ = composeRule.onNodeWithTag("gesture_active_row_$waveId").performTouchInput { longClick() }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_bulk_action_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gestures_bulk_selected_count").assertTextContains("1 selected")

        // Tap Select all selects all 3 visible unique IDs
        val _ = composeRule.onNodeWithTag("gestures_bulk_select_all")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_bulk_selected_count").assertTextContains("3 selected")

        // Tap Deactivate invokes batch callback and exits selection mode
        val _ = composeRule.onNodeWithTag("gestures_bulk_deactivate")
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(setOf(waveId, spinId, clapId), deactivatedBatch)
        assertTrue(composeRule.onAllNodesWithTag("gestures_bulk_action_bar").fetchSemanticsNodes().isEmpty())

        // Re-enter via header Select toggle, verify Activate disabled with 0 selected, select clapId, tap Activate
        val _ = composeRule.onNodeWithTag("gestures_select_toggle_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_bulk_activate").assertIsNotEnabled()

        // Inventory row is below the fold in the LazyColumn once the bulk bar shows.
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_$clapId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_inv_select_checkbox_$clapId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_bulk_activate")
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(setOf(clapId), activatedBatch)
    }

    @Test
    fun masterSwitchTogglesGesturesEnabledAndShowsMutedBanner() {
        val (active, inv) = sampleData()
        var toggledValue: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    gesturesEnabled = false,
                    onSetGesturesEnabled = { toggledValue = it },
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_disabled_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gestures_master_switch")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(true, toggledValue)
    }

    @Test
    fun sortChipSwitchesBetweenAToZAndActiveFirst() {
        val (active, inv) = sampleData()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_sort_chip")
            .assertTextContains("Sort: A–Z")
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_sort_active_first").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_sort_chip")
            .assertTextContains("Sort: Active first")
        assertFalse(composeRule.onAllNodesWithTag("gestures_sort_active_first").fetchSemanticsNodes().isNotEmpty())
        val _ = composeRule.onNodeWithTag("gesture_active_row_${active.first().itemId}")
            .assertIsDisplayed()
    }

    @Test
    fun activeGestureRowRendersHotkeyBadgeWhenBoundAndOmitsWhenUnbound() {
        val boundId = UUID.randomUUID()
        val unboundId = UUID.randomUUID()
        val active = listOf(
            ActiveGesture(
                itemId = boundId,
                assetId = UUID.randomUUID(),
                name = "Bound Wave",
                trigger = "/wave",
                steps = listOf(GestureStep.Chat("Hi!")),
                loaded = true,
                key = app.linkpoint.core.tools.GestureEngine.KEY_F2,
                mask = app.linkpoint.core.tools.GestureEngine.MASK_CONTROL,
            ),
            ActiveGesture(
                itemId = unboundId,
                assetId = UUID.randomUUID(),
                name = "Unbound Spin",
                trigger = "/spin",
                steps = listOf(GestureStep.Chat("Spin!")),
                loaded = true,
                key = 0,
                mask = 0,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = emptyList(),
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gesture_active_hotkey_$boundId")
            .assertIsDisplayed()
            .assertTextContains("Ctrl+F2")
        assertTrue(
            composeRule.onAllNodesWithTag("gesture_active_hotkey_$unboundId")
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    fun gestureRowsStaySilentOutsideSelectionModeAndEmitSelectionTickOnLongPressAndSelectionTap() {
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val spinId = active[1].itemId
        val clapId = inv[1].id
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    GesturesScreenContent(
                        activeGestures = active,
                        inventoryGestures = inv,
                        filterDispatcher = filterDispatcher,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Tapping active or inventory rows outside selection mode plays the gesture and emits BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("gesture_active_row_$waveId").performClick()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_$clapId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_inv_row_$clapId").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.BUTTON_TAP),
            captured,
        )

        // Long-pressing an active row enters selection mode and emits SELECTION_TICK.
        captured.clear()
        val _ = composeRule.onNodeWithTag("gesture_active_row_$waveId").performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), captured)

        // Tapping another active row and an inventory row in selection mode each emit SELECTION_TICK.
        captured.clear()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("active_$spinId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_active_row_$spinId").performClick()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_$clapId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_inv_row_$clapId").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(UiInteractionSound.SELECTION_TICK, UiInteractionSound.SELECTION_TICK),
            captured,
        )
    }

    @Test
    fun createUnavailableBannerShowsWhenCanCreateGestureFalse() {
        val (active, inv) = sampleData()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    canCreateGesture = false,
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_create_capability_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "New gestures cannot be created yet — your gestures folder is not available.",
        ).assertIsDisplayed()
    }

    @Test
    fun mutedBannerEnableButtonInvokesOnSetGesturesEnabledTrue() {
        val (active, inv) = sampleData()
        var enabledCallbackValue: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    gesturesEnabled = false,
                    onSetGesturesEnabled = { enabledCallbackValue = it },
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_disabled_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gestures_enable_banner_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(true, enabledCallbackValue)
    }

    @Test
    fun playButtonsDisabledWhenMutedWhileSelectionAndEditStayEnabled() {
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val clapId = inv[1].id
        var gesturesEnabled by mutableStateOf(false)
        var playedActiveId: UUID? = null
        var playedInventoryId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    gesturesEnabled = gesturesEnabled,
                    onSetGesturesEnabled = { gesturesEnabled = it },
                    onPlayActive = { playedActiveId = it.itemId },
                    onPlayInventory = { playedInventoryId = it.id },
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        // While muted, both active and inventory Play buttons are disabled while Edit stays enabled.
        // The muted banner pushes the inventory row below the LazyColumn fold, so
        // scroll it into composition before asserting on its controls.
        val _ = composeRule.onNodeWithTag("gesture_play_$waveId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("gesture_edit_$waveId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_$clapId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_inv_play_$clapId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("gesture_inv_edit_$clapId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("gestures_controls")
        composeRule.waitForIdle()

        // Enter selection mode while muted: checkboxes and Edit stay enabled, Play stays disabled
        val _ = composeRule.onNodeWithTag("gestures_select_toggle_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("active_$waveId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_select_checkbox_$waveId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("gesture_edit_$waveId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("gesture_play_$waveId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_$clapId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_inv_select_checkbox_$clapId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("gesture_inv_edit_$clapId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("gesture_inv_play_$clapId").assertIsNotEnabled()

        // Re-enable via the muted banner button: Play buttons become enabled and invoke callbacks
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("gestures_controls")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_enable_banner_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(gesturesEnabled)
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("active_$waveId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_play_$waveId")
            .assertIsEnabled()
            .performClick()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_$clapId")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_inv_play_$clapId")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(waveId, playedActiveId)
        assertEquals(clapId, playedInventoryId)
    }

    @Test
    fun narrowWidthAndLargeFontKeepHeaderUnclutteredAndControlsWrappingCleanly() {
        val (active, inv) = sampleData()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        GesturesScreenContent(
                            activeGestures = active,
                            inventoryGestures = inv,
                            gesturesEnabled = false,
                            filterDispatcher = filterDispatcher,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithText("Gestures")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controlBarBounds = composeRule.onNodeWithTag("gestures_control_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val masterSwitchBounds = composeRule.onNodeWithTag("gestures_master_switch")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val selectButtonBounds = composeRule.onNodeWithTag("gestures_select_toggle_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val newButtonBounds = composeRule.onNodeWithTag("gestures_new_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val bannerBounds = composeRule.onNodeWithTag("gestures_disabled_banner")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val enableButtonBounds = composeRule.onNodeWithTag("gestures_enable_banner_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue("Header title width (${titleBounds.width}) should remain non-zero", titleBounds.width > 0.dp)
        assertTrue(
            "Control bar (${controlBarBounds.top}) should render below header title (${titleBounds.bottom})",
            controlBarBounds.top >= titleBounds.bottom,
        )
        assertTrue(
            "Muted banner (${bannerBounds.top}) should render below control bar (${controlBarBounds.bottom})",
            bannerBounds.top >= controlBarBounds.bottom,
        )

        val controlBounds = mapOf(
            "title" to titleBounds,
            "masterSwitch" to masterSwitchBounds,
            "selectButton" to selectButtonBounds,
            "newButton" to newButtonBounds,
            "enableButton" to enableButtonBounds,
        )
        for ((name, rect) in controlBounds) {
            assertTrue("$name right (${rect.right}) must stay within 320.dp viewport", rect.right <= 320.dp)
        }
        val entries = controlBounds.entries.toList()
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val (nameA, rectA) = entries[i]
                val (nameB, rectB) = entries[j]
                assertFalse(
                    "$nameA ($rectA) must not overlap $nameB ($rectB)",
                    rectsOverlap(rectA, rectB),
                )
            }
        }
    }

    @Test
    fun bulkActionBarClearsFloatingBottomDockInPolishedGlassShell() {
        val (active, inv) = sampleData()
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = ShellChromeState(
                            title = "Gestures",
                            subtitle = "Resident · 128,128",
                            balance = "L$1,250",
                            isWide = false,
                            viewportWidthDp = viewportWidth,
                            snack = snack,
                            host = host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.MORE,
                            onSelectDestination = {},
                            layout = LocalLinkpointLayout.current,
                            look = LocalLinkpointLook.current,
                            packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
                        ),
                    ) {
                        GesturesScreenContent(
                            activeGestures = active,
                            inventoryGestures = inv,
                            filterDispatcher = filterDispatcher,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gestures_select_toggle_button").performClick()
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val bulkBarBounds = composeRule.onNodeWithTag("gestures_bulk_action_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Gestures bulk action bar bottom (${bulkBarBounds.bottom}) must stay at or above floating dock top (${dockBounds.top})",
            bulkBarBounds.bottom <= dockBounds.top,
        )
    }

    @Test
    fun activeAndInventoryGestureRowsStayInlineOnWideViewportAndStackCleanlyOnNarrowAndLargeFontScale() {
        RuntimeEnvironment.setQualifiers("w600dp-h900dp")
        try {
            val (active, inv) = sampleData()
            val activeWithHotkey = active.first().copy(
                name = "Celebration Fanfare Gesture With Long Label",
                key = 112,
                mask = 2,
            )
            val invItem = inv[1].copy(name = "Quiet Clap Inventory Gesture With Long Label")
            var viewportWidth by mutableStateOf(560.dp)
            var testFontScale by mutableFloatStateOf(1.0f)

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = testFontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                            GesturesScreenContent(
                                activeGestures = listOf(activeWithHotkey),
                                inventoryGestures = listOf(invItem),
                                filterDispatcher = filterDispatcher,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // 1) Wide viewport (560.dp, 1.0f): actions sit inline to the right of the primary label column.
            val wideActiveRow = composeRule.onNodeWithTag("gesture_active_row_${activeWithHotkey.itemId}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val wideActivePlay = composeRule.onNodeWithTag("gesture_play_${activeWithHotkey.itemId}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "On 560.dp wide viewport, Play action should sit inline to the right of active gesture label",
                wideActivePlay.left >= wideActiveRow.right - 1.dp,
            )

            val wideInvRow = composeRule.onNodeWithTag("gesture_inv_row_${invItem.id}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val wideInvPlay = composeRule.onNodeWithTag("gesture_inv_play_${invItem.id}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "On 560.dp wide viewport, Play action should sit inline to the right of inventory gesture label",
                wideInvPlay.left >= wideInvRow.right - 1.dp,
            )

            // 2) Narrow viewport (320.dp, 1.0f): labels take full width above wrapping 48.dp action buttons without clipping.
            composeRule.runOnUiThread {
                viewportWidth = 320.dp
                testFontScale = 1.0f
            }
            composeRule.waitForIdle()

            val narrowActiveRow = composeRule.onNodeWithTag("gesture_active_row_${activeWithHotkey.itemId}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val narrowActivePlay = composeRule.onNodeWithTag("gesture_play_${activeWithHotkey.itemId}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val narrowActiveEdit = composeRule.onNodeWithTag("gesture_edit_${activeWithHotkey.itemId}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val narrowActiveDeactivate = composeRule.onNodeWithTag("gesture_deactivate_${activeWithHotkey.itemId}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "At 320.dp, active gesture actions must stack below the label column",
                narrowActivePlay.top >= narrowActiveRow.bottom - 1.dp,
            )
            assertTrue(
                "At 320.dp, active gesture label column must retain wide readable width (${narrowActiveRow.width})",
                narrowActiveRow.width >= 200.dp,
            )
            assertTrue("Active Play must stay within 320.dp viewport", narrowActivePlay.right <= 320.dp + 1.dp)
            assertTrue("Active Edit must stay within 320.dp viewport", narrowActiveEdit.right <= 320.dp + 1.dp)
            assertTrue("Active Deactivate must stay within 320.dp viewport", narrowActiveDeactivate.right <= 320.dp + 1.dp)

            // 3) Large accessibility font scale (560.dp, 1.3f): also triggers compact stacking.
            composeRule.runOnUiThread {
                viewportWidth = 560.dp
                testFontScale = 1.3f
            }
            composeRule.waitForIdle()

            val scaledActiveRow = composeRule.onNodeWithTag("gesture_active_row_${activeWithHotkey.itemId}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val scaledActivePlay = composeRule.onNodeWithTag("gesture_play_${activeWithHotkey.itemId}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "At 1.3f font scale, active gesture actions must stack below the label column",
                scaledActivePlay.top >= scaledActiveRow.bottom - 1.dp,
            )
        } finally {
            RuntimeEnvironment.setQualifiers("w411dp-h891dp")
        }
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontal = a.left < b.right && b.left < a.right
        val vertical = a.top < b.bottom && b.top < a.bottom
        return horizontal && vertical
    }

    @Test
    fun gesturesScreenMapsDisconnectTrashedItemAndNullMessageErrorsToLocalizedBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val clapItem = inv[1]
        val rootId = UUID.randomUUID()
        val gesturesFolderId = UUID.randomUUID()
        val seededInvItems = inv.map { it.copy(parentId = gesturesFolderId) }
        seedSessionGestures(
            session = app.host.session,
            active = active,
            inventory = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                    gesturesFolderId to InventoryFolder(id = gesturesFolderId, parentId = rootId, name = "Gestures", typeDefault = 21, version = 1),
                ),
                items = mapOf(gesturesFolderId to seededInvItems),
                loaded = setOf(rootId, gesturesFolderId),
            ),
        )
        app.host.setGesturesEnabled(true)

        var mode by mutableStateOf("disconnect")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                when (mode) {
                    "disconnect" -> GesturesScreen(host = app.host)

                    "trashed" -> GesturesScreenInternal(
                        host = app.host,
                        activateSingleAction = { item ->
                            throw InventoryGuardException(
                                noticeReason = SessionNoticeReason.ItemInTrashBeforeAction(
                                    itemName = item.name,
                                    action = TrashBlockedAction.ACTIVATE_GESTURE,
                                ),
                                message = "Restore \"${item.name}\" from Trash before activating it.",
                            )
                        },
                    )

                    else -> GesturesScreenInternal(
                        host = app.host,
                        playActiveAction = { throw IllegalStateException() },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1) Disconnected session maps raw "Not connected to Second Life" to localized core_notice_not_connected.
        val _ = composeRule.onNodeWithTag("gesture_play_$waveId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_action_error_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Not connected to a simulator.").assertIsDisplayed()
        composeRule.onNodeWithText("Not connected to Second Life").assertDoesNotExist()

        // 2) InventoryGuardException maps to localized ItemInTrashBeforeAction copy.
        composeRule.runOnUiThread { mode = "trashed" }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("inv_${clapItem.id}")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithContentDescription("Activate ${clapItem.name}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("gestures_controls")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_action_error_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Cannot activate gesture ${clapItem.name} while it is in Trash.",
        ).assertIsDisplayed()

        // 3) Null-message exception falls back to R.string.core_error_generic instead of disappearing silently.
        composeRule.runOnUiThread { mode = "null_message" }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_play_$waveId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gestures_action_error_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Something went wrong. Please try again.").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun gesturesScreenRoutesSubViewsInlineWithUnsavedGuardAndWidthPolicies() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.reset()
        val rootId = UUID.randomUUID()
        val gesturesFolderId = UUID.randomUUID()
        val invState = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                gesturesFolderId to InventoryFolder(id = gesturesFolderId, parentId = rootId, name = "Gestures", typeDefault = 21, version = 1),
            ),
            loaded = setOf(rootId, gesturesFolderId),
        )
        seedSessionGestures(host.session, active = emptyList(), inventory = invState)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GesturesScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Default list sub-view reports WIDE_GRID on expanded viewport.
        assertEquals("list", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
        assertEquals(SubViewBarWidthPolicy.WIDE_GRID, host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_GESTURES))
        val _ = composeRule.onNodeWithTag("gestures_screen").assertIsDisplayed()

        // Selecting STEP EDITOR via shell bar opens inline draft editor and switches width policy to READING.
        composeRule.runOnIdle { host.subViews.select(ScreenSubViewRegistry.SCREEN_GESTURES, "editor") }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_editor_dialog").assertIsDisplayed()
        assertEquals(SubViewBarWidthPolicy.READING, host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_GESTURES))

        // Dirtying the draft and switching back to list via shell bar prompts before discarding.
        composeRule.onNodeWithTag("gesture_editor_trigger_input").performTextInput("/hello")
        composeRule.waitForIdle()
        composeRule.runOnIdle { host.subViews.select(ScreenSubViewRegistry.SCREEN_GESTURES, "list") }
        composeRule.waitForIdle()

        // Shell bar stays on editor and discard confirmation dialog is shown.
        assertEquals("editor", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
        val _ = composeRule.onNodeWithTag("gesture_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gesture_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals("editor", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
        val _ = composeRule.onNodeWithTag("gesture_editor_dialog").assertIsDisplayed()

        // Confirming discard clears state and returns to GESTURE LIST · 01.
        composeRule.runOnIdle { host.subViews.select(ScreenSubViewRegistry.SCREEN_GESTURES, "list") }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals("list", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
        assertEquals(SubViewBarWidthPolicy.WIDE_GRID, host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_GESTURES))
        val _ = composeRule.onNodeWithTag("gestures_screen").assertIsDisplayed()

        // Tapping New Gesture button selects STEP EDITOR · 02 and opens the inline editor.
        val _ = composeRule.onNodeWithTag("gestures_new_button").performClick()
        composeRule.waitForIdle()
        assertEquals("editor", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
        val _ = composeRule.onNodeWithTag("gesture_editor_dialog").assertIsDisplayed()

        // Tapping Cancel when clean returns directly to GESTURE LIST · 01.
        val _ = composeRule.onNodeWithTag("gesture_editor_cancel_button").performClick()
        composeRule.waitForIdle()
        assertEquals("list", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
        val _ = composeRule.onNodeWithTag("gestures_screen").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactViewportStacksGestureCardsInSingleColumn() {
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val spinId = active[1].itemId

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        val cardA = composeRule.onNodeWithTag("gesture_active_card_$waveId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val cardB = composeRule.onNodeWithTag("gesture_active_card_$spinId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val (topCard, bottomCard) = if (cardA.top <= cardB.top) cardA to cardB else cardB to cardA
        assertTrue(
            "Expected stacked 1-column cards on 360dp compact viewport: topCard=$topCard bottomCard=$bottomCard",
            bottomCard.top >= topCard.bottom - 1.dp && kotlin.math.abs(topCard.left.value - bottomCard.left.value) <= 2f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun expandedViewportArrangesGestureCardsInTwoColumnsWithout720DpCap() {
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val spinId = active[1].itemId

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GesturesScreenContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    filterDispatcher = filterDispatcher,
                )
            }
        }
        composeRule.waitForIdle()

        val screenBounds = composeRule.onNodeWithTag("gestures_screen").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected gestures_screen to expand beyond old 720.dp cap on 960.dp viewport, actual=${screenBounds.width}",
            screenBounds.width > 720.dp,
        )

        val cardA = composeRule.onNodeWithTag("gesture_active_card_$waveId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val cardB = composeRule.onNodeWithTag("gesture_active_card_$spinId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val (leftCard, rightCard) = if (cardA.left <= cardB.left) cardA to cardB else cardB to cardA
        assertTrue(
            "Expected 2-column side-by-side cards on 1024dp expanded viewport: leftCard=$leftCard rightCard=$rightCard",
            rightCard.left >= leftCard.right - 1.dp && kotlin.math.abs(leftCard.top.value - rightCard.top.value) <= 2f,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscapeCompactHeight640x360FallsBackToReadingPolicyAndSingleColumn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.reset()
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val spinId = active[1].itemId
        val rootId = UUID.randomUUID()
        val gesturesFolderId = UUID.randomUUID()
        seedSessionGestures(
            session = host.session,
            active = active,
            inventory = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                    gesturesFolderId to InventoryFolder(id = gesturesFolderId, parentId = rootId, name = "Gestures", typeDefault = 21, version = 1),
                ),
                items = mapOf(gesturesFolderId to inv.map { it.copy(parentId = gesturesFolderId) }),
                loaded = setOf(rootId, gesturesFolderId),
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 640f, heightDp = 360f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    GesturesScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            SubViewBarWidthPolicy.READING,
            host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_GESTURES),
        )

        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("active_$waveId")
        composeRule.waitForIdle()
        val cardA = composeRule.onNodeWithTag("gesture_active_card_$waveId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("active_$spinId")
        composeRule.waitForIdle()
        val cardB = composeRule.onNodeWithTag("gesture_active_card_$spinId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected stacked 1-column cards on 640x360dp compact-height landscape: cardA=$cardA cardB=$cardB",
            kotlin.math.abs(cardA.left.value - cardB.left.value) <= 2f &&
                kotlin.math.abs(cardA.width.value - cardB.width.value) <= 2f &&
                cardB.left < cardA.right,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun expandedViewportAtLargeFontScaleFallsBackToReadingPolicyAndSingleColumn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.reset()
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val spinId = active[1].itemId
        val rootId = UUID.randomUUID()
        val gesturesFolderId = UUID.randomUUID()
        seedSessionGestures(
            session = host.session,
            active = active,
            inventory = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                    gesturesFolderId to InventoryFolder(id = gesturesFolderId, parentId = rootId, name = "Gestures", typeDefault = 21, version = 1),
                ),
                items = mapOf(gesturesFolderId to inv.map { it.copy(parentId = gesturesFolderId) }),
                loaded = setOf(rootId, gesturesFolderId),
            ),
        )
        var testFontScale by mutableFloatStateOf(1.5f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = testFontScale),
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1024f, heightDp = 768f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    GesturesScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        for (scale in listOf(1.5f, 2.0f)) {
            composeRule.runOnUiThread { testFontScale = scale }
            composeRule.waitForIdle()

            assertEquals(
                "Expected READING width policy at ${scale}x font scale",
                SubViewBarWidthPolicy.READING,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_GESTURES),
            )

            val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("active_$waveId")
            composeRule.waitForIdle()
            val cardA = composeRule.onNodeWithTag("gesture_active_card_$waveId", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("gestures_list").performScrollToKey("active_$spinId")
            composeRule.waitForIdle()
            val cardB = composeRule.onNodeWithTag("gesture_active_card_$spinId", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(
                "Expected stacked 1-column cards at ${scale}x font scale: cardA=$cardA cardB=$cardB",
                kotlin.math.abs(cardA.left.value - cardB.left.value) <= 2f &&
                    kotlin.math.abs(cardA.width.value - cardB.width.value) <= 2f &&
                    cardB.left < cardA.right,
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedSessionGestures(
        session: ViewerSession,
        active: List<ActiveGesture>,
        inventory: InventoryState,
    ) {
        val activeField = ViewerSession::class.java.getDeclaredField("_activeGestures")
        activeField.isAccessible = true
        (activeField.get(session) as MutableStateFlow<List<ActiveGesture>>).value = active

        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        (invField.get(session) as MutableStateFlow<InventoryState>).value = inventory
    }
}
