package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.CoroutineScope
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
@Config(qualifiers = "w480dp-h1400dp")
class InventoryNavHistoryAndUndoUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val folderA = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val folderB = UUID.fromString("00000000-0000-4000-8000-000000000020")
    private val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
    private val libFolderId = UUID.fromString("00000000-0000-4000-8000-000000000110")
    private val itemA = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = folderA,
        name = "Summer Jacket",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "",
        assetId = null,
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        libraryRootId = libRootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderA to InventoryFolder(folderA, rootId, "Folder Alpha", -1, 1),
            folderB to InventoryFolder(folderB, rootId, "Folder Beta", -1, 1),
            libRootId to InventoryFolder(libRootId, null, "Library", -1, 1),
            libFolderId to InventoryFolder(libFolderId, libRootId, "Library Outfits", -1, 1),
        ),
        items = linkedMapOf(
            folderA to listOf(itemA),
        ),
        loaded = setOf(rootId, folderA, folderB, libRootId, libFolderId),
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
    fun headerNavigationAndUndoControlsMeetTouchTargetsAndTrackFolderHistory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryNavigationHistory.value = InventoryNavigationHistoryState()
        host.inventoryUndoCoordinator.clear()
        setSessionInventory(host.session, sampleState())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Back, Forward, Undo, Redo buttons exist, meet 48dp target size, and start disabled.
        composeRule.onNodeWithTag("inventory_nav_back")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_nav_forward")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_undo_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_redo_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()

        // Navigate into Folder Alpha -> Back becomes enabled.
        composeRule.onNodeWithText("Folder Alpha").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_nav_back").assertIsEnabled()
        composeRule.onNodeWithTag("inventory_nav_forward").assertIsNotEnabled()

        // Tap Back -> returns to root and enables Forward.
        composeRule.onNodeWithTag("inventory_nav_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Folder Beta").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_nav_back").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_nav_forward").assertIsEnabled()

        // Tap Forward -> returns to Folder Alpha.
        composeRule.onNodeWithTag("inventory_nav_forward").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()

        // Recording an undo command enables the Undo button while connected.
        host.inventoryUndoCoordinator.record(
            InventoryUndoCommand.Rename(itemA.id, false, "Summer Jacket", "Winter Jacket"),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_undo_button").assertIsEnabled()

        // Losing connection disables Undo button even while an undo command is still queued.
        setSessionConnectionState(host.session, ConnectionState.RECONNECTING)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_undo_button").assertIsNotEnabled()

        // Logout clears session stacks.
        host.logout()
        composeRule.waitForIdle()
        assertFalse(host.inventoryNavigationHistory.value.canGoBack)
        assertFalse(host.inventoryNavigationHistory.value.canGoForward)
        assertFalse(host.inventoryUndoCoordinator.state.value.canUndo)
        assertFalse(host.inventoryUndoCoordinator.state.value.canRedo)
        assertTrue(host.inventoryNavigationHistory.value.backStack.isEmpty())
    }

    @Test
    fun classicBackAndForwardClearActiveSearchToRevealTargetFolder() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryNavigation.reset()
        host.inventoryUndoCoordinator.clear()
        setSessionInventory(host.session, sampleState())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate into Folder Alpha.
        composeRule.onNodeWithText("Folder Alpha").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()

        // Type a search query that hides Folder Beta, then step Back -> search clears and root contents appear.
        composeRule.onNodeWithTag("inventory_search_input").performTextInput("Jacket")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Folder Beta").assertDoesNotExist()

        composeRule.onNodeWithTag("inventory_nav_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Folder Beta").assertIsDisplayed()

        // Type a search query that hides Summer Jacket, then step Forward -> search clears and Folder Alpha appears.
        composeRule.onNodeWithTag("inventory_search_input").performTextInput("Beta")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertDoesNotExist()

        composeRule.onNodeWithTag("inventory_nav_forward").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
    }

    @Test
    fun subViewBarHostTabSwitchesRecordHistoryAndBackRestoresNestedFolder() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryNavigation.reset()
        host.inventoryUndoCoordinator.clear()
        setSessionInventory(host.session, sampleState())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Column {
                        SubViewBarHost(
                            host = host,
                            screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                        )
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Visit nested Folder Alpha in All.
        composeRule.onNodeWithText("Folder Alpha").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()

        // Switch to Recent via SubViewBarHost, then tap Back -> returns to Folder Alpha in All.
        composeRule.onNodeWithTag("inventory_tab_recent").performClick()
        composeRule.waitForIdle()
        assertEquals("recent", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])

        composeRule.onNodeWithTag("inventory_nav_back").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
        assertEquals(listOf(folderA), host.inventoryNavigation.allPath.value)
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()

        // Switch to Library via SubViewBarHost, then tap Back -> returns to Folder Alpha in All.
        composeRule.onNodeWithTag("inventory_tab_library").performClick()
        composeRule.waitForIdle()
        assertEquals("library", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])

        composeRule.onNodeWithTag("inventory_nav_back").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
        assertEquals(listOf(folderA), host.inventoryNavigation.allPath.value)
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
    }

    @Test
    fun pipBoyCommandBarControlsMeetParitySearchResetTabHistoryAndLogoutCleanup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryNavigation.reset()
        host.inventoryUndoCoordinator.clear()
        setSessionInventory(host.session, sampleState())
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PIP_BOY,
            ) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Back, Forward, Undo, Redo render in Pip-Boy with >= 48dp touch targets and start disabled.
        composeRule.onNodeWithTag("inventory_nav_back")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_nav_forward")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_undo_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_redo_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()

        // Navigate into Folder Alpha -> Back becomes enabled.
        composeRule.onNodeWithText("Folder Alpha").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_nav_back").assertIsEnabled()

        // Expand Pip-Boy search, type query, tap Back -> search clears & collapses, root folder is shown.
        composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").performTextInput("Jacket")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_nav_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").assertDoesNotExist()
        composeRule.onNodeWithText("Folder Beta").assertIsDisplayed()

        // Tap Forward -> returns to Folder Alpha.
        composeRule.onNodeWithTag("inventory_nav_forward").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()

        // Switch tab via PipBoyInventoryThumbTabs -> Back restores nested Folder Alpha.
        composeRule.onNodeWithTag("inventory_tab_recent").performClick()
        composeRule.waitForIdle()
        assertEquals("recent", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])

        composeRule.onNodeWithTag("inventory_nav_back").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
        assertEquals(listOf(folderA), host.inventoryNavigation.allPath.value)
        composeRule.onNodeWithText("Summer Jacket").assertIsDisplayed()

        // Undo enables when connected and command is recorded, disables when disconnected.
        host.inventoryUndoCoordinator.record(
            InventoryUndoCommand.Rename(itemA.id, false, "Summer Jacket", "Winter Jacket"),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_undo_button").assertIsEnabled()

        setSessionConnectionState(host.session, ConnectionState.RECONNECTING)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_undo_button").assertIsNotEnabled()

        // Switching to Library hides Undo/Redo while keeping Back enabled to return to Folder Alpha.
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        composeRule.onNodeWithTag("inventory_tab_library").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_undo_button").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_redo_button").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_nav_back").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
        assertEquals(listOf(folderA), host.inventoryNavigation.allPath.value)

        // Logout clears both folder paths and navigation history stacks.
        host.logout()
        composeRule.waitForIdle()
        assertTrue(host.inventoryNavigation.allPath.value.isEmpty())
        assertTrue(host.inventoryNavigation.libraryPath.value.isEmpty())
        assertFalse(host.inventoryNavigation.history.value.canGoBack)
        assertFalse(host.inventoryNavigation.history.value.canGoForward)
    }

    @Test
    fun launchBulkInventoryOperationSuppressesUndoWhenZeroTargetsSucceedAndRecordsOnlySucceededIdsOnPartialSuccess() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastFailedRefresh: UUID? = null
        var notecardEditMode: NotecardEditMode? = null
        var linkManagerRequest: LinkManagerLaunchRequest? = null
        val uiState = InventoryUiState(
            initialLayoutMode = InventoryLayoutMode.LIST,
            onPersistLayoutMode = {},
            initialRecentsStripCollapsed = false,
            onPersistRecentsStripCollapsed = {},
            getLastFailedRefreshFolderId = { lastFailedRefresh },
            setLastFailedRefreshFolderId = { lastFailedRefresh = it },
            getNotecardEditorMode = { notecardEditMode },
            setNotecardEditorMode = { notecardEditMode = it },
            getLinkManagerRequest = { linkManagerRequest },
            setLinkManagerRequest = { linkManagerRequest = it },
        )
        val snack = SnackbarHostState()
        var scopeRef: CoroutineScope? = null
        val recordedCommands = mutableListOf<InventoryUndoCommand>()
        var buildUndoInvocations = 0

        composeRule.setContent {
            scopeRef = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SnackbarHost(hostState = snack)
            }
        }
        composeRule.waitForIdle()
        val uiScope = requireNotNull(scopeRef)

        val snapshotEntries = listOf(
            InventoryUndoCommand.TrashedEntry(folderA, isFolder = true, name = "Folder Alpha", previousParentId = rootId),
            InventoryUndoCommand.TrashedEntry(itemA.id, isFolder = false, name = itemA.name, previousParentId = folderA),
            InventoryUndoCommand.TrashedEntry(folderB, isFolder = true, name = "Folder Beta", previousParentId = rootId),
        )

        // 1. Failed parent with pruned child: succeeded == 0 -> buildUndoCommand is skipped,
        //    no undo command is recorded, and snackbar has no Undo action.
        composeRule.runOnIdle {
            launchBulkInventoryOperation(
                ctx = app,
                uiScope = uiScope,
                uiState = uiState,
                snack = snack,
                totalCount = 2,
                verb = "Moving to Trash",
                pastTense = "Moved to Trash",
                undoLabel = "Undo",
                buildUndoCommand = { result ->
                    buildUndoInvocations++
                    val succeeded = snapshotEntries.filter { it.id in result.succeededIds }
                    if (succeeded.isNotEmpty()) InventoryUndoCommand.Trash(succeeded) else null
                },
                onRecordUndoCommand = recordedCommands::add,
                onUndoAction = {},
            ) {
                BulkInventoryResult(
                    succeeded = 0,
                    failed = 1,
                    failedIds = setOf(folderA),
                    succeededIds = emptySet(),
                    errors = listOf("Protected folder"),
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            !uiState.mutationBusy && snack.currentSnackbarData != null
        }
        assertEquals(0, buildUndoInvocations)
        assertTrue(recordedCommands.isEmpty())
        assertEquals(null, snack.currentSnackbarData?.visuals?.actionLabel)
        composeRule.runOnIdle { snack.currentSnackbarData?.dismiss() }
        composeRule.waitForIdle()

        // 2. Partial success: failed parent + pruned child + succeeding sibling ->
        //    records only the succeeded top-level sibling and shows the Undo snackbar.
        composeRule.runOnIdle {
            launchBulkInventoryOperation(
                ctx = app,
                uiScope = uiScope,
                uiState = uiState,
                snack = snack,
                totalCount = 3,
                verb = "Moving to Trash",
                pastTense = "Moved to Trash",
                undoLabel = "Undo",
                buildUndoCommand = { result ->
                    buildUndoInvocations++
                    val succeeded = snapshotEntries.filter { it.id in result.succeededIds }
                    if (succeeded.isNotEmpty()) InventoryUndoCommand.Trash(succeeded) else null
                },
                onRecordUndoCommand = recordedCommands::add,
                onUndoAction = {},
            ) {
                BulkInventoryResult(
                    succeeded = 1,
                    failed = 1,
                    failedIds = setOf(folderA),
                    succeededIds = setOf(folderB),
                    errors = listOf("Protected folder"),
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            !uiState.mutationBusy && snack.currentSnackbarData != null
        }
        assertEquals(1, buildUndoInvocations)
        assertEquals(1, recordedCommands.size)
        val trashCmd = recordedCommands.single() as InventoryUndoCommand.Trash
        assertEquals(listOf(folderB), trashCmd.entries.map { it.id })
        assertEquals("Undo", snack.currentSnackbarData?.visuals?.actionLabel)
    }
}
