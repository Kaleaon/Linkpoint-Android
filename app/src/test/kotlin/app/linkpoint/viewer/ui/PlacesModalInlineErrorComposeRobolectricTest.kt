package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LandmarkDestinationFolder
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PlacesModalInlineErrorComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun createFolderDialogRendersInlineErrorOnAsyncFailurePreservesInputAndClearsOnEdit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        val unknownParentId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val tree = LandmarkFolderTree(
            rootFolderId = unknownParentId,
            destinationFolders = listOf(
                LandmarkDestinationFolder(
                    folderId = unknownParentId,
                    name = "Landmarks",
                    path = "Landmarks",
                    depth = 0,
                ),
            ),
        )
        var folderName by mutableStateOf("Favorites")
        var parentId by mutableStateOf<UUID?>(unknownParentId)
        var dismissed = false
        val statuses = mutableListOf<Pair<Boolean, String>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PlacesCreateFolderDialog(
                    host = host,
                    landmarkTree = tree,
                    isConnected = true,
                    newFolderNameInput = folderName,
                    onNewFolderNameChange = { folderName = it },
                    newFolderParentId = parentId,
                    onNewFolderParentChange = { parentId = it },
                    disconnectedMsg = "Disconnected from grid.",
                    onDismiss = { dismissed = true },
                    onFolderExpanded = {},
                    onStatus = { isError, msg -> statuses += isError to msg },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("places_create_folder_confirm_button")
            .assertIsDisplayed()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("places_create_folder_error_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("places_create_folder_error_banner").assertIsDisplayed()
        assertFalse("Dialog must remain open on folder creation error", dismissed)
        assertTrue("Parent onStatus must not receive folder creation error", statuses.isEmpty())
        assertEquals("Favorites", folderName)

        // Editing the folder name clears the inline error banner.
        composeRule.onNodeWithTag("places_create_folder_name_input")
            .performTextInput(" 2")
        composeRule.waitForIdle()
        assertTrue(
            "Inline folder error banner should clear on name edit",
            composeRule.onAllNodesWithTag("places_create_folder_error_banner").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun createFolderDialogRendersInlineErrorOnDisconnectAndClearsOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        val rootId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val tree = LandmarkFolderTree(
            rootFolderId = rootId,
            destinationFolders = listOf(
                LandmarkDestinationFolder(
                    folderId = rootId,
                    name = "Landmarks",
                    path = "Landmarks",
                    depth = 0,
                ),
            ),
        )
        var connected by mutableStateOf(true)
        var folderName by mutableStateOf("Travel")
        var parentId by mutableStateOf<UUID?>(rootId)
        var dismissed = false
        val statuses = mutableListOf<Pair<Boolean, String>>()
        val disconnectedMsg = "Disconnected from simulator."

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PlacesCreateFolderDialog(
                    host = host,
                    landmarkTree = tree,
                    isConnected = connected,
                    newFolderNameInput = folderName,
                    onNewFolderNameChange = { folderName = it },
                    newFolderParentId = parentId,
                    onNewFolderParentChange = { parentId = it },
                    disconnectedMsg = disconnectedMsg,
                    onDismiss = { dismissed = true },
                    onFolderExpanded = {},
                    onStatus = { isError, msg -> statuses += isError to msg },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("places_create_folder_confirm_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_create_folder_error_banner")
            .assertIsDisplayed()
            .assertTextContains(disconnectedMsg, substring = true)
        assertFalse("Dialog must remain open on disconnect", dismissed)
        assertTrue("Parent onStatus must not receive disconnect error", statuses.isEmpty())
        assertEquals("Travel", folderName)

        // Transitioning isConnected false -> true clears the stale disconnect banner.
        composeRule.runOnIdle { connected = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { connected = true }
        composeRule.waitForIdle()
        assertTrue(
            "Inline folder error banner should clear on reconnect",
            composeRule.onAllNodesWithTag("places_create_folder_error_banner").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun createLandmarkDialogRendersInlineErrorOnDisconnectPreservesInputsAndClearsOnEditAndReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        val rootId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val tree = LandmarkFolderTree(
            rootFolderId = rootId,
            destinationFolders = listOf(
                LandmarkDestinationFolder(
                    folderId = rootId,
                    name = "Landmarks",
                    path = "Landmarks",
                    depth = 0,
                ),
            ),
        )
        var connected by mutableStateOf(true)
        var nameInput by mutableStateOf("Home Pier")
        var descInput by mutableStateOf("Sunset dock")
        var pinToFavorites by mutableStateOf(false)
        var targetFolderId by mutableStateOf<UUID?>(rootId)
        var dismissed = false
        val statuses = mutableListOf<Pair<Boolean, String>>()
        val disconnectedMsg = "Not connected to a region."

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PlacesCreateLandmarkDialog(
                    host = host,
                    landmarkTree = tree,
                    isConnected = connected,
                    createNameInput = nameInput,
                    onCreateNameChange = { nameInput = it },
                    createDescInput = descInput,
                    onCreateDescChange = { descInput = it },
                    createPinToFavorites = pinToFavorites,
                    onCreatePinChange = { pinToFavorites = it },
                    createTargetFolderId = targetFolderId,
                    onCreateTargetFolderChange = { targetFolderId = it },
                    disconnectedMsg = disconnectedMsg,
                    createdMsg = "Saved",
                    createdPinnedMsg = "Saved & pinned",
                    createFailedMsg = "Failed",
                    onDismiss = { dismissed = true },
                    onFolderExpanded = {},
                    onStatus = { isError, msg -> statuses += isError to msg },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("places_create_landmark_save_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_create_landmark_error_banner")
            .assertIsDisplayed()
            .assertTextContains(disconnectedMsg, substring = true)
        assertFalse("Dialog must remain open on disconnect", dismissed)
        assertTrue("Parent onStatus must not receive disconnect error", statuses.isEmpty())
        assertEquals("Home Pier", nameInput)
        assertEquals("Sunset dock", descInput)

        // Editing name input clears the inline error banner.
        composeRule.onNodeWithTag("places_create_landmark_name_input")
            .performTextInput(" East")
        composeRule.waitForIdle()
        assertTrue(
            "Inline landmark error banner should clear on input edit",
            composeRule.onAllNodesWithTag("places_create_landmark_error_banner").fetchSemanticsNodes().isEmpty(),
        )

        // Retrying while still disconnected shows the banner again, then reconnect clears it.
        val _ = composeRule.onNodeWithTag("places_create_landmark_save_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("places_create_landmark_error_banner").assertIsDisplayed()

        composeRule.runOnIdle { connected = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { connected = true }
        composeRule.waitForIdle()
        assertTrue(
            "Inline landmark error banner should clear on reconnect",
            composeRule.onAllNodesWithTag("places_create_landmark_error_banner").fetchSemanticsNodes().isEmpty(),
        )
    }
}
