package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.KEY_HUD_TOOLBAR_LAYOUT
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.data.hudToolbarLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral & Compose Robolectric tests for the customizable multi-edge HUD toolbar
 * ("Toolbar Buttons" Toybox sheet, side dock rails, SL-style long-press context menu,
 * hinge policy, and SharedPreferences persistence).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HudToolbarCustomizerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun catalogMatchesAllowlistAndFailsClosedOnUnknownActionIds() {
        val catalogIds = HudToolbarActionCatalog.entries.map { it.id }.toSet()
        assertEquals(HudToolbarActionIds.ALLOWED_SET, catalogIds)
        assertEquals(HudToolbarActionIds.ALLOWED_SET.size, HudToolbarActionCatalog.entries.size)

        assertNotNull(HudToolbarActionCatalog.findById(HudToolbarActionIds.CORE_CAM))
        assertNotNull(HudToolbarActionCatalog.findById(HudToolbarActionIds.SHORTCUT_INVENTORY))
        assertNull(HudToolbarActionCatalog.findById("unknown_scripted_action"))
        assertNull(HudToolbarActionCatalog.findById(""))
    }

    @Test
    fun catalogFilterAvailableExcludesActiveDockButtonsAndMatchesQuery() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val active = listOf(HudToolbarActionIds.CORE_CAM, HudToolbarActionIds.CORE_FLY)
        val unfiltered = HudToolbarActionCatalog.filterAvailable(
            dockButtons = active,
            query = "",
            labelProvider = { context.getString(it) },
        )
        assertTrue(unfiltered.none { it.id == HudToolbarActionIds.CORE_CAM })
        assertTrue(unfiltered.none { it.id == HudToolbarActionIds.CORE_FLY })
        assertEquals(HudToolbarActionCatalog.entries.size - 2, unfiltered.size)

        val mapMatches = HudToolbarActionCatalog.filterAvailable(
            dockButtons = active,
            query = "map",
            labelProvider = { context.getString(it) },
        )
        val mapIds = mapMatches.map { it.id }.toSet()
        assertTrue(HudToolbarActionIds.SHORTCUT_MINI_MAP in mapIds)
        assertTrue(HudToolbarActionIds.SHORTCUT_WORLD_MAP in mapIds)
    }

    @Test
    fun hingePolicyAssignsEachDockEdgeToSafePane() {
        val left = resolveWorldHudToolbarDockHingePolicy(HudToolbarDockEdge.LEFT)
        assertEquals(HingeSafeOverlayHorizontalAnchor.LEADING, left.horizontalAnchor)
        assertEquals("world_toolbar_left_hinge_pane", left.defaultPaneTestTag)

        val right = resolveWorldHudToolbarDockHingePolicy(HudToolbarDockEdge.RIGHT)
        assertEquals(HingeSafeOverlayHorizontalAnchor.TRAILING, right.horizontalAnchor)
        assertEquals("world_toolbar_right_hinge_pane", right.defaultPaneTestTag)

        val bottom = resolveWorldHudToolbarDockHingePolicy(HudToolbarDockEdge.BOTTOM)
        assertEquals(HingeSafeOverlayVerticalAnchor.BOTTOM, bottom.verticalAnchor)
        assertEquals("world_toolbar_bottom_hinge_pane", bottom.defaultPaneTestTag)
    }

    @Test
    fun hudOverlayLayoutControlsShowsCustomizeToolbarButtonsActionWith48dpTarget() {
        var customizeClicked = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HudOverlayLayoutControls(
                        settings = HudOverlayLayoutSettings.DEFAULT,
                        onGlobalScaleChange = {},
                        onHorizontalPaddingChange = {},
                        onTopPaddingChange = {},
                        onBottomPaddingChange = {},
                        onSelectPreset = {},
                        onReset = {},
                        onCustomizeToolbarButtons = { customizeClicked = true },
                        tagPrefix = "test_hud",
                    )
                }
            }
        }

        val btn = composeRule.onNodeWithTag("test_hud_customize_toolbar_buttons")
        btn.performScrollTo()
        btn.assertIsDisplayed()
        btn.assertHeightIsAtLeast(48.dp)
        btn.performClick()
        assertTrue(customizeClicked)
    }

    @Test
    fun toyboxSheetBodySupportsEdgeSwitchingAddReorderRemoveSearchAndStyleToggle() {
        var layout by mutableStateOf(HudToolbarLayoutSettings.DEFAULT)
        var selectedEdge by mutableStateOf(HudToolbarDockEdge.BOTTOM)
        var searchQuery by mutableStateOf("")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HudToolbarToyboxSheetBody(
                        layout = layout,
                        selectedEdge = selectedEdge,
                        onSelectEdge = { selectedEdge = it },
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        onSelectDisplayMode = { mode ->
                            layout = layout.withDisplayMode(selectedEdge, mode)
                        },
                        onMoveUp = { id ->
                            layout = layout.moveButtonUp(selectedEdge, id)
                        },
                        onMoveDown = { id ->
                            layout = layout.moveButtonDown(selectedEdge, id)
                        },
                        onRemove = { id ->
                            layout = layout.removeButton(selectedEdge, id)
                        },
                        onAdd = { id ->
                            layout = layout.addButton(selectedEdge, id)
                        },
                    )
                }
            }
        }

        // Default Bottom dock shows default actions.
        composeRule.onNodeWithTag("hud_toolbar_active_row_${HudToolbarActionIds.CORE_POSTURE}").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_toolbar_active_row_${HudToolbarActionIds.CORE_CAM}").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_toolbar_active_row_${HudToolbarActionIds.CORE_FLY}").assertIsDisplayed()

        // Reorder Cam up above Posture.
        composeRule.onNodeWithTag("hud_toolbar_move_up_${HudToolbarActionIds.CORE_CAM}").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                HudToolbarActionIds.CORE_CAM,
                HudToolbarActionIds.CORE_POSTURE,
                HudToolbarActionIds.CORE_SIT,
                HudToolbarActionIds.CORE_FLY,
                HudToolbarActionIds.CORE_WORN_HUDS,
            ),
            layout.buttonsFor(HudToolbarDockEdge.BOTTOM),
        )

        // Toggle Bottom dock display mode to Icons Only.
        composeRule.onNodeWithTag("hud_toolbar_style_icons_only").performClick()
        composeRule.waitForIdle()
        assertEquals(
            HudToolbarDisplayMode.ICONS_ONLY,
            layout.displayModeFor(HudToolbarDockEdge.BOTTOM),
        )

        // Switch to Left dock (initially empty).
        composeRule.onNodeWithTag("hud_toolbar_dock_tab_left").performClick()
        composeRule.waitForIdle()
        assertEquals(HudToolbarDockEdge.LEFT, selectedEdge)
        composeRule.onNodeWithTag("hud_toolbar_empty_dock_notice").assertIsDisplayed()

        // Filter available actions for "Inventory" and add it to the Left dock.
        composeRule.onNodeWithTag("hud_toolbar_search_field").performScrollTo().performTextInput("Inventory")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hud_toolbar_add_${HudToolbarActionIds.SHORTCUT_INVENTORY}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(HudToolbarActionIds.SHORTCUT_INVENTORY), layout.buttonsFor(HudToolbarDockEdge.LEFT))

        // Remove Inventory from Left dock.
        composeRule.onNodeWithTag("hud_toolbar_remove_${HudToolbarActionIds.SHORTCUT_INVENTORY}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(layout.buttonsFor(HudToolbarDockEdge.LEFT).isEmpty())
    }

    @Test
    fun toyboxSheetBodyDisablesAvailableTilesWhenDockCapacityIsFull() {
        val fullRight = HudToolbarActionCatalog.entries
            .take(HudToolbarLayoutSettings.MAX_SIDE_DOCK_BUTTONS)
            .map { it.id }
        val layout = HudToolbarLayoutSettings.DEFAULT.withButtons(HudToolbarDockEdge.RIGHT, fullRight)
        val remainingActionId = HudToolbarActionCatalog.entries[HudToolbarLayoutSettings.MAX_SIDE_DOCK_BUTTONS].id

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HudToolbarToyboxSheetBody(
                        layout = layout,
                        selectedEdge = HudToolbarDockEdge.RIGHT,
                        onSelectEdge = {},
                        searchQuery = "",
                        onSearchQueryChange = {},
                        onSelectDisplayMode = {},
                        onMoveUp = {},
                        onMoveDown = {},
                        onRemove = {},
                        onAdd = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("hud_toolbar_capacity_full").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_toolbar_add_$remainingActionId")
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun sideToolbarDockRailRespectsIconsOnly48dpTargetsAndLongPressContextMenu() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dispatchedId: String? = null
        var removedId: String? = null
        var openedCustomize = false
        var selectedMode: HudToolbarDisplayMode? = null
        var displayMode by mutableStateOf(HudToolbarDisplayMode.ICONS_AND_LABELS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldHudSideToolbarDockRail(
                        edge = HudToolbarDockEdge.RIGHT,
                        buttonIds = listOf(
                            HudToolbarActionIds.SHORTCUT_INVENTORY,
                            HudToolbarActionIds.SHORTCUT_WORLD_MAP,
                        ),
                        displayMode = displayMode,
                        activeIndicators = HudToolbarActiveIndicators(),
                        enabled = true,
                        recessed = false,
                        maxRailHeightDp = 400.dp,
                        maxRailWidthDp = 180.dp,
                        onDispatchAction = { dispatchedId = it },
                        onRemoveButton = { removedId = it },
                        onOpenToolbarButtons = { openedCustomize = true },
                        onSelectDisplayMode = { selectedMode = it },
                    )
                }
            }
        }

        val invId = HudToolbarActionIds.SHORTCUT_INVENTORY
        val mapId = HudToolbarActionIds.SHORTCUT_WORLD_MAP
        val invChip = composeRule.onNodeWithTag("world_toolbar_right_$invId")
        invChip.assertIsDisplayed()
        invChip.assertHeightIsAtLeast(48.dp)
        invChip.assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithText(context.getString(R.string.hud_toolbar_action_inventory)).assertIsDisplayed()

        // Tap dispatches the action.
        invChip.performClick()
        assertEquals(invId, dispatchedId)

        // Long-press opens SL-style context menu with Remove / Toolbar buttons / Icons and labels / Icons only.
        invChip.performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hud_toolbar_menu_remove_right_$invId").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_toolbar_menu_customize_right_$invId").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_toolbar_menu_icons_and_labels_right_$invId").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_toolbar_menu_icons_only_right_$invId").assertIsDisplayed()

        composeRule.onNodeWithTag("hud_toolbar_menu_icons_only_right_$invId").performClick()
        composeRule.waitForIdle()
        assertEquals(HudToolbarDisplayMode.ICONS_ONLY, selectedMode)

        // Switch to Icons Only and verify label text is hidden while chip keeps >=48dp touch target.
        displayMode = HudToolbarDisplayMode.ICONS_ONLY
        composeRule.waitForIdle()
        invChip.assertIsDisplayed()
        invChip.assertHeightIsAtLeast(48.dp)
        invChip.assertWidthIsAtLeast(48.dp)
        composeRule.onAllNodesWithTag("world_toolbar_right_$invId").assertCountEquals(1)

        // Long-press again and verify Remove this button and Toolbar buttons callbacks.
        invChip.performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hud_toolbar_menu_remove_right_$invId").performClick()
        assertEquals(invId, removedId)

        val mapChip = composeRule.onNodeWithTag("world_toolbar_right_$mapId")
        mapChip.performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hud_toolbar_menu_customize_right_$mapId").performClick()
        assertTrue(openedCustomize)
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun sideToolbarDockRailsClearVerticalHingeInBookPosture() {
        val leftPolicy = resolveWorldHudToolbarDockHingePolicy(HudToolbarDockEdge.LEFT)
        val rightPolicy = resolveWorldHudToolbarDockHingePolicy(HudToolbarDockEdge.RIGHT)
        val leftActionId = HudToolbarActionIds.SHORTCUT_INVENTORY
        val rightActionId = HudToolbarActionIds.SHORTCUT_WORLD_MAP

        composeRule.setContent {
            val density = LocalDensity.current.density
            val postureState = CatalogScreenRegistry.buildPostureState(
                kind = DevicePostureKind.BOOK,
                viewportWidthPx = (600f * density).toInt(),
                viewportHeightPx = (900f * density).toInt(),
                hingeThicknessPx = (24f * density).toInt(),
            )
            CompositionLocalProvider(LocalWindowPosture provides postureState) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = leftPolicy.verticalAnchor,
                            horizontalAnchor = leftPolicy.horizontalAnchor,
                            paneContentAlignment = Alignment.CenterStart,
                            paneTestTag = leftPolicy.defaultPaneTestTag,
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            WorldHudSideToolbarDockRail(
                                edge = HudToolbarDockEdge.LEFT,
                                buttonIds = listOf(leftActionId),
                                displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                                activeIndicators = HudToolbarActiveIndicators(),
                                enabled = true,
                                recessed = false,
                                maxRailHeightDp = overlayMetrics.paneHeightDp,
                                maxRailWidthDp = overlayMetrics.paneWidthDp,
                                onDispatchAction = {},
                                onRemoveButton = {},
                                onOpenToolbarButtons = {},
                                onSelectDisplayMode = {},
                            )
                        }
                        HingeSafeOverlayFrame(
                            verticalAnchor = rightPolicy.verticalAnchor,
                            horizontalAnchor = rightPolicy.horizontalAnchor,
                            paneContentAlignment = Alignment.CenterEnd,
                            paneTestTag = rightPolicy.defaultPaneTestTag,
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            WorldHudSideToolbarDockRail(
                                edge = HudToolbarDockEdge.RIGHT,
                                buttonIds = listOf(rightActionId),
                                displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                                activeIndicators = HudToolbarActiveIndicators(),
                                enabled = true,
                                recessed = false,
                                maxRailHeightDp = overlayMetrics.paneHeightDp,
                                maxRailWidthDp = overlayMetrics.paneWidthDp,
                                onDispatchAction = {},
                                onRemoveButton = {},
                                onOpenToolbarButtons = {},
                                onSelectDisplayMode = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hingeLeftDp = 288f
        val hingeRightDp = 312f
        val leftRailBounds = composeRule.onNodeWithTag("world_toolbar_rail_left").getUnclippedBoundsInRoot()
        val rightRailBounds = composeRule.onNodeWithTag("world_toolbar_rail_right").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected left toolbar rail to stay left of vertical BOOK hinge ($hingeLeftDp dp), got $leftRailBounds",
            leftRailBounds.right.value <= hingeLeftDp + 1f,
        )
        assertTrue(
            "Expected right toolbar rail to stay right of vertical BOOK hinge ($hingeRightDp dp), got $rightRailBounds",
            rightRailBounds.left.value >= hingeRightDp - 1f,
        )
        composeRule.onNodeWithTag("world_toolbar_left_$leftActionId").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("world_toolbar_right_$rightActionId").assertHeightIsAtLeast(48.dp)

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "world_hud_side_toolbar_rails_book",
            surfaceDisplayName = "World HUD Side Toolbar Rails (BOOK)",
            configName = "foldable_book_600dp",
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            postureKind = DevicePostureKind.BOOK,
        )
        assertTrue(
            "Expected zero layout violations for side toolbar rails in BOOK posture, got: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun sideToolbarDockRailsClearHorizontalHingeInTabletopPosture() {
        val leftPolicy = resolveWorldHudToolbarDockHingePolicy(HudToolbarDockEdge.LEFT)
        val rightPolicy = resolveWorldHudToolbarDockHingePolicy(HudToolbarDockEdge.RIGHT)
        val leftActionId = HudToolbarActionIds.SHORTCUT_INVENTORY
        val rightActionId = HudToolbarActionIds.SHORTCUT_WORLD_MAP

        composeRule.setContent {
            val density = LocalDensity.current.density
            val postureState = CatalogScreenRegistry.buildPostureState(
                kind = DevicePostureKind.TABLETOP,
                viewportWidthPx = (600f * density).toInt(),
                viewportHeightPx = (800f * density).toInt(),
                hingeThicknessPx = (24f * density).toInt(),
            )
            CompositionLocalProvider(LocalWindowPosture provides postureState) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = leftPolicy.verticalAnchor,
                            horizontalAnchor = leftPolicy.horizontalAnchor,
                            paneContentAlignment = Alignment.CenterStart,
                            paneTestTag = leftPolicy.defaultPaneTestTag,
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            WorldHudSideToolbarDockRail(
                                edge = HudToolbarDockEdge.LEFT,
                                buttonIds = listOf(leftActionId),
                                displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                                activeIndicators = HudToolbarActiveIndicators(),
                                enabled = true,
                                recessed = false,
                                maxRailHeightDp = overlayMetrics.paneHeightDp,
                                maxRailWidthDp = 180.dp,
                                onDispatchAction = {},
                                onRemoveButton = {},
                                onOpenToolbarButtons = {},
                                onSelectDisplayMode = {},
                            )
                        }
                        HingeSafeOverlayFrame(
                            verticalAnchor = rightPolicy.verticalAnchor,
                            horizontalAnchor = rightPolicy.horizontalAnchor,
                            paneContentAlignment = Alignment.CenterEnd,
                            paneTestTag = rightPolicy.defaultPaneTestTag,
                            modifier = Modifier.fillMaxSize(),
                        ) { overlayMetrics ->
                            WorldHudSideToolbarDockRail(
                                edge = HudToolbarDockEdge.RIGHT,
                                buttonIds = listOf(rightActionId),
                                displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                                activeIndicators = HudToolbarActiveIndicators(),
                                enabled = true,
                                recessed = false,
                                maxRailHeightDp = overlayMetrics.paneHeightDp,
                                maxRailWidthDp = 180.dp,
                                onDispatchAction = {},
                                onRemoveButton = {},
                                onOpenToolbarButtons = {},
                                onSelectDisplayMode = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hingeTopDp = 388f
        val leftRailBounds = composeRule.onNodeWithTag("world_toolbar_rail_left").getUnclippedBoundsInRoot()
        val rightRailBounds = composeRule.onNodeWithTag("world_toolbar_rail_right").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected left toolbar rail to stay above horizontal TABLETOP hinge ($hingeTopDp dp), got $leftRailBounds",
            leftRailBounds.bottom.value <= hingeTopDp + 1f,
        )
        assertTrue(
            "Expected right toolbar rail to stay above horizontal TABLETOP hinge ($hingeTopDp dp), got $rightRailBounds",
            rightRailBounds.bottom.value <= hingeTopDp + 1f,
        )
        composeRule.onNodeWithTag("world_toolbar_left_$leftActionId").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("world_toolbar_right_$rightActionId").assertHeightIsAtLeast(48.dp)

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "world_hud_side_toolbar_rails_tabletop",
            surfaceDisplayName = "World HUD Side Toolbar Rails (TABLETOP)",
            configName = "foldable_tabletop_600dp",
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            postureKind = DevicePostureKind.TABLETOP,
        )
        assertTrue(
            "Expected zero layout violations for side toolbar rails in TABLETOP posture, got: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun prefsPersistsToolbarLayoutAcrossReloadAndIsRegisteredForBackup() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(context)
        val customized = HudToolbarLayoutSettings.DEFAULT
            .addButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
            .withDisplayMode(HudToolbarDockEdge.LEFT, HudToolbarDisplayMode.ICONS_ONLY)
            .addButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_PHOTOTOOLS)

        prefs.hudToolbarLayoutSettings = customized

        val reloaded = Prefs(context).hudToolbarLayoutSettings
        assertEquals(customized, reloaded)
        assertEquals(
            SettingsCategory.APPEARANCE_UI,
            PrefsKeyRegistry.resolve(KEY_HUD_TOOLBAR_LAYOUT)?.category,
        )

        prefs.hudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT
        assertEquals(HudToolbarLayoutSettings.DEFAULT, Prefs(context).hudToolbarLayoutSettings)
        assertTrue(Prefs(context).hudToolbarLayoutSettings.buttonsFor(HudToolbarDockEdge.LEFT).isEmpty())
        assertTrue(Prefs(context).hudToolbarLayoutSettings.buttonsFor(HudToolbarDockEdge.RIGHT).isEmpty())
    }

    @Test
    fun customizeButtonRendersInsideSnackbarProvider() {
        val hostState = SnackbarHostState()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides hostState) {
                    HudToolbarCustomizeButton(onClick = {}, tagPrefix = "hud_test")
                }
            }
        }
        composeRule.onNodeWithTag("hud_test_customize_toolbar_buttons").assertIsDisplayed()
    }

    @Test
    fun toyboxSheetBodyRendersSegmentedSubViewBarAndSectionHeadingsUnderLcars() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedEdge by mutableStateOf(HudToolbarDockEdge.BOTTOM)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                CompositionLocalProvider(LocalLcarsRailHostedSubViewKey provides "world_hud") {
                    Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        HudToolbarToyboxSheetBody(
                            layout = HudToolbarLayoutSettings.DEFAULT,
                            selectedEdge = selectedEdge,
                            onSelectEdge = { selectedEdge = it },
                            searchQuery = "",
                            onSearchQueryChange = {},
                            onSelectDisplayMode = {},
                            onMoveUp = {},
                            onMoveDown = {},
                            onRemove = {},
                            onAdd = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Dock selector remains visible under LCARS (hideOnLcars = false) and uses ThemedSegmentedSubViewBar.
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
        val tabRoleMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        for (edge in HudToolbarDockEdge.entries) {
            val _ = composeRule.onNodeWithTag("hud_toolbar_dock_tab_${edge.key}")
                .assertIsDisplayed()
                .assert(tabRoleMatcher)
        }
        val _ = composeRule.onNodeWithTag("hud_toolbar_dock_tab_right").performClick()
        composeRule.waitForIdle()
        assertEquals(HudToolbarDockEdge.RIGHT, selectedEdge)

        // Section headings use ThemedSectionTitle with heading semantics.
        val _ = composeRule.onNodeWithTag("hud_toolbar_active_heading")
            .assertIsDisplayed()
            .assert(isHeading())
        val availableTitle = context.getString(R.string.hud_toolbar_available_section_header).uppercase()
        assertTrue(
            "Expected available actions heading with heading semantics under LCARS",
            composeRule.onAllNodes(isHeading() and hasText(availableTitle)).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun sideToolbarDockRailScalesChipsWhilePreserving48dpTouchFloorAndTalkBackLabels() {
        var scale by mutableStateOf(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE)
        val actions = listOf(
            HudToolbarActionIds.SHORTCUT_INVENTORY,
            HudToolbarActionIds.SHORTCUT_WORLD_MAP,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldHudSideToolbarDockRail(
                        edge = HudToolbarDockEdge.LEFT,
                        buttonIds = actions,
                        displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                        activeIndicators = HudToolbarActiveIndicators(),
                        enabled = true,
                        recessed = false,
                        maxRailHeightDp = 420.dp,
                        maxRailWidthDp = 200.dp,
                        onDispatchAction = {},
                        onRemoveButton = {},
                        onOpenToolbarButtons = {},
                        onSelectDisplayMode = {},
                        sideToolbarScale = scale,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val firstChip = composeRule.onNodeWithTag("world_toolbar_left_${HudToolbarActionIds.SHORTCUT_INVENTORY}")
        firstChip.assertIsDisplayed()
        firstChip.assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        firstChip.assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
        val compactBounds = firstChip.getUnclippedBoundsInRoot()
        val compactDesc = firstChip.fetchSemanticsNode().config
            .getOrElseNullable(SemanticsProperties.ContentDescription) { null }
        assertTrue(
            "Side toolbar chip must preserve non-empty TalkBack contentDescription at min scale",
            !compactDesc.isNullOrEmpty() && compactDesc.any { it.isNotBlank() },
        )

        composeRule.runOnUiThread {
            scale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE
        }
        composeRule.waitForIdle()

        firstChip.assertIsDisplayed()
        firstChip.assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        val largeBounds = firstChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Increasing sideToolbarScale must increase rendered chip height (${largeBounds.bottom - largeBounds.top} vs ${compactBounds.bottom - compactBounds.top})",
            (largeBounds.bottom - largeBounds.top) > (compactBounds.bottom - compactBounds.top),
        )
    }

    @Test
    fun sideDockedPostureSharesHoistedStateWithBottomClusterAcrossLeftAndRightRails() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeRenderer = FakeWorldRenderEngine()
        var postureExpanded by mutableStateOf(false)
        var postureHaptics = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val up = remember { MutableInteractionSource() }
                val down = remember { MutableInteractionSource() }
                val movementState = HudMovementActionState(
                    isConnected = true,
                    isSeated = false,
                    isFlying = false,
                    postureExpanded = postureExpanded,
                )
                val indicators = HudToolbarActiveIndicators(
                    postureExpanded = postureExpanded,
                )
                val dispatcher = HudMovementActionDispatcher(
                    stateProvider = { movementState },
                    onSetPostureExpanded = { postureExpanded = it },
                    onSitOnGround = { true },
                    onStandUp = { true },
                    onSetFlying = {},
                    currentIsFlying = { false },
                    onPostureHaptic = { postureHaptics++ },
                )
                val dispatchAction: (String) -> Unit = { actionId ->
                    dispatchHudToolbarCatalogAction(
                        actionId = actionId,
                        host = app.host,
                        onOpenMoreDestination = {},
                        onOpenWorldMap = {},
                        onToggleWorldTool = {},
                        onTogglePosture = {
                            val _ = dispatcher.togglePosture()
                        },
                        onToggleSit = {
                            val _ = dispatcher.toggleSit()
                        },
                        onToggleFly = {
                            val _ = dispatcher.toggleFly()
                        },
                    )
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldHudSideToolbarDockRail(
                        edge = HudToolbarDockEdge.LEFT,
                        buttonIds = listOf(HudToolbarActionIds.CORE_POSTURE),
                        displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                        activeIndicators = indicators,
                        enabled = true,
                        recessed = false,
                        maxRailHeightDp = 400.dp,
                        maxRailWidthDp = 160.dp,
                        onDispatchAction = dispatchAction,
                        onRemoveButton = {},
                        onOpenToolbarButtons = {},
                        onSelectDisplayMode = {},
                        movementActionState = movementState,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                    WorldHudSideToolbarDockRail(
                        edge = HudToolbarDockEdge.RIGHT,
                        buttonIds = listOf(HudToolbarActionIds.CORE_POSTURE),
                        displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                        activeIndicators = indicators,
                        enabled = true,
                        recessed = false,
                        maxRailHeightDp = 400.dp,
                        maxRailWidthDp = 160.dp,
                        onDispatchAction = dispatchAction,
                        onRemoveButton = {},
                        onOpenToolbarButtons = {},
                        onSelectDisplayMode = {},
                        movementActionState = movementState,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                    WorldCamFlyActionCluster(
                        host = app.host,
                        renderer = fakeRenderer,
                        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
                        extraHudPadH = 0.dp,
                        trailingDrawerClearance = 0.dp,
                        hudBottomClearance = 0.dp,
                        chatMiniFeedExpanded = false,
                        displayedHud = null,
                        rlvaCanShowHud = true,
                        hudPanExpanded = false,
                        onHudPanExpandedChange = {},
                        hudEditLayoutMode = false,
                        onHudEditLayoutModeChange = {},
                        onHudScalePercentChange = {},
                        isNarrowActionStack = false,
                        actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
                        isSeated = false,
                        isFlying = false,
                        isConnected = true,
                        isGroundSitting = false,
                        parcelAllowsFly = true,
                        rlvaCanFly = true,
                        rlvaCanSitGround = true,
                        rlvaCanUnsit = true,
                        hapticsEnabled = false,
                        scriptControls = ScriptControlState(),
                        upInteraction = up,
                        downInteraction = down,
                        onPulseVerticalStep = {},
                        onCancelVerticalStep = {},
                        camMode = CameraMode.ORBIT,
                        touchFirePressed = false,
                        onTouchFirePressedChange = {},
                        camControlsExpanded = false,
                        onToggleCameraControls = {},
                        isCameraDecoupled = false,
                        localHoverHeight = 0f,
                        visibleHudIds = emptyList(),
                        wornHuds = emptyList(),
                        detachedSessionHuds = emptyList(),
                        onOpenHudMenu = {},
                        onSizeChanged = { _, _ -> },
                        toolbarLayout = HudToolbarLayoutSettings(
                            bottomButtons = listOf(HudToolbarActionIds.CORE_CAM, HudToolbarActionIds.CORE_FLY),
                            leftButtons = listOf(HudToolbarActionIds.CORE_POSTURE),
                            rightButtons = listOf(HudToolbarActionIds.CORE_POSTURE),
                        ),
                        toolbarActiveIndicators = indicators,
                        onDispatchToolbarAction = dispatchAction,
                        postureExpanded = postureExpanded,
                        onPostureExpandedChange = { postureExpanded = it },
                        movementActionDispatcher = dispatcher,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val collapsedState = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val expandedState = app.getString(UiComponentsR.string.a11y_state_expanded)
        val leftPosture = composeRule.onNodeWithTag("world_toolbar_left_${HudToolbarActionIds.CORE_POSTURE}")
        val rightPosture = composeRule.onNodeWithTag("world_toolbar_right_${HudToolbarActionIds.CORE_POSTURE}")

        leftPosture.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        rightPosture.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        assertFalse(HudToolbarActionCatalog.isActionActive(HudToolbarActionIds.CORE_POSTURE, HudToolbarActiveIndicators(postureExpanded = postureExpanded)))
        assertEquals(collapsedState, leftPosture.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        composeRule.onNodeWithTag("world_fly_up").assertDoesNotExist()

        // Tap left rail Posture -> expands Jump/Crouch in bottom cluster and updates both side rails.
        leftPosture.performClick()
        composeRule.waitForIdle()
        assertTrue(postureExpanded)
        assertEquals(1, postureHaptics)
        assertTrue(HudToolbarActionCatalog.isActionActive(HudToolbarActionIds.CORE_POSTURE, HudToolbarActiveIndicators(postureExpanded = postureExpanded)))
        assertEquals(expandedState, leftPosture.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertEquals(expandedState, rightPosture.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        composeRule.onNodeWithTag("world_fly_up").assertIsDisplayed()
        composeRule.onNodeWithTag("world_fly_down").assertIsDisplayed()

        // Tap right rail Posture -> collapses Jump/Crouch and clears active highlight on both rails.
        rightPosture.performClick()
        composeRule.waitForIdle()
        assertFalse(postureExpanded)
        assertEquals(2, postureHaptics)
        assertFalse(HudToolbarActionCatalog.isActionActive(HudToolbarActionIds.CORE_POSTURE, HudToolbarActiveIndicators(postureExpanded = postureExpanded)))
        assertEquals(collapsedState, rightPosture.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        composeRule.onNodeWithTag("world_fly_up").assertDoesNotExist()
    }

    @Test
    fun sideDockedSitAndFlyHonorSeatedStateRlvaLocksParcelCdHapticsAndLandingCleanup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var isSeated by mutableStateOf(false)
        var isFlying by mutableStateOf(false)
        var parcelAllowsFly by mutableStateOf(true)
        var rlvaCanFly by mutableStateOf(true)
        var rlvaCanSitGround by mutableStateOf(true)
        var rlvaCanUnsit by mutableStateOf(true)
        var sitGroundCalls = 0
        var standUpCalls = 0
        val flyHaptics = mutableListOf<Boolean>()
        var cancelVerticalSteps = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val movementState = HudMovementActionState(
                    isConnected = true,
                    isSeated = isSeated,
                    isFlying = isFlying,
                    parcelAllowsFly = parcelAllowsFly,
                    rlvaCanFly = rlvaCanFly,
                    rlvaCanSitGround = rlvaCanSitGround,
                    rlvaCanUnsit = rlvaCanUnsit,
                )
                val indicators = HudToolbarActiveIndicators(
                    isSeated = isSeated,
                    isFlying = isFlying,
                )
                val dispatcher = HudMovementActionDispatcher(
                    stateProvider = { movementState },
                    onSetPostureExpanded = {},
                    onSitOnGround = {
                        sitGroundCalls++
                        isSeated = true
                        true
                    },
                    onStandUp = {
                        standUpCalls++
                        isSeated = false
                        true
                    },
                    onSetFlying = { next -> isFlying = next },
                    currentIsFlying = { isFlying },
                    onFlyToggleHaptic = { flyHaptics += it },
                    onCancelVerticalStep = { cancelVerticalSteps++ },
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldHudSideToolbarDockRail(
                        edge = HudToolbarDockEdge.LEFT,
                        buttonIds = listOf(
                            HudToolbarActionIds.CORE_POSTURE,
                            HudToolbarActionIds.CORE_SIT,
                            HudToolbarActionIds.CORE_FLY,
                        ),
                        displayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
                        activeIndicators = indicators,
                        enabled = true,
                        recessed = false,
                        maxRailHeightDp = 420.dp,
                        maxRailWidthDp = 180.dp,
                        onDispatchAction = { actionId ->
                            dispatchHudToolbarCatalogAction(
                                actionId = actionId,
                                host = app.host,
                                onOpenMoreDestination = {},
                                onOpenWorldMap = {},
                                onToggleWorldTool = {},
                                onTogglePosture = {
                                    val _ = dispatcher.togglePosture()
                                },
                                onToggleSit = {
                                    val _ = dispatcher.toggleSit()
                                },
                                onToggleFly = {
                                    val _ = dispatcher.toggleFly()
                                },
                            )
                        },
                        onRemoveButton = {},
                        onOpenToolbarButtons = {},
                        onSelectDisplayMode = {},
                        movementActionState = movementState,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val lockedState = app.getString(FeatureWorldToolsR.string.world_rlva_locked_state)
        val parcelRestrictedFlyCd = app.getString(FeatureWorldToolsR.string.world_fly_parcel_restricted_cd)
        val postureChip = composeRule.onNodeWithTag("world_toolbar_left_${HudToolbarActionIds.CORE_POSTURE}")
        val sitChip = composeRule.onNodeWithTag("world_toolbar_left_${HudToolbarActionIds.CORE_SIT}")
        val flyChip = composeRule.onNodeWithTag("world_toolbar_left_${HudToolbarActionIds.CORE_FLY}")

        // Standing: Fly toggles on and off with toggle haptics and landing vertical-step cancellation.
        flyChip.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        flyChip.performClick()
        composeRule.waitForIdle()
        assertTrue(isFlying)
        assertEquals(listOf(true), flyHaptics)
        assertEquals(0, cancelVerticalSteps)

        flyChip.performClick()
        composeRule.waitForIdle()
        assertFalse(isFlying)
        assertEquals(listOf(true, false), flyHaptics)
        assertEquals(1, cancelVerticalSteps)

        // Parcel fly restriction updates TalkBack contentDescription on side-docked Fly chip.
        composeRule.runOnUiThread { parcelAllowsFly = false }
        composeRule.waitForIdle()
        flyChip.assertContentDescriptionEquals(parcelRestrictedFlyCd)

        // RLVa @sit=n and @fly=n disable chips and expose RLVa locked stateDescription.
        composeRule.runOnUiThread {
            rlvaCanSitGround = false
            rlvaCanFly = false
        }
        composeRule.waitForIdle()
        sitChip.assertIsNotEnabled()
        flyChip.assertIsNotEnabled()
        assertEquals(lockedState, sitChip.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertEquals(lockedState, flyChip.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        // Re-enable RLVa: tapping Sit sits on ground; seated hides Fly, disables Posture, and tapping Sit stands up.
        composeRule.runOnUiThread {
            rlvaCanSitGround = true
            rlvaCanFly = true
        }
        composeRule.waitForIdle()
        sitChip.assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, sitGroundCalls)
        assertEquals(0, standUpCalls)
        assertTrue(isSeated)
        flyChip.assertDoesNotExist()
        postureChip.assertIsNotEnabled()
        assertTrue(HudToolbarActionCatalog.isActionActive(HudToolbarActionIds.CORE_SIT, HudToolbarActiveIndicators(isSeated = isSeated)))
        sitChip.assertIsEnabled()

        // @unsit=n while seated disables Sit chip with RLVa locked stateDescription.
        composeRule.runOnUiThread { rlvaCanUnsit = false }
        composeRule.waitForIdle()
        sitChip.assertIsNotEnabled()
        assertEquals(lockedState, sitChip.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        // Clearing @unsit=n lets tapping side-docked Sit stand up cleanly.
        composeRule.runOnUiThread { rlvaCanUnsit = true }
        composeRule.waitForIdle()
        sitChip.assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, sitGroundCalls)
        assertEquals(1, standUpCalls)
        assertFalse(isSeated)
        flyChip.assertIsDisplayed()
    }

    @Test
    fun toolbarButtonsPickerSuppressesWorldInputHaltsMovementCancelsTouchAndReleasesPointerCapture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = object : FakeWorldRenderEngine() {
            var cancelActiveTouchGesturesCount: Int = 0
                private set

            override fun cancelActiveTouchGestures() {
                cancelActiveTouchGesturesCount++
            }
        }
        val snackbarHostState = SnackbarHostState()
        lateinit var worldState: WorldScreenState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    worldState = rememberTestWorldScreenState(app = app, renderer = renderer)
                    Box(modifier = Modifier.fillMaxSize()) {
                        with(worldState) {
                            WorldInputHandlerEffects()
                            val activeToolbarPickerEdge = toolbarButtonsPickerEdge
                            if (activeToolbarPickerEdge != null) {
                                HudToolbarToyboxSheet(
                                    host = host,
                                    initialEdge = activeToolbarPickerEdge,
                                    onDismiss = { toolbarButtonsPickerEdge = null },
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Establish active world input, mouselook pointer capture, and in-progress avatar movement.
        composeRule.runOnUiThread {
            app.host.worldInput.setWindowHasFocus(true)
            worldState.windowHasFocus = true
            worldState.surfaceHasViewFocus = true
            worldState.composeHudFocused = false
            renderer.cameraRig.selectMode(CameraMode.MOUSELOOK, app.host.session.bodyYawRadians)
            worldState.camMode = CameraMode.MOUSELOOK
            worldState.handlePointerCaptureChanged(hasCapture = true)
            worldState.stepFwd = 1
            worldState.touchFirePressed = true
            worldState.touchJoystickState = TouchJoystickState(forwardDir = 1, strafeDir = 1, active = true)
        }
        composeRule.waitForIdle()

        assertFalse(worldState.anyNon2dEditOverlayOpen)
        assertFalse(worldState.anyOverlayOpen)
        assertFalse(worldState.worldInputOverlaySuppressed)
        assertTrue(worldState.isWorldInputActive)
        assertTrue(worldState.viewportHoldsFocus)
        assertTrue(worldState.evaluatePointerCapturePolicy())
        val cancelCallsBeforeOpen = renderer.cancelActiveTouchGesturesCount

        // Opening the Toolbar Buttons picker from a side rail must suppress world input and stay hosted.
        composeRule.runOnUiThread {
            worldState.toolbarButtonsPickerEdge = HudToolbarDockEdge.LEFT
        }
        composeRule.waitForIdle()

        assertTrue("anyNon2dEditOverlayOpen must be true while Toolbar Buttons picker is open", worldState.anyNon2dEditOverlayOpen)
        assertTrue("anyOverlayOpen must be true while Toolbar Buttons picker is open", worldState.anyOverlayOpen)
        assertTrue("worldInputOverlaySuppressed must be true while Toolbar Buttons picker is open", worldState.worldInputOverlaySuppressed)
        assertFalse("isWorldInputActive must be false while Toolbar Buttons picker is open", worldState.isWorldInputActive)
        assertFalse(
            "Theater cockpit viewportHoldsFocus must be false while Toolbar Buttons picker is open",
            resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = worldState.anyOverlayOpen,
                textInputFocused = false,
                imeVisible = false,
                windowHasFocus = true,
            ),
        )
        assertFalse("Pointer capture policy must release capture while Toolbar Buttons picker is open", worldState.evaluatePointerCapturePolicy())
        assertTrue(
            "Active viewport touch gestures must be cancelled when Toolbar Buttons picker opens",
            shouldCancelActiveTouchGestures(
                isActive = worldState.isActive,
                isInPip = worldState.isInPip,
                anyOverlayOpen = worldState.anyOverlayOpen,
                hudLoupeActive = worldState.hudLoupeActive,
            ),
        )
        assertEquals("WorldInputHandlerEffects must halt stepFwd when picker opens", 0, worldState.stepFwd)
        assertFalse("WorldInputHandlerEffects must clear touchFirePressed when picker opens", worldState.touchFirePressed)
        assertEquals(
            "WorldInputHandlerEffects must reset touchJoystickState when picker opens",
            TouchJoystickState.NEUTRAL,
            worldState.touchJoystickState,
        )
        assertTrue(
            "haltWorldInputs() must cancel active touch gestures on the renderer",
            renderer.cancelActiveTouchGesturesCount > cancelCallsBeforeOpen,
        )
        assertFalse(
            "Side toolbar dock rails must hide while anyOverlayOpen is true",
            shouldShowWorldSideToolbarDockRails(
                zenMode = false,
                hasSelectedPick = false,
                isOneHandedActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                anyOverlayOpen = worldState.anyOverlayOpen,
                dockedViewportHostActive = false,
            ),
        )

        // Losing pointer capture because the picker opened must not force-exit mouselook.
        composeRule.runOnUiThread {
            worldState.handlePointerCaptureChanged(hasCapture = false)
        }
        composeRule.waitForIdle()
        assertEquals(
            "Releasing pointer capture for Toolbar Buttons picker must preserve mouselook mode",
            CameraMode.MOUSELOOK,
            renderer.cameraRig.mode,
        )

        // The modal sheet remains displayed while anyOverlayOpen is true and restores input on dismiss.
        val _ = composeRule.onNodeWithTag("hud_toolbar_toybox_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hud_toolbar_toybox_close").performClick()
        composeRule.waitForIdle()

        assertNull("Dismissing Toolbar Buttons sheet must clear toolbarButtonsPickerEdge", worldState.toolbarButtonsPickerEdge)
        assertFalse(worldState.anyNon2dEditOverlayOpen)
        assertFalse(worldState.anyOverlayOpen)
        assertFalse(worldState.worldInputOverlaySuppressed)
        assertTrue("isWorldInputActive must resume after dismissing Toolbar Buttons sheet", worldState.isWorldInputActive)
        assertTrue(
            "Pointer capture policy must allow recapture after dismissing Toolbar Buttons sheet",
            worldState.evaluatePointerCapturePolicy(),
        )
        assertTrue(
            "PointerCaptureStateTracker must allow viewport click recapture after sheet dismissal",
            worldState.pointerCaptureTracker.shouldRecaptureOnViewportClick(
                shouldCapture = worldState.evaluatePointerCapturePolicy(),
                pointerCaptured = false,
            ),
        )

        // Verify all dock edges (BOTTOM, LEFT, RIGHT) consistently engage overlay suppression.
        for (edge in HudToolbarDockEdge.entries) {
            composeRule.runOnUiThread { worldState.toolbarButtonsPickerEdge = edge }
            composeRule.waitForIdle()
            assertTrue("anyOverlayOpen must be true for edge $edge", worldState.anyOverlayOpen)
            assertFalse("isWorldInputActive must be false for edge $edge", worldState.isWorldInputActive)

            composeRule.runOnUiThread { worldState.toolbarButtonsPickerEdge = null }
            composeRule.waitForIdle()
            assertFalse("anyOverlayOpen must be false after clearing edge $edge", worldState.anyOverlayOpen)
            assertTrue("isWorldInputActive must be true after clearing edge $edge", worldState.isWorldInputActive)
        }
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        val inputModeManager = LocalInputModeManager.current
        val windowInfo = LocalWindowInfo.current
        val scope = rememberCoroutineScope()
        val hostWindowView = remember { View(app) }
        val backPreviewState = rememberPredictiveBackPreviewState()
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
        )
        val state = remember(renderer, app.host) {
            WorldScreenState(
                host = app.host,
                renderer = renderer,
                selection = renderer to status,
                engineHolder = arrayOf(renderer),
                composedRendererHolder = arrayOf(renderer),
                ctx = app,
                focusManager = focusManager,
                hostWindowView = hostWindowView,
                scope = scope,
                isActiveFlow = MutableStateFlow(true),
                xrManager = OpenXrSessionManager(context = app, displayRotationProvider = { 0 }),
                gyroViewfinder = HandheldGyroViewfinderController(context = app, displayRotationProvider = { 0 }),
                gyroController = GyroCameraController(context = app, displayRotationProvider = { 0 }),
                decoupledYawState = DecoupledYawAccumulator(0f),
                dragAndStylusState = WorldDragAndStylusState(),
                worldBackPreviewState = backPreviewState,
                selectedSnapshotFormatState = mutableStateOf(SnapshotFormat.JPEG),
                selectedSnapshotResolutionState = mutableStateOf(SnapshotResolution.NATIVE),
                compositionGuideModeState = mutableStateOf(CompositionGuideMode.OFF),
                showAspectFrameMaskState = mutableStateOf(false),
                customSnapshotSizeState = mutableStateOf(CustomSnapshotSize()),
                phototoolsCaptureModeState = mutableStateOf(PhototoolsCaptureMode.PHOTO),
                selectedVideoResolutionState = mutableStateOf(VideoResolution.HD_720P),
                selectedVideoAudioModeState = mutableStateOf(VideoAudioMode.WORLD_AUDIO),
                selectedReplayWindowSecondsState = mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS),
                dockedDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                lastNonPeekDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                initialIsActive = true,
                initialLifecycleResumed = true,
            )
        }
        state.owner = owner
        state.density = density
        state.inputModeManager = inputModeManager
        state.windowInfo = windowInfo
        return state
    }
}
