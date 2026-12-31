package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.host.AppFeatureBuildStudioHostBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class TaskNotecardEditorRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val circuitScopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        circuitScopes.forEach { it.cancel() }
        circuitScopes.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(session: ViewerSession, state: ConnectionState) {
        if (state == ConnectionState.CONNECTED) {
            val agentIdField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
            agentIdField.isAccessible = true
            if (agentIdField.get(session) == null) {
                agentIdField.set(session, UUID.fromString("aaaaaaaa-1111-4111-8111-aaaaaaaaaaaa"))
            }
            val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
            sessionIdField.isAccessible = true
            if (sessionIdField.get(session) == null) {
                sessionIdField.set(session, UUID.fromString("bbbbbbbb-2222-4222-8222-bbbbbbbbbbbb"))
            }
            val policyField = ViewerSession::class.java.getDeclaredField("endpointPolicy")
            policyField.isAccessible = true
            policyField.set(
                session,
                EndpointPolicy.withResolver(allowsLocal = true, allowCleartextCaps = true) { host ->
                    if (host == "127.0.0.1" || host == "localhost") {
                        listOf(InetAddress.getByName("127.0.0.1"))
                    } else {
                        listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
                    }
                },
            )
            val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
            circuitField.isAccessible = true
            if (circuitField.get(session) == null) {
                val circuitScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                circuitScopes.add(circuitScope)
                circuitField.set(
                    session,
                    Circuit(
                        scope = circuitScope,
                        remote = InetSocketAddress("127.0.0.1", 9000),
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    ),
                )
            }
        }
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionCapabilities(session: ViewerSession, caps: Map<String, String>) {
        val field = ViewerSession::class.java.getDeclaredField("_capabilities")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Map<String, String>>).value = caps
    }

    private fun setSessionHttp(session: ViewerSession, http: Http) {
        val field = ViewerSession::class.java.getDeclaredField("http")
        field.isAccessible = true
        field.set(session, http)
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedTaskObjectAndInventory(
        session: ViewerSession,
        simObj: SimObject,
        inspectInfo: ObjectInspectInfo,
        items: List<TaskInventoryItem>,
    ) {
        session.scene.putForTest(simObj)
        val fullId = simObj.fullId!!
        val objBackingField = ViewerSession::class.java.getDeclaredField("objectPropertiesBacking")
        objBackingField.isAccessible = true
        val objBacking = objBackingField.get(session)
        objBacking.javaClass.getMethod("put", Any::class.java, Any::class.java).invoke(objBacking, fullId, inspectInfo)
        val objFlowField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        objFlowField.isAccessible = true
        val objFlow = objFlowField.get(session) as MutableStateFlow<Map<UUID, ObjectInspectInfo>>
        objFlow.value = objFlow.value + (fullId to inspectInfo)

        val invStateField = ViewerSession::class.java.getDeclaredField("inventoryState")
        invStateField.isAccessible = true
        val invState = invStateField.get(session)
        val taskBackingField = invState.javaClass.getDeclaredField("taskInventoriesBacking")
        taskBackingField.isAccessible = true
        val taskBacking = taskBackingField.get(invState)
        taskBacking.javaClass.getMethod("put", Any::class.java, Any::class.java).invoke(taskBacking, fullId, items)
        val taskFlowField = ViewerSession::class.java.getDeclaredField("_taskInventories")
        taskFlowField.isAccessible = true
        val taskFlow = taskFlowField.get(session) as MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>
        taskFlow.value = taskFlow.value + (fullId to items)

        val taskStateFlowField = ViewerSession::class.java.getDeclaredField("_taskInventoryStates")
        taskStateFlowField.isAccessible = true
        val stateFlow = taskStateFlowField.get(session) as MutableStateFlow<Map<UUID, TaskInventoryLoadState>>
        stateFlow.value = stateFlow.value + (fullId to TaskInventoryLoadState.Loaded(items))
    }

    private fun sampleEmbeddedBlock(embeddedItemId: UUID, name: String): ByteArray = """
        LLEmbeddedItems version 1
        {
        count 1
        {
        ext char index 0
        	inv_item	0
        	{
        		item_id	$embeddedItemId
        		parent_id	00000000-0000-0000-0000-000000000000
        		permissions 0
        		{
        			base_mask	7fffffff
        			owner_mask	7fffffff
        			group_mask	00000000
        			everyone_mask	00000000
        			next_owner_mask	0008e000
        		}
        		asset_id	33333333-3333-4333-8333-333333333333
        		type	landmark
        		inv_type	landmark
        		name	$name|
        		desc	|
        	}
        }
        }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    @Test
    fun editTaskModeKeepsTitleAndEmbeddedItemsReadOnlyAndSavesViaUpdateNotecardTaskInventory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val taskId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val itemId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val oldAssetId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val newAssetId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")
        val embeddedItemId = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee")
        val embeddedBlock = sampleEmbeddedBlock(embeddedItemId, "Arena Landmark")
        val embeddedItem = NotecardEmbeddedItem(
            extCharIndex = 0,
            itemId = embeddedItemId,
            name = "Arena Landmark",
            assetType = 3,
            invType = 3,
            assetId = UUID.fromString("33333333-3333-4333-8333-333333333333"),
        )
        val updateCap = "https://sim.example.com/cap/update-notecard-task"
        val uploaderUrl = "https://sim.example.com/upload/task-notecard-1"
        val step1Map = AtomicReference<Map<String, Any?>>()
        val uploadedPayload = AtomicReference<ByteArray>()
        val savedBodyRef = AtomicReference<String>()

        setSessionConnectionState(session, ConnectionState.CONNECTED)
        setSessionCapabilities(session, mapOf("UpdateNotecardTaskInventory" to updateCap))
        setSessionHttp(
            session,
            object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    updateCap -> {
                        step1Map.set(Llsd.parseXml(body).asLlsdMap())
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                        )
                    }

                    uploaderUrl -> {
                        uploadedPayload.set(body)
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAssetId)).toByteArray(),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )
        val taskItem = TaskInventoryItem(
            itemId = itemId,
            parentId = taskId,
            name = "Config",
            description = "",
            assetType = 7,
            invType = 7,
            assetId = oldAssetId,
            ownerId = session.selfId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            baseMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        seedTaskObjectAndInventory(
            session = session,
            simObj = SimObject(localId = 101L, fullId = taskId),
            inspectInfo = ObjectInspectInfo(
                objectId = taskId,
                name = "Vendor",
                ownerId = session.selfId,
                ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
                baseMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            ),
            items = listOf(taskItem),
        )

        val draftKey = NotecardDraftKey.EditTask(taskId, itemId)
        val accountKey = app.host.activeAccountKey()
        val _ = app.host.notecardDraftStore.save(
            accountKey,
            draftKey,
            NotecardDraft(draftKey, "Config", "Draft body", System.currentTimeMillis()),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.EditTask(
                        taskId = taskId,
                        item = taskItem,
                        initialText = "Initial \uDBC0\uDC00",
                        embeddedItemsBlock = embeddedBlock,
                        embeddedItemCount = 1,
                        embeddedItems = listOf(embeddedItem),
                    ),
                    onSaved = { savedBodyRef.set(it) },
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        // Title input is not rendered (read-only in dialog title bar).
        assertEquals(0, composeRule.onAllNodesWithTag("notecard_editor_title_input").fetchSemanticsNodes().size)
        // Existing embedded item is displayed read-only with no attach or remove buttons.
        val _ = composeRule.onNodeWithTag("notecard_editor_attachment_row_0")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Arena Landmark", substring = true)))
        assertEquals(0, composeRule.onAllNodesWithTag("notecard_editor_attach_button").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("notecard_editor_remove_attachment_0").fetchSemanticsNodes().size)

        // Edit body text and tap Save.
        composeRule.onNodeWithTag("notecard_editor_body_input").performTextClearance()
        composeRule.onNodeWithTag("notecard_editor_body_input").performTextInput("Updated task config")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button")
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitUntil(timeoutMillis = 5_000L) { savedBodyRef.get() != null }
        assertEquals(taskId, step1Map.get()?.get("task_id"))
        assertEquals(itemId, step1Map.get()?.get("item_id"))
        val parsed = NotecardParser.parse(uploadedPayload.get()!!)
        assertTrue(parsed.bodyText.contains("Updated task config"))
        assertEquals(1, parsed.embeddedItemCount)
        assertEquals("Arena Landmark", parsed.embeddedItems.single().name)
        assertEquals(newAssetId, session.taskInventories.value[taskId]?.single()?.assetId)
        assertNull(app.host.notecardDraftStore.load(accountKey, draftKey))
    }

    @Test
    fun liveBuildStudioSheetOpensEditorForModifiableNotecardAndKeepsReadOnlyNotecardUneditable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        AppFeatureBuildStudioHostBridge.install()
        val session = app.host.session
        val taskId = UUID.fromString("12121212-aaaa-4aaa-8aaa-121212121212")
        val modifiableItemId = UUID.fromString("34343434-bbbb-4bbb-8bbb-343434343434")
        val readOnlyItemId = UUID.fromString("56565656-cccc-4ccc-8ccc-565656565656")
        val modAssetId = UUID.fromString("78787878-dddd-4ddd-8ddd-787878787878")
        val roAssetId = UUID.fromString("90909090-eeee-4eee-8eee-909090909090")
        val savedAssetId = UUID.fromString("abababab-ffff-4fff-8fff-abababababab")
        val updateCap = "https://sim.example.com/cap/update-notecard-task"
        val viewerAssetCap = "https://sim.example.com/cap/viewer-asset"
        val uploaderUrl = "https://sim.example.com/upload/live-build-studio-nc"

        setSessionConnectionState(session, ConnectionState.CONNECTED)
        setSessionCapabilities(
            session,
            mapOf(
                "UpdateNotecardTaskInventory" to updateCap,
                "ViewerAsset" to viewerAssetCap,
            ),
        )
        setSessionHttp(
            session,
            object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url.contains(modAssetId.toString()) -> HttpResponse(
                        200,
                        NotecardParser.encodeLindenNotecard("Original live body"),
                    )

                    url.contains(roAssetId.toString()) -> HttpResponse(
                        200,
                        NotecardParser.encodeLindenNotecard("Read-only body"),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    updateCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to uploaderUrl, "state" to "upload")).toByteArray(),
                    )

                    uploaderUrl -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "complete", "new_asset" to savedAssetId)).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        val simObj = SimObject(localId = 202L, fullId = taskId)
        val modifiableItem = TaskInventoryItem(
            itemId = modifiableItemId,
            parentId = taskId,
            name = "ModifiableConfig",
            description = "",
            assetType = 7,
            invType = 7,
            assetId = modAssetId,
            ownerId = session.selfId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            baseMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        val readOnlyItem = TaskInventoryItem(
            itemId = readOnlyItemId,
            parentId = taskId,
            name = "ReadOnlyLicense",
            description = "",
            assetType = 7,
            invType = 7,
            assetId = roAssetId,
            ownerId = session.selfId,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
            baseMask = ObjectPermissionsLogic.PERM_COPY,
        )
        seedTaskObjectAndInventory(
            session = session,
            simObj = simObj,
            inspectInfo = ObjectInspectInfo(
                objectId = taskId,
                name = "Live Config Prim",
                ownerId = session.selfId,
                ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
                baseMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            ),
            items = listOf(modifiableItem, readOnlyItem),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = simObj,
                    initialTab = BuildStudioTab.CONTENTS,
                    onClose = {},
                )
            }
        }

        composeRule.waitForIdle()
        // Open the modifiable notecard (first Read button).
        val readButtons = composeRule.onAllNodesWithTag("contents_read_notecard")
        assertEquals(2, readButtons.fetchSemanticsNodes().size)
        val _ = readButtons[0].performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("notecard_reader_body_text").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("notecard_reader_body_text")
            .assertTextContains("Original live body")
        val _ = composeRule.onNodeWithTag("inventory_notecard_edit_button")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("notecard_editor_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("notecard_editor_body_input").performTextClearance()
        composeRule.onNodeWithTag("notecard_editor_body_input").performTextInput("Saved live body")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_editor_save_button")
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)

        // Editor closes and reader immediately reflects the updated text.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("notecard_editor_dialog").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("notecard_reader_body_text").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("notecard_reader_body_text")
            .assertTextContains("Saved live body")
        assertNotNull(session.taskInventories.value[taskId]?.firstOrNull { it.assetId == savedAssetId })
    }

    @Test
    fun liveBuildStudioSheetHidesEditButtonForReadOnlyTaskNotecard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        AppFeatureBuildStudioHostBridge.install()
        val session = app.host.session
        val taskId = UUID.fromString("23232323-aaaa-4aaa-8aaa-232323232323")
        val readOnlyItemId = UUID.fromString("56565656-cccc-4ccc-8ccc-565656565656")
        val roAssetId = UUID.fromString("90909090-eeee-4eee-8eee-909090909090")
        val updateCap = "https://sim.example.com/cap/update-notecard-task"
        val viewerAssetCap = "https://sim.example.com/cap/viewer-asset"

        setSessionConnectionState(session, ConnectionState.CONNECTED)
        setSessionCapabilities(
            session,
            mapOf(
                "UpdateNotecardTaskInventory" to updateCap,
                "ViewerAsset" to viewerAssetCap,
            ),
        )
        setSessionHttp(
            session,
            object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = if (url.contains(roAssetId.toString())) {
                    HttpResponse(200, NotecardParser.encodeLindenNotecard("Read-only license body"))
                } else {
                    HttpResponse(404, ByteArray(0))
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            },
        )

        val simObj = SimObject(localId = 203L, fullId = taskId)
        seedTaskObjectAndInventory(
            session = session,
            simObj = simObj,
            inspectInfo = ObjectInspectInfo(
                objectId = taskId,
                name = "Read-Only Prim",
                ownerId = session.selfId,
                ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
                baseMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            ),
            items = listOf(
                TaskInventoryItem(
                    itemId = readOnlyItemId,
                    parentId = taskId,
                    name = "ReadOnlyLicense",
                    description = "",
                    assetType = 7,
                    invType = 7,
                    assetId = roAssetId,
                    ownerId = session.selfId,
                    ownerMask = ObjectPermissionsLogic.PERM_COPY,
                    baseMask = ObjectPermissionsLogic.PERM_COPY,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = simObj,
                    initialTab = BuildStudioTab.CONTENTS,
                    onClose = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("contents_read_notecard")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("notecard_reader_body_text").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("notecard_reader_body_text")
            .assertTextContains("Read-only license body")
        assertEquals(0, composeRule.onAllNodesWithTag("inventory_notecard_edit_button").fetchSemanticsNodes().size)
    }
}
