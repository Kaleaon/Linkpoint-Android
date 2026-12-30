package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.OfflineOutboxItemStatus
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.OfflineOutboxSyncCoordinator
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.notifications.ChatDirectReplyDispatcher
import app.linkpoint.viewer.notifications.DirectReplyOutcome
import app.linkpoint.viewer.notifications.DirectReplyRequest
import app.linkpoint.viewer.notifications.DirectReplyTarget
import app.linkpoint.viewer.wear.handleWearImReply
import app.linkpoint.viewer.wear.handleWearRespondToOffer
import app.linkpoint.viewer.wear.handleWearTeleportHome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
class McpAndImRlvaGateRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val createdHosts = ArrayList<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun newHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("mcp_rlva_test_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val host = ViewerHost(app, Prefs(sp))
        val _ = createdHosts.add(host)
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun markSessionConnected(host: ViewerHost) {
        val session = host.session
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val login = LoginResult(
            agentId = agentId.toString(),
            sessionId = sessionId.toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 1,
            simIp = "127.0.0.1",
            simPort = 9000,
            seedCapability = "",
            firstName = "Test",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = UUID.randomUUID().toString(),
            mfaHash = null,
            raw = emptyMap(),
        )
        setField(session, "login", login)
        setField(session, "agentIdBacking", agentId)
        setField(session, "sessionIdBacking", sessionId)
        setField(session, "circuit", Circuit(host.scope, InetSocketAddress("127.0.0.1", 9000), endpointPolicy = EndpointPolicy.ALLOW_LOCAL))
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
    }

    private fun setField(target: Any, name: String, value: Any?) {
        val field = target::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(target, value)
    }

    private fun newAesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun mcpConfigureViewerSettingsRejectsDisablingRlvaAndKeepsLocksIntact() = runTest {
        val host = newHost("disable_rlva")
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@tploc=n,sendim=n")
        val bridge = McpSessionBridgeImpl(host)

        val result = bridge.executeTool(
            "configure_viewer_settings",
            buildJsonObject {
                put("rlvaEnabled", false)
                put("showRenderStats", true)
            },
        )

        assertTrue("Expected isError=true when disabling RLVa via MCP", result.isError)
        assertTrue("rlvaEnabled must stay true", host.rlvaEnabled.value)
        assertTrue("session.rlva.enabled must stay true", host.session.rlva.enabled)
        assertFalse("Active @tploc=n lock must remain intact", host.session.rlva.canTeleportLocation())
        assertFalse("Active @sendim=n lock must remain intact", host.session.rlva.canSendIm(UUID.randomUUID()))
    }

    @Test
    fun mcpSetWeatherEnforcesSetEnvRestriction() = runTest {
        val host = newHost("set_weather")
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@setenv=n")
        val before = host.auroraWeather.weatherSettings.value
        val bridge = McpSessionBridgeImpl(host)

        val result = bridge.executeTool(
            "set_weather",
            buildJsonObject {
                put("preset", WeatherPreset.THUNDERSTORM.name)
                put("intensity", 0.9)
            },
        )

        assertTrue("Expected isError=true for set_weather under @setenv=n", result.isError)
        assertEquals("Weather settings must remain unchanged under @setenv=n", before, host.auroraWeather.weatherSettings.value)
    }

    @Test
    fun mcpTeleportRenameAndTransformReturnErrorWhenCoreBlocks() = runTest {
        val host = newHost("mcp_core_blocks")
        markSessionConnected(host)
        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collar, "Collar", "@tploc=n,edit=n")
        val bridge = McpSessionBridgeImpl(host)

        val slurlBlocked = bridge.executeTool(
            "teleport_to_slurl",
            buildJsonObject { put("destination", "secondlife://Ahern/128/128/30") },
        )
        assertTrue("Expected isError=true for SLURL teleport under @tploc=n", slurlBlocked.isError)

        val renameBlocked = bridge.executeTool(
            "rename_object",
            buildJsonObject {
                put("localId", 101L)
                put("name", "Blocked Rename")
            },
        )
        assertTrue("Expected isError=true for rename_object under @edit=n", renameBlocked.isError)

        val transformBlocked = bridge.executeTool(
            "edit_object",
            buildJsonObject {
                put("action", "transform")
                put("localId", 101L)
                put("x", 10.0)
                put("y", 20.0)
                put("z", 30.0)
            },
        )
        assertTrue("Expected isError=true for edit_object transform under @edit=n", transformBlocked.isError)

        // Clear @tploc=n and test seated @unsit=n block on teleport_to_slurl.
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear,unsit=n")
        val seatedField = ViewerSession::class.java.getDeclaredField("_isSeated")
        seatedField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (seatedField.get(host.session) as MutableStateFlow<Boolean>).value = true

        val seatedTpBlocked = bridge.executeTool(
            "teleport_to_slurl",
            buildJsonObject { put("destination", "secondlife://Ahern/128/128/30") },
        )
        assertTrue("Expected isError=true for SLURL teleport when seated under @unsit=n", seatedTpBlocked.isError)
    }

    @Test
    fun liveOutboxGatewayRetainsQueuedImWithImBlockedByRlvaUnderSendImLock() = runTest {
        val host = newHost("live_outbox_rlva")
        markSessionConnected(host)
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@sendim=n")

        val scope = host.activeAccountKey()
        val store = OfflineOutboxStore(File(tempFolder.root, "live_outbox"), keyProvider = { newAesKey() })
        val peerId = UUID.randomUUID()
        val queued = (store.enqueueImReply(scope, peerId, "Bob Resident", "Queued while offline") as OfflineOutboxResult.Ok).value

        val coordinator = OfflineOutboxSyncCoordinator(store, host.createLiveOutboxSyncGateway())
        val report = coordinator.syncApproved(scope, setOf(queued.id))

        assertEquals(0, report.succeededCount)
        assertEquals(1, report.failedCount)
        assertEquals(listOf(OfflineOutboxSyncFailureCode.IM_BLOCKED_BY_RLVA), report.failureCodes)

        val remaining = store.loadItems(scope).single()
        assertEquals(queued.id, remaining.id)
        assertEquals(OfflineOutboxItemStatus.FAILED, remaining.status)
        assertEquals(OfflineOutboxSyncFailureCode.IM_BLOCKED_BY_RLVA, remaining.lastErrorCode)
    }

    @Test
    fun directReplyWearAndMcpImRespectLindenStaffExemptionViaCanSendImTo() = runTest {
        val host = newHost("staff_exemption")
        markSessionConnected(host)
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@sendim=n")

        val lindenId = UUID.randomUUID()
        val residentId = UUID.randomUUID()

        // 1. Wear OS handleWearImReply
        val wearSent = ArrayList<UUID>()
        assertTrue(
            "Wear OS reply to Linden Lab staff must succeed under @sendim=n",
            handleWearImReply(host, lindenId.toString(), "Support reply", "Governor Linden") { id, _, _ ->
                val _ = wearSent.add(id)
            },
        )
        assertFalse(
            "Wear OS reply to non-staff resident must be blocked under @sendim=n",
            handleWearImReply(host, residentId.toString(), "Blocked reply", "Bob Resident") { id, _, _ ->
                val _ = wearSent.add(id)
            },
        )
        assertEquals(listOf(lindenId), wearSent)

        // 2. Direct Reply dispatcher wired through host.canSendImTo
        val directSent = ArrayList<UUID>()
        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { true },
            resolvePeerIdForSession = { null },
            sendPrivateIm = { peerId, _, _ ->
                val _ = directSent.add(peerId)
            },
            sendGroupChat = { _, _ -> },
            onReplySent = {},
            onReplyDisconnected = {},
            canSendIm = { targetId -> host.canSendImTo(targetId) },
            canSendImWithName = { targetId, targetName -> host.canSendImTo(targetId, targetName) },
        )
        val lindenOutcome = dispatcher.dispatch(
            DirectReplyRequest(
                notificationId = 1,
                channelId = "im_channel",
                groupKey = "im_group",
                target = DirectReplyTarget.PrivateIm(peerId = lindenId, sessionId = null, peerName = "Governor Linden"),
                replyText = "Need help",
            ),
        )
        val residentOutcome = dispatcher.dispatch(
            DirectReplyRequest(
                notificationId = 2,
                channelId = "im_channel",
                groupKey = "im_group",
                target = DirectReplyTarget.PrivateIm(peerId = residentId, sessionId = null, peerName = "Bob Resident"),
                replyText = "Blocked",
            ),
        )
        assertTrue("Expected Direct Reply to Linden staff to succeed, got $lindenOutcome", lindenOutcome is DirectReplyOutcome.Sent)
        assertTrue("Expected Direct Reply to non-staff to be blocked, got $residentOutcome", residentOutcome is DirectReplyOutcome.Blocked)
        assertEquals(listOf(lindenId), directSent)

        // 3. MCP send_social_message (im)
        val bridge = McpSessionBridgeImpl(host)
        val mcpLinden = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("targetUuid", lindenId.toString())
                put("recipientName", "Governor Linden")
                put("message", "Hello support")
            },
        )
        val mcpResident = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("targetUuid", residentId.toString())
                put("recipientName", "Bob Resident")
                put("message", "Blocked")
            },
        )
        assertFalse("Expected MCP IM to Linden staff to succeed, got ${mcpLinden.text}", mcpLinden.isError)
        assertTrue("Expected MCP IM to non-staff to be blocked", mcpResident.isError)
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun mcpInventorySummaryEnforcesShowInvRestriction() = runTest {
        val host = newHost("mcp_inventory_summary_showinv")
        val rootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val secretItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesId,
            name = "TopSecretTexture",
            assetType = 0,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (invField.get(host.session) as MutableStateFlow<InventoryState>).value = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "SecretTextures", 0, 1),
            ),
            items = mapOf(texturesId to listOf(secretItem)),
            loaded = setOf(rootId, texturesId),
        )

        host.setRlvaEnabled(true)
        val collarId = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@showinv=n")
        val bridge = McpSessionBridgeImpl(host)

        val blocked = bridge.executeTool(
            "get_inventory_summary",
            buildJsonObject { put("query", "TopSecret") },
        )
        assertTrue("Expected isError=true for get_inventory_summary under @showinv=n", blocked.isError)
        assertFalse("Blocked response must not leak folder names", blocked.text.contains("SecretTextures"))
        assertFalse("Blocked response must not leak item names", blocked.text.contains("TopSecretTexture"))

        // Clearing @showinv=n restores normal inventory summaries.
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@showinv=y")
        val allowed = bridge.executeTool(
            "get_inventory_summary",
            buildJsonObject { put("query", "TopSecret") },
        )
        assertFalse("Expected get_inventory_summary to succeed after @showinv=y, got ${allowed.text}", allowed.isError)
        assertTrue("Expected topFolders in unlocked summary", allowed.text.contains("SecretTextures"))
        assertTrue("Expected matching item in unlocked summary", allowed.text.contains("TopSecretTexture"))
    }

    @Test
    fun mcpSearchSceneObjectsRedactsHoverTextFallbackUnderRlva() = runTest {
        val host = newHost("mcp_search_scene_hovertext")
        val blockedObjId = UUID.randomUUID()
        val allowedObjId = UUID.randomUUID()

        host.session.scene.putForTest(
            SimObject(
                localId = 701L,
                fullId = blockedObjId,
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 30f),
                text = "Classified Vault Code",
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = 702L,
                fullId = allowedObjId,
                pcode = PCode.PRIM,
                position = Vec3(130f, 128f, 30f),
                text = "Open Courtyard Bench",
            ),
        )

        host.setRlvaEnabled(true)
        val lockObj = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(lockObj, "Lock", "@showhovertext:$blockedObjId=n")
        val bridge = McpSessionBridgeImpl(host)

        // Per-object lock blocks fallback naming and search matching for blockedObjId only.
        val perObjectAll = bridge.executeTool("search_scene_objects", buildJsonObject {})
        assertFalse(perObjectAll.isError)
        assertFalse("Blocked object hovertext must not leak", perObjectAll.text.contains("Classified Vault Code"))
        assertTrue("Blocked object should fall back to Object #701", perObjectAll.text.contains("Object #701"))
        assertTrue("Unblocked object hovertext remains visible", perObjectAll.text.contains("Open Courtyard Bench"))

        val perObjectQuery = bridge.executeTool(
            "search_scene_objects",
            buildJsonObject { put("query", "Classified") },
        )
        assertFalse(perObjectQuery.isError)
        assertTrue("Query for redacted hovertext must return 0 matches", perObjectQuery.text.contains("\"count\":0"))

        // Global @showhovertextworld=n hides both objects' hovertext fallbacks.
        val _ = host.session.rlva.processCommand(lockObj, "Lock", "@showhovertextworld=n")
        val worldBlocked = bridge.executeTool("search_scene_objects", buildJsonObject {})
        assertFalse(worldBlocked.isError)
        assertFalse(worldBlocked.text.contains("Classified Vault Code"))
        assertFalse(worldBlocked.text.contains("Open Courtyard Bench"))
        assertTrue(worldBlocked.text.contains("Object #701"))
        assertTrue(worldBlocked.text.contains("Object #702"))

        // Clearing RLVa restores hovertext fallback naming.
        val _ = host.session.rlva.processCommand(lockObj, "Lock", "@clear")
        val restored = bridge.executeTool(
            "search_scene_objects",
            buildJsonObject { put("query", "Classified") },
        )
        assertFalse(restored.isError)
        assertTrue(restored.text.contains("Classified Vault Code"))
    }

    @Test
    fun mcpEditObjectDeleteTakeAndReturnEnforceRlvaEditRestriction() = runTest {
        val host = newHost("mcp_edit_object_actions")
        markSessionConnected(host)
        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collar, "Collar", "@edit=n")
        val bridge = McpSessionBridgeImpl(host)

        for (action in listOf("delete", "take", "return")) {
            val blocked = bridge.executeTool(
                "edit_object",
                buildJsonObject {
                    put("action", action)
                    put("localId", 101L)
                },
            )
            assertTrue("Expected isError=true for edit_object($action) under @edit=n, got ${blocked.text}", blocked.isError)
        }

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        for (action in listOf("delete", "take", "return")) {
            val allowed = bridge.executeTool(
                "edit_object",
                buildJsonObject {
                    put("action", action)
                    put("localId", 101L)
                },
            )
            assertFalse("Expected edit_object($action) to succeed after @clear, got ${allowed.text}", allowed.isError)
        }
    }

    @Test
    fun mcpSendLocalChatEnforcesSecondaryRlvaChatRestrictions() = runTest {
        val host = newHost("mcp_send_local_chat_rlva")
        markSessionConnected(host)
        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val bridge = McpSessionBridgeImpl(host)

        val _ = host.session.rlva.processCommand(collar, "Collar", "@sendchannel=n")
        assertTrue(
            bridge.executeTool(
                "send_local_chat",
                buildJsonObject {
                    put("message", "ping")
                    put("channel", 99)
                },
            ).isError,
        )

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear,chatshout=n,chatnormal=n,chatwhisper=n")
        assertTrue(
            bridge.executeTool(
                "send_local_chat",
                buildJsonObject {
                    put("message", "loud")
                    put("range", "shout")
                },
            ).isError,
        )

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear,chatnormal=n,chatwhisper=n")
        assertTrue(
            bridge.executeTool(
                "send_local_chat",
                buildJsonObject {
                    put("message", "normal")
                    put("range", "say")
                },
            ).isError,
        )

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear,chatwhisper=n")
        assertTrue(
            bridge.executeTool(
                "send_local_chat",
                buildJsonObject {
                    put("message", "quiet")
                    put("range", "whisper")
                },
            ).isError,
        )

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear,emote=n")
        assertTrue(
            bridge.executeTool(
                "send_local_chat",
                buildJsonObject {
                    put("message", "/me waves")
                },
            ).isError,
        )

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        assertFalse(
            bridge.executeTool(
                "send_local_chat",
                buildJsonObject {
                    put("message", "hello world")
                },
            ).isError,
        )
    }

    @Test
    fun mcpGroupChatEnforcesStartImAndRecvImRestrictions() = runTest {
        val host = newHost("mcp_group_chat_rlva")
        markSessionConnected(host)
        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val bridge = McpSessionBridgeImpl(host)

        val _ = host.session.rlva.processCommand(collar, "Collar", "@startim=n")
        assertTrue(
            bridge.executeTool(
                "send_social_message",
                buildJsonObject {
                    put("mode", "group_chat")
                    put("targetUuid", groupId.toString())
                    put("message", "Blocked startim")
                },
            ).isError,
        )

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear,recvim=n")
        assertTrue(
            bridge.executeTool(
                "send_social_message",
                buildJsonObject {
                    put("mode", "group_chat")
                    put("targetUuid", groupId.toString())
                    put("message", "Blocked recvim")
                },
            ).isError,
        )

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        assertFalse(
            bridge.executeTool(
                "send_social_message",
                buildJsonObject {
                    put("mode", "group_chat")
                    put("targetUuid", groupId.toString())
                    put("message", "Allowed group message")
                },
            ).isError,
        )
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun mcpTeleportHistoryActionEnforcesSeatedUnsitAndDistinguishesEmptyHistory() = runTest {
        val host = newHost("mcp_tp_history_rlva")
        markSessionConnected(host)
        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val bridge = McpSessionBridgeImpl(host)

        // Empty history reports empty-history error.
        val emptyBack = bridge.executeTool("teleport_history_action", buildJsonObject { put("action", "back") })
        assertTrue(emptyBack.isError)
        assertTrue("Expected empty history message, got ${emptyBack.text}", emptyBack.text.contains("No earlier teleport history"))

        val entry = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = ((1000L * 256L) shl 32) or (1000L * 256L),
            x = 128f,
            y = 128f,
            z = 30f,
            timestampMs = 1_000L,
        )
        val historyField = ViewerSession::class.java.getDeclaredField("_teleportHistory")
        historyField.isAccessible = true
        (historyField.get(host.session) as MutableStateFlow<TeleportHistoryState>).value = TeleportHistoryState(
            backStack = listOf(entry),
            forwardStack = listOf(entry),
            recentLocations = listOf(entry),
        )
        host.recentTeleportLocations.value = listOf(entry)

        val _ = host.session.rlva.processCommand(collar, "Collar", "@unsit=n")
        val seatedField = ViewerSession::class.java.getDeclaredField("_isSeated")
        seatedField.isAccessible = true
        (seatedField.get(host.session) as MutableStateFlow<Boolean>).value = true

        for (action in listOf("home", "back", "forward", "teleport_recent")) {
            val blocked = bridge.executeTool("teleport_history_action", buildJsonObject { put("action", action) })
            assertTrue("Expected isError=true for $action while seated under @unsit=n", blocked.isError)
            assertTrue(
                "Expected RLVa error text for $action, got: ${blocked.text}",
                blocked.text.contains("RLVa", ignoreCase = true),
            )
        }

        // Clearing restrictions allows all four actions.
        (seatedField.get(host.session) as MutableStateFlow<Boolean>).value = false
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        for (action in listOf("home", "back", "forward", "teleport_recent")) {
            val allowed = bridge.executeTool("teleport_history_action", buildJsonObject { put("action", action) })
            assertFalse("Expected $action to succeed after @clear, got: ${allowed.text}", allowed.isError)
        }
    }

    @Test
    fun mcpSetCameraPresetEnforcesForcedMouselookRestriction() = runTest {
        val host = newHost("mcp_camera_preset_mouselook")
        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collar, "Collar", "@camdistmax:0=n")
        val bridge = McpSessionBridgeImpl(host)

        val blocked = bridge.executeTool(
            "set_camera_preset",
            buildJsonObject { put("preset", "behind") },
        )
        assertTrue("Expected isError=true for set_camera_preset under @camdistmax:0=n", blocked.isError)
        assertNull("Forced mouselook must not queue pendingCameraPreset", host.pendingCameraPreset.value)

        // Also verify direct host.requestCameraPreset respects forced mouselook.
        host.requestCameraPreset("overhead")
        assertNull("Direct requestCameraPreset must not queue while mouselook is forced", host.pendingCameraPreset.value)

        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        val allowed = bridge.executeTool(
            "set_camera_preset",
            buildJsonObject { put("preset", "behind") },
        )
        assertFalse("Expected set_camera_preset to succeed after @clear, got ${allowed.text}", allowed.isError)
        assertNotNull(host.pendingCameraPreset.value)
        assertEquals("behind", host.pendingCameraPreset.value?.second)
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun wearImReplyRespondToOfferAndTeleportHomeReturnFalseWhenRlvaBlocks() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = newHost("wear_rlva_action_results")
        markSessionConnected(host)
        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()

        // 1. handleWearImReply under @startim=n (no active IM thread) returns false; allowed after @clear.
        val peerId = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collar, "Collar", "@startim=n")
        assertFalse(
            "Wear IM reply starting a new thread under @startim=n must return false",
            handleWearImReply(host, peerId.toString(), "Hello from watch", "Bob Resident"),
        )
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        assertTrue(
            "Wear IM reply must return true when RLVa permits it",
            handleWearImReply(host, peerId.toString(), "Hello from watch", "Bob Resident"),
        )

        // 2. handleWearRespondToOffer under @tplure=n returns false; allowed after @clear.
        val lure = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Bob Resident",
            text = "TP here",
            fromAgentId = UUID.randomUUID(),
        )
        val offersField = ViewerSession::class.java.getDeclaredField("_offers")
        offersField.isAccessible = true
        (offersField.get(host.session) as MutableStateFlow<List<PendingOffer>>).value = listOf(lure)

        val _ = host.session.rlva.processCommand(collar, "Collar", "@tplure=n")
        assertFalse(
            "Wear offer accept for restricted lure must return false",
            handleWearRespondToOffer(app, host, lure.id.toString(), accept = true),
        )
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        assertTrue(
            "Wear offer accept must return true when RLVa permits it",
            handleWearRespondToOffer(app, host, lure.id.toString(), accept = true),
        )

        // 3. handleWearTeleportHome while seated under @unsit=n returns false; allowed when unseated/cleared.
        val _ = host.session.rlva.processCommand(collar, "Collar", "@unsit=n")
        val seatedField = ViewerSession::class.java.getDeclaredField("_isSeated")
        seatedField.isAccessible = true
        (seatedField.get(host.session) as MutableStateFlow<Boolean>).value = true
        assertFalse(
            "Wear teleport home while seated under @unsit=n must return false",
            handleWearTeleportHome(host),
        )

        (seatedField.get(host.session) as MutableStateFlow<Boolean>).value = false
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        assertTrue(
            "Wear teleport home must return true when RLVa permits it",
            handleWearTeleportHome(host),
        )
    }
}
