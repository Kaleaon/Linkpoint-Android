package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class InventoryDualPaneAndMultiWindowUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val folderAlpha = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val folderBeta = UUID.fromString("00000000-0000-4000-8000-000000000020")
    private val itemJacket = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = folderAlpha,
        name = "Summer Jacket",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "",
        assetId = null,
    )

    private fun sampleInventory(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderAlpha to InventoryFolder(folderAlpha, rootId, "Folder Alpha", -1, 1),
            folderBeta to InventoryFolder(folderBeta, rootId, "Folder Beta", -1, 1),
        ),
        items = linkedMapOf(
            folderAlpha to listOf(itemJacket),
        ),
        loaded = setOf(rootId, folderAlpha, folderBeta),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Test
    fun wideSplitDualPaneToggleMountsSecondIndependentInventoryPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
        setSessionInventory(host.session, sampleInventory())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        val selectionState = NonWorldSplitSelectionState()

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val density = LocalDensity.current
            val widthPx = with(density) { 1280.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                LocalDecorativeMotionAllowed provides false,
                LocalSnackbarHostState provides snack,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.fillMaxSize()) {
                        NonWorldSplitHost(
                            host = host,
                            destination = NavDestination.INVENTORY,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            posture = WindowPostureState.FLAT,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                            selectionState = selectionState,
                            primaryContent = { InventoryScreen(host = host) },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Dual-pane toggle is visible on wide split; secondary inventory host is not yet mounted.
        composeRule.onNodeWithTag("inventory_dual_pane_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").assertDoesNotExist()

        // Tapping Dual Pane mounts the second independent InventoryScreen in the secondary pane.
        composeRule.onNodeWithTag("inventory_dual_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.inventoryPaneCoordinator.dualPaneEnabled.value)
        composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").assertIsDisplayed()

        // Both panes independently track navigation state and show target-folder banners.
        composeRule.runOnIdle {
            val _ = host.inventoryPaneCoordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
                it.copy(path = listOf(folderAlpha), currentFolderId = folderAlpha)
            }
            val _ = host.inventoryPaneCoordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
                it.copy(path = listOf(folderBeta), currentFolderId = folderBeta)
            }
        }
        composeRule.waitForIdle()
        assertEquals(
            listOf(folderAlpha),
            host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID).path,
        )
        assertEquals(
            listOf(folderBeta),
            host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID).path,
        )
        composeRule.onAllNodesWithTag("inventory_target_folder_banner").assertCountEquals(2)
    }

    @Test
    fun narrowSinglePaneHidesDualPaneToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
        setSessionInventory(host.session, sampleInventory())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalInventoryHostContext provides InventoryHostContext(canToggleDualPane = false),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_dual_pane_toggle").assertDoesNotExist()
    }

    @Test
    fun desktopFloatersNewWindowSpawnsIndependentSecondInventoryFloaterAndClosePreservesPrimary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.closeAllInventoryWindows()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
        host.updateLayoutViewport(1280, 800)
        setSessionInventory(host.session, sampleInventory())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.floatLayoutPanel(LpLayoutModel.INVENTORY_PANEL_ID, LpRect(40, 48, 420, 560))

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("fake_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Primary inventory floater exposes the "New Window" action chip in its titlebar.
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_inventory_new_window").assertIsDisplayed()

        // Clicking "New Window" opens inventory#2 alongside inventory.
        composeRule.onNodeWithTag("floater_inventory_new_window").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_inventory#2").assertIsDisplayed()

        // Primary and secondary hold isolated paths; closing inventory#2 preserves primary path.
        composeRule.runOnIdle {
            val _ = host.inventoryPaneCoordinator.updatePane(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID) {
                it.copy(path = listOf(folderAlpha), currentFolderId = folderAlpha)
            }
            val _ = host.inventoryPaneCoordinator.updatePane("inventory#2") {
                it.copy(path = listOf(folderBeta), currentFolderId = folderBeta)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floater_close_inventory#2").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_inventory#2").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        assertEquals(
            listOf(folderAlpha),
            host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID).path,
        )
        assertFalse(host.layoutState.value.panels.containsKey("inventory#2"))
    }

    @Test
    fun rlvaShowInvLockSimultaneouslyLocksPrimaryAndSecondaryPanes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryPaneCoordinator.setDualPaneEnabled(true)
        setSessionInventory(host.session, sampleInventory())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        // Enforce RLVa @showinv=n.
        host.session.rlva.clearAll()
        host.session.rlva.enabled = true
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(
            UUID.fromString("20000000-0000-4000-8000-000000000001"),
            "Restraint",
            "@showinv=n",
        )
        val selectionState = NonWorldSplitSelectionState()

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val density = LocalDensity.current
            val widthPx = with(density) { 1280.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                LocalDecorativeMotionAllowed provides false,
                LocalSnackbarHostState provides snack,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.fillMaxSize()) {
                        NonWorldSplitHost(
                            host = host,
                            destination = NavDestination.INVENTORY,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            posture = WindowPostureState.FLAT,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                            selectionState = selectionState,
                            primaryContent = { InventoryScreen(host = host) },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Both primary and secondary panes must simultaneously display the RLVa lock state.
        composeRule.onAllNodesWithTag("inventory_rlva_locked").assertCountEquals(2)
        // Clean up RLVa state for subsequent tests.
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
    }

    @Test
    fun dualPaneSecondaryHeaderShowsSingleCollapseButtonAcrossAllSplitModesAndCollapsesSyncingToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
        setSessionInventory(host.session, sampleInventory())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.inventoryPaneCoordinator.setDualPaneEnabled(true)

        val hideLabel = app.getString(R.string.shell_side_pane_hide)
        val showLabel = app.getString(R.string.shell_side_pane_show)
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val enableDualPaneLabel = app.getString(FeatureInventoryR.string.inventory_dual_pane_enable_cd)
        val disableDualPaneLabel = app.getString(FeatureInventoryR.string.inventory_dual_pane_disable_cd)
        val selectionState = NonWorldSplitSelectionState()
        var currentSplitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var currentPosture by mutableStateOf(WindowPostureState.FLAT)
        var sidePaneVisible by mutableStateOf(true)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val density = LocalDensity.current
            val widthPx = with(density) { 1280.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                LocalDecorativeMotionAllowed provides false,
                LocalSnackbarHostState provides snack,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.fillMaxSize()) {
                        NonWorldSplitHost(
                            host = host,
                            destination = NavDestination.INVENTORY,
                            splitMode = currentSplitMode,
                            posture = currentPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = sidePaneVisible,
                            onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                            selectionState = selectionState,
                            primaryContent = { InventoryScreen(host = host) },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val splitModes = listOf(
            SplitCockpitMode.WIDE_HORIZONTAL to WindowPostureState.FLAT,
            SplitCockpitMode.BOOK to WindowPostureState(kind = DevicePostureKind.BOOK),
            SplitCockpitMode.TABLETOP to WindowPostureState(kind = DevicePostureKind.TABLETOP),
            SplitCockpitMode.PORTRAIT_STACKED to WindowPostureState.FLAT,
        )
        for ((mode, posture) in splitModes) {
            composeRule.runOnIdle {
                currentSplitMode = mode
                currentPosture = posture
                sidePaneVisible = true
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").assertIsDisplayed()
            composeRule.onAllNodesWithTag("non_world_side_pane_toggle").assertCountEquals(1)
            val secondaryCollapse = composeRule.onNode(
                hasTestTag("non_world_side_pane_toggle") and
                    hasAnyAncestor(hasTestTag("inventory_dual_pane_secondary_host")),
            )
            secondaryCollapse.assertIsDisplayed()
            secondaryCollapse.assertContentDescriptionEquals(hideLabel)
            secondaryCollapse.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
            val bounds = secondaryCollapse.getUnclippedBoundsInRoot()
            assertTrue("Expected collapse button width >= 48dp in $mode, was ${bounds.width}", bounds.width >= 48.dp)
            assertTrue("Expected collapse button height >= 48dp in $mode, was ${bounds.height}", bounds.height >= 48.dp)
            composeRule.onNodeWithTag("inventory_dual_pane_toggle").assertContentDescriptionEquals(disableDualPaneLabel)
        }

        // Tapping the secondary header collapse button hides the side pane and marks dual-pane inactive.
        composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertFalse(sidePaneVisible)
        composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_dual_pane_toggle").assertContentDescriptionEquals(enableDualPaneLabel)
        composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertContentDescriptionEquals(showLabel)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
    }

    @Test
    fun collapsingSidePaneOnAnotherDestinationAllowsSingleTapDualPaneReopenOnInventory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
        setSessionInventory(host.session, sampleInventory())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.inventoryPaneCoordinator.setDualPaneEnabled(true)

        val enableDualPaneLabel = app.getString(FeatureInventoryR.string.inventory_dual_pane_enable_cd)
        val disableDualPaneLabel = app.getString(FeatureInventoryR.string.inventory_dual_pane_disable_cd)
        val selectionState = NonWorldSplitSelectionState()
        var currentDestination by mutableStateOf(NavDestination.INVENTORY)
        var sidePaneVisible by mutableStateOf(true)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val density = LocalDensity.current
            val widthPx = with(density) { 1280.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                LocalDecorativeMotionAllowed provides false,
                LocalSnackbarHostState provides snack,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.fillMaxSize()) {
                        NonWorldSplitHost(
                            host = host,
                            destination = currentDestination,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            posture = WindowPostureState.FLAT,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = sidePaneVisible,
                            onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                            selectionState = selectionState,
                            primaryContent = {
                                if (currentDestination == NavDestination.INVENTORY) {
                                    InventoryScreen(host = host)
                                } else {
                                    Box(Modifier.fillMaxSize().testTag("mock_other_destination"))
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").assertIsDisplayed()

        // Navigate to Chat and collapse the side pane there.
        composeRule.runOnIdle { currentDestination = NavDestination.CHAT }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertFalse(sidePaneVisible)

        // Return to Inventory: dual-pane toggle must show inactive because the side pane is hidden.
        composeRule.runOnIdle { currentDestination = NavDestination.INVENTORY }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_dual_pane_toggle").assertContentDescriptionEquals(enableDualPaneLabel)

        // Single tap on the dual-pane toggle expands the side pane and mounts the secondary Inventory pane immediately.
        composeRule.onNodeWithTag("inventory_dual_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(sidePaneVisible)
        assertTrue(host.inventoryPaneCoordinator.dualPaneEnabled.value)
        composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_dual_pane_toggle").assertContentDescriptionEquals(disableDualPaneLabel)
    }

    @Test
    fun compactSecondaryHeaderShowsCollapseButtonWhileSinglePaneAndFloaterOmitIt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.closeAllInventoryWindows()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
        setSessionInventory(host.session, sampleInventory())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val hideLabel = app.getString(R.string.shell_side_pane_hide)
        var collapseClicks = 0
        var mode by mutableStateOf("compact_inline")

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    when (mode) {
                        "compact_inline" -> CompositionLocalProvider(
                            LocalInventoryHostContext provides InventoryHostContext(
                                canToggleDualPane = false,
                                isDualPaneActive = true,
                                onCollapseSidePane = { collapseClicks++ },
                                collapseIcon = LinkpointIcons.Nav.ChevronRight,
                            ),
                        ) {
                            Box(Modifier.size(width = 400.dp, height = 640.dp)) {
                                InventoryScreen(
                                    host = host,
                                    instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                                    showInlineTabs = true,
                                )
                            }
                        }

                        "compact_stacked" -> CompositionLocalProvider(
                            LocalInventoryHostContext provides InventoryHostContext(
                                canToggleDualPane = false,
                                isDualPaneActive = true,
                                onCollapseSidePane = { collapseClicks++ },
                                collapseIcon = LinkpointIcons.Nav.ChevronDown,
                            ),
                        ) {
                            Box(Modifier.size(width = 300.dp, height = 640.dp)) {
                                InventoryScreen(
                                    host = host,
                                    instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                                    showInlineTabs = true,
                                )
                            }
                        }

                        "single_pane" -> CompositionLocalProvider(
                            LocalInventoryHostContext provides InventoryHostContext(canToggleDualPane = false),
                        ) {
                            Box(Modifier.size(width = 400.dp, height = 640.dp)) {
                                InventoryScreen(host = host)
                            }
                        }

                        else -> Box(Modifier.size(width = 420.dp, height = 560.dp)) {
                            DesktopFloaterPanelContent(
                                host = host,
                                panelId = LpLayoutModel.INVENTORY_PANEL_ID,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Inline compact header (340dp..459dp) renders the collapse button with >= 48dp touch target.
        val inlineCollapse = composeRule.onNodeWithTag("non_world_side_pane_toggle")
        inlineCollapse.assertIsDisplayed()
        inlineCollapse.assertContentDescriptionEquals(hideLabel)
        val inlineBounds = inlineCollapse.getUnclippedBoundsInRoot()
        assertTrue(inlineBounds.width >= 48.dp)
        assertTrue(inlineBounds.height >= 48.dp)
        inlineCollapse.performClick()
        composeRule.waitForIdle()
        assertEquals(1, collapseClicks)

        // Stacked compact header (< 340dp) also renders the collapse button without clipping.
        composeRule.runOnIdle { mode = "compact_stacked" }
        composeRule.waitForIdle()
        val stackedCollapse = composeRule.onNodeWithTag("non_world_side_pane_toggle")
        stackedCollapse.assertIsDisplayed()
        stackedCollapse.assertContentDescriptionEquals(hideLabel)
        val stackedBounds = stackedCollapse.getUnclippedBoundsInRoot()
        assertTrue(stackedBounds.width >= 48.dp)
        assertTrue(stackedBounds.height >= 48.dp)
        stackedCollapse.performClick()
        composeRule.waitForIdle()
        assertEquals(2, collapseClicks)

        // Single-pane Inventory screen omits the side-pane collapse button.
        composeRule.runOnIdle { mode = "single_pane" }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("non_world_side_pane_toggle").assertDoesNotExist()

        // Desktop floating Inventory window omits the side-pane collapse button.
        composeRule.runOnIdle { mode = "desktop_floater" }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("non_world_side_pane_toggle").assertDoesNotExist()
    }

    @Test
    fun secondaryPaneBackNavigationPreservesPrimaryInventoryNavigation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.inventoryNavigation.reset()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
        setSessionInventory(host.session, sampleInventory())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.inventoryNavigation.navigateToAllPath(listOf(folderAlpha), recordHistory = false)
        val initialPrimaryHistory = host.inventoryNavigation.history.value

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.size(width = 640.dp, height = 720.dp)) {
                        InventoryScreen(
                            host = host,
                            instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                            showInlineTabs = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate into Folder Beta in the secondary pane, then step back.
        composeRule.onNodeWithText("Folder Beta", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        val afterOpenState = host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID)
        assertEquals(listOf(folderBeta), afterOpenState.path)
        assertTrue(
            "Expected secondary navHistory.canGoBack after opening Folder Beta, got ${afterOpenState.navigationHistory}",
            afterOpenState.navigationHistory.canGoBack,
        )

        composeRule.onNodeWithTag("inventory_nav_back").assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val afterBackState = host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID)
        assertEquals(
            "afterOpen=${afterOpenState.navigationHistory}, afterBack=${afterBackState.navigationHistory}, subView=${afterBackState.activeSubView}",
            emptyList<UUID>(),
            afterBackState.path,
        )

        // Primary navigation controller remains completely untouched.
        assertEquals("all", host.inventoryNavigation.activeSubViewKey())
        assertEquals(listOf(folderAlpha), host.inventoryNavigation.allPath.value)
        assertEquals(emptyList<UUID>(), host.inventoryNavigation.libraryPath.value)
        assertEquals(initialPrimaryHistory, host.inventoryNavigation.history.value)
    }

    @Test
    fun secondaryPaneLinkedFolderTapPreservesPrimaryInventoryNavigation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.inventoryNavigation.reset()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)

        val folderLinkItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000099"),
            parentId = rootId,
            name = "Shortcut to Beta",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = folderBeta,
        )
        val invWithFolderLink = sampleInventory().copy(
            items = linkedMapOf(
                rootId to listOf(folderLinkItem),
                folderAlpha to listOf(itemJacket),
            ),
        )
        setSessionInventory(host.session, invWithFolderLink)
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.inventoryNavigation.navigateToAllPath(listOf(folderAlpha), recordHistory = false)
        val initialPrimaryHistory = host.inventoryNavigation.history.value

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.size(width = 480.dp, height = 720.dp)) {
                        InventoryScreen(
                            host = host,
                            instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                            showInlineTabs = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Tap the folder link in the secondary pane; only the secondary pane should open Folder Beta.
        composeRule.onNodeWithText("Shortcut to Beta").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(folderBeta),
            host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID).path,
        )
        assertEquals("all", host.inventoryNavigation.activeSubViewKey())
        assertEquals(listOf(folderAlpha), host.inventoryNavigation.allPath.value)
        assertEquals(initialPrimaryHistory, host.inventoryNavigation.history.value)
    }

    @Test
    fun secondaryPaneFilteredTabFolderOpenPreservesPrimaryInventoryNavigation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.inventoryNavigation.reset()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)

        val inboxFolderId = UUID.fromString("00000000-0000-4000-8000-000000000050")
        val inboxPackId = UUID.fromString("00000000-0000-4000-8000-000000000051")
        val invWithInbox = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderAlpha to InventoryFolder(folderAlpha, rootId, "Folder Alpha", -1, 1),
                folderBeta to InventoryFolder(folderBeta, rootId, "Folder Beta", -1, 1),
                inboxFolderId to InventoryFolder(inboxFolderId, rootId, "Received Items", 50, 1),
                inboxPackId to InventoryFolder(inboxPackId, inboxFolderId, "Inbox Delivery Pack", -1, 1),
            ),
            items = linkedMapOf(
                folderAlpha to listOf(itemJacket),
            ),
            loaded = setOf(rootId, folderAlpha, folderBeta, inboxFolderId, inboxPackId),
        )
        setSessionInventory(host.session, invWithInbox)
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.inventoryNavigation.navigateToAllPath(listOf(folderAlpha), recordHistory = false)
        val initialPrimaryHistory = host.inventoryNavigation.history.value

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.size(width = 480.dp, height = 720.dp)) {
                        InventoryScreen(
                            host = host,
                            instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                            showInlineTabs = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Switch secondary pane to INBOX tab and open the subfolder inside Received Items.
        composeRule.onNodeWithTag("inventory_inline_tab_inbox").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "inbox",
            host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID).activeSubView,
        )

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Inbox Delivery Pack", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Inbox Delivery Pack", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        val secondaryState = host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID)
        assertEquals("all", secondaryState.activeSubView)
        assertEquals(listOf(inboxFolderId, inboxPackId), secondaryState.path)

        // Primary navigation controller stays at Folder Alpha on "all" with untouched history.
        assertEquals("all", host.inventoryNavigation.activeSubViewKey())
        assertEquals(listOf(folderAlpha), host.inventoryNavigation.allPath.value)
        assertEquals(initialPrimaryHistory, host.inventoryNavigation.history.value)
    }

    @Test
    fun secondaryPanePipBoyTabSwitchAndFolderOpenPreservePrimaryInventoryNavigation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.inventoryNavigation.reset()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)

        val inboxFolderId = UUID.fromString("00000000-0000-4000-8000-000000000060")
        val inboxPackId = UUID.fromString("00000000-0000-4000-8000-000000000061")
        val invWithInbox = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderAlpha to InventoryFolder(folderAlpha, rootId, "Folder Alpha", -1, 1),
                folderBeta to InventoryFolder(folderBeta, rootId, "Folder Beta", -1, 1),
                inboxFolderId to InventoryFolder(inboxFolderId, rootId, "Received Items", 50, 1),
                inboxPackId to InventoryFolder(inboxPackId, inboxFolderId, "PipBoy Inbox Pack", -1, 1),
            ),
            items = linkedMapOf(
                folderAlpha to listOf(itemJacket),
            ),
            loaded = setOf(rootId, folderAlpha, folderBeta, inboxFolderId, inboxPackId),
        )
        setSessionInventory(host.session, invWithInbox)
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.inventoryNavigation.navigateToAllPath(listOf(folderAlpha), recordHistory = false)
        val initialPrimaryHistory = host.inventoryNavigation.history.value

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                    Box(Modifier.size(width = 480.dp, height = 720.dp)) {
                        InventoryScreen(
                            host = host,
                            instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Switch tab via Pip-Boy thumb tabs in the secondary pane.
        composeRule.onNodeWithTag("inventory_tab_inbox").performClick()
        composeRule.waitForIdle()

        assertEquals(
            "inbox",
            host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID).activeSubView,
        )
        assertEquals("all", host.inventoryNavigation.activeSubViewKey())
        assertEquals(listOf(folderAlpha), host.inventoryNavigation.allPath.value)
        assertEquals(initialPrimaryHistory, host.inventoryNavigation.history.value)

        // Open the inbox folder from the secondary Pip-Boy pane.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("PipBoy Inbox Pack", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("PipBoy Inbox Pack", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        val secondaryState = host.inventoryPaneCoordinator.paneState(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID)
        assertEquals("all", secondaryState.activeSubView)
        assertEquals(listOf(inboxFolderId, inboxPackId), secondaryState.path)
        assertEquals("all", host.inventoryNavigation.activeSubViewKey())
        assertEquals(listOf(folderAlpha), host.inventoryNavigation.allPath.value)
        assertEquals(initialPrimaryHistory, host.inventoryNavigation.history.value)
    }

    @Test
    fun targetFolderBannerClearsShellOverlayBottomInset() {
        val overlayBottomInset = 84.dp
        val containerHeight = 320.dp

        composeRule.setContent {
            CompositionLocalProvider(
                LocalShellOverlayInsets provides PaddingValues(bottom = overlayBottomInset),
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(
                        modifier = Modifier
                            .size(width = 480.dp, height = containerHeight)
                            .testTag("inventory_target_banner_container"),
                    ) {
                        InventoryTargetFolderBanner(
                            folderName = "Folder Beta",
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val containerBounds = composeRule.onNodeWithTag("inventory_target_banner_container")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val bannerBounds = composeRule.onNodeWithTag("inventory_target_folder_banner")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Target folder banner bottom (${bannerBounds.bottom}) must clear bottom overlay inset ($overlayBottomInset) within container bottom (${containerBounds.bottom})",
            bannerBounds.bottom <= containerBounds.bottom - overlayBottomInset,
        )
    }

    @Test
    fun dualPaneInventoryPinsBothVisibleFoldersAndClosingSecondaryKeepsPrimaryPinned() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.inventoryNavigation.reset()
        host.session.setActiveInventoryPath(emptyList())
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)

        val folderCold = UUID.fromString("00000000-0000-4000-8000-000000000030")
        val invWithCold = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderAlpha to InventoryFolder(folderAlpha, rootId, "Folder Alpha", -1, 1),
                folderBeta to InventoryFolder(folderBeta, rootId, "Folder Beta", -1, 1),
                folderCold to InventoryFolder(folderCold, rootId, "Folder Cold", -1, 1),
            ),
            items = linkedMapOf(
                folderAlpha to listOf(itemJacket),
                folderBeta to emptyList(),
                folderCold to emptyList(),
            ),
            loaded = setOf(rootId, folderAlpha, folderBeta, folderCold),
        )
        setSessionInventory(host.session, invWithCold)
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.inventoryNavigation.navigateToAllPath(listOf(folderAlpha), recordHistory = false)
        val _ = host.inventoryPaneCoordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(path = listOf(folderBeta), currentFolderId = folderBeta)
        }

        var showSecondary by mutableStateOf(true)
        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.fillMaxSize()) {
                        InventoryScreen(host = host)
                        if (showSecondary) {
                            InventoryScreen(
                                host = host,
                                instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // While both panes are mounted, aggressive trim evicts unpinned folderCold while keeping both visible folders pinned.
        val evictedWhileBothOpen = host.session.trimInventoryMemory(aggressive = true)
        assertTrue("Expected unpinned folderCold to be evicted", evictedWhileBothOpen >= 1)
        val loadedWhileBothOpen = host.session.inventory.value.loaded
        assertFalse("Unpinned folderCold should be evicted", folderCold in loadedWhileBothOpen)
        assertTrue("Primary pane folderAlpha must remain pinned", folderAlpha in loadedWhileBothOpen)
        assertTrue("Secondary pane folderBeta must remain pinned", folderBeta in loadedWhileBothOpen)

        // Closing the secondary pane unpins folderBeta while preserving the surviving primary pane's folderAlpha pin.
        composeRule.runOnIdle {
            showSecondary = false
        }
        composeRule.waitForIdle()

        val evictedAfterSecondaryClosed = host.session.trimInventoryMemory(aggressive = true)
        assertTrue("Expected closed secondary folderBeta to be evicted", evictedAfterSecondaryClosed >= 1)
        val loadedAfterSecondaryClosed = host.session.inventory.value.loaded
        assertFalse("Closed secondary folderBeta should be evicted", folderBeta in loadedAfterSecondaryClosed)
        assertTrue("Surviving primary folderAlpha must remain pinned", folderAlpha in loadedAfterSecondaryClosed)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
    }

    @Test
    fun dualPaneSearchSelectionAndUnrelatedNavigationDoNotRecomposeSiblingPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryPaneCoordinator.clear()
        host.inventoryUndoCoordinator.clear()
        host.inventoryNavigation.reset()
        host.subViews.reset()
        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)

        val itemBoots = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
            parentId = folderAlpha,
            name = "Winter Boots",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = null,
        )
        val itemHat = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
            parentId = folderAlpha,
            name = "Trail Hat",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = null,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderAlpha to InventoryFolder(folderAlpha, rootId, "Folder Alpha", -1, 1),
                folderBeta to InventoryFolder(folderBeta, rootId, "Folder Beta", -1, 1),
            ),
            items = linkedMapOf(
                folderAlpha to listOf(itemJacket, itemBoots, itemHat),
                folderBeta to emptyList(),
            ),
            loaded = setOf(rootId, folderAlpha, folderBeta),
        )
        setSessionInventory(host.session, inv)
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.inventoryNavigation.navigateToAllPath(listOf(folderAlpha), recordHistory = false)
        val _ = host.inventoryPaneCoordinator.updatePane(InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID) {
            it.copy(path = listOf(folderBeta), currentFolderId = folderBeta)
        }

        val primaryId = InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID
        val secondaryId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID
        val compositionCounts = linkedMapOf(primaryId to 0, secondaryId to 0)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(
                LocalSnackbarHostState provides snack,
                LocalDecorativeMotionAllowed provides false,
                LocalInventoryCompositionObserver provides { id ->
                    compositionCounts[id] = (compositionCounts[id] ?: 0) + 1
                },
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Row(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .testTag("primary_pane_host"),
                        ) {
                            InventoryScreen(host = host, instanceId = primaryId)
                        }
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .testTag("secondary_pane_host"),
                        ) {
                            InventoryScreen(host = host, instanceId = secondaryId, showInlineTabs = true)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("inventory_target_folder_banner").assertCountEquals(2)

        // 1. Toggling K = 3 item selections in the primary pane triggers 0 recompositions in the
        //    secondary pane and no double recomposition in the primary pane.
        composeRule.onNode(
            hasTestTag("inventory_multi_select_toggle") and hasAnyAncestor(hasTestTag("primary_pane_host")),
        ).performClick()
        composeRule.waitForIdle()

        compositionCounts[primaryId] = 0
        compositionCounts[secondaryId] = 0
        for (itemName in listOf("Summer Jacket", "Winter Boots", "Trail Hat")) {
            composeRule.onNode(
                hasText(itemName) and hasAnyAncestor(hasTestTag("primary_pane_host")),
                useUnmergedTree = true,
            ).performClick()
            composeRule.waitForIdle()
        }
        assertEquals(
            "Toggling 3 selections in primary must not recompose secondary pane",
            0,
            compositionCounts[secondaryId],
        )
        assertEquals(
            "Toggling 3 selections in primary must recompose primary once per toggle (no double recomposition)",
            3,
            compositionCounts[primaryId],
        )

        // Exit multi-select mode before testing search keystrokes.
        composeRule.onNode(
            hasTestTag("inventory_multi_select_close") and hasAnyAncestor(hasTestTag("primary_pane_host")),
        ).performClick()
        composeRule.waitForIdle()

        // 2. Typing K = 5 search characters in the primary pane (after entering search mode)
        //    triggers 0 recompositions in the secondary pane and no double recomposition in primary.
        val primarySearchInput = composeRule.onNode(
            hasTestTag("inventory_search_input") and hasAnyAncestor(hasTestTag("primary_pane_host")),
        )
        primarySearchInput.performTextInput("s")
        composeRule.waitForIdle()

        compositionCounts[primaryId] = 0
        compositionCounts[secondaryId] = 0
        for (ch in listOf("u", "m", "m", "e", "r")) {
            primarySearchInput.performTextInput(ch)
            composeRule.waitForIdle()
        }
        assertEquals(
            "Typing 5 search characters in primary must not recompose secondary pane",
            0,
            compositionCounts[secondaryId],
        )
        assertEquals(
            "Typing 5 search characters in primary must recompose primary once per keystroke (no double recomposition)",
            5,
            compositionCounts[primaryId],
        )

        // 3. Switching ScreenSubViewRegistry for an unrelated screen (SCREEN_CHAT) triggers
        //    0 recompositions in both primary and secondary inventory panes.
        compositionCounts[primaryId] = 0
        compositionCounts[secondaryId] = 0
        composeRule.runOnIdle {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
            host.subViews.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "online")
        }
        composeRule.waitForIdle()
        assertEquals(
            "Switching unrelated screen sub-views must not recompose primary inventory pane",
            0,
            compositionCounts[primaryId],
        )
        assertEquals(
            "Switching unrelated screen sub-views must not recompose secondary inventory pane",
            0,
            compositionCounts[secondaryId],
        )

        // 4. Navigating primary folders while currentFolderId stays null (active search) triggers
        //    0 recompositions in the secondary pane.
        compositionCounts[primaryId] = 0
        compositionCounts[secondaryId] = 0
        composeRule.runOnIdle {
            host.inventoryNavigation.navigateToAllPath(listOf(folderBeta), recordHistory = true)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Primary pane should still observe its own navigation change",
            (compositionCounts[primaryId] ?: 0) >= 1,
        )
        assertEquals(
            "Navigating primary folders without changing target status must not recompose secondary pane",
            0,
            compositionCounts[secondaryId],
        )
    }
}
