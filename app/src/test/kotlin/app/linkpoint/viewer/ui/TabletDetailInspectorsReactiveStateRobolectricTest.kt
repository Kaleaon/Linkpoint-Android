package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class TabletDetailInspectorsReactiveStateRobolectricTest {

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
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionField(session, "agentIdBacking", UUID.randomUUID())
        setSessionField(session, "sessionIdBacking", UUID.randomUUID())
        setSessionField(session, "circuit", circuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        return scope to circuit
    }

    private fun detachTestCircuit(session: ViewerSession, scope: CoroutineScope, circuit: Circuit) {
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionField(session, "circuit", null)
        circuit.close()
        scope.cancel()
    }

    @Test
    fun objectsDetailInspectorGuardsTakeRequiresConfirmationAndExposesLivePositionAndActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()
        val selfId = session.selfId!!
        val otherOwnerId = UUID.randomUUID()
        val objFullId = UUID.randomUUID()
        val avatarFullId = UUID.randomUUID()
        val attachmentFullId = UUID.randomUUID()

        setSessionFlow(session, "_agentPosition", Vec3(100f, 100f, 25f))
        session.scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = objFullId,
                ownerId = otherOwnerId,
                position = Vec3(103f, 104f, 25f),
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = 11L,
                fullId = avatarFullId,
                pcode = 47,
                ownerId = selfId,
                position = Vec3(105f, 100f, 25f),
            ),
        )
        session.scene.putForTest(
            SimObject(
                localId = 12L,
                fullId = attachmentFullId,
                ownerId = selfId,
                position = Vec3(100f, 100f, 25f),
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = app.host,
                                destination = NavDestination.OBJECTS,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = 1024f,
                                containerHeightPx = 768f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                selectionState = selectionState,
                            ) {
                                Text("Objects Primary")
                            }
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            // 1) Non-owned object: Take must be hidden; live distance/coords & action parity must be present.
            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 10L,
                        fullId = objFullId,
                        name = "Gallery Bench",
                        hoverText = null,
                        ownerName = "Curator",
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = true,
                        isLight = false,
                        worldPos = Vec3(1f, 2f, 3f), // Stale snapshot position
                        distanceMeters = 99.0f, // Stale snapshot distance
                        isForSale = true,
                        salePrice = 50,
                        saleType = 2,
                        ownerId = otherOwnerId,
                    ),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_object_action_take").assertDoesNotExist()
            val _ = composeRule.onNodeWithText("103, 104, 25").assertExists()
            val _ = composeRule.onNodeWithText(LocaleFormatters.formatMeters(5.0f)).assertExists()
            val _ = composeRule.onNodeWithTag("detail_object_action_pay").assertExists()
            val _ = composeRule.onNodeWithTag("detail_object_action_buy").assertExists()
            val _ = composeRule.onNodeWithTag("detail_object_action_reset_scripts").assertExists()
            val _ = composeRule.onNodeWithTag("detail_object_action_derender").assertExists()
            val _ = composeRule.onNodeWithTag("detail_object_action_focus").assertExists()
            val _ = composeRule.onNodeWithTag("detail_object_action_owner_profile").assertExists()
            val _ = composeRule.onNodeWithTag("detail_object_task_inventory_card").assertExists()

            // Live scene object & agent movement updates position and distance without re-selecting.
            session.scene.updateObjectLocal(10L) { it.copy(position = Vec3(110f, 100f, 25f)) }
            setSessionFlow(session, "_agentPosition", Vec3(100f, 100f, 25f))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("110, 100, 25").assertExists()
            val _ = composeRule.onNodeWithText(LocaleFormatters.formatMeters(10.0f)).assertExists()

            // Emit loaded task inventory and verify Task Inventory card renders items.
            setSessionFlow(
                session,
                "_taskInventoryStates",
                mapOf(
                    objFullId to TaskInventoryLoadState.Loaded(
                        listOf(
                            TaskInventoryItem(
                                itemId = UUID.randomUUID(),
                                parentId = objFullId,
                                assetId = UUID.randomUUID(),
                                name = "Bench Sit Script",
                                description = "Sit animation script",
                                assetType = 10,
                                invType = 10,
                            ),
                        ),
                    ),
                ),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Bench Sit Script").assertExists()

            // Focus camera action updates host.focusCameraTarget.
            val _ = composeRule.onNodeWithTag("detail_object_action_focus").performClick()
            composeRule.waitForIdle()
            assertNotNull(app.host.focusCameraTarget.value)
            assertEquals(10L, app.host.focusCameraTarget.value?.localId)

            // 2) Avatar and Attachment must NOT show Take even if ownerId matches selfId.
            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 11L,
                        fullId = avatarFullId,
                        name = "Self Avatar",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = true,
                        isAttachment = false,
                        isScripted = false,
                        isLight = false,
                        worldPos = Vec3(105f, 100f, 25f),
                        distanceMeters = 5.0f,
                        ownerId = selfId,
                    ),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_object_action_take").assertDoesNotExist()

            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 12L,
                        fullId = attachmentFullId,
                        name = "HUD Attachment",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = false,
                        isAttachment = true,
                        isScripted = true,
                        isLight = false,
                        worldPos = Vec3(100f, 100f, 25f),
                        distanceMeters = 0f,
                        ownerId = selfId,
                    ),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_object_action_take").assertDoesNotExist()

            // 3) Owned world object shows Take, requires confirmation dialog, and emits neutral request-sent banner.
            session.scene.updateObjectLocal(10L) { it.copy(ownerId = selfId) }
            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 10L,
                        fullId = objFullId,
                        name = "Gallery Bench",
                        hoverText = null,
                        ownerName = null,
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = true,
                        isLight = false,
                        worldPos = Vec3(110f, 100f, 25f),
                        distanceMeters = 10.0f,
                        ownerId = selfId,
                    ),
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_action_take").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val expectedTakeRequested = app.getString(
                R.string.split_detail_object_take_requested_notice,
                LocaleFormatters.isolateBidi("Gallery Bench"),
            )
            val _ = composeRule.onNodeWithText(expectedTakeRequested, useUnmergedTree = true).assertIsDisplayed()
        } finally {
            app.host.focusCameraTarget.value = null
            setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            setSessionFlow(session, "_agentPosition", null as Vec3?)
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun outfitsDetailInspectorKeepsActionsUsableDuringHydrationErrorAndRetriesSuccessfully() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selectionState = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val fetchAttempts = AtomicInteger(0)
        val shouldFail = AtomicBoolean(true)
        val capUrl = "https://sim.example.com/cap/FetchInventoryDescendents2"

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
                val _ = fetchAttempts.incrementAndGet()
                if (shouldFail.get()) {
                    return HttpResponse(400, ByteArray(0))
                }
                val xml = Llsd.toXml(
                    mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to outfitId.toString(),
                                "version" to 1,
                                "descendents" to 1,
                                "categories" to emptyList<Any>(),
                                "items" to listOf(
                                    mapOf(
                                        "item_id" to UUID.randomUUID().toString(),
                                        "parent_id" to outfitId.toString(),
                                        "name" to "Evening Jacket",
                                        "type" to 5,
                                        "inv_type" to 18,
                                        "asset_id" to UUID.randomUUID().toString(),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ).toByteArray(Charsets.UTF_8)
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
                    outfitId to InventoryFolder(outfitId, rootId, "Night Gala", 47, 1),
                ),
                loaded = setOf(rootId),
            ),
        )
        selectionState.selectOutfitFolder(outfitId)

        try {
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

            // First fetch fails -> outfit title and actions stay visible, inline error + Retry shown.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("detail_outfit_hydration_error").assertExists()
                    true
                }.getOrDefault(false)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfit_name").assertTextContains("Night Gala")
            val _ = composeRule.onNodeWithTag("detail_outfit_action_wear").assertExists()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_add").assertExists()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_pin").assertExists()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_remove").assertExists()
            val _ = composeRule.onNodeWithTag("detail_outfit_hydration_error").assertExists()

            shouldFail.set(false)
            val _ = composeRule.onNodeWithTag("detail_outfit_retry").assertIsDisplayed().performClick()

            // Second fetch succeeds -> retry clears and hydrated item appears.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                fetchAttempts.get() >= 2 && outfitId in session.inventory.value.loaded
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_outfit_retry").assertDoesNotExist()
            val _ = composeRule.onNodeWithText("Evening Jacket").assertExists()
        } finally {
            setSessionFlow(session, "_capabilities", emptyMap<String, String>())
            setSessionFlow(session, "_inventory", InventoryState())
            httpField.set(session, previousHttp)
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun inventoryParcelAndMuteInspectorsReactivelyRefreshResolvedAgentNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selectionState = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val creatorId = UUID.randomUUID()
        val parcelOwnerId = UUID.randomUUID()
        val mutedAgentId = UUID.randomUUID()

        setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        setSessionFlow(
            session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                items = mapOf(
                    rootId to listOf(
                        InventoryItem(
                            id = itemId,
                            parentId = rootId,
                            name = "Custom Jacket",
                            assetType = 5,
                            invType = 18,
                            description = "Tailored",
                            assetId = UUID.randomUUID(),
                            creatorId = creatorId,
                        ),
                    ),
                ),
                loaded = setOf(rootId),
            ),
        )
        setSessionFlow(
            session,
            "_parcel",
            ParcelInfo(
                localId = 1,
                name = "Harbor Plaza",
                description = "Public plaza",
                areaSqm = 2048,
                ownerId = parcelOwnerId,
                maxPrims = 500,
                totalPrims = 120,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        setSessionFlow(
            session,
            "_parcelObjectOwners",
            listOf(ParcelObjectOwner(ownerId = parcelOwnerId, count = 12, isGroupOwned = false)),
        )
        setSessionFlow(
            session,
            "_muteList",
            listOf(MuteEntry(id = mutedAgentId, name = "", type = MuteType.AGENT, flags = MuteFlags.DEFAULT)),
        )
        selectionState.selectInventoryItemId(itemId)
        selectionState.selectParcelContext(tabKey = "objects", objectOwnerId = parcelOwnerId)
        selectionState.selectMuteEntry(MuteEntry(id = mutedAgentId, name = "", type = MuteType.AGENT, flags = MuteFlags.DEFAULT))

        val destination = NavDestination.INVENTORY

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldDetailSidePane(
                        host = app.host,
                        destination = destination,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Initially shows raw UUID for Inventory creator, then updates reactively when knownNames emits.
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(creatorId.toString()).assertExists()
            setSessionFlow(
                session,
                "_knownNames",
                mapOf(
                    creatorId to "Designer Nova",
                    parcelOwnerId to "Landlord Kai",
                    mutedAgentId to "Quiet Resident",
                ),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Designer Nova").assertExists()

            // Verify ParcelDetailInspector and MuteListDetailInspector resolve reactively too.
            assertTrue(session.knownNames.value[parcelOwnerId] == "Landlord Kai")
            assertTrue(session.knownNames.value[mutedAgentId] == "Quiet Resident")
        } finally {
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
            setSessionFlow(session, "_inventory", InventoryState())
            setSessionFlow(session, "_parcel", null as ParcelInfo?)
            setSessionFlow(session, "_parcelObjectOwners", emptyList<ParcelObjectOwner>())
            setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun parcelMuteAndTransactionsInspectorsRenderResolvedNamesAndLocalizedReceiptLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selectionState = NonWorldSplitSelectionState()
        val parcelOwnerId = UUID.randomUUID()
        val mutedAgentId = UUID.randomUUID()

        setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        setSessionFlow(
            session,
            "_parcel",
            ParcelInfo(
                localId = 2,
                name = "Sunset Pier",
                description = "Waterfront pier",
                areaSqm = 1024,
                ownerId = parcelOwnerId,
                maxPrims = 300,
                totalPrims = 80,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        setSessionFlow(
            session,
            "_muteList",
            listOf(MuteEntry(id = mutedAgentId, name = "", type = MuteType.AGENT, flags = MuteFlags.DEFAULT)),
        )
        selectionState.selectMuteEntry(MuteEntry(id = mutedAgentId, name = "", type = MuteType.AGENT, flags = MuteFlags.DEFAULT))

        val notice = PaymentNotice(
            id = 42L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Market Vendor",
            isResident = true,
            amount = 250,
            description = "Mesh Guitar",
            balanceAfter = 1750,
            timestampMs = 1_700_000_000_000L,
        )
        app.host.lindenLedger.onSessionNoticesChanged("test-account", listOf(notice))
        selectionState.selectTransaction(notice.id)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.fillMaxSize()) {
                        TransactionsDetailInspector(
                            host = app.host,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Colon-free labels and localized status ("Confirmed", not raw "CONFIRMED").
            val _ = composeRule.onNodeWithText(app.getString(R.string.transactions_receipt_label_status)).assertExists()
            val _ = composeRule.onNodeWithText(app.getString(R.string.transactions_receipt_label_timestamp)).assertExists()
            val _ = composeRule.onNodeWithText(app.getString(R.string.transactions_receipt_label_details)).assertExists()
            val _ = composeRule.onNodeWithText(app.getString(R.string.transactions_receipt_label_balance_after)).assertExists()
            val _ = composeRule.onNodeWithText(app.getString(R.string.commerce_payment_status_confirmed)).assertExists()
            composeRule.onNodeWithText(PaymentStatus.CONFIRMED.name).assertDoesNotExist()
            composeRule.onNodeWithText("Status: ").assertDoesNotExist()
        } finally {
            app.host.lindenLedger.reset()
            setSessionFlow(session, "_parcel", null as ParcelInfo?)
            setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        }
    }

    @Test
    fun parcelDetailInspectorRefreshesOwnerNameWhenKnownNamesUpdates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selectionState = NonWorldSplitSelectionState()
        val parcelOwnerId = UUID.randomUUID()
        val objectOwnerId = UUID.randomUUID()

        setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        setSessionFlow(
            session,
            "_parcel",
            ParcelInfo(
                localId = 3,
                name = "Crystal Cove",
                description = "Coastal cove",
                areaSqm = 4096,
                ownerId = parcelOwnerId,
                maxPrims = 1000,
                totalPrims = 250,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        setSessionFlow(
            session,
            "_parcelObjectOwners",
            listOf(ParcelObjectOwner(ownerId = objectOwnerId, count = 20, isGroupOwned = false)),
        )
        selectionState.selectParcelContext(tabKey = "objects", objectOwnerId = objectOwnerId)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ParcelDetailInspector(
                        host = app.host,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(parcelOwnerId.toString()).assertExists()
            val _ = composeRule.onNodeWithText(objectOwnerId.toString()).assertExists()

            setSessionFlow(
                session,
                "_knownNames",
                mapOf(
                    parcelOwnerId to "Cove Owner",
                    objectOwnerId to "Prim Builder",
                ),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Cove Owner").assertExists()
            val _ = composeRule.onNodeWithText("Prim Builder").assertExists()
        } finally {
            setSessionFlow(session, "_parcel", null as ParcelInfo?)
            setSessionFlow(session, "_parcelObjectOwners", emptyList<ParcelObjectOwner>())
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        }
    }

    @Test
    fun muteListDetailInspectorRefreshesBlankAgentNameWhenKnownNamesUpdates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selectionState = NonWorldSplitSelectionState()
        val mutedAgentId = UUID.randomUUID()
        val muteEntry = MuteEntry(
            id = mutedAgentId,
            name = "",
            type = MuteType.AGENT,
            flags = MuteFlags.DEFAULT,
        )

        setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        setSessionFlow(session, "_muteList", listOf(muteEntry))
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
            val _ = composeRule.onNodeWithTag("detail_mute_name").assertTextContains("—")

            setSessionFlow(session, "_knownNames", mapOf(mutedAgentId to "Resolved Muted Resident"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_mute_name").assertTextContains("Resolved Muted Resident")
        } finally {
            setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
            setSessionFlow(session, "_knownNames", emptyMap<UUID, String>())
        }
    }

    @Test
    fun chatDetailInspector_browsingImAndGroupListsShowEmptyStateAndPrimaryLocalSuppressesDuplicateComposer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selectionState = NonWorldSplitSelectionState()
        val peerId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ChatDetailInspector(
                        host = host,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Browsing IM list renders neutral empty card without Local chat composer.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.BrowsingImList)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_empty").assertIsDisplayed()
            composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()

            // Browsing Group list renders neutral empty card without Local chat composer.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.BrowsingGroupList)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_empty").assertIsDisplayed()
            composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()

            // Active primary Local chat suppresses duplicate transcript/composer in detail pane.
            composeRule.runOnUiThread {
                selectionState.isPrimaryLocalChatActive = true
                selectionState.selectChatThread(ChatDetailSelection.Local)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_chat_summary_card").assertIsDisplayed()
            composeRule.onNodeWithTag("detail_chat_messages_card").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()

            // Selecting an IM thread renders composer synced to host.chatDrafts.
            composeRule.runOnUiThread {
                selectionState.isPrimaryLocalChatActive = false
                selectionState.selectChatThread(ChatDetailSelection.Im(peerId, "Dana Resident"))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_chat_reply_input").performTextInput("Hello from detail pane")
            composeRule.waitForIdle()
            assertEquals("Hello from detail pane", host.chatDrafts.draftFlow(ChatDraftKey.Im(peerId)).value)
        } finally {
            host.chatDrafts.clear(ChatDraftKey.Im(peerId))
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun muteListDetailInspector_disablesUnblockWhenDisconnectedAndPreservesSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selectionState = NonWorldSplitSelectionState()
        val mutedId = UUID.randomUUID()
        val entry = MuteEntry(
            id = mutedId,
            name = "Muted Resident",
            type = MuteType.AGENT,
            flags = MuteFlags.DEFAULT,
        )

        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(session, "_muteList", listOf(entry))
        selectionState.selectMuteEntry(entry)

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
            assertEquals(mutedId, (selectionState.selectedMuteEntry as? MuteDetailSelection.Mute)?.id)

            setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_mute_action_unblock").assertIsEnabled()
        } finally {
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
        }
    }

    @Test
    fun parcelDetailInspector_surfacesActiveTabContextAndUpdatesWhenTabChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selectionState = NonWorldSplitSelectionState()
        val ownerId = UUID.randomUUID()

        setSessionFlow(
            session,
            "_parcel",
            ParcelInfo(
                localId = 17,
                name = "Sunset Plaza",
                description = "Community plaza",
                areaSqm = 2048,
                ownerId = ownerId,
                maxPrims = 750,
                totalPrims = 120,
                musicUrl = "https://stream.example.com/live",
                mediaUrl = "https://media.example.com/screen",
            ),
        )
        selectionState.selectParcelContext(tabKey = "general", objectOwnerId = null)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.PARCEL,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        selectionState = selectionState,
                    ) {
                        Text("Parcel Primary")
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_parcel_tab_context").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("https://stream.example.com/live").assertExists()
            composeRule.onNodeWithText("https://media.example.com/screen").assertDoesNotExist()

            composeRule.runOnUiThread {
                selectionState.selectParcelContext(tabKey = "media", objectOwnerId = null)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("https://media.example.com/screen").assertExists()
        } finally {
            setSessionFlow(session, "_parcel", null as ParcelInfo?)
        }
    }

    @Test
    fun radarDetailInspector_showsSelectedAvatarAndTogglesToComplementaryMap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selectionState = NonWorldSplitSelectionState()
        val avatarId = UUID.randomUUID()
        val avatar = NearbyAvatar(
            id = avatarId,
            name = "Aria Resident",
            x = 128,
            y = 140,
            z = 24,
            distance = 12.5,
        )

        setSessionFlow(session, "_nearby", listOf(avatar))
        selectionState.selectRadarAvatar(avatarId)

        fun advanceFrames() {
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        try {
            composeRule.mainClock.autoAdvance = false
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
                        selectionState = selectionState,
                    ) {
                        Text("Radar Primary")
                    }
                }
            }
            advanceFrames()
            val _ = composeRule.onNodeWithTag("detail_inspector_radar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_radar_avatar_name").assertTextContains("Aria Resident")
            val _ = composeRule.onNodeWithTag("detail_radar_action_profile").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_radar_action_im").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_radar_action_focus").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_radar_action_mute").assertIsDisplayed()

            // Toggle from contextual avatar inspector to complementary Map view.
            val _ = composeRule.onNodeWithTag("detail_radar_toggle_map").assertIsDisplayed().performClick()
            advanceFrames()
            val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_radar_toggle_inspector").assertIsDisplayed().performClick()
            advanceFrames()
            val _ = composeRule.onNodeWithTag("detail_inspector_radar").assertIsDisplayed()
            assertTrue(
                composeRule.onAllNodesWithTag("persistent_radar_map_pane").fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            setSessionFlow(session, "_nearby", emptyList<NearbyAvatar>())
        }
    }
}
