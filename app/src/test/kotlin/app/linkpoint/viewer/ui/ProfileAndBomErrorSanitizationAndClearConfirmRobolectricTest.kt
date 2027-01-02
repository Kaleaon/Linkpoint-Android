package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
class ProfileAndBomErrorSanitizationAndClearConfirmRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
    private var activeCircuitScope: CoroutineScope? = null
    private var activeCircuit: Circuit? = null

    private val selfId = UUID.fromString("10000000-0000-4000-8000-000000000100")
    private val rootId = UUID.fromString("10000000-0000-4000-8000-000000000101")
    private val cofId = UUID.fromString("10000000-0000-4000-8000-000000000102")
    private val shirt1Id = UUID.fromString("10000000-0000-4000-8000-000000000103")
    private val shirt2Id = UUID.fromString("10000000-0000-4000-8000-000000000104")

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetSession(app.host.session)
        activeCircuit?.close()
        activeCircuit = null
        activeCircuitScope?.cancel()
        activeCircuitScope = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionField(session: ViewerSession, fieldName: String, value: T) {
        if (fieldName == "_wornWearables") {
            val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
            storeField.isAccessible = true
            val store = storeField.get(session)
            val field = store.javaClass.getDeclaredField("_wornWearables")
            field.isAccessible = true
            (field.get(store) as MutableStateFlow<T>).value = value
            return
        }
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun configureConnectedCircuit(
        session: ViewerSession,
        remotePort: Int = 9000,
        startCircuit: Boolean = false,
    ) {
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuitScope?.cancel()
        activeCircuitScope = null
        val circuitScope = if (startCircuit) {
            liveIoTestScope().also { activeCircuitScope = it }
        } else {
            testScope
        }
        activeCircuit = Circuit(
            scope = circuitScope,
            remote = InetSocketAddress("127.0.0.1", remotePort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        if (startCircuit) {
            activeCircuit?.start()
        }
        circuitField.set(session, activeCircuit)
    }

    private fun swapSessionHttp(session: ViewerSession, newHttp: Http): Http {
        val field = ViewerSession::class.java.getDeclaredField("http")
        field.isAccessible = true
        val prev = field.get(session) as Http
        field.set(session, newHttp)
        return prev
    }

    private fun emptyFolderDescendentsResponse(folderId: UUID): HttpResponse {
        val payload = mapOf(
            "folders" to listOf(
                mapOf(
                    "folder_id" to folderId,
                    "version" to 1,
                    "descendents" to 0,
                    "categories" to emptyList<Any>(),
                    "items" to emptyList<Any>(),
                ),
            ),
        )
        return HttpResponse(200, Llsd.toXml(payload).toByteArray())
    }

    private fun resetSession(session: ViewerSession) {
        setSessionField(session, "_state", ConnectionState.DISCONNECTED)
        setSessionField(session, "_inventory", InventoryState())
        setSessionField(session, "_capabilities", emptyMap<String, String>())
        setSessionField(session, "_wornWearables", emptyMap<WearableType, List<WornWearable>>())
        setSessionField(session, "_isOutfitMutationBusy", false)
        setSessionField(session, "_activeOutfitOperationFolderId", null as UUID?)
        session.scene.clear()
        session.rlva.clearAll()
        session.rlva.enabled = false
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, null)
    }

    private fun sampleInventory(): InventoryState = InventoryState(
        rootId = rootId,
        folders = mapOf(
            rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
            cofId to InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1),
        ),
        loaded = setOf(rootId, cofId),
    )

    @Test
    fun toProfileUserFacingErrorRethrowsCancellationAndSanitizesRawExceptions() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        var caughtCancellation = false
        try {
            val _ = Result.failure<Unit>(CancellationException("coroutine cancelled")).toProfileUserFacingError(
                context = context,
                fallbackResId = FeatureSocialR.string.social_profile_error_send_friend_request,
            )
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue("CancellationException must be rethrown", caughtCancellation)

        val secretToken = "internal-session-secret-7731"
        val illegalStateMsg = Result.failure<Unit>(IllegalStateException(secretToken)).toProfileUserFacingError(
            context = context,
            fallbackResId = FeatureSocialR.string.social_profile_error_save_profile,
        )
        assertEquals(context.getString(FeatureSocialR.string.social_profile_error_save_profile), illegalStateMsg)
        assertFalse("Raw exception message must never leak", illegalStateMsg.contains(secretToken))

        val hostLeak = "sim-internal-node-42.grid.local"
        val offlineMsg = Result.failure<Unit>(UnknownHostException(hostLeak)).toProfileUserFacingError(
            context = context,
            fallbackResId = FeatureSocialR.string.social_profile_error_save_notes,
        )
        assertEquals(context.getString(FeatureInventoryR.string.core_error_offline), offlineMsg)
        assertFalse("Raw host exception message must never leak", offlineMsg.contains(hostLeak))
    }

    @Test
    fun bomClearSlotRequiresConfirmationBeforeClearingAndCancelPreservesStack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        configureConnectedCircuit(host.session)
        setSessionField(host.session, "_inventory", sampleInventory())
        setSessionField(host.session, "_state", ConnectionState.CONNECTED)
        setSessionField(host.session, "_isOutfitMutationBusy", false)
        setSessionField(host.session, "_activeOutfitOperationFolderId", null as UUID?)
        setSessionField(
            host.session,
            "_wornWearables",
            mapOf(
                WearableType.SHIRT to listOf(
                    WornWearable(WearableType.SHIRT, shirt1Id, UUID.randomUUID(), "Base Shirt"),
                    WornWearable(WearableType.SHIRT, shirt2Id, UUID.randomUUID(), "Top Shirt"),
                ),
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BomLayerManagerTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodes(hasScrollToNodeAction())[0]
                .performScrollToNode(hasTestTag("bom_clear_slot_shirt"))
            composeRule.waitForIdle()

            // First tap opens ConfirmDestructiveDialog without clearing layers.
            val _ = composeRule.onNodeWithTag("bom_clear_slot_shirt").performClick()
            composeRule.waitForIdle()

            val slotLabel = app.getString(WearableType.SHIRT.labelRes())
            val expectedTitle = app.getString(R.string.bom_layer_clear_slot_confirm_title, slotLabel)
            val expectedMessage = app.resources.getQuantityString(
                R.plurals.bom_layer_clear_slot_confirm_message,
                2,
                2,
                slotLabel,
            )

            val _ = composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
            val _ = composeRule.onNodeWithText(expectedMessage).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("bom_clear_slot_confirm")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("bom_clear_slot_dismiss")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            assertEquals(
                "Tapping clear slot must not clear layers before confirmation",
                2,
                host.session.wornWearables.value[WearableType.SHIRT]?.size,
            )

            // Dismissing leaves the worn layer stack unchanged.
            val _ = composeRule.onNodeWithTag("bom_clear_slot_dismiss").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("bom_clear_slot_confirm").assertDoesNotExist()
            assertEquals(
                "Dismissing confirmation dialog must preserve all worn layers",
                2,
                host.session.wornWearables.value[WearableType.SHIRT]?.size,
            )

            // Re-opening and confirming invokes takeOffWearableResult and closes the dialog.
            val _ = composeRule.onNodeWithTag("bom_clear_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("bom_clear_slot_confirm").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("bom_clear_slot_confirm").assertDoesNotExist()
            assertTrue(
                "Confirming clear slot must remove worn layers from the slot",
                host.session.wornWearables.value[WearableType.SHIRT].isNullOrEmpty(),
            )
        } finally {
            resetSession(host.session)
        }
    }

    @Test
    fun bomOfflineOpenSkipsCofFetchAndReconnectTriggersAutoFetch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val fetchCount = AtomicInteger(0)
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
                val _ = fetchCount.incrementAndGet()
                return emptyFolderDescendentsResponse(cofId)
            }
        }
        val prevHttp = swapSessionHttp(host.session, fakeHttp)
        setSessionField(
            host.session,
            "_inventory",
            sampleInventory().copy(loaded = setOf(rootId)),
        )
        setSessionField(
            host.session,
            "_capabilities",
            mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"),
        )
        setSessionField(host.session, "_state", ConnectionState.DISCONNECTED)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BomLayerManagerTab(host = host)
                }
            }
            composeRule.waitForIdle()

            assertEquals("Opening offline must not trigger COF fetch", 0, fetchCount.get())
            composeRule.onNodeWithText(app.getString(FeatureInventoryR.string.bom_layer_error_refresh_cof)).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("bom_refresh_button").assertIsNotEnabled()

            // Reconnecting should automatically fetch the unloaded COF and enable manual refresh.
            configureConnectedCircuit(host.session)
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                fetchCount.get() >= 1 && cofId in host.session.inventory.value.loaded
            }
            composeRule.waitForIdle()

            assertEquals(1, fetchCount.get())
            composeRule.onNodeWithText(app.getString(FeatureInventoryR.string.bom_layer_error_refresh_cof)).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("bom_refresh_button").assertIsEnabled()
        } finally {
            val _ = swapSessionHttp(host.session, prevHttp)
            resetSession(host.session)
        }
    }

    @Test
    fun bomRefreshButtonDisablesWhileInFlightAndPreventsConcurrentFetches() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val fetchCount = AtomicInteger(0)
        val pendingResponse = CompletableDeferred<HttpResponse>()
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
                val _ = fetchCount.incrementAndGet()
                return pendingResponse.await()
            }
        }
        val prevHttp = swapSessionHttp(host.session, fakeHttp)
        configureConnectedCircuit(host.session)
        setSessionField(host.session, "_inventory", sampleInventory())
        setSessionField(
            host.session,
            "_capabilities",
            mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"),
        )
        setSessionField(host.session, "_state", ConnectionState.CONNECTED)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BomLayerManagerTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("bom_refresh_button").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { fetchCount.get() == 1 }
            composeRule.waitForIdle()

            // Button is disabled while the manual COF refresh is in flight.
            val _ = composeRule.onNodeWithTag("bom_refresh_button").assertIsNotEnabled()
            assertEquals(1, fetchCount.get())

            val _ = pendingResponse.complete(emptyFolderDescendentsResponse(cofId))
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("bom_refresh_button").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }
            composeRule.waitForIdle()

            assertEquals(1, fetchCount.get())
            val _ = composeRule.onNodeWithText(app.getString(FeatureInventoryR.string.bom_layer_status_synced_cof)).assertIsDisplayed()
        } finally {
            val _ = pendingResponse.complete(emptyFolderDescendentsResponse(cofId))
            val _ = swapSessionHttp(host.session, prevHttp)
            resetSession(host.session)
        }
    }

    @Test
    fun bomDetachUsesCanonicalEnglishPointNameForRlvaUnderNonEnglishLocale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val germanConfig = Configuration(app.resources.configuration).apply {
            setLocale(Locale.GERMAN)
        }
        val germanContext = app.createConfigurationContext(germanConfig)
        val localizedChestLabel = attachmentPointLabel(germanContext, 1)
        assertNotEquals("Expected non-English chest label for German locale", "Chest", localizedChestLabel)

        val selfLocalId = 10L
        val chestItemId = UUID.fromString("10000000-0000-4000-8000-000000000210")
        val chestLinkId = UUID.fromString("10000000-0000-4000-8000-000000000211")
        val collarId = UUID.fromString("10000000-0000-4000-8000-000000000212")

        val inv = sampleInventory().copy(
            items = mapOf(
                cofId to listOf(
                    InventoryItem(chestLinkId, cofId, "Locked Chest Armor", 24, 6, "", chestItemId),
                ),
            ),
        )
        val socket = DatagramSocket(0)
        socket.soTimeout = 250
        try {
            configureConnectedCircuit(host.session, remotePort = socket.localPort, startCircuit = true)
            setSessionField(host.session, "_inventory", inv)
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            host.session.scene.clear()
            host.session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
            host.session.scene.putForTest(
                SimObject(
                    localId = 701L,
                    fullId = UUID.randomUUID(),
                    parentId = selfLocalId,
                    attachmentPoint = 1, // Chest
                    attachItemId = chestItemId,
                    pcode = PCode.PRIM,
                ),
            )
            host.session.rlva.enabled = true
            val _ = host.session.rlva.processCommand(collarId, "Collar", "@remattach:chest=n")

            composeRule.setContent {
                CompositionLocalProvider(
                    LocalContext provides germanContext,
                    LocalConfiguration provides germanConfig,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        BomLayerManagerTab(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodes(hasScrollToNodeAction())[0]
                .performScrollToNode(hasTestTag("bom_detach_$chestItemId"))
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText(localizedChestLabel, substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("bom_detach_$chestItemId").performClick()
            composeRule.waitForIdle()

            // Scroll back to header to verify RLVa blocked using canonical "chest" without leaking localized label.
            val _ = composeRule.onAllNodes(hasScrollToNodeAction())[0].performScrollToIndex(0)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("Detaching from chest is restricted by RLVa").assertIsDisplayed()
            composeRule.onNodeWithText(
                "Detaching from ${localizedChestLabel.lowercase(Locale.ROOT)} is restricted by RLVa",
            ).assertDoesNotExist()

            // No detach UDP packet should have been sent.
            val buf = ByteArray(1500)
            var receivedDetach = false
            try {
                val dp = DatagramPacket(buf, buf.size)
                socket.receive(dp)
                val msgId = PacketCodec.decode(buf, dp.length).messageId
                receivedDetach = msgId == Msg.DetachAttachmentIntoInv || msgId == Msg.ObjectDetach
            } catch (_: SocketTimeoutException) {
                receivedDetach = false
            }
            assertFalse("RLVa-blocked detach must not send detach UDP packets", receivedDetach)
        } finally {
            socket.close()
            resetSession(host.session)
        }
    }

    @Test
    fun bomDetachRoutesTemporaryAttachmentToObjectDetachFirst() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfLocalId = 10L
        val tempAttachItemId = UUID.fromString("10000000-0000-4000-8000-000000000220")
        val tempLinkId = UUID.fromString("10000000-0000-4000-8000-000000000221")
        val tempLocalId = 702L

        val inv = sampleInventory().copy(
            items = mapOf(
                cofId to listOf(
                    InventoryItem(tempLinkId, cofId, "Temp Demo Sword", 24, 6, "", tempAttachItemId),
                ),
            ),
        )
        val socket = DatagramSocket(0)
        socket.soTimeout = 1_500
        try {
            configureConnectedCircuit(host.session, remotePort = socket.localPort, startCircuit = true)
            setSessionField(host.session, "_inventory", inv)
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            host.session.scene.clear()
            host.session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
            host.session.scene.putForTest(
                SimObject(
                    localId = tempLocalId,
                    fullId = UUID.randomUUID(),
                    parentId = selfLocalId,
                    attachmentPoint = 6, // Right Hand
                    attachItemId = tempAttachItemId,
                    pcode = PCode.PRIM,
                    updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BomLayerManagerTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodes(hasScrollToNodeAction())[0]
                .performScrollToNode(hasTestTag("bom_detach_$tempAttachItemId"))
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("bom_detach_$tempAttachItemId").performClick()
            composeRule.waitForIdle()

            val buf = ByteArray(1500)
            val dp = DatagramPacket(buf, buf.size)
            socket.receive(dp)
            val decoded = PacketCodec.decode(buf, dp.length)
            assertEquals(
                "Temporary attachment detach must route via ObjectDetach instead of DetachAttachmentIntoInv",
                Msg.ObjectDetach,
                decoded.messageId,
            )
        } finally {
            socket.close()
            resetSession(host.session)
        }
    }
}
