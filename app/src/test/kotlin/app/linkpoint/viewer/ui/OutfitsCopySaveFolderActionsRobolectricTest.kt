package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class OutfitsCopySaveFolderActionsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000009001")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000009002")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000009003")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000009004")
    private val formalCatId = UUID.fromString("00000000-0000-4000-8000-000000009005")
    private val savedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000009006")
    private val activeOutfitId = UUID.fromString("00000000-0000-4000-8000-000000009007")
    private val bodyFolderId = UUID.fromString("00000000-0000-4000-8000-000000009008")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000009009")
    private val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000009010")
    private val shapeItemId = UUID.fromString("00000000-0000-4000-8000-000000009101")
    private val shirtItemId = UUID.fromString("00000000-0000-4000-8000-000000009102")
    private val visorItemId = UUID.fromString("00000000-0000-4000-8000-000000009103")
    private val createdFolderId = UUID.fromString("00000000-0000-4000-8000-000000009200")

    private fun setInventoryState(session: ViewerSession, state: InventoryState): InventoryState {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        val prev = flow.value
        flow.value = state
        return prev
    }

    private fun setWornWearables(
        session: ViewerSession,
        worn: Map<WearableType, List<WornWearable>>,
    ): Map<WearableType, List<WornWearable>> {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
        storeField.isAccessible = true
        val store = storeField.get(session)
        val flowField = store.javaClass.getDeclaredField("_wornWearables")
        flowField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = flowField.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>
        val prev = flow.value
        flow.value = worn
        return prev
    }

    private fun setWornAttachmentIds(session: ViewerSession, ids: Set<UUID>): Set<UUID> {
        val reconcilerField = ViewerSession::class.java.getDeclaredField("attachmentStateReconciler")
        reconcilerField.isAccessible = true
        val reconciler = reconcilerField.get(session)
        val flowField = reconciler.javaClass.getDeclaredField("_wornAttachmentIds")
        flowField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = flowField.get(reconciler) as MutableStateFlow<Set<UUID>>
        val prev = flow.value
        flow.value = ids
        return prev
    }

    private fun setOutfitsContent(app: TestLinkpointApp) {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsAppearanceScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun setConnectionState(session: ViewerSession, state: ConnectionState): ConnectionState {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        val prev = flow.value
        flow.value = state
        return prev
    }

    private fun setCapabilities(session: ViewerSession, caps: Map<String, String>): Map<String, String> {
        val field = ViewerSession::class.java.getDeclaredField("_capabilities")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<Map<String, String>>
        val prev = flow.value
        flow.value = caps
        return prev
    }

    private fun setAgentId(session: ViewerSession, agentId: UUID?): UUID? {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        val prev = field.get(session) as UUID?
        field.set(session, agentId)
        return prev
    }

    private fun swapHttp(session: ViewerSession, newHttp: Http): Http {
        val field = ViewerSession::class.java.getDeclaredField("http")
        field.isAccessible = true
        val prev = field.get(session) as Http
        field.set(session, newHttp)
        return prev
    }

    private fun baseInventoryState(savedOutfitLoaded: Boolean = true): InventoryState {
        val shapeItem = InventoryItem(
            id = shapeItemId,
            parentId = bodyFolderId,
            name = "Athletic Shape",
            description = "",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            assetId = UUID.randomUUID(),
            flags = WearableType.SHAPE.code,
        )
        val shirtItem = InventoryItem(
            id = shirtItemId,
            parentId = clothingFolderId,
            name = "Mesh Crop Top",
            description = "",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
        )
        val visorItem = InventoryItem(
            id = visorItemId,
            parentId = objectsFolderId,
            name = "Visor Shades",
            description = "",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            assetId = UUID.randomUUID(),
        )
        val cofItems = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = cofId,
                name = "Active Outfit Link",
                description = "",
                assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
                invType = 8,
                assetId = activeOutfitId,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = cofId,
                name = "Visor Link",
                description = "",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 6,
                assetId = visorItemId,
            ),
        )
        val loadedSet = buildSet {
            val _ = add(cofId)
            val _ = add(myOutfitsId)
            val _ = add(formalCatId)
            val _ = add(activeOutfitId)
            val _ = add(bodyFolderId)
            val _ = add(clothingFolderId)
            val _ = add(objectsFolderId)
            if (savedOutfitLoaded) {
                val _ = add(savedOutfitId)
            }
        }
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                formalCatId to InventoryFolder(formalCatId, myOutfitsId, "Formal", -1, 1),
                savedOutfitId to InventoryFolder(savedOutfitId, myOutfitsId, "Neon Nightclub", 47, 1),
                activeOutfitId to InventoryFolder(activeOutfitId, myOutfitsId, "Cyberpunk Streetwear", 47, 1),
                bodyFolderId to InventoryFolder(bodyFolderId, rootId, "Body Parts", 13, 1),
                clothingFolderId to InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
                objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(
                cofId to cofItems,
                bodyFolderId to listOf(shapeItem),
                clothingFolderId to listOf(shirtItem),
                objectsFolderId to listOf(visorItem),
                activeOutfitId to emptyList(),
                savedOutfitId to emptyList(),
            ),
            loaded = loadedSet,
        )
    }

    @Test
    fun copyWornListCopiesSortedItemsToClipboardAndUpdatesStatusBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val prevInv = setInventoryState(session, baseInventoryState())
        val prevWearables = setWornWearables(
            session,
            mapOf(
                WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Mesh Crop Top")),
                WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "Athletic Shape")),
            ),
        )
        val prevAtt = setWornAttachmentIds(session, setOf(visorItemId))
        try {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
            setOutfitsContent(app)

            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_copy_worn_list_button"))
            val _ = composeRule.onNodeWithTag("outfits_copy_worn_list_button").performClick()
            composeRule.waitForIdle()

            val clipboard = app.getSystemService(ClipboardManager::class.java)
            val copiedText = clipboard?.primaryClip?.getItemAt(0)?.text?.toString()
            assertEquals("Athletic Shape\nMesh Crop Top\nVisor Shades", copiedText)
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_status_banner"))
            val _ = composeRule.onNodeWithTag("outfits_status_banner")
                .assertIsDisplayed()
                .assertTextContains("3", substring = true)
        } finally {
            val _ = setWornAttachmentIds(session, prevAtt)
            val _ = setWornWearables(session, prevWearables)
            val _ = setInventoryState(session, prevInv)
        }
    }

    @Test
    fun copySavedOutfitListFetchesUnloadedFolderAndCopiesResolvedNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val agentId = UUID.fromString("00000000-0000-4000-8000-000000009999")
        val fetchedFolderIds = CopyOnWriteArrayList<UUID>()
        val fakeHttp = FakeHttp(
            onPost = { _, body ->
                val parsed = Llsd.parseXml(body) as? Map<*, *>
                val folders = parsed?.get("folders") as? List<*> ?: emptyList<Any>()
                val ids = folders.mapNotNull { (it as? Map<*, *>)?.get("folder_id") as? UUID }
                val _ = fetchedFolderIds.addAll(ids)
                val folderEntries = ids.map { fid ->
                    val items = if (fid == savedOutfitId) {
                        listOf(
                            mapOf(
                                "item_id" to UUID.randomUUID(),
                                "parent_id" to savedOutfitId,
                                "name" to "Link to Visor",
                                "desc" to "",
                                "type" to InventoryActionLogic.ASSET_LINK,
                                "inv_type" to 6,
                                "asset_id" to visorItemId,
                                "flags" to 0,
                            ),
                            mapOf(
                                "item_id" to UUID.randomUUID(),
                                "parent_id" to savedOutfitId,
                                "name" to "Link to Shape",
                                "desc" to "",
                                "type" to InventoryActionLogic.ASSET_LINK,
                                "inv_type" to 18,
                                "asset_id" to shapeItemId,
                                "flags" to 0,
                            ),
                        )
                    } else {
                        emptyList()
                    }
                    mapOf(
                        "folder_id" to fid,
                        "version" to 2,
                        "descendents" to items.size,
                        "categories" to emptyList<Any>(),
                        "items" to items,
                    )
                }
                HttpResponse(200, Llsd.toXml(mapOf("folders" to folderEntries)).toByteArray())
            },
        )

        val prevInv = setInventoryState(session, baseInventoryState(savedOutfitLoaded = false))
        val prevState = setConnectionState(session, ConnectionState.CONNECTED)
        val prevCaps = setCapabilities(session, mapOf("FetchInventoryDescendents2" to "https://example.invalid/fetch"))
        val prevAgent = setAgentId(session, agentId)
        val prevHttp = swapHttp(session, fakeHttp)
        try {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setOutfitsContent(app)

            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfit_card_$savedOutfitId"))
            val _ = composeRule.onNodeWithTag("outfit_more_$savedOutfitId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_copy_list_$savedOutfitId").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                val cm = app.getSystemService(ClipboardManager::class.java)
                cm?.primaryClip?.getItemAt(0)?.text?.toString() == "Athletic Shape\nVisor Shades"
            }
            assertTrue(savedOutfitId in fetchedFolderIds)
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_status_banner"))
            val _ = composeRule.onNodeWithTag("outfits_status_banner")
                .assertIsDisplayed()
                .assertTextContains("Neon Nightclub", substring = true)
        } finally {
            val _ = swapHttp(session, prevHttp)
            val _ = setAgentId(session, prevAgent)
            val _ = setCapabilities(session, prevCaps)
            val _ = setConnectionState(session, prevState)
            val _ = setInventoryState(session, prevInv)
        }
    }

    @Test
    fun newFolderDialogValidatesCreatesSubfolderAndDisplaysItInFolders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val agentId = UUID.fromString("00000000-0000-4000-8000-000000009998")
        val fakeHttp = FakeHttp(
            onPost = { url, _ ->
                if (url.contains("/ais/category/")) {
                    val xml = Llsd.toXml(
                        mapOf(
                            "_embedded" to mapOf(
                                "categories" to listOf(
                                    mapOf("category_id" to createdFolderId),
                                ),
                            ),
                        ),
                    )
                    HttpResponse(200, xml.toByteArray())
                } else {
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to emptyList<Any>())).toByteArray())
                }
            },
        )

        val prevInv = setInventoryState(session, baseInventoryState(savedOutfitLoaded = true))
        val prevState = setConnectionState(session, ConnectionState.CONNECTED)
        val prevCaps = setCapabilities(session, mapOf("InventoryAPIv3" to "https://example.invalid/ais"))
        val prevAgent = setAgentId(session, agentId)
        val prevHttp = swapHttp(session, fakeHttp)
        try {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setOutfitsContent(app)

            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_new_folder_button"))
            val _ = composeRule.onNodeWithTag("outfits_new_folder_button").performClick()
            composeRule.waitForIdle()

            // Blank input keeps Create disabled.
            val _ = composeRule.onNodeWithTag("outfits_new_folder_confirm").assertIsNotEnabled()
            composeRule.onNodeWithTag("outfits_new_folder_name_input").performTextInput("Streetwear")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_new_folder_confirm").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("outfits_new_folder_confirm").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                session.inventory.value.folders.containsKey(createdFolderId)
            }
            composeRule.waitForIdle()
            assertEquals("Streetwear", session.inventory.value.folders[createdFolderId]?.name)
            assertEquals(myOutfitsId, session.inventory.value.folders[createdFolderId]?.parentId)
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_category_folder_$createdFolderId"))
            val _ = composeRule.onNodeWithTag("outfits_category_folder_$createdFolderId").assertIsDisplayed()
        } finally {
            val _ = swapHttp(session, prevHttp)
            val _ = setAgentId(session, prevAgent)
            val _ = setCapabilities(session, prevCaps)
            val _ = setConnectionState(session, prevState)
            val _ = setInventoryState(session, prevInv)
        }
    }

    @Test
    fun moveToFolderPickerExcludesSelfAndTrashAndMovesOutfit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val agentId = UUID.fromString("00000000-0000-4000-8000-000000009997")
        val fakeHttp = FakeHttp(
            onRequest = { _, _, _ ->
                HttpResponse(200, Llsd.toXml(mapOf("category_id" to savedOutfitId)).toByteArray())
            },
        )

        val prevInv = setInventoryState(session, baseInventoryState(savedOutfitLoaded = true))
        val prevState = setConnectionState(session, ConnectionState.CONNECTED)
        val prevCaps = setCapabilities(session, mapOf("InventoryAPIv3" to "https://example.invalid/ais"))
        val prevAgent = setAgentId(session, agentId)
        val prevHttp = swapHttp(session, fakeHttp)
        try {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setOutfitsContent(app)

            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfit_card_$savedOutfitId"))
            val _ = composeRule.onNodeWithTag("outfit_more_$savedOutfitId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_move_folder_$savedOutfitId").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("move_outfit_folder_dialog").assertIsDisplayed()
            // Self and Trash must not appear as destinations.
            assertEquals(0, composeRule.onAllNodesWithTag("move_outfit_dest_$savedOutfitId").fetchSemanticsNodes().size)
            assertEquals(0, composeRule.onAllNodesWithTag("move_outfit_dest_$trashId").fetchSemanticsNodes().size)
            val _ = composeRule.onNodeWithTag("move_outfit_confirm").assertIsNotEnabled()

            val _ = composeRule.onNodeWithTag("move_outfit_dest_$formalCatId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("move_outfit_confirm").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("move_outfit_confirm").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                session.inventory.value.folders[savedOutfitId]?.parentId == formalCatId
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_status_banner"))
            val _ = composeRule.onNodeWithTag("outfits_status_banner")
                .assertIsDisplayed()
                .assertTextContains("Formal", substring = true)
        } finally {
            val _ = swapHttp(session, prevHttp)
            val _ = setAgentId(session, prevAgent)
            val _ = setCapabilities(session, prevCaps)
            val _ = setConnectionState(session, prevState)
            val _ = setInventoryState(session, prevInv)
        }
    }

    @Test
    fun saveToThisOutfitConfirmsAndUpdatesTargetFolderAndDisablesWhenDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val agentId = UUID.fromString("00000000-0000-4000-8000-000000009996")
        val fakeHttp = FakeHttp(
            onPost = { _, _ ->
                val xml = Llsd.toXml(
                    mapOf(
                        "_embedded" to mapOf(
                            "links" to listOf(
                                mapOf("item_id" to UUID.randomUUID()),
                            ),
                        ),
                    ),
                )
                HttpResponse(200, xml.toByteArray())
            },
        )

        val prevInv = setInventoryState(session, baseInventoryState(savedOutfitLoaded = true))
        val prevState = setConnectionState(session, ConnectionState.DISCONNECTED)
        val prevCaps = setCapabilities(session, mapOf("InventoryAPIv3" to "https://example.invalid/ais"))
        val prevAgent = setAgentId(session, agentId)
        val prevHttp = swapHttp(session, fakeHttp)
        try {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setOutfitsContent(app)

            // When disconnected, New Folder and overflow mutating actions are disabled.
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_new_folder_button"))
            val _ = composeRule.onNodeWithTag("outfits_new_folder_button").assertIsNotEnabled()

            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfit_card_$savedOutfitId"))
            val _ = composeRule.onNodeWithTag("outfit_more_$savedOutfitId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_save_to_this_$savedOutfitId").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("outfit_move_folder_$savedOutfitId").assertIsNotEnabled()

            // Reconnect and confirm Save to This Outfit invokes updateCurrentOutfitInPlace.
            val _ = setConnectionState(session, ConnectionState.CONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_save_to_this_$savedOutfitId").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("outfit_save_to_this_$savedOutfitId").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("save_to_outfit_confirm_dialog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("save_to_outfit_confirm").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("save_to_outfit_confirm").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("outfits_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_status_banner"))
            val _ = composeRule.onNodeWithTag("outfits_status_banner").assertIsDisplayed()
        } finally {
            val _ = swapHttp(session, prevHttp)
            val _ = setAgentId(session, prevAgent)
            val _ = setCapabilities(session, prevCaps)
            val _ = setConnectionState(session, prevState)
            val _ = setInventoryState(session, prevInv)
        }
    }

    @Test
    fun copySavedOutfitListShowsErrorStatusWhenFetchFails() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val agentId = UUID.fromString("00000000-0000-4000-8000-000000009995")
        val fakeHttp = FakeHttp(
            onPost = { _, _ -> HttpResponse(503, ByteArray(0)) },
        )

        val prevInv = setInventoryState(session, baseInventoryState(savedOutfitLoaded = false))
        val prevState = setConnectionState(session, ConnectionState.CONNECTED)
        val prevCaps = setCapabilities(session, mapOf("FetchInventoryDescendents2" to "https://example.invalid/fetch"))
        val prevAgent = setAgentId(session, agentId)
        val prevHttp = swapHttp(session, fakeHttp)
        try {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setOutfitsContent(app)

            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfit_card_$savedOutfitId"))
            val _ = composeRule.onNodeWithTag("outfit_more_$savedOutfitId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_copy_list_$savedOutfitId").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("outfits_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_status_banner"))
            val _ = composeRule.onNodeWithTag("outfits_status_banner")
                .assertIsDisplayed()
                .assertTextContains("try again", substring = true, ignoreCase = true)
        } finally {
            val _ = swapHttp(session, prevHttp)
            val _ = setAgentId(session, prevAgent)
            val _ = setCapabilities(session, prevCaps)
            val _ = setConnectionState(session, prevState)
            val _ = setInventoryState(session, prevInv)
        }
    }

    private class FakeHttp(
        private val onPost: suspend (String, ByteArray) -> HttpResponse = { _, _ -> HttpResponse(200, ByteArray(0)) },
        private val onRequest: suspend (String, String, ByteArray?) -> HttpResponse = { _, _, _ ->
            HttpResponse(200, ByteArray(0))
        },
    ) : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = onPost(url, body)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = if (method.equals("POST", ignoreCase = true)) {
            onPost(url, body ?: ByteArray(0))
        } else {
            onRequest(method, url, body)
        }
    }
}
