package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ProtectedFoldersLogicAndUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val bodyPartsId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val outfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val headsId = UUID.fromString("00000000-0000-4000-8000-0000000000a0")
    private val meshBodiesId = UUID.fromString("00000000-0000-4000-8000-0000000000a1")
    private val evoxHeadsId = UUID.fromString("00000000-0000-4000-8000-0000000000a2")
    private val mainOutfitsId = UUID.fromString("00000000-0000-4000-8000-0000000000a3")
    private val staleMissingId = UUID.fromString("00000000-0000-4000-8000-0000000000ff")

    private fun sampleState(protectedIds: Set<UUID> = setOf(meshBodiesId, evoxHeadsId, mainOutfitsId)): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            bodyPartsId to InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
            outfitsId to InventoryFolder(outfitsId, rootId, "Outfits", 48, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            headsId to InventoryFolder(headsId, bodyPartsId, "Heads", -1, 1),
            meshBodiesId to InventoryFolder(meshBodiesId, bodyPartsId, "Mesh Bodies (No-Copy)", -1, 1),
            evoxHeadsId to InventoryFolder(evoxHeadsId, headsId, "Lelutka EvoX Heads", -1, 1),
            mainOutfitsId to InventoryFolder(mainOutfitsId, outfitsId, "Main Outfits", -1, 1),
        ),
        loaded = setOf(rootId, bodyPartsId, outfitsId, trashId, headsId, meshBodiesId, evoxHeadsId, mainOutfitsId),
        userProtectedFolderIds = protectedIds,
    )

    @Test
    fun capabilitiesAndBulkGuards_blockProtectedFoldersAndAncestors_butAllowSubfolders() {
        val state = sampleState(setOf(evoxHeadsId))
        val protectedFolder = state.folders.getValue(evoxHeadsId)
        val ancestorFolder = state.folders.getValue(headsId)
        val normalFolder = state.folders.getValue(meshBodiesId)
        val systemFolder = state.folders.getValue(bodyPartsId)

        val protectedCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(protectedFolder))
        assertTrue(protectedCaps.isUserProtectedFolder)
        assertTrue(protectedCaps.canToggleProtection)
        assertTrue(protectedCaps.canCreateSubfolder)
        assertFalse(protectedCaps.canRename)
        assertFalse(protectedCaps.canMove)
        assertFalse(protectedCaps.canMoveToTrash)
        assertFalse(protectedCaps.canDeletePermanentlyWithConfirm)
        assertFalse(protectedCaps.canShare)
        assertTrue(InventoryActionLogic.isProtectedForBulkDelete(state, protectedFolder))
        assertEquals(
            InventoryShareBlockedReason.USER_PROTECTED_FOLDER,
            InventoryActionLogic.shareValidationError(state, InventoryTarget.Folder(protectedFolder)),
        )

        val ancestorCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(ancestorFolder))
        assertFalse(ancestorCaps.isUserProtectedFolder)
        assertTrue(ancestorCaps.hasProtectedDescendant)
        assertFalse(ancestorCaps.canRename)
        assertFalse(ancestorCaps.canMove)
        assertFalse(ancestorCaps.canMoveToTrash)
        assertFalse(ancestorCaps.canShare)
        assertTrue(InventoryActionLogic.isProtectedForBulkDelete(state, ancestorFolder))

        val normalCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(normalFolder))
        assertFalse(normalCaps.isUserProtectedFolder)
        assertTrue(normalCaps.canToggleProtection)
        assertTrue(normalCaps.canRename)
        assertTrue(normalCaps.canMove)
        assertTrue(normalCaps.canMoveToTrash)
        assertFalse(InventoryActionLogic.isProtectedForBulkDelete(state, normalFolder))

        val systemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(systemFolder))
        assertTrue(systemCaps.isProtectedSystemFolder)
        assertFalse(systemCaps.canToggleProtection)

        val bulkWithProtected = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Folder(normalFolder), InventoryTarget.Folder(protectedFolder)),
        )
        assertFalse(bulkWithProtected.canMove)
        assertFalse(bulkWithProtected.canMoveToTrash)
        assertTrue(bulkWithProtected.hasProtectedSelection)
    }

    @Test
    fun filterProtectedFolders_ignoresStaleIdsAndMatchesNameOrPath() {
        val state = sampleState(setOf(meshBodiesId, evoxHeadsId, mainOutfitsId, staleMissingId, bodyPartsId))
        val all = InventoryActionLogic.filterProtectedFolders(state)
        assertEquals(3, all.size)
        assertEquals(listOf("Lelutka EvoX Heads", "Main Outfits", "Mesh Bodies (No-Copy)"), all.map { it.folder.name })
        assertEquals("My Inventory > Body Parts > Heads", all[0].parentPath)

        val byPath = InventoryActionLogic.filterProtectedFolders(state, query = "body parts")
        assertEquals(listOf("Lelutka EvoX Heads", "Mesh Bodies (No-Copy)"), byPath.map { it.folder.name })

        val byName = InventoryActionLogic.filterProtectedFolders(state, query = "outfits")
        assertEquals(listOf("Main Outfits"), byName.map { it.folder.name })
    }

    @Test
    fun folderRow_displaysLockIconOnlyWhenUserProtected() {
        var state by mutableStateOf(sampleState(setOf(meshBodiesId)))
        val folder = state.folders.getValue(meshBodiesId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                FolderRow(
                    folder = folder,
                    inv = state,
                    showLocation = false,
                    onOpen = {},
                    onOpenActions = {},
                )
            }
        }

        composeRule.onNodeWithTag("inventory_folder_protected_icon_$meshBodiesId", useUnmergedTree = true).assertIsDisplayed()

        state = sampleState(emptySet())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_folder_protected_icon_$meshBodiesId", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun protectedFoldersSheetContent_filtersNavigatesAndUnprotects() {
        var state by mutableStateOf(sampleState())
        var query by mutableStateOf("")
        var openedFolder: InventoryFolder? = null
        var dismissed = false

        composeRule.setContent {
            val all = InventoryActionLogic.filterProtectedFolders(state)
            val filtered = InventoryActionLogic.filterProtectedFolders(state, query = query)
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                ProtectedFoldersSheetContent(
                    entries = filtered,
                    totalProtectedCount = all.size,
                    query = query,
                    onQueryChange = { query = it },
                    onOpenFolder = { openedFolder = it },
                    onUnprotectFolder = { folder ->
                        state = state.copy(userProtectedFolderIds = state.userProtectedFolderIds - folder.id)
                    },
                    onDismiss = { dismissed = true },
                )
            }
        }

        composeRule.onNodeWithText("Protected Folders").assertIsDisplayed()
        composeRule.onNodeWithText("3 protected folders").assertIsDisplayed()
        composeRule.onNodeWithText("Mesh Bodies (No-Copy)").assertIsDisplayed()
        composeRule.onNodeWithText("Lelutka EvoX Heads").assertIsDisplayed()
        composeRule.onNodeWithText("Main Outfits").assertIsDisplayed()

        // Filter by path
        composeRule.onNodeWithTag("protected_folders_search_input").performTextInput("Heads")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1 protected folder").assertIsDisplayed()
        composeRule.onNodeWithText("Lelutka EvoX Heads").assertIsDisplayed()
        composeRule.onNodeWithText("Main Outfits").assertDoesNotExist()

        // Tap row to navigate
        composeRule.onNodeWithTag("protected_folder_row_$evoxHeadsId").performClick()
        assertEquals(evoxHeadsId, openedFolder?.id)

        // Clear search and unprotect a folder immediately
        composeRule.onNodeWithTag("protected_folders_search_clear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("3 protected folders").assertIsDisplayed()

        composeRule.onNodeWithTag("protected_folder_unprotect_$mainOutfitsId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 protected folders").assertIsDisplayed()
        composeRule.onNodeWithText("Main Outfits").assertDoesNotExist()

        composeRule.onNodeWithTag("protected_folders_close").performClick()
        assertTrue(dismissed)
    }
}
