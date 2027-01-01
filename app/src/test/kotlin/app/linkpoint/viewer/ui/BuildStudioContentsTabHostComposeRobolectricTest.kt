package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TaskItemCopyResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Compose Robolectric regression tests verifying that [BuildStudioContentsTabHost]
 * routes auto-fetches through [BuildMutationBackend.requestTaskInventory], does not issue
 * duplicate fetches when loading completes or fails, refetches once on cache eviction, and
 * skips auto-fetching when [BuildMutationBackend.isLiveSession] is `false`.
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioContentsTabHostComposeRobolectricTest {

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

    private fun recordingBackend(
        delegate: BuildMutationBackend,
        liveSession: Boolean,
        requestedLocalIds: MutableList<Long>,
    ): BuildMutationBackend = object : BuildMutationBackend by delegate {
        override val isLiveSession: Boolean = liveSession
        override fun requestTaskInventory(
            localId: Long,
            onError: (String) -> Unit,
        ): Boolean {
            requestedLocalIds += localId
            return liveSession
        }
    }

    @Test
    fun requestsTaskInventoryOnceAcrossLoadCompletionAndFailureAndRefetchesOnCacheEviction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_taskInventories", emptyMap<UUID, List<TaskInventoryItem>>())
        setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())

        val objId = UUID(0L, 4201L)
        val firstObj = SimObject(localId = 4201L, fullId = objId)
        val secondObjId = UUID(0L, 4202L)
        val secondObj = SimObject(localId = 4202L, fullId = secondObjId)
        var selectedObject by mutableStateOf(firstObj)

        val requestedLocalIds = mutableListOf<Long>()
        val backend = recordingBackend(
            delegate = LiveSessionBuildBackend(session, disconnectedMessage = "Disconnected"),
            liveSession = true,
            requestedLocalIds = requestedLocalIds,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTabHost(
                        host = app.host,
                        backend = backend,
                        selectedObject = selectedObject,
                        inspectInfo = null,
                        isConnected = true,
                        rlvaAllowsEdit = true,
                        rlvaAllowsViewNote = true,
                        rlvaAllowsViewScript = true,
                        copyingContents = false,
                        copyWearFeedback = AsyncActionFeedback.Idle,
                        onClearCopyWearError = {},
                        onCopyWearError = {},
                        onShowAddItemDialog = {},
                        onEditScript = {},
                        onViewNotecard = {},
                        onRequestDeleteItem = {},
                        onOpenBulkContentPermissions = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(4201L), requestedLocalIds)

        // Transition directly to Loaded (selectedTaskInventoryMissing flips true -> false).
        val loadedItems = emptyList<TaskInventoryItem>()
        setSessionFlow(session, "_taskInventories", mapOf(objId to loadedItems))
        setSessionFlow(session, "_taskInventoryStates", mapOf(objId to TaskInventoryLoadState.Loaded(loadedItems)))
        composeRule.waitForIdle()
        assertEquals("Load completion must not trigger a duplicate fetch", listOf(4201L), requestedLocalIds)

        // Transition to Failed must not trigger a duplicate auto-fetch.
        setSessionFlow(session, "_taskInventories", emptyMap<UUID, List<TaskInventoryItem>>())
        setSessionFlow(session, "_taskInventoryStates", mapOf(objId to TaskInventoryLoadState.Failed("Timeout")))
        composeRule.waitForIdle()
        assertEquals("Failed load must not trigger a duplicate fetch", listOf(4201L), requestedLocalIds)

        // Cache eviction (both maps cleared) while object remains selected triggers one refetch.
        setSessionFlow(session, "_taskInventories", emptyMap<UUID, List<TaskInventoryItem>>())
        setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())
        composeRule.waitForIdle()
        assertEquals("Cache eviction should trigger one refetch", listOf(4201L, 4201L), requestedLocalIds)

        // Completing the post-eviction refetch must not trigger another fetch.
        setSessionFlow(session, "_taskInventoryStates", mapOf(objId to TaskInventoryLoadState.Loading))
        composeRule.waitForIdle()
        setSessionFlow(session, "_taskInventories", mapOf(objId to loadedItems))
        setSessionFlow(session, "_taskInventoryStates", mapOf(objId to TaskInventoryLoadState.Loaded(loadedItems)))
        composeRule.waitForIdle()
        assertEquals("Post-eviction load completion must not duplicate fetch", listOf(4201L, 4201L), requestedLocalIds)

        // Switching to a different object resets the per-selection guard and fetches once.
        selectedObject = secondObj
        composeRule.waitForIdle()
        assertEquals(listOf(4201L, 4201L, 4202L), requestedLocalIds)
    }

    @Test
    fun skipsAutoFetchWhenBackendIsNotLiveSession() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_taskInventories", emptyMap<UUID, List<TaskInventoryItem>>())
        setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())

        val selected = SimObject(localId = 4301L, fullId = UUID(0L, 4301L))
        val requestedLocalIds = mutableListOf<Long>()
        val backend = recordingBackend(
            delegate = LiveSessionBuildBackend(session, disconnectedMessage = "Disconnected"),
            liveSession = false,
            requestedLocalIds = requestedLocalIds,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTabHost(
                        host = app.host,
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = null,
                        isConnected = true,
                        rlvaAllowsEdit = true,
                        rlvaAllowsViewNote = true,
                        rlvaAllowsViewScript = true,
                        copyingContents = false,
                        copyWearFeedback = AsyncActionFeedback.Idle,
                        onClearCopyWearError = {},
                        onCopyWearError = {},
                        onShowAddItemDialog = {},
                        onEditScript = {},
                        onViewNotecard = {},
                        onRequestDeleteItem = {},
                        onOpenBulkContentPermissions = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("Offline backend must not auto-request task inventory", emptyList<Long>(), requestedLocalIds)
    }

    @Test
    fun copySingleItemBlocksRapidDoubleTapAndReleasesLockOnCompletionAndError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)

        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val objId = UUID(0L, 4401L)
        val selected = SimObject(localId = 4401L, fullId = objId, ownerId = selfId)
        val ownedInfo = ObjectInspectInfo(
            objectId = objId,
            name = "Starter Box",
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val copyableItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Copyable Note",
            description = "",
            assetType = 7,
            invType = 7,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )
        val items = listOf(copyableItem)

        var firstDeferred = CompletableDeferred<TaskItemCopyResult>()
        var copyCount = 0
        val statuses = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = ownedInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                        onStatus = { msg, isErr -> statuses += msg to isErr },
                        onCopyTaskItemToInventory = { _, _ ->
                            copyCount++
                            firstDeferred.await()
                        },
                    )
                }
            }
        }

        val copyButton = composeRule.onNodeWithTag("contents_copy_item")
        val _ = copyButton.assertIsEnabled()

        // First tap on a copyable item starts immediately without confirmation and disables the button.
        val _ = copyButton.performClick()
        composeRule.waitForIdle()
        assertEquals(1, copyCount)
        composeRule.onNodeWithTag("contents_move_to_inventory_no_copy_confirm").assertDoesNotExist()
        val _ = copyButton.assertIsNotEnabled()

        // Rapid second tap while in-flight must not invoke a duplicate copy.
        val _ = copyButton.performClick()
        composeRule.waitForIdle()
        assertEquals(1, copyCount)

        // Completing the transfer re-enables the button.
        val _ = firstDeferred.complete(
            TaskItemCopyResult.Verified(
                itemName = copyableItem.name,
                destFolderId = UUID.randomUUID(),
                wasMoved = false,
            ),
        )
        composeRule.waitForIdle()
        val _ = copyButton.assertIsEnabled()

        // Failing transfer must also release the in-flight lock via finally.
        firstDeferred = CompletableDeferred()
        val _ = copyButton.performClick()
        composeRule.waitForIdle()
        assertEquals(2, copyCount)
        val _ = copyButton.assertIsNotEnabled()
        val _ = firstDeferred.completeExceptionally(IllegalStateException("Simulated transfer failure"))
        composeRule.waitForIdle()
        val _ = copyButton.assertIsEnabled()
        assertTrue("Expected error status after failed copy", statuses.any { it.second })
    }

    @Test
    fun noCopyTaskItemRequiresConfirmationBeforeMovingToInventory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)

        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val objId = UUID(0L, 4501L)
        val selected = SimObject(localId = 4501L, fullId = objId, ownerId = selfId)
        val ownedInfo = ObjectInspectInfo(
            objectId = objId,
            name = "Rare Box",
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val noCopyItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Unique Trophy",
            description = "",
            assetType = 6,
            invType = 6,
            ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
        )
        val items = listOf(noCopyItem)

        val deferred = CompletableDeferred<TaskItemCopyResult>()
        var copyCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = ownedInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                        onCopyTaskItemToInventory = { _, _ ->
                            copyCount++
                            deferred.await()
                        },
                    )
                }
            }
        }

        val copyButton = composeRule.onNodeWithTag("contents_copy_item")
        val _ = copyButton.performClick()
        composeRule.waitForIdle()

        // Must prompt before calling host.copyTaskItemToInventory.
        assertEquals(0, copyCount)
        val _ = composeRule.onNodeWithTag("contents_move_to_inventory_no_copy_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("contents_move_to_inventory_no_copy_dismiss").assertIsDisplayed()

        // Dismissing cancels without starting the transfer.
        val _ = composeRule.onNodeWithTag("contents_move_to_inventory_no_copy_dismiss").performClick()
        composeRule.waitForIdle()
        assertEquals(0, copyCount)
        composeRule.onNodeWithTag("contents_move_to_inventory_no_copy_confirm").assertDoesNotExist()
        val _ = copyButton.assertIsEnabled()

        // Re-opening and confirming dispatches the move once and locks the button while in-flight.
        val _ = copyButton.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("contents_move_to_inventory_no_copy_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(1, copyCount)
        composeRule.onNodeWithTag("contents_move_to_inventory_no_copy_confirm").assertDoesNotExist()
        val _ = copyButton.assertIsNotEnabled()

        val _ = deferred.complete(
            TaskItemCopyResult.Verified(
                itemName = noCopyItem.name,
                destFolderId = UUID.randomUUID(),
                wasMoved = true,
            ),
        )
        composeRule.waitForIdle()
        val _ = copyButton.assertIsEnabled()
    }
}
