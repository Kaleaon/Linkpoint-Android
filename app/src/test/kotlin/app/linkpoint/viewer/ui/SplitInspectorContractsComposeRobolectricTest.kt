package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class SplitInspectorContractsComposeRobolectricTest {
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

    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionWornWearables(
        session: ViewerSession,
        value: Map<WearableType, List<WornWearable>>,
    ) {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
        storeField.isAccessible = true
        val store = storeField.get(session)
        val field = store.javaClass.getDeclaredField("_wornWearables")
        field.isAccessible = true
        (field.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>).value = value
    }

    private fun attachTestCircuit(session: ViewerSession): Pair<CoroutineScope, Circuit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 12035),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionField(session, "agentIdBacking", UUID.randomUUID())
        setSessionField(session, "sessionIdBacking", UUID.randomUUID())
        setSessionField(session, "circuit", circuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        return scope to circuit
    }

    private fun detachTestCircuit(session: ViewerSession, scope: CoroutineScope, circuit: Circuit) {
        circuit.close()
        scope.cancel()
        setSessionField(session, "circuit", null)
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
    }

    @Test
    fun chatScreen_imAndGroupListBrowsing_publishesImListAndGroupListAndRendersListContext() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selectionState = NonWorldSplitSelectionState()
        host.chatNavigationState.clearAll()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = host,
                        destination = NavDestination.CHAT,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.MAP,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        ChatScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals(ChatDetailSelection.ImList, selectionState.selectedChatThread)
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title")
                .assertTextContains(app.getString(FeatureSocialR.string.chat_im_inbox_heading))
            val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()

            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            }
            composeRule.waitForIdle()

            assertEquals(ChatDetailSelection.GroupList, selectionState.selectedChatThread)
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title")
                .assertTextContains(app.getString(FeatureSocialR.string.inbound_share_dest_group_chat))
            val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()
        } finally {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
            host.chatNavigationState.clearAll()
        }
    }

    @Test
    fun objectsDetailActionRow_hidesMuteForSelfAvatar_disablesOffline_andMutesOtherAvatarsAsAgents() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selfId = UUID.randomUUID()
        val otherAvatarId = UUID.randomUUID()
        val (circuitScope, circuit) = attachTestCircuit(session)
        setSessionField(session, "selfId", selfId)
        setSessionFlow(session, "_muteList", emptyList<MuteEntry>())

        val selfAvatarItem = AreaSearchItem(
            localId = 101L,
            fullId = selfId,
            name = "Self Resident",
            hoverText = null,
            ownerName = "Self Resident",
            isAvatar = true,
            isAttachment = false,
            isScripted = false,
            isLight = false,
            worldPos = Vec3(128f, 128f, 25f),
            distanceMeters = 0f,
        )
        val otherAvatarItem = AreaSearchItem(
            localId = 102L,
            fullId = otherAvatarId,
            name = "Aria Resident",
            hoverText = null,
            ownerName = "Aria Resident",
            isAvatar = true,
            isAttachment = false,
            isScripted = false,
            isLight = false,
            worldPos = Vec3(130f, 128f, 25f),
            distanceMeters = 2f,
        )
        session.scene.putForTest(SimObject(localId = 101L, fullId = selfId))
        session.scene.putForTest(SimObject(localId = 102L, fullId = otherAvatarId))

        val selectionState = NonWorldSplitSelectionState()
        selectionState.selectObject(selfAvatarItem)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldDetailSidePane(
                        host = app.host,
                        destination = NavDestination.OBJECTS,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            // Self-avatar must not show Mute button.
            composeRule.onNodeWithTag("detail_object_action_mute").assertDoesNotExist()

            // Switch to another avatar while connected -> Mute is enabled and mutes as AGENT (isObject = false).
            composeRule.runOnUiThread { selectionState.selectObject(otherAvatarItem) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_action_mute").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            val mutedEntry = session.muteList.value.firstOrNull { it.id == otherAvatarId }
            assertNotNull("Expected muteList to record muted avatar", mutedEntry)
            assertEquals(MuteType.AGENT, mutedEntry!!.type)

            // Disconnect -> Mute button remains visible for non-self avatar but disabled.
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_action_mute").assertIsNotEnabled()
        } finally {
            setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
            setSessionField(session, "selfId", null)
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun muteListDetailInspector_disablesUnblockOffline_andPreservesSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val mutedId = UUID.randomUUID()
        val muteEntry = MuteEntry(
            id = mutedId,
            name = "Loud Prim",
            type = MuteType.OBJECT,
            flags = MuteFlags.DEFAULT,
        )
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(session, "_muteList", listOf(muteEntry))

        val selectionState = NonWorldSplitSelectionState()
        selectionState.selectMuteEntry(muteEntry)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MuteListDetailInspector(
                        host = app.host,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("detail_mute_action_unblock").assertIsNotEnabled()
            assertEquals(
                MuteDetailSelection.Mute(mutedId, "Loud Prim", MuteType.OBJECT),
                selectionState.selectedMuteEntry,
            )
            assertEquals(1, session.muteList.value.size)

            setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_mute_action_unblock").assertIsEnabled()
        } finally {
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
        }
    }

    @Test
    fun outfitsSavedSubView_syncsSelectionOnExpandWearAdd_andIssuesSingleFolderFetchInSplitMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val rootId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val outfitAId = UUID.randomUUID()
        val outfitBId = UUID.randomUUID()
        val capUrl = "https://cap.example.invalid/fetch-descendents"
        val fetchCounts = mutableMapOf<UUID, AtomicInteger>()

        val fakeHttp = object : Http {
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
            ): HttpResponse {
                val parsed = Llsd.parseXml(body.toString(Charsets.UTF_8)) as? Map<*, *>
                val foldersReq = (parsed?.get("folders") as? List<*>).orEmpty()
                val responseFolders = foldersReq.mapNotNull { entry ->
                    val folderId = (entry as? Map<*, *>)?.get("folder_id") as? UUID ?: return@mapNotNull null
                    fetchCounts.getOrPut(folderId) { AtomicInteger(0) }.incrementAndGet()
                    mapOf(
                        "folder_id" to folderId,
                        "version" to 1,
                        "descendents" to 0,
                        "categories" to emptyList<Any>(),
                        "items" to emptyList<Any>(),
                    )
                }
                val xml = Llsd.toXml(mapOf("folders" to responseFolders))
                    .toByteArray(Charsets.UTF_8)
                return HttpResponse(200, xml, mapOf("Content-Type" to "application/llsd+xml"))
            }
        }

        val httpField = ViewerSession::class.java.getDeclaredField("http").apply { isAccessible = true }
        val previousHttp = httpField.get(session)
        httpField.set(session, fakeHttp)
        setSessionFlow(session, "_capabilities", mapOf("FetchInventoryDescendents2" to capUrl))
        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    outfitAId to InventoryFolder(outfitAId, myOutfitsId, "Daywear", 47, 1),
                    outfitBId to InventoryFolder(outfitBId, myOutfitsId, "Evening", 47, 1),
                ),
                loaded = setOf(rootId, myOutfitsId),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

        val selectionState = NonWorldSplitSelectionState()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OUTFITS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.MAP,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        OutfitsAppearanceScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Expand outfitA -> selects outfitA and fetches its folder at most once.
            val _ = composeRule.onNodeWithTag("outfit_expand_$outfitAId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                outfitAId in session.inventory.value.loaded
            }
            composeRule.waitForIdle()
            assertEquals(outfitAId, selectionState.selectedOutfitFolderId)
            assertEquals(1, fetchCounts[outfitAId]?.get() ?: 0)

            // Tap Wear on outfitB -> syncs split selection to outfitB.
            val _ = composeRule.onNodeWithTag("outfit_wear_$outfitBId").performClick()
            composeRule.waitForIdle()
            assertEquals(outfitBId, selectionState.selectedOutfitFolderId)

            // Tap Add on outfitA -> syncs split selection back to outfitA.
            val _ = composeRule.onNodeWithTag("outfit_add_$outfitAId").performClick()
            composeRule.waitForIdle()
            assertEquals(outfitAId, selectionState.selectedOutfitFolderId)
        } finally {
            setSessionFlow(session, "_capabilities", emptyMap<String, String>())
            setSessionFlow(session, "_inventory", InventoryState())
            httpField.set(session, previousHttp)
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun parcelDetailInspector_reflectsActiveTab_andResetsBannerOnTabOrOwnerChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val ownerA = UUID.randomUUID()
        val ownerB = UUID.randomUUID()
        setSessionFlow(
            session,
            "_parcel",
            ParcelInfo(
                localId = 7,
                name = "Harbor Dock",
                description = "Public dock",
                areaSqm = 2048,
                ownerId = ownerA,
                maxPrims = 500,
                totalPrims = 120,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        setSessionFlow(
            session,
            "_parcelObjectOwners",
            listOf(
                ParcelObjectOwner(ownerId = ownerA, count = 15, isGroupOwned = false),
                ParcelObjectOwner(ownerId = ownerB, count = 8, isGroupOwned = false),
            ),
        )

        val selectionState = NonWorldSplitSelectionState()
        selectionState.selectParcelContext(tabKey = "general", objectOwnerId = ownerA)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldDetailSidePane(
                        host = app.host,
                        destination = NavDestination.PARCEL,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("detail_parcel_active_tab").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(app.getString(FeatureWorldToolsR.string.enum_parcel_admin_tab_general)).assertExists()

            composeRule.runOnUiThread {
                selectionState.selectParcelContext(tabKey = "objects", objectOwnerId = ownerA)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(app.getString(FeatureWorldToolsR.string.enum_parcel_admin_tab_objects)).assertExists()

            composeRule.runOnUiThread {
                selectionState.selectParcelContext(tabKey = "objects", objectOwnerId = ownerB)
            }
            composeRule.waitForIdle()
            assertEquals(ParcelDetailSelectionKey("objects", ownerB), selectionState.selectedParcelKey)
            val _ = composeRule.onNodeWithText(ownerB.toString()).assertExists()
        } finally {
            setSessionFlow(session, "_parcel", null as ParcelInfo?)
            setSessionFlow(session, "_parcelObjectOwners", emptyList<ParcelObjectOwner>())
        }
    }

    @Test
    fun radarDetailSplit_routesThroughNonWorldDetailSidePaneAndPreservesComplementaryMap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selectionState = NonWorldSplitSelectionState()
        val avatarId = UUID.randomUUID()
        selectionState.selectRadarAvatar(avatarId)

        assertTrue(NavDestination.RADAR in NON_WORLD_DETAIL_DESTINATIONS)
        assertTrue(NavDestination.RADAR.isDetailSplitDestination())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.RADAR,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                    selectionState = selectionState,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        Text("Radar Primary")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_inspector_radar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()
        assertEquals(avatarId, selectionState.selectedRadarAvatarId)
    }

    @Test
    fun outfitsDefaultWornSubView_showsActiveWornSummaryAndSelectedWearableInsteadOfSavedPrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val activeOutfitId = UUID.randomUUID()
        val shirtId = UUID.randomUUID()

        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                    activeOutfitId to InventoryFolder(activeOutfitId, myOutfitsId, "Harbor Casual", 47, 1),
                ),
                items = mapOf(
                    cofId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = cofId,
                            name = "Harbor Casual",
                            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
                            invType = 0,
                            description = "",
                            assetId = activeOutfitId,
                        ),
                    ),
                ),
                loaded = setOf(rootId, cofId, myOutfitsId),
            ),
        )
        setSessionWornWearables(
            session,
            mapOf(
                WearableType.SHIRT to listOf(
                    WornWearable(
                        wearableType = WearableType.SHIRT,
                        itemId = shirtId,
                        assetId = UUID.randomUUID(),
                        name = "Linen Henley",
                    ),
                ),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
        val selectionState = NonWorldSplitSelectionState()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OUTFITS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.MAP,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        OutfitsAppearanceScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals(OutfitsDetailSubView.WORN, selectionState.activeOutfitsSubView)
            composeRule.onNodeWithText(app.getString(R.string.split_detail_empty_outfits)).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("detail_outfit_worn_summary").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_outfit_name").assertTextContains("Harbor Casual")

            // Tapping a worn wearable row publishes WornWearableItem and updates inspector
            composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("worn_wearable_row_shirt_$shirtId"))
            val _ = composeRule.onNodeWithTag("worn_wearable_row_shirt_$shirtId").performClick()
            composeRule.waitForIdle()

            assertEquals(
                OutfitsDetailSelection.WornWearableItem(shirtId, WearableType.SHIRT),
                selectionState.selectedOutfitsDetail,
            )
            val _ = composeRule.onNodeWithTag("detail_outfit_worn_wearable").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_outfit_name").assertTextContains("Linen Henley")
            val _ = composeRule.onNodeWithTag("detail_worn_action_edit").assertExists()
            val _ = composeRule.onNodeWithTag("detail_worn_action_overflow").assertExists().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_action_take_off").assertExists()
        } finally {
            setSessionWornWearables(session, emptyMap())
            setSessionFlow(session, "_inventory", InventoryState())
        }
    }

    @Test
    fun outfitsStartersSubView_tappingStarterCardShowsItemsAndWearWithoutPinOrRemove() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val rootId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val initialOutfitsId = UUID.randomUUID()
        val starterFolderId = UUID.randomUUID()
        val starterShirtId = UUID.randomUUID()

        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                libraryRootId = libraryRootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
                    clothingId to InventoryFolder(clothingId, libraryRootId, "Clothing", 5, 1),
                    initialOutfitsId to InventoryFolder(initialOutfitsId, clothingId, "Initial Outfits", -1, 1),
                    starterFolderId to InventoryFolder(starterFolderId, initialOutfitsId, "NUX Classic Explorer", 47, 1),
                ),
                items = mapOf(
                    starterFolderId to listOf(
                        InventoryItem(
                            id = starterShirtId,
                            parentId = starterFolderId,
                            name = "Explorer Jacket",
                            assetType = 5,
                            invType = 18,
                            description = "",
                            assetId = UUID.randomUUID(),
                        ),
                    ),
                ),
                loaded = setOf(rootId, libraryRootId, clothingId, initialOutfitsId, starterFolderId),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")
        val selectionState = NonWorldSplitSelectionState()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OUTFITS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.MAP,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        OutfitsAppearanceScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals(OutfitsDetailSubView.STARTERS, selectionState.activeOutfitsSubView)
            val _ = composeRule.onNodeWithTag("detail_outfit_starters_summary").assertIsDisplayed()

            // Tap starter card -> publishes StarterOutfit and shows items + Wear without Pin/Remove/Add
            val _ = composeRule.onNodeWithTag("starter_card_$starterFolderId").performClick()
            composeRule.waitForIdle()

            assertEquals(OutfitsDetailSelection.StarterOutfit(starterFolderId), selectionState.selectedOutfitsDetail)
            val _ = composeRule.onNodeWithTag("detail_outfit_name").assertTextContains("NUX Classic Explorer")
            val _ = composeRule.onNodeWithTag("detail_outfit_contents_accordion").assertExists().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Explorer Jacket").assertExists()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_wear").assertExists()
            composeRule.onNodeWithTag("detail_outfit_action_overflow").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_outfit_action_pin").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_outfit_action_remove").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_outfit_action_add").assertDoesNotExist()
        } finally {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
            setSessionFlow(session, "_inventory", InventoryState())
        }
    }

    @Test
    fun outfitsDetailInspector_routesAllSubViewsAndCompositeKeyChangesOnEveryTransition() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selectionState = NonWorldSplitSelectionState()

        val keys = mutableListOf<Any?>()
        keys += resolveNonWorldDetailSelectionKey(NavDestination.OUTFITS, selectionState)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldDetailSidePane(
                    host = app.host,
                    destination = NavDestination.OUTFITS,
                    selectionState = selectionState,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("detail_outfit_worn_summary").assertIsDisplayed()

        // Saved
        composeRule.runOnUiThread { selectionState.selectOutfitsSubView(OutfitsDetailSubView.SAVED) }
        composeRule.waitForIdle()
        keys += resolveNonWorldDetailSelectionKey(NavDestination.OUTFITS, selectionState)
        val _ = composeRule.onNodeWithText(app.getString(R.string.split_detail_empty_outfits)).assertIsDisplayed()

        // Favorites
        composeRule.runOnUiThread { selectionState.selectOutfitsSubView(OutfitsDetailSubView.FAVORITES) }
        composeRule.waitForIdle()
        keys += resolveNonWorldDetailSelectionKey(NavDestination.OUTFITS, selectionState)
        val _ = composeRule.onNodeWithTag("detail_outfit_favorites_summary").assertIsDisplayed()

        // Appearance
        composeRule.runOnUiThread { selectionState.selectAppearanceSlot(WearableType.HAIR, null) }
        composeRule.waitForIdle()
        keys += resolveNonWorldDetailSelectionKey(NavDestination.OUTFITS, selectionState)
        val _ = composeRule.onNodeWithTag("detail_outfit_appearance_slot").assertIsDisplayed()

        // BoM Layer Manager
        composeRule.runOnUiThread { selectionState.selectBomChannel(null) }
        composeRule.waitForIdle()
        keys += resolveNonWorldDetailSelectionKey(NavDestination.OUTFITS, selectionState)
        val _ = composeRule.onNodeWithTag("detail_outfit_bom_summary").assertIsDisplayed()

        // Specific BoM bake channel (slot 8 = HEAD)
        composeRule.runOnUiThread { selectionState.selectBomChannel(8) }
        composeRule.waitForIdle()
        keys += resolveNonWorldDetailSelectionKey(NavDestination.OUTFITS, selectionState)
        val _ = composeRule.onNodeWithTag("detail_outfit_bom_channel").assertIsDisplayed()

        // Every subview/selection transition produced a distinct composite key
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun outfitsPhoneSinglePane_doesNotPublishSplitSelectionWhenDetailPaneInactive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val rootId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val initialOutfitsId = UUID.randomUUID()
        val starterFolderId = UUID.randomUUID()

        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                libraryRootId = libraryRootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
                    clothingId to InventoryFolder(clothingId, libraryRootId, "Clothing", 5, 1),
                    initialOutfitsId to InventoryFolder(initialOutfitsId, clothingId, "Initial Outfits", -1, 1),
                    starterFolderId to InventoryFolder(starterFolderId, initialOutfitsId, "Phone Starter", 47, 1),
                ),
                loaded = setOf(rootId, libraryRootId, clothingId, initialOutfitsId, starterFolderId),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")
        val inactiveSelectionState = NonWorldSplitSelectionState().apply {
            isSplitDetailPaneActive = false
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalNonWorldSplitSelection provides inactiveSelectionState,
                    ) {
                        OutfitsAppearanceScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Inactive split pane -> subview and starter tap must NOT mutate split selection
            val _ = composeRule.onNodeWithTag("starter_card_$starterFolderId").assertExists()
            assertEquals(OutfitsDetailSubView.WORN, inactiveSelectionState.activeOutfitsSubView)
            assertEquals(null, inactiveSelectionState.selectedOutfitsDetail)
        } finally {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
            setSessionFlow(session, "_inventory", InventoryState())
        }
    }

    @Test
    fun outfitsWornDetailInspector_hidesFindOriginalForTemporaryAttachment_andRevealsCofLinkId() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfId = UUID.randomUUID()
        val selfLocalId = 501L
        val tempLocalId = 502L
        val tempAttachItemId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()
        val ringTargetId = UUID.randomUUID()
        val ringCofLinkId = UUID.randomUUID()

        setSessionField(session, "agentIdBacking", selfId)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_isOutfitMutationBusy", false)
        session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId))
        session.scene.putForTest(
            SimObject(
                localId = tempLocalId,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 2, // Skull
                attachItemId = tempAttachItemId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )
        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                    objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
                ),
                items = mapOf(
                    cofId to listOf(
                        InventoryItem(
                            id = ringCofLinkId,
                            parentId = cofId,
                            name = "Silver Signet Ring",
                            assetType = InventoryActionLogic.ASSET_LINK,
                            invType = 6,
                            description = "",
                            assetId = ringTargetId,
                        ),
                    ),
                    objectsFolderId to listOf(
                        InventoryItem(
                            id = ringTargetId,
                            parentId = objectsFolderId,
                            name = "Silver Signet Ring",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = UUID.randomUUID(),
                        ),
                    ),
                ),
                loaded = setOf(rootId, cofId, objectsFolderId),
            ),
        )
        host.pendingInventoryReveal.value = null

        val selectionState = NonWorldSplitSelectionState()
        selectionState.selectWornAttachment(
            attachmentKey = "worn_scene_$tempLocalId",
            itemId = tempAttachItemId,
            localId = tempLocalId,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldDetailSidePane(
                        host = host,
                        destination = NavDestination.OUTFITS,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            // Temporary attachment: renders TemporaryAttachmentBadge, Touch is primary, Detach is in overflow, and Find original + Drop are hidden.
            val _ = composeRule.onNodeWithTag("detail_outfit_worn_attachment").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_outfit_worn_temp_badge").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_worn_action_touch").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_worn_action_overflow").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_worn_action_find_original").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_worn_action_drop").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("detail_worn_action_detach").assertIsDisplayed()

            // COF link attachment without live scene object: Find original is in overflow, Drop is disabled, and reveals inventoryItem.id.
            composeRule.runOnUiThread {
                selectionState.selectWornAttachment(
                    attachmentKey = "worn_$ringCofLinkId",
                    itemId = ringTargetId,
                    localId = null,
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("detail_outfit_worn_temp_badge").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("detail_worn_drop_disabled_reason").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_worn_action_overflow").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_action_drop").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_worn_action_find_original")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertEquals(ringCofLinkId, host.pendingInventoryReveal.value?.itemId)
        } finally {
            host.pendingInventoryReveal.value = null
            session.scene.clear()
            setSessionFlow(session, "_inventory", InventoryState())
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            setSessionField(session, "agentIdBacking", null)
        }
    }

    @Test
    fun outfitsDetailInspector_rebakeGuardsActiveSync_andReportsImmediateSyncFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selectionState = NonWorldSplitSelectionState()
        selectionState.selectAppearanceSlot(WearableType.SHAPE, null)

        setSessionField(session, "circuit", null)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_isOutfitMutationBusy", false)
        setSessionFlow(
            session,
            "_appearanceSyncState",
            AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE),
        )

        val expectedNotConnectedError =
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.NotConnected, retryable = true)
                .formatLocalized(app)
        val rebakeSentText = app.getString(FeatureWorldToolsR.string.phototools_avatar_rebake_sent)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldDetailSidePane(
                        host = host,
                        destination = NavDestination.OUTFITS,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            // Active sync disables rebake in Appearance sub-view.
            val _ = composeRule.onNodeWithTag("detail_outfit_action_rebake").assertIsNotEnabled()

            // Active sync also disables rebake in BoM sub-view.
            composeRule.runOnUiThread { selectionState.selectBomChannel(null) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_rebake").assertIsNotEnabled()

            // Clearing active sync re-enables rebake; clicking with null circuit triggers immediate Failed state.
            setSessionFlow(session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_rebake")
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Failed)
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(expectedNotConnectedError)
            composeRule.onNodeWithText(rebakeSentText).assertDoesNotExist()

            // Same error reporting in Appearance sub-view.
            setSessionFlow(session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.runOnUiThread { selectionState.selectAppearanceSlot(WearableType.SHAPE, null) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_rebake")
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            assertTrue(session.appearanceSyncState.value is AppearanceSyncState.Failed)
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(expectedNotConnectedError)
            composeRule.onNodeWithText(rebakeSentText).assertDoesNotExist()
        } finally {
            setSessionFlow(session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(
        host: ViewerHost,
        command: String,
        controllerId: UUID = UUID.fromString("cccc0000-0000-4000-8000-000000000011"),
    ) {
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    @Test
    fun outfitsWornDetailInspector_enforcesDropHudConfirmAndRlvaDetachRezAndShowInvGuards() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selfId = session.selfId!!
        val selfLocalId = 601L
        val bodyLocalId = 602L
        val bodyFullId = UUID.randomUUID()
        val hudLocalId = 603L
        val bodyItemId = UUID.randomUUID()
        val bodyCofLinkId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val hudCofLinkId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()

        setSessionFlow(session, "_isOutfitMutationBusy", false)
        session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId))
        session.scene.putForTest(
            SimObject(
                localId = bodyLocalId,
                fullId = bodyFullId,
                parentId = selfLocalId,
                attachmentPoint = 6, // Right Hand
                attachItemId = bodyItemId,
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = hudLocalId,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                attachItemId = hudItemId,
            ),
        )
        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                    objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
                ),
                items = mapOf(
                    cofId to listOf(
                        InventoryItem(
                            id = bodyCofLinkId,
                            parentId = cofId,
                            name = "Brass Lantern",
                            assetType = InventoryActionLogic.ASSET_LINK,
                            invType = 6,
                            description = "",
                            assetId = bodyItemId,
                        ),
                        InventoryItem(
                            id = hudCofLinkId,
                            parentId = cofId,
                            name = "Combat HUD",
                            assetType = InventoryActionLogic.ASSET_LINK,
                            invType = 6,
                            description = "",
                            assetId = hudItemId,
                        ),
                    ),
                    objectsFolderId to listOf(
                        InventoryItem(
                            id = bodyItemId,
                            parentId = objectsFolderId,
                            name = "Brass Lantern",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = UUID.randomUUID(),
                        ),
                        InventoryItem(
                            id = hudItemId,
                            parentId = objectsFolderId,
                            name = "Combat HUD",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = UUID.randomUUID(),
                        ),
                    ),
                ),
                loaded = setOf(rootId, cofId, objectsFolderId),
            ),
        )
        host.setRlvaEnabled(true)
        session.clearRlvaRestrictions()

        val selectionState = NonWorldSplitSelectionState()
        selectionState.selectWornAttachment(
            attachmentKey = "worn_$bodyCofLinkId",
            itemId = bodyItemId,
            localId = bodyLocalId,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldDetailSidePane(
                        host = host,
                        destination = NavDestination.OUTFITS,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            // RLVa @detach=n from the attachment itself disables both Detach and Drop and displays the localized lock reason.
            applyRlvaCommand(host, "@detach=n", controllerId = bodyFullId)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_rlva_lock_reason").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_worn_action_overflow").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_action_detach").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_worn_action_drop").assertIsNotEnabled()

            // RLVa @rez=n keeps Detach enabled, disables Drop, and shows the rez restriction notice.
            session.clearRlvaRestrictions()
            applyRlvaCommand(host, "@rez=n")
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_worn_rlva_lock_reason").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("detail_worn_drop_disabled_reason").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_worn_action_detach").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("detail_worn_action_drop").assertIsNotEnabled()

            // Clearing restrictions enables Drop; tapping Drop on body attachment drops immediately with status banner.
            session.clearRlvaRestrictions()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_action_drop")
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(
                    app.getString(FeatureWorldToolsR.string.world_hud_status_drop_requested, LocaleFormatters.isolateBidi("Brass Lantern")),
                    substring = true,
                )

            // HUD attachment: shows HUD badge, tapping Drop opens DropHudConfirmDialog.
            composeRule.runOnUiThread {
                selectionState.selectWornAttachment(
                    attachmentKey = "worn_$hudCofLinkId",
                    itemId = hudItemId,
                    localId = hudLocalId,
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfit_worn_hud_badge").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_worn_action_overflow").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_action_drop").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_drop_hud_confirm").assertIsDisplayed().assertIsEnabled()

            // @showinv=n dismisses DropHudConfirmDialog and does not resurrect it after unlock.
            applyRlvaCommand(host, "@showinv=n")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfits_rlva_locked").assertIsDisplayed()
            composeRule.onNodeWithTag("detail_worn_drop_hud_confirm").assertDoesNotExist()
            session.clearRlvaRestrictions()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_worn_drop_hud_confirm").assertDoesNotExist()

            // Re-open DropHudConfirmDialog and confirm drop -> drops HUD with status banner.
            val _ = composeRule.onNodeWithTag("detail_worn_action_overflow").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_action_drop").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_worn_drop_hud_confirm").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(
                    app.getString(FeatureWorldToolsR.string.world_hud_status_drop_requested, LocaleFormatters.isolateBidi("Combat HUD")),
                    substring = true,
                )
        } finally {
            session.clearRlvaRestrictions()
            host.setRlvaEnabled(false)
            session.scene.clear()
            setSessionFlow(session, "_inventory", InventoryState())
            detachTestCircuit(session, circuitScope, circuit)
        }
    }
}
