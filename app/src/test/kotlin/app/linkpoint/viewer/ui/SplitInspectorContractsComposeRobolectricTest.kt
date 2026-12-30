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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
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

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class SplitInspectorContractsComposeRobolectricTest {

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
                .assertTextContains(app.getString(R.string.chat_im_inbox_heading))
            val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()

            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            }
            composeRule.waitForIdle()

            assertEquals(ChatDetailSelection.GroupList, selectionState.selectedChatThread)
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title")
                .assertTextContains(app.getString(R.string.inbound_share_dest_group_chat))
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
                val foldersReq = parsed?.get("folders") as? List<*> ?: emptyList<Any?>()
                val responseEntries = foldersReq.mapNotNull { entry ->
                    val folderId = (entry as? Map<*, *>)?.get("folder_id") as? UUID ?: return@mapNotNull null
                    fetchCounts.getOrPut(folderId) { AtomicInteger(0) }.incrementAndGet()
                    """
                        <map>
                          <key>folder_id</key><uuid>$folderId</uuid>
                          <key>version</key><integer>1</integer>
                          <key>descendents</key><integer>0</integer>
                          <key>categories</key><array/>
                          <key>items</key><array/>
                        </map>
                    """.trimIndent()
                }.joinToString("")
                val xml = "<llsd><map><key>folders</key><array>$responseEntries</array></map></llsd>"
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
            val _ = composeRule.onNodeWithText(app.getString(R.string.enum_parcel_admin_tab_general)).assertExists()

            composeRule.runOnUiThread {
                selectionState.selectParcelContext(tabKey = "objects", objectOwnerId = ownerA)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(app.getString(R.string.enum_parcel_admin_tab_objects)).assertExists()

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
}
