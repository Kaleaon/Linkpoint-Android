package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBackdropMode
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun mcpSetCinematicLookEnforcesSetEnvRestriction() = runTest {
        val host = newHost("set_cinematic_look")
        host.setRlvaEnabled(true)
        val collarId = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setenv=n")
        val before = host.cinematicLook.value
        val bridge = McpSessionBridgeImpl(host)

        val blocked = bridge.executeTool(
            "set_cinematic_look",
            buildJsonObject {
                put("filter", PhotoLookFilter.NOIR.name)
                put("backdrop", StudioBackdropMode.STUDIO_BLACK.name)
                put("dofEnabled", true)
            },
        )

        assertTrue("Expected isError=true for set_cinematic_look under @setenv=n", blocked.isError)
        assertTrue(
            "Expected @setenv explanation in error text, got: ${blocked.text}",
            blocked.text.contains("@setenv"),
        )
        assertEquals("Cinematic look must remain unchanged under @setenv=n", before, host.cinematicLook.value)

        // Lifting @setenv=n re-enables set_cinematic_look.
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setenv=y")
        val allowed = bridge.executeTool(
            "set_cinematic_look",
            buildJsonObject {
                put("filter", PhotoLookFilter.NOIR.name)
                put("backdrop", StudioBackdropMode.STUDIO_BLACK.name)
            },
        )
        assertFalse("Expected set_cinematic_look to succeed after @setenv=y, got ${allowed.text}", allowed.isError)
        assertEquals(PhotoLookFilter.NOIR, host.cinematicLook.value.lookFilter)
        assertEquals(StudioBackdropMode.STUDIO_BLACK, host.cinematicLook.value.studioBackdrop)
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

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionStateFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        (field.get(owner) as MutableStateFlow<T>).value = value
    }

    @Test
    fun mcpReadToolsAndResourcesRedactLocationAndNamesUnderRlvaAndRestoreOnLift() = runTest {
        val host = newHost("mcp_privacy_redaction_all")
        markSessionConnected(host)

        val secretRegion = "Secret Sanctuary"
        val secretHandle = (1000L shl 32) or 2000L
        val secretParcel = "Hidden Cove Parcel"
        val secretParcelDesc = "Meet behind the waterfall at 142, 88, 34"
        val agentPos = Vec3(142f, 88f, 34f)
        val aliceId = UUID(0L, 9001L)
        val bobId = UUID(0L, 9002L)

        setSessionStateFlow(
            host.session,
            "_region",
            RegionInfo(
                name = secretRegion,
                access = 21,
                handle = secretHandle,
                waterHeight = 20f,
            ),
        )
        setSessionStateFlow(
            host.session,
            "_parcel",
            ParcelInfo(
                localId = 17,
                name = secretParcel,
                description = secretParcelDesc,
                areaSqm = 1024,
                ownerId = UUID(0L, 9099L),
                maxPrims = 351,
                totalPrims = 12,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        setSessionStateFlow(host.session, "_agentPosition", agentPos)
        setSessionStateFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = aliceId,
                    name = "Alice Secret",
                    x = 146,
                    y = 90,
                    z = 36,
                    distance = 4.9,
                ),
                NearbyAvatar(
                    id = bobId,
                    name = "Bob Secret",
                    x = 160,
                    y = 110,
                    z = 40,
                    distance = 29.1,
                ),
            ),
        )
        host.recentTeleportLocations.value = listOf(
            TeleportHistoryEntry(
                regionName = secretRegion,
                regionHandle = secretHandle,
                x = 142f,
                y = 88f,
                z = 34f,
                timestampMs = 1_700_000_000_000L,
            ),
            TeleportHistoryEntry(
                regionName = "Vault Island",
                regionHandle = (1001L shl 32) or 2001L,
                x = 64f,
                y = 77f,
                z = 52f,
                timestampMs = 1_700_000_050_000L,
            ),
        )
        // Farther object has smaller localId (101) than closer object (202) to verify distance sorting is disabled under @showloc=n.
        host.session.scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID(0L, 301L),
                pcode = PCode.PRIM,
                position = Vec3(240f, 240f, 80f),
                text = "Far Beacon",
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = 202L,
                fullId = UUID(0L, 302L),
                pcode = PCode.PRIM,
                position = Vec3(143f, 89f, 34f),
                text = "Near Bench",
            ),
        )

        host.setRlvaEnabled(true)
        val collarId = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@showloc=n,shownames=n")
        setSessionStateFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        val bridge = McpSessionBridgeImpl(host)

        // 1. get_app_state
        val appState = bridge.executeTool("get_app_state", buildJsonObject {})
        assertFalse(appState.isError)
        val appStateJson = Json.parseToJsonElement(appState.text).jsonObject
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, appStateJson["regionName"]?.jsonPrimitive?.content)
        assertFalse(appState.text.contains(secretRegion))

        // 2. get_diagnostics_bundle inherits redacted appState
        val bundle = bridge.executeTool(
            "get_diagnostics_bundle",
            buildJsonObject {
                put("includeUiCapture", false)
                put("includeViewport", false)
                put("includeTree", false)
            },
        )
        assertFalse(bundle.isError)
        val bundleJson = Json.parseToJsonElement(bundle.text).jsonObject
        assertEquals(
            RlvaPrivacyRedactor.REDACTED_LOCATION,
            bundleJson["appState"]?.jsonObject?.get("regionName")?.jsonPrimitive?.content,
        )
        assertFalse(bundle.text.contains(secretRegion))

        // 3. get_avatar_status
        val avatarStatus = bridge.executeTool("get_avatar_status", buildJsonObject {})
        assertFalse(avatarStatus.isError)
        val statusJson = Json.parseToJsonElement(avatarStatus.text).jsonObject
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, statusJson["regionName"]?.jsonPrimitive?.content)
        assertFalse("position must be omitted under @showloc=n", statusJson.containsKey("position"))
        assertFalse(avatarStatus.text.contains(secretRegion))

        // 4. linkpoint://region/current
        val regionRes = bridge.readResource("linkpoint://region/current")
        assertFalse(regionRes.isError)
        val regionJson = Json.parseToJsonElement(regionRes.text).jsonObject
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, regionJson["regionName"]?.jsonPrimitive?.content)
        assertEquals(0L, regionJson["handle"]?.jsonPrimitive?.long)
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, regionJson["parcelName"]?.jsonPrimitive?.content)
        assertEquals("", regionJson["parcelDescription"]?.jsonPrimitive?.content)
        assertFalse(regionRes.text.contains(secretRegion))
        assertFalse(regionRes.text.contains(secretParcel))
        assertFalse(regionRes.text.contains(secretParcelDesc))

        // 5. get_nearby_avatars
        val nearbyRes = bridge.executeTool("get_nearby_avatars", buildJsonObject {})
        assertFalse(nearbyRes.isError)
        val nearbyJson = Json.parseToJsonElement(nearbyRes.text).jsonObject
        assertEquals(2, nearbyJson["count"]?.jsonPrimitive?.int)
        val nearbyAvatars = nearbyJson["avatars"]?.jsonArray ?: error("Expected avatars array")
        assertEquals(2, nearbyAvatars.size)
        for (elem in nearbyAvatars) {
            val avObj = elem.jsonObject
            assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, avObj["name"]?.jsonPrimitive?.content)
            assertFalse("Raw avatar UUID must be omitted under @shownames=n", avObj.containsKey("id"))
            assertFalse("distanceMeters must be omitted under @showloc=n", avObj.containsKey("distanceMeters"))
            assertFalse("x must be omitted under @showloc=n", avObj.containsKey("x"))
            assertFalse("y must be omitted under @showloc=n", avObj.containsKey("y"))
            assertFalse("z must be omitted under @showloc=n", avObj.containsKey("z"))
            assertFalse("altitudeDelta must be omitted under @showloc=n", avObj.containsKey("altitudeDelta"))
        }
        assertFalse(nearbyRes.text.contains("Alice Secret"))
        assertFalse(nearbyRes.text.contains("Bob Secret"))
        assertFalse(nearbyRes.text.contains(aliceId.toString()))
        assertFalse(nearbyRes.text.contains(bobId.toString()))

        // 6. search_scene_objects ignores maxDistanceMeters, distance sorting, and omits coordinates/distance
        val searchRes = bridge.executeTool(
            "search_scene_objects",
            buildJsonObject { put("maxDistanceMeters", 5.0) },
        )
        assertFalse(searchRes.isError)
        val searchJson = Json.parseToJsonElement(searchRes.text).jsonObject
        assertEquals(2, searchJson["count"]?.jsonPrimitive?.int)
        assertFalse(searchJson["distanceLimitApplied"]?.jsonPrimitive?.boolean ?: true)
        val objs = searchJson["objects"]?.jsonArray ?: error("Expected objects array")
        // Sorted deterministically by localId (101 before 202), not distance (202 is closer).
        assertEquals(101L, objs[0].jsonObject["localId"]?.jsonPrimitive?.long)
        assertEquals(202L, objs[1].jsonObject["localId"]?.jsonPrimitive?.long)
        for (elem in objs) {
            val objJson = elem.jsonObject
            assertFalse(objJson.containsKey("distanceMeters"))
            assertFalse(objJson.containsKey("x"))
            assertFalse(objJson.containsKey("y"))
            assertFalse(objJson.containsKey("z"))
        }

        // 7. linkpoint://app/render-stats
        val renderStatsRes = bridge.readResource("linkpoint://app/render-stats")
        assertFalse(renderStatsRes.isError)
        val renderStatsJson = Json.parseToJsonElement(renderStatsRes.text).jsonObject
        assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, renderStatsJson["regionName"]?.jsonPrimitive?.content)
        val eye = renderStatsJson["camera"]?.jsonObject?.get("eye")?.jsonObject
            ?: error("Expected camera.eye in render-stats")
        assertEquals(0.0, eye["x"]?.jsonPrimitive?.double ?: -1.0, 1e-4)
        assertEquals(0.0, eye["y"]?.jsonPrimitive?.double ?: -1.0, 1e-4)
        assertEquals(0.0, eye["z"]?.jsonPrimitive?.double ?: -1.0, 1e-4)
        assertFalse(renderStatsRes.text.contains(secretRegion))

        // 8. teleport_history_action("list") redacts region/coordinates and disables location query matching
        val tpListRes = bridge.executeTool(
            "teleport_history_action",
            buildJsonObject {
                put("action", "list")
                put("query", "Vault")
            },
        )
        assertFalse(tpListRes.isError)
        val tpListJson = Json.parseToJsonElement(tpListRes.text).jsonObject
        assertEquals(2, tpListJson["count"]?.jsonPrimitive?.int)
        val tpEntries = tpListJson["entries"]?.jsonArray ?: error("Expected entries array")
        for (elem in tpEntries) {
            val entryObj = elem.jsonObject
            assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, entryObj["regionName"]?.jsonPrimitive?.content)
            assertFalse(entryObj.containsKey("x"))
            assertFalse(entryObj.containsKey("y"))
            assertFalse(entryObj.containsKey("z"))
        }
        assertFalse(tpListRes.text.contains(secretRegion))
        assertFalse(tpListRes.text.contains("Vault Island"))

        // 9. buildRlvaJson accurately reports active restrictions
        val rlvaRes = bridge.readResource("linkpoint://rlva/restrictions")
        assertFalse(rlvaRes.isError)
        val rlvaJson = Json.parseToJsonElement(rlvaRes.text).jsonObject
        assertFalse(rlvaJson["canShowLocation"]?.jsonPrimitive?.boolean ?: true)
        assertFalse(rlvaJson["canShowNames"]?.jsonPrimitive?.boolean ?: true)

        // Raw session state remains untouched for protocol sync & rendering.
        assertEquals(secretRegion, host.session.region.value?.name)
        assertEquals(secretParcel, host.session.parcel.value?.name)
        assertEquals(agentPos, host.session.agentPosition.value)
        assertEquals(2, host.session.nearby.value.size)

        // 10. Lifting @showloc=y and @shownames=y immediately restores full unredacted responses.
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@showloc=y,shownames=y")
        setSessionStateFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())

        val restoredAppState = Json.parseToJsonElement(
            bridge.executeTool("get_app_state", buildJsonObject {}).text,
        ).jsonObject
        assertEquals(secretRegion, restoredAppState["regionName"]?.jsonPrimitive?.content)

        val restoredStatus = Json.parseToJsonElement(
            bridge.executeTool("get_avatar_status", buildJsonObject {}).text,
        ).jsonObject
        assertEquals(secretRegion, restoredStatus["regionName"]?.jsonPrimitive?.content)
        assertEquals(142.0, restoredStatus["position"]?.jsonObject?.get("x")?.jsonPrimitive?.double ?: -1.0, 1e-4)

        val restoredRegion = Json.parseToJsonElement(
            bridge.readResource("linkpoint://region/current").text,
        ).jsonObject
        assertEquals(secretRegion, restoredRegion["regionName"]?.jsonPrimitive?.content)
        assertEquals(secretHandle, restoredRegion["handle"]?.jsonPrimitive?.long)
        assertEquals(secretParcel, restoredRegion["parcelName"]?.jsonPrimitive?.content)
        assertEquals(secretParcelDesc, restoredRegion["parcelDescription"]?.jsonPrimitive?.content)

        val restoredNearby = Json.parseToJsonElement(
            bridge.executeTool("get_nearby_avatars", buildJsonObject {}).text,
        ).jsonObject
        val firstNearby = restoredNearby["avatars"]?.jsonArray?.first()?.jsonObject
            ?: error("Expected first nearby avatar")
        assertEquals(aliceId.toString(), firstNearby["id"]?.jsonPrimitive?.content)
        assertEquals("Alice Secret", firstNearby["name"]?.jsonPrimitive?.content)
        assertEquals(146.0, firstNearby["x"]?.jsonPrimitive?.double ?: -1.0, 1e-4)

        val restoredSearch = Json.parseToJsonElement(
            bridge.executeTool("search_scene_objects", buildJsonObject { put("maxDistanceMeters", 5.0) }).text,
        ).jsonObject
        assertEquals(1, restoredSearch["count"]?.jsonPrimitive?.int)
        assertTrue(restoredSearch["distanceLimitApplied"]?.jsonPrimitive?.boolean ?: false)
        val nearObj = restoredSearch["objects"]?.jsonArray?.single()?.jsonObject
            ?: error("Expected single nearby object")
        assertEquals(202L, nearObj["localId"]?.jsonPrimitive?.long)
        assertTrue(nearObj.containsKey("distanceMeters"))
        assertEquals(143.0, nearObj["x"]?.jsonPrimitive?.double ?: -1.0, 1e-4)

        val restoredRenderStats = Json.parseToJsonElement(
            bridge.readResource("linkpoint://app/render-stats").text,
        ).jsonObject
        assertEquals(secretRegion, restoredRenderStats["regionName"]?.jsonPrimitive?.content)

        val restoredTpList = Json.parseToJsonElement(
            bridge.executeTool(
                "teleport_history_action",
                buildJsonObject {
                    put("action", "list")
                    put("query", "Vault")
                },
            ).text,
        ).jsonObject
        assertEquals(1, restoredTpList["count"]?.jsonPrimitive?.int)
        val vaultEntry = restoredTpList["entries"]?.jsonArray?.single()?.jsonObject
            ?: error("Expected Vault Island entry")
        assertEquals("Vault Island", vaultEntry["regionName"]?.jsonPrimitive?.content)
        assertEquals(64, vaultEntry["x"]?.jsonPrimitive?.int)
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

        // 3. handleWearTeleportHome while seated under @unsit=n returns BlockedByRlva; Executed when unseated/cleared.
        val _ = host.session.rlva.processCommand(collar, "Collar", "@unsit=n")
        val seatedField = ViewerSession::class.java.getDeclaredField("_isSeated")
        seatedField.isAccessible = true
        (seatedField.get(host.session) as MutableStateFlow<Boolean>).value = true
        val blockedTeleportResult = handleWearTeleportHome(host)
        assertTrue(
            "Wear teleport home while seated under @unsit=n must return BlockedByRlva",
            blockedTeleportResult is SessionActionResult.BlockedByRlva,
        )

        (seatedField.get(host.session) as MutableStateFlow<Boolean>).value = false
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        assertEquals(
            "Wear teleport home must return Executed when RLVa permits it",
            SessionActionResult.Executed,
            handleWearTeleportHome(host),
        )
    }

    @Test
    fun mcpRecentChatToolAndResourceRedactNamesAndLocationsUnderRlvaAndRestoreOnLift() = runTest {
        val host = newHost("mcp_recent_chat_rlva")
        markSessionConnected(host)

        val secretRegion = "Secret Sanctuary"
        val aliceId = UUID(0L, 4101L)
        setSessionStateFlow(
            host.session,
            "_region",
            RegionInfo(name = secretRegion, access = 21, handle = 1_000L, waterHeight = 20f),
        )
        val rawEntries = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = aliceId,
                fromName = "Alice Secret",
                text = "Come to secondlife://Secret%20Sanctuary/128/128/30 in Secret Sanctuary",
                timestampMs = 10_000L,
            ),
            ChatEntry(
                id = 2L,
                kind = ChatKind.SYSTEM,
                fromId = null,
                fromName = "System",
                text = "Teleporting to Secret Sanctuary (128, 128, 30)",
                timestampMs = 10_001L,
            ),
        )
        setSessionStateFlow(host.session, "_chat", rawEntries)

        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collar, "Collar", "@shownames=n,showloc=n")
        val bridge = McpSessionBridgeImpl(host)

        for (res in listOf(
            bridge.executeTool("get_recent_chat", buildJsonObject { put("limit", 10) }),
            bridge.readResource("linkpoint://chat/recent"),
        )) {
            assertFalse(res.isError)
            val json = Json.parseToJsonElement(res.text).jsonObject
            assertEquals(2, json["count"]?.jsonPrimitive?.int)
            val messages = json["messages"]?.jsonArray ?: error("Expected messages array")
            assertEquals(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, messages[0].jsonObject["from"]?.jsonPrimitive?.content)
            assertFalse(res.text.contains("Alice Secret"))
            assertFalse(res.text.contains(secretRegion))
            assertFalse(res.text.contains("secondlife://"))
            assertTrue(messages[0].jsonObject["text"]?.jsonPrimitive?.content.orEmpty().contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
            assertEquals(RlvaPrivacyRedactor.REDACTED_LOCATION, messages[1].jsonObject["text"]?.jsonPrimitive?.content)
        }

        // Raw session.chat remains untouched.
        assertEquals("Alice Secret", host.session.chat.value[0].fromName)
        assertTrue(host.session.chat.value[0].text.contains("secondlife://"))

        // Disabling rlvaEnabled bypasses redaction.
        host.setRlvaEnabled(false)
        val disabledRes = bridge.executeTool("get_recent_chat", buildJsonObject { put("limit", 10) })
        assertFalse(disabledRes.isError)
        assertTrue(disabledRes.text.contains("Alice Secret"))
        assertTrue(disabledRes.text.contains(secretRegion))

        // Re-enabling and lifting locks restores unredacted chat.
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear")
        val restoredRes = bridge.readResource("linkpoint://chat/recent")
        assertFalse(restoredRes.isError)
        assertTrue(restoredRes.text.contains("Alice Secret"))
        assertTrue(restoredRes.text.contains(secretRegion))
    }

    @Test
    fun mcpSendSocialMessageImPreventsPresenceOracleAndOmitsUuidUnderShowNames() = runTest {
        val host = newHost("mcp_im_privacy_guards")
        markSessionConnected(host)

        val nearbyAliceId = UUID(0L, 5101L)
        val friendBobId = UUID(0L, 5102L)
        setSessionStateFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(id = nearbyAliceId, name = "Alice Nearby", x = 128, y = 128, z = 30, distance = 5.0),
            ),
        )
        setSessionStateFlow(
            host.session,
            "_friends",
            listOf(Friend(id = friendBobId, name = "Bob Friend", online = true, rightsGiven = 0, rightsHas = 0)),
        )

        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val bridge = McpSessionBridgeImpl(host)

        // 1. Under @shownearby=n, nearby non-friend cannot be resolved and error matches absent resident.
        val _ = host.session.rlva.processCommand(collar, "Collar", "@shownearby=n")
        setSessionStateFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        val nearbyBlocked = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("recipientName", "Alice Nearby")
                put("message", "Are you here?")
            },
        )
        val absentBlocked = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("recipientName", "Ghost Resident")
                put("message", "Are you here?")
            },
        )
        assertTrue(nearbyBlocked.isError)
        assertTrue(absentBlocked.isError)
        assertEquals(
            "Error text must be identical for present vs absent resident under @shownearby=n",
            nearbyBlocked.text,
            absentBlocked.text,
        )
        assertFalse(nearbyBlocked.text.contains(nearbyAliceId.toString()))

        // Friend resolution still works under @shownearby=n when @shownames and @sendim are allowed.
        val friendAllowed = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("recipientName", "Bob Friend")
                put("message", "Hi friend")
            },
        )
        assertFalse("Expected friend IM to succeed under @shownearby=n, got ${friendAllowed.text}", friendAllowed.isError)

        // 2. Under @shownames=n, name-based IM resolution is blocked uniformly (even for friends),
        //    and explicit targetUuid IM omits raw targetId from success text.
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear,shownames=n")
        setSessionStateFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        val nameBlockedNearby = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("recipientName", "Alice Nearby")
                put("message", "Hello")
            },
        )
        val nameBlockedFriend = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("recipientName", "Bob Friend")
                put("message", "Hello")
            },
        )
        assertTrue(nameBlockedNearby.isError)
        assertTrue(nameBlockedFriend.isError)
        assertEquals(nearbyBlocked.text, nameBlockedNearby.text)
        assertEquals(nameBlockedNearby.text, nameBlockedFriend.text)

        val uuidAllowedUnderShowNames = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("targetUuid", nearbyAliceId.toString())
                put("message", "Direct by UUID")
            },
        )
        assertFalse("Expected explicit targetUuid IM to succeed under @shownames=n, got ${uuidAllowedUnderShowNames.text}", uuidAllowedUnderShowNames.isError)
        assertFalse("Success text must not echo raw targetId under @shownames=n", uuidAllowedUnderShowNames.text.contains(nearbyAliceId.toString()))
        assertTrue(uuidAllowedUnderShowNames.text.contains(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME))

        // 3. Under @sendim=n, nearby vs absent resident by name returns the same uniform restriction error.
        val _ = host.session.rlva.processCommand(collar, "Collar", "@clear,sendim=n")
        val sendImNearby = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("recipientName", "Alice Nearby")
                put("message", "Blocked")
            },
        )
        val sendImAbsent = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("recipientName", "Ghost Resident")
                put("message", "Blocked")
            },
        )
        assertTrue(sendImNearby.isError)
        assertTrue(sendImAbsent.isError)
        assertEquals(sendImNearby.text, sendImAbsent.text)
        assertEquals(nearbyBlocked.text, sendImNearby.text)

        // 4. Disabling rlvaEnabled restores normal nearby name resolution and UUID echo.
        host.setRlvaEnabled(false)
        val unlockedNearby = bridge.executeTool(
            "send_social_message",
            buildJsonObject {
                put("mode", "im")
                put("recipientName", "Alice Nearby")
                put("message", "Now allowed")
            },
        )
        assertFalse("Expected nearby IM to succeed when rlvaEnabled=false, got ${unlockedNearby.text}", unlockedNearby.isError)
        assertTrue(unlockedNearby.text.contains(nearbyAliceId.toString()))
    }

    @Test
    fun mcpTeleportRecentIgnoresRegionQueryAndRedactsLabelUnderShowLoc() = runTest {
        val host = newHost("mcp_tp_recent_showloc")
        markSessionConnected(host)

        val entries = listOf(
            TeleportHistoryEntry(
                regionName = "Ahern",
                regionHandle = ((1000L * 256L) shl 32) or (1000L * 256L),
                x = 128f,
                y = 128f,
                z = 30f,
                timestampMs = 1_000L,
            ),
            TeleportHistoryEntry(
                regionName = "Secret Vault",
                regionHandle = ((1001L * 256L) shl 32) or (1001L * 256L),
                x = 64f,
                y = 77f,
                z = 52f,
                timestampMs = 2_000L,
            ),
        )
        host.recentTeleportLocations.value = entries

        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collar, "Collar", "@showloc=n")
        val bridge = McpSessionBridgeImpl(host)

        // Matching query and non-matching query both ignore regionQuery and return identical redacted text.
        val matchQuery = bridge.executeTool(
            "teleport_history_action",
            buildJsonObject {
                put("action", "teleport_recent")
                put("regionName", "Secret Vault")
            },
        )
        val missQuery = bridge.executeTool(
            "teleport_history_action",
            buildJsonObject {
                put("action", "teleport_recent")
                put("query", "NonExistentRegion")
            },
        )
        assertFalse("Expected teleport_recent to succeed under @showloc=n, got ${matchQuery.text}", matchQuery.isError)
        assertFalse("Expected teleport_recent with non-matching query to ignore query under @showloc=n, got ${missQuery.text}", missQuery.isError)
        assertEquals(matchQuery.text, missQuery.text)
        assertTrue(matchQuery.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
        assertFalse(matchQuery.text.contains("Ahern"))
        assertFalse(matchQuery.text.contains("Secret Vault"))

        // Lifting @showloc=y restores query matching and displayLabel.
        val _ = host.session.rlva.processCommand(collar, "Collar", "@showloc=y")
        val restored = bridge.executeTool(
            "teleport_history_action",
            buildJsonObject {
                put("action", "teleport_recent")
                put("regionName", "Secret Vault")
            },
        )
        assertFalse("Expected teleport_recent to succeed after @showloc=y, got ${restored.text}", restored.isError)
        assertTrue("Expected Secret Vault in unlocked response, got ${restored.text}", restored.text.contains("Secret Vault"))
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun mcpSetEepEnvironmentInventoryModeEnforcesShowInvWhileKeepingOtherModesWorking() = runTest {
        val host = newHost("mcp_eep_showinv")
        val rootId = UUID.randomUUID()
        val settingsFolderId = UUID.randomUUID()
        val eepItemId = UUID.randomUUID()
        val secretEepItem = InventoryItem(
            id = eepItemId,
            parentId = settingsFolderId,
            name = "ClassifiedMidnightSky",
            assetType = 56,
            invType = 25,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (invField.get(host.session) as MutableStateFlow<InventoryState>).value = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                settingsFolderId to InventoryFolder(settingsFolderId, rootId, "Settings", 56, 1),
            ),
            items = mapOf(settingsFolderId to listOf(secretEepItem)),
            loaded = setOf(rootId, settingsFolderId),
        )

        host.setRlvaEnabled(true)
        val collar = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collar, "Collar", "@showinv=n")
        val bridge = McpSessionBridgeImpl(host)

        // mode=inventory must fail before scanning inventory and never leak targetItem.name.
        val blockedByName = bridge.executeTool(
            "set_eep_environment",
            buildJsonObject {
                put("mode", "inventory")
                put("preset", "ClassifiedMidnight")
            },
        )
        val blockedByUuid = bridge.executeTool(
            "set_eep_environment",
            buildJsonObject {
                put("mode", "inventory")
                put("itemUuid", eepItemId.toString())
            },
        )
        assertTrue("Expected isError=true for set_eep_environment(inventory) under @showinv=n", blockedByName.isError)
        assertTrue("Expected isError=true for set_eep_environment(inventory, itemUuid) under @showinv=n", blockedByUuid.isError)
        assertTrue(blockedByName.text.contains("@showinv"))
        assertFalse(blockedByName.text.contains("ClassifiedMidnightSky"))
        assertFalse(blockedByUuid.text.contains("ClassifiedMidnightSky"))

        // preset, shared, and region modes remain usable under @showinv=n (when @setenv is not locked).
        val presetRes = bridge.executeTool(
            "set_eep_environment",
            buildJsonObject {
                put("mode", "preset")
                put("preset", "Sunset")
            },
        )
        val sharedRes = bridge.executeTool(
            "set_eep_environment",
            buildJsonObject { put("mode", "shared") },
        )
        val regionRes = bridge.executeTool(
            "set_eep_environment",
            buildJsonObject { put("mode", "region") },
        )
        assertFalse("Expected preset mode to work under @showinv=n, got ${presetRes.text}", presetRes.isError)
        assertFalse("Expected shared mode to work under @showinv=n, got ${sharedRes.text}", sharedRes.isError)
        assertFalse("Expected region mode to work under @showinv=n, got ${regionRes.text}", regionRes.isError)

        // Disabling rlvaEnabled bypasses @showinv=n so inventory lookup runs (reaches item name).
        host.setRlvaEnabled(false)
        val disabledRlvaRes = bridge.executeTool(
            "set_eep_environment",
            buildJsonObject {
                put("mode", "inventory")
                put("preset", "ClassifiedMidnight")
            },
        )
        assertFalse("Should not be blocked by @showinv when rlvaEnabled=false", disabledRlvaRes.text.contains("@showinv"))
        assertTrue("Expected lookup to find ClassifiedMidnightSky when rlvaEnabled=false, got ${disabledRlvaRes.text}", disabledRlvaRes.text.contains("ClassifiedMidnightSky"))
    }

    @Test
    fun wearOpaqueImReplyTokenRoutesToRealPeerAndFailsClosedAfterToggleOrDisconnect() = runTest {
        val host = newHost("wear_opaque_im_reply")
        markSessionConnected(host)
        val rlvObjectId = UUID.randomUUID()
        val peerUuid = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val sessionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val chatEntry = ChatEntry(
            id = 42L,
            kind = ChatKind.IM,
            fromId = peerUuid,
            fromName = "Alice",
            text = "Meet at SecretRegion secondlife://SecretRegion/128/128/25",
            sessionId = sessionId,
            outgoing = false,
            timestampMs = 5_000L,
            peerName = "Alice",
        )

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=n,showloc=n")
        val policy = host.currentWearCompanionPrivacyPolicy()
        val snap = app.linkpoint.viewer.wear.WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = listOf(chatEntry),
            unreadImCounts = mapOf(sessionId to 1),
            privacyPolicy = policy,
            regionName = "SecretRegion",
            parcelName = "HiddenParcel",
        )
        val thread = snap.threads.single()
        assertTrue(app.linkpoint.core.wear.WearOpaquePeerToken.isValidToken(thread.peerId))
        assertFalse(thread.peerId.contains(peerUuid.toString()))
        assertFalse(thread.lastMessagePreview.contains("SecretRegion"))
        assertFalse(thread.lastMessagePreview.contains("secondlife://"))

        val sent = mutableListOf<UUID>()
        assertTrue(
            handleWearImReply(host, thread.peerId, "On my way", thread.peerName) { id, _, _ ->
                val _ = sent.add(id)
            },
        )
        assertEquals(listOf(peerUuid), sent)

        // Privacy toggle (@shownames=y) must invalidate opaque token and fail closed.
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=y")
        assertFalse(
            handleWearImReply(host, thread.peerId, "Stale after toggle", "Resident") { id, _, _ ->
                val _ = sent.add(id)
            },
        )
        assertEquals(listOf(peerUuid), sent)

        // Re-enabling @shownames=n and disconnecting invalidates tokens cleanly.
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=n")
        val snap2 = app.linkpoint.viewer.wear.WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = listOf(chatEntry),
            unreadImCounts = mapOf(sessionId to 1),
            privacyPolicy = host.currentWearCompanionPrivacyPolicy(),
        )
        val token2 = snap2.threads.single().peerId
        assertTrue(app.linkpoint.core.wear.WearOpaquePeerToken.isValidToken(token2))
        app.linkpoint.viewer.wear.WearOpaqueImTokenStore.invalidateAll()
        assertFalse(
            handleWearImReply(host, token2, "Stale after disconnect", "Resident") { id, _, _ ->
                val _ = sent.add(id)
            },
        )
        assertEquals(listOf(peerUuid), sent)
    }

    @Test
    fun wearOfferTeleportCycleCameraPresetAndMarkThreadReadEnforcePrivacyAndOpaqueTokens() = runTest {
        val appContext = ApplicationProvider.getApplicationContext<Application>()
        val host = newHost("wear_new_commands_privacy")
        markSessionConnected(host)
        app.linkpoint.viewer.wear.WearCompanionPublisher.resetForTesting()
        app.linkpoint.viewer.wear.WearPresencePublisher.markWatchConnected()

        val rlvObjectId = UUID.randomUUID()
        val peerUuid = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val sessionId = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff")

        // 1. handleWearOfferTeleport succeeds when unrestricted, rejects under Privacy Shield, @shownames=n, or @shownearby=n.
        val offered = mutableListOf<UUID>()
        assertTrue(
            app.linkpoint.viewer.wear.handleWearOfferTeleport(host, peerUuid.toString(), "Alice Resident") { id, _, _ ->
                offered += id
                true
            },
        )
        assertEquals(listOf(peerUuid), offered)

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=n")
        assertFalse(
            app.linkpoint.viewer.wear.handleWearOfferTeleport(host, peerUuid.toString(), "Alice Resident") { id, _, _ ->
                offered += id
                true
            },
        )
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=y,shownearby=n")
        assertFalse(
            app.linkpoint.viewer.wear.handleWearOfferTeleport(host, peerUuid.toString(), "Alice Resident") { id, _, _ ->
                offered += id
                true
            },
        )
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@clear")

        // 2. handleWearCycleCameraPreset advances preset sequence and blocks under forced mouselook.
        val requestedPresets = mutableListOf<String>()
        assertTrue(
            app.linkpoint.viewer.wear.handleWearCycleCameraPreset(appContext, host) { preset ->
                requestedPresets += preset
            },
        )
        assertEquals(listOf("behind"), requestedPresets)
        assertEquals("behind", app.linkpoint.viewer.wear.WearCompanionPublisher.currentCameraStatus().activePreset)

        assertTrue(
            app.linkpoint.viewer.wear.handleWearCycleCameraPreset(appContext, host) { preset ->
                requestedPresets += preset
            },
        )
        assertEquals(listOf("behind", "shoulder"), requestedPresets)
        assertEquals("shoulder", app.linkpoint.viewer.wear.WearCompanionPublisher.currentCameraStatus().activePreset)

        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@camdistmax:0=n")
        assertFalse(
            app.linkpoint.viewer.wear.handleWearCycleCameraPreset(appContext, host) { preset ->
                requestedPresets += preset
            },
        )
        assertEquals(listOf("behind", "shoulder"), requestedPresets)
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@clear")

        // 3. handleWearMarkThreadRead resolves WearOpaquePeerToken under @shownames=n and fails closed when Privacy Shield is active.
        val chatEntry = ChatEntry(
            id = 99L,
            kind = ChatKind.IM,
            fromId = peerUuid,
            fromName = "Alice",
            text = "Hello",
            sessionId = sessionId,
            outgoing = false,
            timestampMs = 7_000L,
            peerName = "Alice",
        )
        val _ = host.session.rlva.processCommand(rlvObjectId, "Test Relay", "@shownames=n")
        val snap = app.linkpoint.viewer.wear.WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = listOf(chatEntry),
            unreadImCounts = mapOf(sessionId to 2),
            privacyPolicy = host.currentWearCompanionPrivacyPolicy(),
        )
        val opaqueToken = snap.threads.single().peerId
        assertTrue(app.linkpoint.core.wear.WearOpaquePeerToken.isValidToken(opaqueToken))

        val markedSessionIds = mutableListOf<UUID>()
        assertTrue(
            app.linkpoint.viewer.wear.handleWearMarkThreadRead(appContext, host, opaqueToken) { sid ->
                markedSessionIds += sid
            },
        )
        assertTrue(markedSessionIds.isNotEmpty())

        // Privacy Shield blocks mark-read.
        host.setPrivacyShieldManualEnabled(true)
        val countBeforeShield = markedSessionIds.size
        assertFalse(
            app.linkpoint.viewer.wear.handleWearMarkThreadRead(appContext, host, opaqueToken) { sid ->
                markedSessionIds += sid
            },
        )
        assertEquals(countBeforeShield, markedSessionIds.size)
        host.setPrivacyShieldManualEnabled(false)
        app.linkpoint.viewer.wear.WearCompanionPublisher.resetForTesting()
    }
}
