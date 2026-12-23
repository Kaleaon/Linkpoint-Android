package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.flow.MutableStateFlow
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
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val folderA = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val folderB = UUID.fromString("00000000-0000-4000-8000-000000000020")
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
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderA to InventoryFolder(folderA, rootId, "Folder Alpha", -1, 1),
            folderB to InventoryFolder(folderB, rootId, "Folder Beta", -1, 1),
        ),
        items = linkedMapOf(
            folderA to listOf(itemA),
        ),
        loaded = setOf(rootId, folderA, folderB),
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

        // Disconnecting disables Undo button.
        setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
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
}
