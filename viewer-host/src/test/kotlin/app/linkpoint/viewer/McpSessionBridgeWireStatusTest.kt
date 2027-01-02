package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
class McpSessionBridgeWireStatusTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @After
    fun tearDown() {
        LocalGridRuntime.update(LocalGridStatus.Stopped)
    }

    private fun allLocalGridStatuses(): List<Pair<LocalGridStatus, String>> = listOf(
        LocalGridStatus.Stopped to "Stopped",
        LocalGridStatus.Starting to "Starting",
        LocalGridStatus.Hosting(
            loginUrl = "http://127.0.0.1:19000/login",
            shareable = false,
            inviteCode = null,
        ) to "Hosting",
        LocalGridStatus.Failed(message = "bind failed") to "Failed",
    )

    private fun newBridgeWithHost(): Pair<ViewerHost, McpSessionBridgeImpl> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val rawPrefs = app.getSharedPreferences("mcp_wire_status_test_prefs", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecretStore(rawPrefs, alias = "mcp_wire_status_test_key") { key }
        val prefs = Prefs(sp = rawPrefs, secrets = store)
        prefs.mcpEnabled = false
        val host = ViewerHost(app, prefs)
        return host to McpSessionBridgeImpl(host)
    }

    private fun newBridge(): McpSessionBridgeImpl = newBridgeWithHost().second

    @Test
    fun localGridStatusWireNameCoversEverySealedSubclassWithStableAsciiLabels() {
        val cases = allLocalGridStatuses()
        val seenWireNames = mutableSetOf<String>()

        for ((status, expectedWireName) in cases) {
            val actual = status.wireName
            assertTrue("wireName must be non-empty for $status", actual.isNotEmpty())
            assertTrue(
                "wireName '$actual' must contain only printable ASCII letters",
                actual.all { it in 'A'..'Z' || it in 'a'..'z' },
            )
            assertEquals(expectedWireName, actual)
            assertTrue("Duplicate wireName '$actual'", seenWireNames.add(actual))
        }

        assertEquals(4, seenWireNames.size)
    }

    @Test
    fun mcpSessionBridgeSerializesExplicitLocalGridWireStatusInAppStateAndSavedAccounts() {
        val bridge = newBridge()

        for ((status, expectedWireName) in allLocalGridStatuses()) {
            LocalGridRuntime.update(status)

            val appStateResult = runBlocking { bridge.executeTool("get_app_state", buildJsonObject {}) }
            assertFalse(appStateResult.isError)
            val appStateJson: JsonObject = Json.parseToJsonElement(appStateResult.text).jsonObject
            assertEquals(expectedWireName, appStateJson["localGridStatus"]?.jsonPrimitive?.content)

            val stateResourceResult = runBlocking { bridge.readResource("linkpoint://app/state") }
            assertFalse(stateResourceResult.isError)
            val stateResourceJson: JsonObject = Json.parseToJsonElement(stateResourceResult.text).jsonObject
            assertEquals(expectedWireName, stateResourceJson["localGridStatus"]?.jsonPrimitive?.content)

            val accountsResult = runBlocking { bridge.executeTool("list_saved_accounts", buildJsonObject {}) }
            assertFalse(accountsResult.isError)
            val accountsJson: JsonObject = Json.parseToJsonElement(accountsResult.text).jsonObject
            val localGridObj = accountsJson["localGrid"]?.jsonObject
            assertEquals(expectedWireName, localGridObj?.get("status")?.jsonPrimitive?.content)
        }
    }

    @Test
    fun renderStatsEmitsFullSceneDiagnosticsSchemaAlongsideLegacyTopLevelKeys() {
        val bridge = newBridge()

        val result = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
        assertFalse(result.isError)
        val json = Json.parseToJsonElement(result.text).jsonObject

        // Full SceneDiagnostics schema v1 keys
        assertEquals("1", json["schemaVersion"]?.jsonPrimitive?.content)
        assertTrue("Expected frameTelemetry object", json["frameTelemetry"] is JsonObject)
        assertTrue("Expected assetTelemetry object", json["assetTelemetry"] is JsonObject)
        assertTrue("Expected networkTelemetry key", json.containsKey("networkTelemetry"))
        assertTrue("Expected simTelemetry key", json.containsKey("simTelemetry"))
        assertTrue("Expected thermalGovernor key", json.containsKey("thermalGovernor"))

        // Legacy top-level keys preserved
        assertTrue("Expected legacy fps key", json.containsKey("fps"))
        assertTrue("Expected legacy targetFps key", json.containsKey("targetFps"))
        assertTrue("Expected legacy frameTimeMs key", json.containsKey("frameTimeMs"))
        assertTrue("Expected legacy activeBackend key", json.containsKey("activeBackend"))
        assertTrue("Expected legacy engineLabel key", json.containsKey("engineLabel"))
        assertTrue("Expected legacy objectsInRegion key", json.containsKey("objectsInRegion"))
        assertTrue("Expected legacy drawn key", json.containsKey("drawn"))
        assertTrue("Expected legacy vramUsedMb key", json.containsKey("vramUsedMb"))
        assertTrue("Expected legacy vsyncStatus key", json.containsKey("vsyncStatus"))
        assertTrue("Expected legacy maxRenderScalePercent key", json.containsKey("maxRenderScalePercent"))
    }

    @Test
    fun renderStatsSeparates3dRenderLoopFromUiFrameMetricsAndExportsExtendedTelemetry() {
        val (host, bridge) = newBridgeWithHost()
        val uiTelemetry = UiFramePerformanceTelemetry(
            cpuFrameMs = 3.5f,
            gpuFrameMs = 4.5f,
            p50FrameMs = 8.0f,
            p95FrameMs = 14.0f,
            p99FrameMs = 18.0f,
            uiToSwapMs = 11.5f,
            jankFrames = 1,
            sampleCount = 20,
            jankPercent = 5.0f,
            source = FramePerformanceTelemetry.SOURCE_FRAME_METRICS,
            gpuDurationMeanMs = 4.2f,
            gpuDurationP50Ms = 4.0f,
            gpuDurationP95Ms = 6.0f,
            gpuDurationSampleCount = 19,
            gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS,
        )
        val thermal = ThermalGovernorTelemetry(
            budgetTier = "BALANCED",
            emaFrameTimeMs = 17.5f,
            targetFrameTimeMs = 16.67f,
            thermalPressure = "ELEVATED",
            thermalHeadroom = 0.84f,
            thermalHeadroomTier = "PRE_THROTTLE",
            effectiveBatterySaver = false,
            androidGameMode = "PERFORMANCE",
            preferPowerEfficiency = false,
            gpuOverloaded = true,
        )
        host.latestWorldStats.value = WorldStats(
            fps = 58,
            targetFps = 60,
            frameTimeMs = 17.2f,
            p50FrameMs = 16.5f,
            p95FrameMs = 19.0f,
            p99FrameMs = 21.0f,
            cpuFrameMs = 6.4f,
            gpuFrameMs = 5.1f,
            jankFrames = 2,
            frameSampleCount = 60,
            jankPercent = 3.33f,
            uiToSwapMs = 11.5f,
            frameMetricsActive = true,
            gpuDurationMeanMs = 5.2f,
            gpuDurationP50Ms = 5.0f,
            gpuDurationP95Ms = 7.4f,
            gpuDurationSampleCount = 42,
            gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP,
            uiFrameTelemetry = uiTelemetry,
            thermalGovernor = thermal,
            budgetTier = thermal.budgetTier,
            thermalPressure = thermal.thermalPressure,
            thermalHeadroom = thermal.thermalHeadroom,
            thermalHeadroomTier = thermal.thermalHeadroomTier,
            androidGameMode = thermal.androidGameMode,
            gpuOverloaded = thermal.gpuOverloaded,
            preferPowerEfficiency = thermal.preferPowerEfficiency,
            emaFrameTimeMs = thermal.emaFrameTimeMs,
        )

        val result = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
        assertFalse(result.isError)
        val json = Json.parseToJsonElement(result.text).jsonObject

        val frameTelemetry = json["frameTelemetry"]?.jsonObject
            ?: error("Expected frameTelemetry object in render-stats JSON")
        assertEquals(
            "3D frameTelemetry must always report SOURCE_RENDER_LOOP even when frameMetricsActive=true",
            FramePerformanceTelemetry.SOURCE_RENDER_LOOP,
            frameTelemetry["source"]?.jsonPrimitive?.content,
        )
        assertEquals(
            "3D frameTelemetry uiToSwapMs must be 0.0 when separated from HWUI FrameMetrics",
            0.0,
            frameTelemetry["uiToSwapMs"]?.jsonPrimitive?.double ?: -1.0,
            1e-4,
        )
        val gpuObj = frameTelemetry["gpu"]?.jsonObject
            ?: error("Expected frameTelemetry.gpu object")
        assertEquals(42, gpuObj["sampleCount"]?.jsonPrimitive?.int)
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP,
            gpuObj["source"]?.jsonPrimitive?.content,
        )

        val uiFrameObj = json["uiFrameTelemetry"]?.jsonObject
            ?: error("Expected uiFrameTelemetry object in render-stats JSON")
        assertEquals(FramePerformanceTelemetry.SOURCE_FRAME_METRICS, uiFrameObj["source"]?.jsonPrimitive?.content)
        assertEquals(11.5, uiFrameObj["uiToSwapMs"]?.jsonPrimitive?.double ?: -1.0, 1e-3)
        assertEquals(20, uiFrameObj["sampleCount"]?.jsonPrimitive?.int)
        assertEquals(19, uiFrameObj["gpu"]?.jsonObject?.get("sampleCount")?.jsonPrimitive?.int)

        val netDiagObj = json["networkDiagnosticsTelemetry"]?.jsonObject
            ?: error("Expected networkDiagnosticsTelemetry object in render-stats JSON")
        assertTrue("Expected simFps key in networkDiagnosticsTelemetry", netDiagObj.containsKey("simFps"))
        assertTrue("Expected eventQueueLatencyMs key in networkDiagnosticsTelemetry", netDiagObj.containsKey("eventQueueLatencyMs"))

        val texDecodeObj = json["textureDecodeTelemetry"]?.jsonObject
            ?: error("Expected textureDecodeTelemetry object in render-stats JSON")
        assertTrue("Expected j2kDecodeCount key in textureDecodeTelemetry", texDecodeObj.containsKey("j2kDecodeCount"))
        assertTrue("Expected textureCacheHits key in textureDecodeTelemetry", texDecodeObj.containsKey("textureCacheHits"))
        assertTrue("Expected textureCacheMisses key in textureDecodeTelemetry", texDecodeObj.containsKey("textureCacheMisses"))

        val thermalObj = json["thermalGovernor"]?.jsonObject
            ?: error("Expected thermalGovernor object in render-stats JSON")
        assertEquals("BALANCED", thermalObj["budgetTier"]?.jsonPrimitive?.content)
        assertEquals("ELEVATED", thermalObj["thermalPressure"]?.jsonPrimitive?.content)
        assertEquals("PRE_THROTTLE", thermalObj["thermalHeadroomTier"]?.jsonPrimitive?.content)
        assertEquals("PERFORMANCE", thermalObj["androidGameMode"]?.jsonPrimitive?.content)
        assertEquals(true, thermalObj["gpuOverloaded"]?.jsonPrimitive?.boolean)
    }

    @Suppress("UNCHECKED_CAST")
    private fun attachConnectedCircuit(
        session: ViewerSession,
        scope: CoroutineScope,
        remotePort: Int,
    ): Circuit {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, UUID.randomUUID())

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", remotePort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, circuit)
        return circuit
    }

    @Test
    fun rezPrimAndRlvaRestrictionsResourceEnforceAndExposeRlvaRezRestriction() {
        val (host, bridge) = newBridgeWithHost()
        val session = host.session
        val scope = liveIoTestScope()
        val receiver = DatagramSocket(0).apply { soTimeout = 250 }
        val circuit = attachConnectedCircuit(session, scope, receiver.localPort)
        try {
            host.setRlvaEnabled(true)
            val controllerId = UUID.randomUUID()
            val _ = session.rlva.processCommand(controllerId, "Collar", "@rez=n")

            val restrictedResource = runBlocking { bridge.readResource("linkpoint://rlva/restrictions") }
            assertFalse(restrictedResource.isError)
            val restrictedJson = Json.parseToJsonElement(restrictedResource.text).jsonObject
            assertFalse(
                "Expected linkpoint://rlva/restrictions to expose canRez=false under @rez=n",
                restrictedJson["canRez"]?.jsonPrimitive?.boolean ?: true,
            )

            val blockedResult = runBlocking {
                bridge.executeTool("rez_prim", buildJsonObject { put("shape", "box") })
            }
            assertTrue("Expected rez_prim to return isError=true under @rez=n", blockedResult.isError)
            assertEquals("Rezzing objects is blocked by active RLVa @rez restriction.", blockedResult.text)

            val buf = ByteArray(2048)
            var receivedWhileRestricted = false
            try {
                receiver.receive(DatagramPacket(buf, buf.size))
                receivedWhileRestricted = true
            } catch (_: SocketTimeoutException) {
                receivedWhileRestricted = false
            }
            assertFalse("No ObjectAdd UDP packet should be sent under @rez=n", receivedWhileRestricted)

            // Lifting @rez=y restores canRez=true and allows rez_prim to send ObjectAdd
            val _ = session.rlva.processCommand(controllerId, "Collar", "@rez=y")
            val unrestrictedResource = runBlocking { bridge.readResource("linkpoint://rlva/restrictions") }
            assertFalse(unrestrictedResource.isError)
            val unrestrictedJson = Json.parseToJsonElement(unrestrictedResource.text).jsonObject
            assertTrue(
                "Expected linkpoint://rlva/restrictions to expose canRez=true after @rez=y",
                unrestrictedJson["canRez"]?.jsonPrimitive?.boolean ?: false,
            )

            val allowedResult = runBlocking {
                bridge.executeTool("rez_prim", buildJsonObject { put("shape", "box") })
            }
            assertFalse("Expected rez_prim to succeed after @rez=y: ${allowedResult.text}", allowedResult.isError)
            val pkt = DatagramPacket(buf, buf.size)
            receiver.receive(pkt)
            assertTrue("Expected ObjectAdd UDP packet to be transmitted when unrestricted", pkt.length > 0)
        } finally {
            circuit.close()
            receiver.close()
            scope.cancel()
        }
    }

    @Test
    fun renderStatsResourceDelegatesToAttachedWorldRenderEngineCaptureSceneDiagnostics() {
        val (host, bridge) = newBridgeWithHost()
        val liveSnapshot = app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "LiveRendererRegion",
            waterHeight = 20.0f,
            cameraEye = app.linkpoint.core.scene.Vec3(100f, 110f, 35f),
            cameraLookAt = app.linkpoint.core.scene.Vec3(120f, 130f, 32f),
            cameraMode = "ORBIT",
            fovDegrees = 55.0f,
            drawDistanceMeters = 192.0f,
            drawnCount = 42,
            inSightTotalCount = 60,
            regionObjectCount = 120,
            avatarsCount = 3,
            attachmentsCount = 8,
            particlesCount = 15,
            lightsCount = 4,
            skyEnabled = true,
            cloudsActive = true,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            filter = app.linkpoint.core.diagnostics.RenderDebugFilter(),
            pipelineTelemetry = app.linkpoint.core.diagnostics.RenderPipelineTelemetry(
                backendLabel = "GLES 3.0",
                postProcessingEnabled = true,
                toneMapping = "ACES",
                bloomEnabled = true,
                bloomStrength = 0.25f,
                bloomLevels = 4,
                bloomHighlightClamp = 6f,
                viewFogEnabled = true,
                viewFogIblColor = false,
                dynamicResolutionEnabled = false,
                maxRenderScalePercent = 100,
                auroraSkyActive = true,
                godRaysActive = false,
                godRaysStrength = 0f,
                refractionPassActive = false,
                shaderVariantsWarmed = 11,
                shaderVariantsScheduled = 14,
            ),
            gpuTextureEvictions = 9L,
            gpuTextureEvictedBytes = 4_194_304L,
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val engine = java.lang.reflect.Proxy.newProxyInstance(
            app.linkpoint.viewer.world.WorldRenderEngine::class.java.classLoader,
            arrayOf(app.linkpoint.viewer.world.WorldRenderEngine::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "captureSceneDiagnostics" -> liveSnapshot

                "getSupportsExternalPresentationDisplay" -> false

                "selfComplexityReport" -> null

                "setOnSelfComplexityUpdated" -> Unit

                "toString" -> "FakeWorldRenderEngine"

                "hashCode" -> 0

                "equals" -> false

                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as app.linkpoint.viewer.world.WorldRenderEngine

        host.registerActiveWorldRenderEngine(engine)
        try {
            val result = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
            assertFalse("Expected live render-stats resource to succeed", result.isError)
            val json = Json.parseToJsonElement(result.text).jsonObject

            assertEquals("LiveRendererRegion", json["regionName"]?.jsonPrimitive?.content)
            val camera = json["camera"]?.jsonObject ?: error("Expected camera object in render-stats JSON")
            assertEquals(55.0, camera["fovDegrees"]?.jsonPrimitive?.double ?: -1.0, 1e-3)
            val env = json["environment"]?.jsonObject ?: error("Expected environment object in render-stats JSON")
            assertEquals(true, env["skyEnabled"]?.jsonPrimitive?.boolean)
            assertEquals(true, env["terrainActive"]?.jsonPrimitive?.boolean)
            assertEquals(true, env["waterActive"]?.jsonPrimitive?.boolean)
            assertEquals(9, json["gpuTextureEvictions"]?.jsonPrimitive?.int)
            assertEquals(4_194_304, json["gpuTextureEvictedBytes"]?.jsonPrimitive?.int)

            val pipeline = json["pipeline"]?.jsonObject
                ?: error("Expected live pipeline object from active WorldRenderEngine")
            assertEquals("GLES 3.0", pipeline["backendLabel"]?.jsonPrimitive?.content)
            assertEquals(11, pipeline["shaderVariantsWarmed"]?.jsonPrimitive?.int)
            assertEquals(14, pipeline["shaderVariantsScheduled"]?.jsonPrimitive?.int)
        } finally {
            host.unregisterActiveWorldRenderEngine(engine)
        }
    }

    @Test
    fun renderStatsFallbackPreservesWorldStatsSkipFrameCountsWithoutInventingPipelineFlags() {
        val (host, bridge) = newBridgeWithHost()
        host.latestWorldStats.value = WorldStats(
            engineLabel = "Filament",
            maxRenderScalePercent = 85,
            skipFrameIdleCount = 12L,
            skipFrameSpuriousCount = 3L,
            skipFrameDisplayStuffedCount = 7L,
            skipFrameReclaimMemoryCount = 2L,
        )

        val result = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
        assertFalse("Expected fallback render-stats resource to succeed", result.isError)
        val json = Json.parseToJsonElement(result.text).jsonObject

        val pipeline = json["pipeline"]?.jsonObject
            ?: error("Expected fallback pipeline object in render-stats JSON")
        assertEquals("Filament", pipeline["backendLabel"]?.jsonPrimitive?.content)
        assertEquals(85, pipeline["maxRenderScalePercent"]?.jsonPrimitive?.int)
        assertEquals(12L, pipeline["skipFrameIdleCount"]?.jsonPrimitive?.content?.toLong())
        assertEquals(3L, pipeline["skipFrameSpuriousCount"]?.jsonPrimitive?.content?.toLong())
        assertEquals(7L, pipeline["skipFrameDisplayStuffedCount"]?.jsonPrimitive?.content?.toLong())
        assertEquals(2L, pipeline["skipFrameReclaimMemoryCount"]?.jsonPrimitive?.content?.toLong())

        // Unmeasured pipeline toggles must remain null rather than fabricating booleans/numbers.
        assertTrue(pipeline["postProcessingEnabled"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["toneMapping"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["bloomEnabled"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["viewFogEnabled"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["dynamicResolutionEnabled"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["auroraSkyActive"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["godRaysActive"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["refractionPassActive"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["shaderVariantsWarmed"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipeline["shaderVariantsScheduled"] is kotlinx.serialization.json.JsonNull)
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun wearOrDetachInventoryWearItemExecutesAdditivelyEndToEnd() = runBlocking {
        val (host, bridge) = newBridgeWithHost()
        val session = host.session
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val receiver = DatagramSocket(0).apply { soTimeout = 2_000 }
        val circuit = attachConnectedCircuit(session, scope, receiver.localPort)
        try {
            val rootId = UUID.randomUUID()
            val clothingId = UUID.randomUUID()
            val meshId = UUID.randomUUID()
            val existingTatId = UUID.randomUUID()
            val stackedTatId = UUID.randomUUID()

            val meshItem = InventoryItem(
                id = meshId,
                parentId = clothingId,
                name = "MCP Mesh Watch",
                assetType = 49,
                invType = 22,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val existingTat = InventoryItem(
                id = existingTatId,
                parentId = clothingId,
                name = "MCP BoM Base Tattoo",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
                flags = WearableType.TATTOO.code,
            )
            val stackedTat = InventoryItem(
                id = stackedTatId,
                parentId = clothingId,
                name = "MCP BoM Tattoo",
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
                flags = WearableType.TATTOO.code,
            )

            val invField = ViewerSession::class.java.getDeclaredField("_inventory")
            invField.isAccessible = true
            (invField.get(session) as MutableStateFlow<InventoryState>).value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                ),
                items = mapOf(clothingId to listOf(meshItem, existingTat, stackedTat)),
            )

            val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
            storeField.isAccessible = true
            val store = storeField.get(session)
            val syncedField = store.javaClass.getDeclaredField("wearablesSyncedFromServer")
            syncedField.isAccessible = true
            syncedField.setBoolean(store, true)

            assertTrue(session.wearItemResult(existingTat, replace = false) is OutfitActionResult.Success)
            assertEquals(
                listOf(existingTatId),
                session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId },
            )

            session.setRlvaEnabled(true)
            val controllerId = UUID.randomUUID()
            val _ = session.rlva.processCommand(controllerId, "Collar", "@remattach=n")
            val _ = session.rlva.processCommand(controllerId, "Collar", "@remoutfit=n")

            val meshRes = bridge.executeTool(
                "wear_or_detach_inventory",
                buildJsonObject {
                    put("action", "wear_item")
                    put("itemUuid", meshId.toString())
                },
            )
            assertFalse("Expected MCP wear_item to succeed additively: ${meshRes.text}", meshRes.isError)

            val buf = ByteArray(2048)
            var sentAttachPt: Int? = null
            repeat(5) {
                if (sentAttachPt != null) return@repeat
                val pkt = DatagramPacket(buf, buf.size)
                receiver.receive(pkt)
                val decoded = PacketCodec.decode(pkt.data, pkt.length)
                if (decoded.messageId == Msg.RezSingleAttachmentFromInv) {
                    val reader = WireReader(decoded.body)
                    reader.uuid() // agentId
                    reader.uuid() // sessionId
                    assertEquals(meshId, reader.uuid())
                    reader.uuid() // ownerId
                    sentAttachPt = reader.u8()
                }
            }
            assertEquals(Messages.ATTACHMENT_ADD_FLAG, sentAttachPt)

            val bomRes = bridge.executeTool(
                "wear_or_detach_inventory",
                buildJsonObject {
                    put("action", "wear_item")
                    put("itemUuid", stackedTatId.toString())
                },
            )
            assertFalse("Expected MCP BoM wear_item to succeed additively: ${bomRes.text}", bomRes.isError)
            assertEquals(
                listOf(existingTatId, stackedTatId),
                session.wornWearables.value[WearableType.TATTOO]?.map { it.itemId },
            )
        } finally {
            circuit.close()
            receiver.close()
            scope.cancel()
        }
    }

    @Test
    fun renderStatsExportsAvatarComplexitySummaryAndHttpAssetBandwidthFields() {
        val (host, bridge) = newBridgeWithHost()
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000010")
        val heavyId = UUID.fromString("00000000-0000-0000-0000-000000000011")
        val selfReport = app.linkpoint.core.scene.AvatarComplexityReport(
            avatarId = selfId,
            localId = 10L,
            score = 45_000,
            attachmentCount = 6,
            triangleEstimate = 20_000,
            isJellyDoll = false,
        )
        val heavyReport = app.linkpoint.core.scene.AvatarComplexityReport(
            avatarId = heavyId,
            localId = 11L,
            score = 210_000,
            attachmentCount = 18,
            triangleEstimate = 95_000,
            isJellyDoll = true,
            isCrasherSpike = false,
        )
        host.updateSelfAvatarComplexity(selfReport)
        host.updateNearbyAvatarComplexity(mapOf(selfId to selfReport, heavyId to heavyReport))

        val result = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
        assertFalse("Expected render-stats resource to succeed", result.isError)
        val json = Json.parseToJsonElement(result.text).jsonObject

        val assetObj = json["assetTelemetry"]?.jsonObject
            ?: error("Expected assetTelemetry object in render-stats JSON")
        assertTrue("Expected totalHttpBytesIn key", assetObj.containsKey("totalHttpBytesIn"))
        assertTrue("Expected totalHttpInKbps key", assetObj.containsKey("totalHttpInKbps"))
        val texObj = assetObj["textures"]?.jsonObject
            ?: error("Expected assetTelemetry.textures object")
        assertTrue("Expected rawRamHits key", texObj.containsKey("rawRamHits"))
        assertTrue("Expected rawDiskHits key", texObj.containsKey("rawDiskHits"))
        assertTrue("Expected httpBytesIn key", texObj.containsKey("httpBytesIn"))
        assertTrue("Expected httpInKbps key", texObj.containsKey("httpInKbps"))

        val arcObj = json["avatarComplexity"]?.jsonObject
            ?: error("Expected avatarComplexity object in render-stats JSON")
        assertEquals(2, arcObj["nearbyAvatarCount"]?.jsonPrimitive?.int)
        assertEquals(255_000L, arcObj["totalNearbyArc"]?.jsonPrimitive?.content?.toLong())
        assertEquals(45_000, arcObj["selfArc"]?.jsonPrimitive?.int)
        assertEquals(1, arcObj["jellyDollCount"]?.jsonPrimitive?.int)
        assertEquals(1, arcObj["overLimitCount"]?.jsonPrimitive?.int)
    }

    @Test
    fun `render-stats resource distinguishes Filament and GLES GPU duration sources`() {
        val (host, bridge) = newBridgeWithHost()

        for (source in listOf(
            FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
        )) {
            host.latestWorldStats.value = WorldStats(
                fps = 60,
                targetFps = 60,
                frameTimeMs = 16.0f,
                gpuFrameMs = 6.2f,
                gpuDurationMeanMs = 6.2f,
                gpuDurationP50Ms = 6.0f,
                gpuDurationP95Ms = 8.4f,
                gpuDurationSampleCount = 30,
                gpuDurationSource = source,
            )

            val result = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
            assertFalse(result.isError)
            val json = Json.parseToJsonElement(result.text).jsonObject
            val gpuObj = json["frameTelemetry"]?.jsonObject?.get("gpu")?.jsonObject
                ?: error("Expected frameTelemetry.gpu object in render-stats JSON")
            assertEquals(30, gpuObj["sampleCount"]?.jsonPrimitive?.int)
            assertEquals(source, gpuObj["source"]?.jsonPrimitive?.content)
        }
    }

    @Test(timeout = 30_000L)
    fun `render-stats resource exports GLES PBO counters in cached fallback, clamps negatives, and preserves live snapshot values`() {
        val (host, bridge) = newBridgeWithHost()

        // 1. Cached fallback path (no active render engine registered).
        host.latestWorldStats.value = WorldStats(
            engineLabel = "GLES 3.0",
            pboStagingBytes = 786_432L,
            pboUploadCount = 42L,
            pboCpuFallbackCount = 3L,
        )
        val fallbackResult = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
        assertFalse(fallbackResult.isError)
        val fallbackJson = Json.parseToJsonElement(fallbackResult.text).jsonObject
        assertEquals(786_432L, fallbackJson["pboStagingBytes"]?.jsonPrimitive?.long)
        assertEquals(42L, fallbackJson["pboUploadCount"]?.jsonPrimitive?.long)
        assertEquals(3L, fallbackJson["pboCpuFallbackCount"]?.jsonPrimitive?.long)
        val fallbackPipeline = fallbackJson["pipeline"]?.jsonObject
            ?: error("Expected pipeline object in cached fallback render-stats JSON")
        assertEquals(786_432L, fallbackPipeline["pboStagingBytes"]?.jsonPrimitive?.long)
        assertEquals(42L, fallbackPipeline["pboUploadCount"]?.jsonPrimitive?.long)
        assertEquals(3L, fallbackPipeline["pboCpuFallbackCount"]?.jsonPrimitive?.long)

        // 2. Negative values clamp to 0L in both cached fallback pipeline and top-level fields.
        host.latestWorldStats.value = WorldStats(
            engineLabel = "GLES 3.0",
            pboStagingBytes = -1024L,
            pboUploadCount = -7L,
            pboCpuFallbackCount = -2L,
        )
        val clampedResult = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
        assertFalse(clampedResult.isError)
        val clampedJson = Json.parseToJsonElement(clampedResult.text).jsonObject
        assertEquals(0L, clampedJson["pboStagingBytes"]?.jsonPrimitive?.long)
        assertEquals(0L, clampedJson["pboUploadCount"]?.jsonPrimitive?.long)
        assertEquals(0L, clampedJson["pboCpuFallbackCount"]?.jsonPrimitive?.long)
        val clampedPipeline = clampedJson["pipeline"]?.jsonObject
            ?: error("Expected pipeline object in clamped render-stats JSON")
        assertEquals(0L, clampedPipeline["pboStagingBytes"]?.jsonPrimitive?.long)
        assertEquals(0L, clampedPipeline["pboUploadCount"]?.jsonPrimitive?.long)
        assertEquals(0L, clampedPipeline["pboCpuFallbackCount"]?.jsonPrimitive?.long)

        // 3. Live snapshot path from registered WorldRenderEngine.
        val liveEngine = object : FakeWorldRenderEngine() {
            override fun captureSceneDiagnostics(
                includeMeshIntegrityCheck: Boolean,
                includeAllRegionObjects: Boolean,
            ): SceneDiagnosticsSnapshot = SceneDiagnosticsSnapshot(
                regionName = "LivePboRegion",
                cameraEye = Vec3.ZERO,
                cameraLookAt = Vec3(0f, 1f, 0f),
                cameraMode = "ORBIT",
                fovDegrees = 60f,
                drawDistanceMeters = 128f,
                waterHeight = 20f,
                drawnCount = 1,
                inSightTotalCount = 1,
                regionObjectCount = 1,
                avatarsCount = 1,
                attachmentsCount = 0,
                particlesCount = 0,
                lightsCount = 0,
                skyEnabled = true,
                cloudsActive = false,
                starsActive = false,
                terrainActive = true,
                waterActive = true,
                filter = RenderDebugFilter(),
                pipelineTelemetry = RenderPipelineTelemetry(
                    backendLabel = "OpenGL ES 3.0",
                    pboStagingBytes = 2_097_152L,
                    pboUploadCount = 128L,
                    pboCpuFallbackCount = 5L,
                ),
                materialStatuses = emptyList(),
                objects = emptyList(),
            )
        }
        host.latestWorldStats.value = WorldStats(
            engineLabel = "GLES 3.0",
            pboStagingBytes = 2_097_152L,
            pboUploadCount = 128L,
            pboCpuFallbackCount = 5L,
        )
        host.registerActiveRenderEngine(liveEngine)
        try {
            val liveResult = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
            assertFalse(liveResult.isError)
            val liveJson = Json.parseToJsonElement(liveResult.text).jsonObject
            assertEquals(2_097_152L, liveJson["pboStagingBytes"]?.jsonPrimitive?.long)
            assertEquals(128L, liveJson["pboUploadCount"]?.jsonPrimitive?.long)
            assertEquals(5L, liveJson["pboCpuFallbackCount"]?.jsonPrimitive?.long)
            val livePipeline = liveJson["pipeline"]?.jsonObject
                ?: error("Expected pipeline object in live render-stats JSON")
            assertEquals(2_097_152L, livePipeline["pboStagingBytes"]?.jsonPrimitive?.long)
            assertEquals(128L, livePipeline["pboUploadCount"]?.jsonPrimitive?.long)
            assertEquals(5L, livePipeline["pboCpuFallbackCount"]?.jsonPrimitive?.long)
        } finally {
            host.unregisterActiveRenderEngine(liveEngine)
        }
    }

    @Test(timeout = 30_000L)
    fun `render-stats redacts world stats in live and fallback paths under RLVa shownearby=n`() {
        val (host, bridge) = newBridgeWithHost()
        val rawStats = WorldStats(
            engineLabel = "GLES 3.0",
            fps = 58,
            targetFps = 60,
            frameTimeMs = 17.1f,
            objectsInRegion = 120,
            drawn = 45,
            culled = 12,
            avatars = 4,
            jellyDolls = 2,
            attachments = 16,
            vramUsedMb = 144,
            pboStagingBytes = 65_536L,
            pboUploadCount = 19L,
            pboCpuFallbackCount = 1L,
        )
        host.latestWorldStats.value = rawStats
        host.setRlvaEnabled(true)
        val collarId = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@shownearby=n")

        // 1. Cached fallback path (no active render engine)
        val fallbackResult = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
        assertFalse(fallbackResult.isError)
        val fallbackJson = Json.parseToJsonElement(fallbackResult.text).jsonObject
        val fallbackCounts = fallbackJson["counts"]?.jsonObject
            ?: error("Expected counts object in fallback render-stats JSON")
        assertEquals(100, fallbackJson["objectsInRegion"]?.jsonPrimitive?.int)
        assertEquals(25, fallbackJson["drawn"]?.jsonPrimitive?.int)
        assertEquals(0, fallbackJson["culled"]?.jsonPrimitive?.int)
        assertEquals(0, fallbackJson["avatars"]?.jsonPrimitive?.int)
        assertEquals(0, fallbackJson["jellyDolls"]?.jsonPrimitive?.int)
        assertEquals(0, fallbackJson["attachments"]?.jsonPrimitive?.int)
        assertEquals(100, fallbackCounts["regionObjects"]?.jsonPrimitive?.int)
        assertEquals(25, fallbackCounts["drawn"]?.jsonPrimitive?.int)
        assertEquals(25, fallbackCounts["inSightTotal"]?.jsonPrimitive?.int)
        assertEquals(0, fallbackCounts["avatars"]?.jsonPrimitive?.int)
        assertEquals(0, fallbackCounts["attachments"]?.jsonPrimitive?.int)
        // Non-presence telemetry stays intact
        assertEquals(58, fallbackJson["fps"]?.jsonPrimitive?.int)
        assertEquals(144, fallbackJson["vramUsedMb"]?.jsonPrimitive?.int)
        assertEquals(65_536L, fallbackJson["pboStagingBytes"]?.jsonPrimitive?.long)
        assertEquals(19L, fallbackJson["pboUploadCount"]?.jsonPrimitive?.long)
        assertEquals(1L, fallbackJson["pboCpuFallbackCount"]?.jsonPrimitive?.long)
        // Raw host.latestWorldStats stays untouched
        assertEquals(rawStats, host.latestWorldStats.value)

        // 2. Live renderer snapshot path
        fun diagObj(
            localId: Long,
            category: SceneObjectCategory,
            renderState: String = "DRAWN",
        ): SceneObjectDiagnostics = SceneObjectDiagnostics(
            localId = localId,
            fullId = UUID(0L, localId).toString(),
            displayName = "Obj#$localId",
            rawSimName = "Obj#$localId",
            hoverText = null,
            category = category,
            renderState = renderState,
            ownerAvatarId = null,
            ownerName = null,
            attachmentPointName = null,
            worldPos = Vec3(100f, 100f, 25f),
            worldRot = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            boundingRadius = 1f,
            distanceMeters = 5f,
            screenFillPercent = 10f,
            inFrustum = true,
            cameraInsideBounds = false,
            geometryKind = "Prim",
            assetId = null,
            lod = null,
            skinningMode = "Static",
            meshAnomalySummary = null,
            labels = emptyList(),
            suspectScore = 0,
            faces = emptyList(),
        )

        val liveEngine = object : FakeWorldRenderEngine() {
            override fun captureSceneDiagnostics(
                includeMeshIntegrityCheck: Boolean,
                includeAllRegionObjects: Boolean,
            ): SceneDiagnosticsSnapshot = SceneDiagnosticsSnapshot(
                regionName = "LiveRlvaRegion",
                cameraEye = Vec3(100f, 100f, 25f),
                cameraLookAt = Vec3(105f, 100f, 25f),
                cameraMode = "ORBIT",
                fovDegrees = 60f,
                drawDistanceMeters = 128f,
                waterHeight = 20f,
                drawnCount = 4,
                inSightTotalCount = 5,
                regionObjectCount = 5,
                avatarsCount = 2,
                attachmentsCount = 2,
                particlesCount = 0,
                lightsCount = 0,
                skyEnabled = true,
                cloudsActive = false,
                starsActive = false,
                terrainActive = true,
                waterActive = true,
                filter = RenderDebugFilter(),
                materialStatuses = emptyList(),
                objects = listOf(
                    diagObj(1L, SceneObjectCategory.SELF_AVATAR, "DRAWN"),
                    diagObj(2L, SceneObjectCategory.SELF_ATTACHMENT, "DRAWN"),
                    diagObj(3L, SceneObjectCategory.OTHER_AVATAR, "DRAWN"),
                    diagObj(4L, SceneObjectCategory.OTHER_ATTACHMENT, "DRAWN"),
                    diagObj(5L, SceneObjectCategory.WORLD_MESH, "FRUSTUM_CULLED"),
                ),
            )
        }
        host.registerActiveRenderEngine(liveEngine)
        try {
            val liveResult = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
            assertFalse(liveResult.isError)
            val liveJson = Json.parseToJsonElement(liveResult.text).jsonObject
            val liveCounts = liveJson["counts"]?.jsonObject
                ?: error("Expected counts object in live render-stats JSON")
            assertEquals(3, liveJson["objectsInRegion"]?.jsonPrimitive?.int)
            assertEquals(2, liveJson["drawn"]?.jsonPrimitive?.int)
            assertEquals(0, liveJson["culled"]?.jsonPrimitive?.int)
            assertEquals(1, liveJson["avatars"]?.jsonPrimitive?.int)
            assertEquals(0, liveJson["jellyDolls"]?.jsonPrimitive?.int)
            assertEquals(1, liveJson["attachments"]?.jsonPrimitive?.int)
            assertEquals(3, liveCounts["regionObjects"]?.jsonPrimitive?.int)
            assertEquals(2, liveCounts["drawn"]?.jsonPrimitive?.int)
            assertEquals(1, liveCounts["avatars"]?.jsonPrimitive?.int)
            assertEquals(1, liveCounts["attachments"]?.jsonPrimitive?.int)
            assertEquals(58, liveJson["fps"]?.jsonPrimitive?.int)
            assertEquals(144, liveJson["vramUsedMb"]?.jsonPrimitive?.int)
            assertEquals(rawStats, host.latestWorldStats.value)

            // 3. Lifting @shownearby=y restores exact raw WorldStats counters
            val _ = host.session.rlva.processCommand(collarId, "Collar", "@shownearby=y")
            val openLiveResult = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
            assertFalse(openLiveResult.isError)
            val openLiveJson = Json.parseToJsonElement(openLiveResult.text).jsonObject
            assertEquals(120, openLiveJson["objectsInRegion"]?.jsonPrimitive?.int)
            assertEquals(45, openLiveJson["drawn"]?.jsonPrimitive?.int)
            assertEquals(12, openLiveJson["culled"]?.jsonPrimitive?.int)
            assertEquals(4, openLiveJson["avatars"]?.jsonPrimitive?.int)
            assertEquals(2, openLiveJson["jellyDolls"]?.jsonPrimitive?.int)
            assertEquals(16, openLiveJson["attachments"]?.jsonPrimitive?.int)
        } finally {
            host.unregisterActiveRenderEngine(liveEngine)
        }

        val openFallbackResult = runBlocking { bridge.readResource("linkpoint://app/render-stats") }
        assertFalse(openFallbackResult.isError)
        val openFallbackJson = Json.parseToJsonElement(openFallbackResult.text).jsonObject
        val openFallbackCounts = openFallbackJson["counts"]?.jsonObject
            ?: error("Expected counts object in unrestricted fallback render-stats JSON")
        assertEquals(120, openFallbackJson["objectsInRegion"]?.jsonPrimitive?.int)
        assertEquals(45, openFallbackJson["drawn"]?.jsonPrimitive?.int)
        assertEquals(12, openFallbackJson["culled"]?.jsonPrimitive?.int)
        assertEquals(4, openFallbackJson["avatars"]?.jsonPrimitive?.int)
        assertEquals(2, openFallbackJson["jellyDolls"]?.jsonPrimitive?.int)
        assertEquals(16, openFallbackJson["attachments"]?.jsonPrimitive?.int)
        assertEquals(120, openFallbackCounts["regionObjects"]?.jsonPrimitive?.int)
        assertEquals(45, openFallbackCounts["drawn"]?.jsonPrimitive?.int)
        assertEquals(4, openFallbackCounts["avatars"]?.jsonPrimitive?.int)
        assertEquals(16, openFallbackCounts["attachments"]?.jsonPrimitive?.int)
    }

    @Test(timeout = 30_000L)
    fun `app state resource, get_app_state tool, and diagnostics bundle redact world stats under RLVa shownearby=n`() {
        val (host, bridge) = newBridgeWithHost()
        val rawStats = WorldStats(
            fps = 55,
            objectsInRegion = 80,
            drawn = 35,
            avatars = 3,
            attachments = 7,
            vramUsedMb = 128,
        )
        host.latestWorldStats.value = rawStats
        host.setRlvaEnabled(true)
        val collarId = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@shownearby=n")

        val appStateTool = runBlocking { bridge.executeTool("get_app_state", buildJsonObject {}) }
        assertFalse(appStateTool.isError)
        val appStateJson = Json.parseToJsonElement(appStateTool.text).jsonObject
        assertEquals(25, appStateJson["drawnObjects"]?.jsonPrimitive?.int)
        assertEquals(70, appStateJson["objectsInRegion"]?.jsonPrimitive?.int)
        assertEquals(55, appStateJson["liveFps"]?.jsonPrimitive?.int)
        assertEquals(128, appStateJson["vramUsedMb"]?.jsonPrimitive?.int)

        val stateResource = runBlocking { bridge.readResource("linkpoint://app/state") }
        assertFalse(stateResource.isError)
        val stateResourceJson = Json.parseToJsonElement(stateResource.text).jsonObject
        assertEquals(25, stateResourceJson["drawnObjects"]?.jsonPrimitive?.int)
        assertEquals(70, stateResourceJson["objectsInRegion"]?.jsonPrimitive?.int)

        val bundleResult = runBlocking {
            bridge.executeTool(
                "get_diagnostics_bundle",
                buildJsonObject {
                    put("includeUiCapture", false)
                    put("includeViewport", false)
                    put("includeTree", false)
                },
            )
        }
        assertFalse(bundleResult.isError)
        val bundleAppState = Json.parseToJsonElement(bundleResult.text).jsonObject["appState"]?.jsonObject
            ?: error("Expected appState object in diagnostics bundle JSON")
        assertEquals(25, bundleAppState["drawnObjects"]?.jsonPrimitive?.int)
        assertEquals(70, bundleAppState["objectsInRegion"]?.jsonPrimitive?.int)
        assertEquals(rawStats, host.latestWorldStats.value)

        val _ = host.session.rlva.processCommand(collarId, "Collar", "@shownearby=y")
        val unrestrictedState = runBlocking { bridge.executeTool("get_app_state", buildJsonObject {}) }
        assertFalse(unrestrictedState.isError)
        val unrestrictedJson = Json.parseToJsonElement(unrestrictedState.text).jsonObject
        assertEquals(35, unrestrictedJson["drawnObjects"]?.jsonPrimitive?.int)
        assertEquals(80, unrestrictedJson["objectsInRegion"]?.jsonPrimitive?.int)
    }

    @Test(timeout = 30_000L)
    @Suppress("UNCHECKED_CAST")
    fun `McpAppTestRunner live_world_render_stats redacts counts under RLVa shownearby=n`() = runBlocking {
        val (host, _) = newBridgeWithHost()
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val rawStats = WorldStats(
            engineLabel = "Filament",
            fps = 59,
            objectsInRegion = 95,
            drawn = 40,
            culled = 8,
            avatars = 5,
            jellyDolls = 2,
            attachments = 10,
            vramUsedMb = 110,
        )
        host.latestWorldStats.value = rawStats
        host.setRlvaEnabled(true)
        val collarId = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@shownearby=n")

        val restrictedReport = McpAppTestRunner.run(
            host = host,
            suite = "renderer",
            includeNetworkProbe = false,
            restoreOriginalRoute = false,
        )
        val restrictedCase = restrictedReport.results.first { it.name == "live_world_render_stats" }
        assertEquals(McpTestStatus.PASS, restrictedCase.status)
        assertTrue("Expected redacted drawn/region counts in details: ${restrictedCase.details}", restrictedCase.details.contains("drawn=25/80"))
        assertTrue("Expected redacted avatars=0 in details: ${restrictedCase.details}", restrictedCase.details.contains("avatars=0"))
        assertTrue("Expected FPS preserved in details: ${restrictedCase.details}", restrictedCase.details.contains("FPS=59"))
        assertTrue("Expected VRAM preserved in details: ${restrictedCase.details}", restrictedCase.details.contains("VRAM=110MB"))
        assertFalse("Must not leak raw drawn/region counts: ${restrictedCase.details}", restrictedCase.details.contains("40/95"))
        assertFalse("Must not leak raw avatar count: ${restrictedCase.details}", restrictedCase.details.contains("avatars=5"))
        assertEquals(rawStats, host.latestWorldStats.value)

        val _ = host.session.rlva.processCommand(collarId, "Collar", "@shownearby=y")
        val openReport = McpAppTestRunner.run(
            host = host,
            suite = "renderer",
            includeNetworkProbe = false,
            restoreOriginalRoute = false,
        )
        val openCase = openReport.results.first { it.name == "live_world_render_stats" }
        assertEquals(McpTestStatus.PASS, openCase.status)
        assertTrue("Expected raw drawn/region counts when unrestricted: ${openCase.details}", openCase.details.contains("drawn=40/95"))
        assertTrue("Expected raw avatars=5 when unrestricted: ${openCase.details}", openCase.details.contains("avatars=5"))
    }
}
