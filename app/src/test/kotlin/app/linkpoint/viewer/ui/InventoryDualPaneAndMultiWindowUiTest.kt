package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.theme.LayoutPacks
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

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class InventoryDualPaneAndMultiWindowUiTest {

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
}
