package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TaskItemCopyResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR
import app.linkpoint.viewer.host.R as ViewerHostR

@RunWith(RobolectricTestRunner::class)
class BuildStudioContentsPermissionsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSessionIdentity(app.host.session, selfId = null, activeGroupId = null)
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSessionIdentity(
        session: ViewerSession,
        selfId: UUID?,
        activeGroupId: UUID? = null,
    ) {
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val activeGroupField = ViewerSession::class.java.getDeclaredField("_activeGroupId")
        activeGroupField.isAccessible = true
        val activeGroupFlow = activeGroupField.get(session) as MutableStateFlow<UUID?>
        activeGroupFlow.value = activeGroupId
    }

    @Test
    fun noModifyPrimDisablesMutatingContentsActionsShowsBannerAndKeepsReadOnlyActionsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 81L, fullId = objId)
        val noModInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID.randomUUID(),
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "ReadOnlyScript",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )
        val notecardItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Instructions",
            description = "",
            assetType = 7,
            invType = 7,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )
        val items = listOf(scriptItem, notecardItem)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = noModInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_read_only_banner").assertExists()
        val _ = composeRule.onNodeWithTag("contents_new_script").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_add_item").assertIsNotEnabled()

        val deleteButtons = composeRule.onAllNodesWithTag("contents_delete_item")
        assertEquals(2, deleteButtons.fetchSemanticsNodes().size)
        val _ = deleteButtons[0].assertIsNotEnabled()
        val _ = deleteButtons[1].assertIsNotEnabled()

        // Read-only Contents actions remain enabled.
        val _ = composeRule.onNodeWithTag("contents_refresh").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_edit_script").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_read_notecard").assertIsEnabled()
        val copyButtons = composeRule.onAllNodesWithTag("contents_copy_item")
        assertEquals(2, copyButtons.fetchSemanticsNodes().size)
        val _ = copyButtons[0].assertIsEnabled()
        val _ = copyButtons[1].assertIsEnabled()
    }

    @Test
    fun modifiablePrimEnablesMutatingContentsActionsAndHidesReadOnlyBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 82L, fullId = objId)
        val modInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = null,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        val notecardItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Editable Note",
            description = "",
            assetType = 7,
            invType = 7,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        val items = listOf(notecardItem)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = modInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("contents_read_only_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("contents_new_script").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_add_item").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_delete_item").assertIsEnabled()
    }

    @Test
    fun nonModifiablePrimDisablesAllScriptExecutionControlsAndShowsInspectEvenWhenScriptOwnerMaskHasModify() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val otherOwnerId = UUID.randomUUID()
        val selected = SimObject(localId = 83L, fullId = objId)
        val noModInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = otherOwnerId,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "ThirdPartyScript",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ownerId = otherOwnerId,
        )
        val items = listOf(scriptItem)
        val statusMap = mapOf(
            (objId to scriptItem.itemId) to ScriptRunStatus(objId, scriptItem.itemId, running = true, mono = true),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = noModInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = statusMap,
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_scripts_reset_all").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_scripts_run_all").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_scripts_stop_all").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_script_toggle_running").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_script_reset").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_edit_script")
            .assertIsEnabled()
            .assertTextEquals("Inspect")
    }

    @Test
    fun ownedModifiablePrimWithNoModifyScriptEnablesExecutionControlsAndShowsInspect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 84L, fullId = objId)
        val modInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = null,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        val noModScript = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "CommercialScript",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )
        val items = listOf(noModScript)
        val statusMap = mapOf(
            (objId to noModScript.itemId) to ScriptRunStatus(objId, noModScript.itemId, running = false, mono = true),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = modInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = statusMap,
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_scripts_reset_all").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_scripts_run_all").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_scripts_stop_all").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_script_toggle_running").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_script_reset").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_edit_script")
            .assertIsEnabled()
            .assertTextEquals("Inspect")
    }

    @Test
    fun noCopyTaskItemUsesMoveContentDescriptionAndMovedStatusMessage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 85L, fullId = objId)
        val ownedInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = null,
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
        val items = listOf(noCopyItem, copyableItem)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = ownedInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val copyButtons = composeRule.onAllNodesWithTag("contents_copy_item")
        assertEquals(2, copyButtons.fetchSemanticsNodes().size)
        val _ = copyButtons[0].assertContentDescriptionEquals(
            app.getString(BuildStudioR.string.world_build_move_to_inventory_cd),
        )
        val _ = copyButtons[1].assertContentDescriptionEquals(
            app.getString(BuildStudioR.string.world_build_copy_to_inventory_cd),
        )

        var lastStatus: Pair<String, Boolean>? = null
        handleTaskItemCopyOutcome(
            outcome = TaskItemCopyResult.Verified(
                itemName = "Unique Trophy",
                destFolderId = UUID.randomUUID(),
                wasMoved = true,
            ),
            itemName = "Unique Trophy",
            context = app,
            onStatus = { msg, isErr -> lastStatus = msg to isErr },
        )
        assertEquals(
            app.getString(BuildStudioR.string.world_build_studio_status_moved_to_inventory, "Unique Trophy") to false,
            lastStatus,
        )

        handleTaskItemCopyOutcome(
            outcome = TaskItemCopyResult.Verified(
                itemName = "Copyable Note",
                destFolderId = UUID.randomUUID(),
                wasMoved = false,
            ),
            itemName = "Copyable Note",
            context = app,
            onStatus = { msg, isErr -> lastStatus = msg to isErr },
        )
        assertEquals(
            app.getString(BuildStudioR.string.world_build_studio_status_copied_to_inventory, "Copyable Note") to false,
            lastStatus,
        )
    }

    @Test
    fun nonOwnedPrimDisablesBulkCopyAndCopyWearButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherOwnerId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        configureSessionIdentity(app.host.session, selfId = selfId)

        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 85L, fullId = objId, ownerId = otherOwnerId)
        val otherOwnerInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = otherOwnerId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val copyableItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Neighbor Notecard",
            description = "",
            assetType = 7,
            invType = 7,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
            ownerId = otherOwnerId,
        )
        val items = listOf(copyableItem)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = otherOwnerInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_copy_to_inventory").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_copy_and_wear").assertIsNotEnabled()
    }

    @Test
    fun ownedPrimWithOnlyNoCopyItemsEnablesBulkUnpackButtonsAndFormatsMoveStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        configureSessionIdentity(app.host.session, selfId = selfId)

        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 86L, fullId = objId, ownerId = selfId)
        val ownedInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val noCopyItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "No-Copy Collectable",
            description = "",
            assetType = 6,
            invType = 6,
            ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
            ownerId = selfId,
        )
        val items = listOf(noCopyItem)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = ownedInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_copy_to_inventory").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_copy_and_wear").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_copy_and_try_on").assertIsEnabled()

        assertEquals(
            app.resources.getQuantityString(BuildStudioR.plurals.world_build_studio_moving_items, 1, 1),
            formatBuildStudioBulkUnpackStatus(app.resources, eligibleCount = 1, movableCount = 1, alsoWear = false),
        )
        assertEquals(
            app.resources.getQuantityString(BuildStudioR.plurals.world_build_studio_moving_wearing_items, 1, 1),
            formatBuildStudioBulkUnpackStatus(app.resources, eligibleCount = 1, movableCount = 1, alsoWear = true),
        )
        assertEquals(
            app.resources.getString(
                BuildStudioR.string.world_build_studio_copying_and_moving_items,
                app.resources.getQuantityString(ViewerHostR.plurals.unpack_item_count, 2, 2),
                app.resources.getQuantityString(ViewerHostR.plurals.unpack_item_count, 1, 1),
            ),
            formatBuildStudioBulkUnpackStatus(app.resources, eligibleCount = 3, movableCount = 1, alsoWear = false),
        )
    }

    @Test
    fun groupOwnedPrimWithOnlyNoCopyItemsDisablesBulkUnpackButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val groupId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        configureSessionIdentity(app.host.session, selfId = selfId, activeGroupId = groupId)

        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 861L, fullId = objId, ownerId = null)
        val groupOwnedModInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = null,
            groupId = groupId,
            groupMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        val noCopyItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Group No-Copy Collectable",
            description = "",
            assetType = 6,
            invType = 6,
            ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
            ownerId = null,
        )
        val items = listOf(noCopyItem)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = groupOwnedModInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_copy_to_inventory").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_copy_and_wear").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_copy_and_try_on").assertIsNotEnabled()
    }

    @Test
    fun ownedAndGroupOwnedModifiablePrimsWithCopyableItemsEnableBulkCopyAndCopyWearButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val groupId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        configureSessionIdentity(app.host.session, selfId = selfId, activeGroupId = groupId)

        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 87L, fullId = objId, ownerId = null)
        val groupOwnedModInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = null,
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        val copyableItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Group Outfit Shirt",
            description = "",
            assetType = 5,
            invType = 5,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
            ownerId = null,
        )
        val noCopyItem = copyableItem.copy(
            itemId = UUID.randomUUID(),
            name = "No-Copy Accessory",
            ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
        )
        val items = listOf(copyableItem, noCopyItem)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = groupOwnedModInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_copy_to_inventory").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_copy_and_wear").assertIsEnabled()
    }

    @Test
    fun contentsTabKeepsCachedItemsVisibleWhileRefreshing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 85L, fullId = objId)
        val cachedItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "CachedNotecard",
            description = "",
            assetType = 7,
            invType = 7,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )
        val items = listOf(cachedItem)
        val loadingText = app.getString(R.string.world_build_studio_loading_object_contents_from_simulator)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = null,
                        items = items,
                        loadState = TaskInventoryLoadState.Loading,
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithText("CachedNotecard").assertExists()
        val _ = composeRule.onNodeWithTag("contents_copy_item").assertExists()
        composeRule.onNodeWithText(loadingText).assertDoesNotExist()
    }

    @Test
    fun contentsTabShowsCopyingIndicatorAndFeedbackBannersWhenItemsNullOrEmpty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 86L, fullId = objId)
        var items by mutableStateOf<List<TaskInventoryItem>?>(null)
        var loadState by mutableStateOf<TaskInventoryLoadState?>(null)
        var feedback by mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Running("Copying 1 item"))

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        BuildStudioContentsTab(
                            backend = LiveSessionBuildBackend(
                                session = app.host.session,
                                disconnectedMessage = "Disconnected",
                            ),
                            selectedObject = selected,
                            inspectInfo = null,
                            items = items,
                            loadState = loadState,
                            scriptStatusMap = emptyMap(),
                            isConnected = true,
                            host = app.host,
                            copyingContents = feedback is AsyncActionFeedback.Running,
                            copyWearFeedback = feedback,
                        )
                    }
                }
            }

            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("contents_copying_indicator").assertExists()

            composeRule.runOnUiThread {
                items = emptyList()
                loadState = TaskInventoryLoadState.Loaded(emptyList())
                feedback = AsyncActionFeedback.Success("Copied 1 item to Inventory")
            }
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contents_copy_wear_feedback").assertExists()
            val _ = composeRule.onNodeWithText("Copied 1 item to Inventory").assertExists()

            composeRule.runOnIdle {
                feedback = AsyncActionFeedback.Error("Copy failed")
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contents_copy_wear_feedback").assertExists()
            val _ = composeRule.onNodeWithText("Copy failed").assertExists()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }
}
