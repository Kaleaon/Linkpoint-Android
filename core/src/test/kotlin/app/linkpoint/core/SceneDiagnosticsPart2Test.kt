package app.linkpoint.core

import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.DiagnosticsTrace
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SceneDiagnosticsPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `toJson serializes unmeasured PSS as null and sanitizes secrets without device identifiers`() {
        val snapshot = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "Region password=supersecret",
            waterHeight = 20.0f,
            cameraEye = Vec3.ZERO,
            cameraLookAt = Vec3(0f, 1f, 0f),
            cameraMode = "ORBIT",
            fovDegrees = 60.0f,
            drawDistanceMeters = 64.0f,
            drawnCount = 0,
            inSightTotalCount = 0,
            regionObjectCount = 0,
            avatarsCount = 0,
            attachmentsCount = 0,
            particlesCount = 0,
            lightsCount = 0,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = false,
            waterActive = false,
            filter = RenderDebugFilter(),
            frameTelemetry = FramePerformanceTelemetry(
                cpuFrameMs = Float.NaN,
                gpuFrameMs = Float.POSITIVE_INFINITY,
                jankPercent = Float.NEGATIVE_INFINITY,
                nativePssMb = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
                graphicsPssMb = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
                totalPssMb = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
            ),
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val json = SceneDiagnosticsFormatter.toJson(snapshot, prettyPrint = false)
        assertFalse("Secrets must be redacted in JSON export", json.contains("supersecret"))

        val root = Json.parseToJsonElement(json).jsonObject
        assertNull("Device identifiers must not appear at top level", root["deviceModel"])
        assertNull("Build fingerprint must not appear at top level", root["fingerprint"])

        val ft = root["frameTelemetry"]!!.jsonObject
        assertEquals(0f, ft["cpuFrameMs"]!!.jsonPrimitive.float, 1e-4f)
        assertEquals(0f, ft["gpuFrameMs"]!!.jsonPrimitive.float, 1e-4f)
        assertEquals(0f, ft["jankPercent"]!!.jsonPrimitive.float, 1e-4f)

        val mdSanitized = SceneDiagnosticsFormatter.toMarkdown(snapshot)
        assertTrue(mdSanitized.contains("cpu=`0.00 ms`, gpu=`0.00 ms`"))
        assertTrue(mdSanitized.contains("(`0.00%`)"))

        val memory = ft["memory"]!!.jsonObject
        assertEquals(JsonNull, memory["nativePssMb"])
        assertEquals(JsonNull, memory["graphicsPssMb"])
        assertEquals(JsonNull, memory["totalPssMb"])

        val withoutFrameTelemetry = snapshot.copy(frameTelemetry = null)
        val mdWithout = SceneDiagnosticsFormatter.toMarkdown(withoutFrameTelemetry)
        assertFalse(mdWithout.contains("## Frame Pacing, Phase Splits & Memory Telemetry"))
        assertEquals(JsonNull, root["thermalGovernor"])
    }

    @Test
    fun `toJson exports thermalGovernor block with all required fields and sanitizes strings`() {
        val snapshot = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "Thermal Region",
            waterHeight = 20.0f,
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(135f, 128f, 24f),
            cameraMode = "ORBIT",
            fovDegrees = 60.0f,
            drawDistanceMeters = 128.0f,
            drawnCount = 12,
            inSightTotalCount = 14,
            regionObjectCount = 40,
            avatarsCount = 1,
            attachmentsCount = 2,
            particlesCount = 0,
            lightsCount = 1,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            filter = RenderDebugFilter(),
            thermalGovernor = ThermalGovernorTelemetry(
                budgetTier = "CONSERVE",
                emaFrameTimeMs = 24.5f,
                targetFrameTimeMs = 33.33f,
                thermalPressure = "THROTTLING",
                thermalHeadroom = 0.94f,
                thermalHeadroomTier = "THROTTLED",
                effectiveBatterySaver = true,
                androidGameMode = "BATTERY",
                preferPowerEfficiency = true,
                gpuOverloaded = true,
            ),
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val json = SceneDiagnosticsFormatter.toJson(snapshot)
        assertEquals("Thermal JSON export must be deterministic", json, SceneDiagnosticsFormatter.toJson(snapshot))

        val root = Json.parseToJsonElement(json).jsonObject
        val tg = root["thermalGovernor"]!!.jsonObject
        assertEquals("CONSERVE", tg["budgetTier"]!!.jsonPrimitive.content)
        assertEquals(24.5f, tg["emaFrameTimeMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(33.33f, tg["targetFrameTimeMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals("THROTTLING", tg["thermalPressure"]!!.jsonPrimitive.content)
        assertEquals(0.94f, tg["thermalHeadroom"]!!.jsonPrimitive.float, 0.001f)
        assertEquals("THROTTLED", tg["thermalHeadroomTier"]!!.jsonPrimitive.content)
        assertEquals("true", tg["effectiveBatterySaver"]!!.jsonPrimitive.content)
        assertEquals("BATTERY", tg["androidGameMode"]!!.jsonPrimitive.content)
        assertEquals("true", tg["preferPowerEfficiency"]!!.jsonPrimitive.content)
        assertEquals("true", tg["gpuOverloaded"]!!.jsonPrimitive.content)

        val markdown = SceneDiagnosticsFormatter.toMarkdown(snapshot)
        assertTrue(markdown.contains("## Thermal, Power & Frame Governor Telemetry"))
        assertTrue(markdown.contains("budgetTier=`CONSERVE`"))
        assertTrue(markdown.contains("preferPowerEfficiency=`true`"))

        // Non-finite / negative headroom serializes as null, and secrets in string fields are redacted.
        val sanitizedSnapshot = snapshot.copy(
            thermalGovernor = ThermalGovernorTelemetry(
                budgetTier = "BALANCED password=hiddenvalue",
                emaFrameTimeMs = Float.NaN,
                targetFrameTimeMs = 16.67f,
                thermalPressure = "ELEVATED",
                thermalHeadroom = Float.NaN,
                thermalHeadroomTier = "PRE_THROTTLE",
                effectiveBatterySaver = false,
                androidGameMode = "STANDARD",
                preferPowerEfficiency = true,
                gpuOverloaded = false,
            ),
        )
        val sanitizedJson = SceneDiagnosticsFormatter.toJson(sanitizedSnapshot, prettyPrint = false)
        assertFalse("Secrets in thermalGovernor strings must be redacted", sanitizedJson.contains("hiddenvalue"))
        val sanitizedTg = Json.parseToJsonElement(sanitizedJson).jsonObject["thermalGovernor"]!!.jsonObject
        assertEquals(JsonNull, sanitizedTg["thermalHeadroom"])
        assertEquals(0f, sanitizedTg["emaFrameTimeMs"]!!.jsonPrimitive.float, 0.001f)
    }

    @Test
    fun `toJson and toMarkdown export GPU source, simulator and network telemetry, and J2K decode telemetry with null defaults`() {
        val snapshot = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "Telemetry Region",
            waterHeight = 20.0f,
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(135f, 128f, 24f),
            cameraMode = "ORBIT",
            fovDegrees = 60.0f,
            drawDistanceMeters = 128.0f,
            drawnCount = 10,
            inSightTotalCount = 12,
            regionObjectCount = 50,
            avatarsCount = 2,
            attachmentsCount = 4,
            particlesCount = 0,
            lightsCount = 1,
            skyEnabled = true,
            cloudsActive = true,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            filter = RenderDebugFilter(),
            frameTelemetry = FramePerformanceTelemetry(
                fps = 60,
                targetFps = 60,
                meanFrameMs = 16.2f,
                p50FrameMs = 16.0f,
                p95FrameMs = 17.5f,
                p99FrameMs = 19.0f,
                jankFrames = 1,
                sampleCount = 60,
                gpuDurationMeanMs = 6.4f,
                gpuDurationP50Ms = 6.1f,
                gpuDurationP95Ms = 9.2f,
                gpuDurationSampleCount = 60,
                gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS,
            ),
            networkDiagnosticsTelemetry = app.linkpoint.core.diagnostics.NetworkDiagnosticsTelemetry(
                simFps = 44.9f,
                timeDilation = 0.99f,
                physicsFps = 45.0f,
                pingRttMs = 38L,
                packetLossRatio = 0.005f,
                packetsSentCount = 1_200L,
                packetsResentCount = 6L,
                packetsLostCount = 2L,
                activeAgents = 14,
                activeScripts = 320,
                eventQueueLatencyMs = 42L,
            ),
            textureDecodeTelemetry = app.linkpoint.core.diagnostics.TextureDecodeTelemetry(
                j2kDecodeCount = 50L,
                j2kMeanDecodeMs = 3.4f,
                j2kP95DecodeMs = 8.1f,
                j2kLastDecodeMs = 2.9f,
                j2kNativeDecodeCount = 45L,
                textureCacheHits = 85L,
                textureCacheMisses = 15L,
                textureCacheHitRate = 0.85f,
            ),
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val json = SceneDiagnosticsFormatter.toJson(snapshot)
        assertEquals("JSON must remain deterministic", json, SceneDiagnosticsFormatter.toJson(snapshot))

        val root = Json.parseToJsonElement(json).jsonObject
        val gpu = root["frameTelemetry"]!!.jsonObject["gpu"]!!.jsonObject
        assertEquals(6.4f, gpu["meanMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(6.1f, gpu["p50Ms"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(9.2f, gpu["p95Ms"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(60, gpu["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS, gpu["source"]!!.jsonPrimitive.content)

        val net = root["networkDiagnosticsTelemetry"]!!.jsonObject
        assertEquals(44.9f, net["simFps"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(0.99f, net["timeDilation"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(45.0f, net["physicsFps"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(38, net["pingRttMs"]!!.jsonPrimitive.int)
        assertEquals(0.005f, net["packetLossRatio"]!!.jsonPrimitive.float, 0.0001f)
        assertEquals(1_200, net["packetsSentCount"]!!.jsonPrimitive.int)
        assertEquals(6, net["packetsResentCount"]!!.jsonPrimitive.int)
        assertEquals(2, net["packetsLostCount"]!!.jsonPrimitive.int)
        assertEquals(14, net["activeAgents"]!!.jsonPrimitive.int)
        assertEquals(320, net["activeScripts"]!!.jsonPrimitive.int)
        assertEquals(42, net["eventQueueLatencyMs"]!!.jsonPrimitive.int)

        val tex = root["textureDecodeTelemetry"]!!.jsonObject
        assertEquals(50, tex["j2kDecodeCount"]!!.jsonPrimitive.int)
        assertEquals(3.4f, tex["j2kMeanDecodeMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(8.1f, tex["j2kP95DecodeMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(2.9f, tex["j2kLastDecodeMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(45, tex["j2kNativeDecodeCount"]!!.jsonPrimitive.int)
        assertEquals(85, tex["textureCacheHits"]!!.jsonPrimitive.int)
        assertEquals(15, tex["textureCacheMisses"]!!.jsonPrimitive.int)
        assertEquals(0.85f, tex["textureCacheHitRate"]!!.jsonPrimitive.float, 0.01f)

        val md = SceneDiagnosticsFormatter.toMarkdown(snapshot)
        assertTrue(md.contains("## Simulator & Network Telemetry"))
        assertTrue(md.contains("## JPEG 2000 Decode & Texture Cache Telemetry"))
        assertTrue(md.contains(FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS))
        assertTrue(md.contains("eventQueueLatency=`42 ms`"))
        assertTrue(md.contains("hitRate=`85.00%`"))

        // Unmeasured snapshot exports null for unmeasured telemetry fields.
        val unmeasured = snapshot.copy(
            frameTelemetry = FramePerformanceTelemetry(),
            networkDiagnosticsTelemetry = null,
            textureDecodeTelemetry = null,
        )
        val unmeasuredRoot = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(unmeasured, prettyPrint = false)).jsonObject
        val unmeasuredGpu = unmeasuredRoot["frameTelemetry"]!!.jsonObject["gpu"]!!.jsonObject
        assertEquals(JsonNull, unmeasuredGpu["meanMs"])
        assertEquals(JsonNull, unmeasuredGpu["p50Ms"])
        assertEquals(JsonNull, unmeasuredGpu["p95Ms"])
        assertEquals(0, unmeasuredGpu["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(JsonNull, unmeasuredGpu["source"])
        assertEquals(JsonNull, unmeasuredRoot["networkDiagnosticsTelemetry"])
        assertEquals(JsonNull, unmeasuredRoot["textureDecodeTelemetry"])
        assertEquals(JsonNull, unmeasuredRoot["uiFrameTelemetry"])

        // Separate Compose UI frame telemetry exports alongside 3D render-loop telemetry without cross-contamination.
        val withUiTelemetry = snapshot.copy(
            frameTelemetry = FramePerformanceTelemetry(
                fps = 60,
                targetFps = 60,
                meanFrameMs = 16.2f,
                cpuFrameMs = 5.5f,
                gpuFrameMs = 4.5f,
                p50FrameMs = 16.0f,
                p95FrameMs = 17.5f,
                p99FrameMs = 19.0f,
                jankFrames = 1,
                sampleCount = 60,
                uiToSwapMs = 0f,
                source = FramePerformanceTelemetry.SOURCE_RENDER_LOOP,
                gpuDurationMeanMs = 4.5f,
                gpuDurationP50Ms = 4.2f,
                gpuDurationP95Ms = 6.1f,
                gpuDurationSampleCount = 60,
                gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP,
            ),
            uiFrameTelemetry = app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry(
                cpuFrameMs = 3.2f,
                gpuFrameMs = 6.8f,
                p50FrameMs = 10.0f,
                p95FrameMs = 14.5f,
                p99FrameMs = 22.0f,
                uiToSwapMs = 8.4f,
                jankFrames = 2,
                sampleCount = 40,
                gpuDurationMeanMs = 6.8f,
                gpuDurationP50Ms = 6.5f,
                gpuDurationP95Ms = 9.4f,
                gpuDurationSampleCount = 40,
                gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS,
            ),
        )
        val separatedJson = SceneDiagnosticsFormatter.toJson(withUiTelemetry, prettyPrint = false)
        val separatedRoot = Json.parseToJsonElement(separatedJson).jsonObject
        val separated3d = separatedRoot["frameTelemetry"]!!.jsonObject
        assertEquals(FramePerformanceTelemetry.SOURCE_RENDER_LOOP, separated3d["source"]!!.jsonPrimitive.content)
        assertEquals(16.0f, separated3d["percentiles"]!!.jsonObject["p50Ms"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(0f, separated3d["uiToSwapMs"]!!.jsonPrimitive.float, 0.01f)
        val separatedUi = separatedRoot["uiFrameTelemetry"]!!.jsonObject
        assertEquals(FramePerformanceTelemetry.SOURCE_FRAME_METRICS, separatedUi["source"]!!.jsonPrimitive.content)
        assertEquals(3.2f, separatedUi["cpuFrameMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(6.8f, separatedUi["gpuFrameMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(10.0f, separatedUi["percentiles"]!!.jsonObject["p50Ms"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(14.5f, separatedUi["percentiles"]!!.jsonObject["p95Ms"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(22.0f, separatedUi["percentiles"]!!.jsonObject["p99Ms"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(8.4f, separatedUi["uiToSwapMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(2, separatedUi["jankFrames"]!!.jsonPrimitive.int)
        assertEquals(40, separatedUi["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(5.0f, separatedUi["jankPercent"]!!.jsonPrimitive.float, 0.01f)
        val separatedUiGpu = separatedUi["gpu"]!!.jsonObject
        assertEquals(6.8f, separatedUiGpu["meanMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(6.5f, separatedUiGpu["p50Ms"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(9.4f, separatedUiGpu["p95Ms"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(40, separatedUiGpu["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS, separatedUiGpu["source"]!!.jsonPrimitive.content)

        val separatedMd = SceneDiagnosticsFormatter.toMarkdown(withUiTelemetry)
        assertTrue(separatedMd.contains("source=`render_loop`"))
        assertTrue(separatedMd.contains("- **Compose UI Frame Pacing:**"))
        assertTrue(separatedMd.contains("uiToSwap=`8.40 ms`"))
        assertTrue(separatedMd.contains("source=`frame_metrics`"))

        // ViewerSession exposes eventQueueLatencyMs as null when unmeasured and non-null once recorded.
        val sessionScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
        try {
            val session = createTestViewerSession(
                http = object : app.linkpoint.core.net.Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): app.linkpoint.core.net.HttpResponse = app.linkpoint.core.net.HttpResponse(404, ByteArray(0))

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): app.linkpoint.core.net.HttpResponse = app.linkpoint.core.net.HttpResponse(404, ByteArray(0))
                },
                scope = sessionScope,
            )
            assertNull(session.eventQueueLatencyMs)
            session.recordEventQueueLatencyForTest(42L)
            assertEquals(42L, session.eventQueueLatencyMs)
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun `toJson and toMarkdown serialize asset streamer network and sim telemetry with null backward compatibility`() {
        val populated = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "Telemetry Region",
            waterHeight = 20.0f,
            cameraEye = Vec3.ZERO,
            cameraLookAt = Vec3(0f, 1f, 0f),
            cameraMode = "ORBIT",
            fovDegrees = 60.0f,
            drawDistanceMeters = 64.0f,
            drawnCount = 10,
            inSightTotalCount = 12,
            regionObjectCount = 50,
            avatarsCount = 2,
            attachmentsCount = 1,
            particlesCount = 0,
            lightsCount = 1,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            filter = RenderDebugFilter(),
            assetTelemetry = AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(
                    ramHits = 80,
                    diskHits = 15,
                    misses = 5,
                    httpErrors = 1,
                    activeHttpRequests = 2,
                    pending = 3,
                    decodeCount = 10,
                    decodeAvgMs = 4.5f,
                    decodeMaxMs = 12.0f,
                    decodeLastMs = 3.2f,
                ),
                meshes = AssetFetcherTelemetry(
                    ramHits = 40,
                    diskHits = 8,
                    misses = 2,
                    decodeCount = 5,
                    decodeAvgMs = 2.1f,
                    decodeMaxMs = 6.0f,
                    decodeLastMs = 1.9f,
                ),
                materials = AssetFetcherTelemetry(
                    ramHits = 20,
                    diskHits = 4,
                    misses = 1,
                    decodeCount = 4,
                    decodeAvgMs = 0.8f,
                    decodeMaxMs = 1.5f,
                    decodeLastMs = 0.7f,
                ),
            ),
            streamerStats = TextureStreamerTelemetry(
                queuedCount = 7,
                activeCount = 2,
                readyForGpuCount = 14,
                readyForGpuBytes = 4L * 1024L * 1024L,
                failedStreams = 1,
                asyncStreamsCompleted = 42,
            ),
            networkTelemetry = NetworkTelemetry(
                udpInKbps = 128.4f,
                udpOutKbps = 24.6f,
                packetsSent = 500,
                packetsReceived = 800,
                packetsResent = 4,
                packetsLost = 1,
                packetLossRatio = 0.002f,
                windowPacketLossRatio = 0.01f,
                bytesOut = 50_000,
                bytesIn = 240_000,
                pingRttMs = 48,
                eventQueuePollCount = 12,
                eventQueueLastPollMs = 140,
                eventQueueAvgPollMs = 185.5f,
                eventQueueMaxPollMs = 420,
                eventQueueIdleTimeouts = 5,
                eventQueueErrorPollCount = 2,
            ),
            simTelemetry = SimTelemetry(
                timeDilation = 0.99f,
                simFps = 44.8f,
                physicsFps = 45.0f,
                activeAgents = 18,
                activeScripts = 320,
                pingRttMs = 48,
                updatedAtMs = 1_735_000_000_000L,
            ),
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val json = SceneDiagnosticsFormatter.toJson(populated, prettyPrint = false)
        val root = Json.parseToJsonElement(json).jsonObject
        val assetJson = root["assetTelemetry"]!!.jsonObject
        assertEquals(80, assetJson["textures"]!!.jsonObject["ramHits"]!!.jsonPrimitive.int)
        assertEquals(4.5f, assetJson["textures"]!!.jsonObject["decodeAvgMs"]!!.jsonPrimitive.float, 0.01f)
        val streamerJson = root["streamerStats"]!!.jsonObject
        assertEquals(7, streamerJson["queuedCount"]!!.jsonPrimitive.int)
        assertEquals(42, streamerJson["asyncStreamsCompleted"]!!.jsonPrimitive.int)
        val netJson = root["networkTelemetry"]!!.jsonObject
        assertEquals(128.4f, netJson["udpInKbps"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(48, netJson["pingRttMs"]!!.jsonPrimitive.int)
        assertEquals(12, netJson["eventQueuePollCount"]!!.jsonPrimitive.int)
        assertEquals(420, netJson["eventQueueMaxPollMs"]!!.jsonPrimitive.int)
        assertEquals(5, netJson["eventQueueIdleTimeouts"]!!.jsonPrimitive.int)
        assertEquals(2, netJson["eventQueueErrorPollCount"]!!.jsonPrimitive.int)
        val simJson = root["simTelemetry"]!!.jsonObject
        assertEquals(44.8f, simJson["simFps"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(18, simJson["activeAgents"]!!.jsonPrimitive.int)

        val md = SceneDiagnosticsFormatter.toMarkdown(populated)
        assertTrue(md.contains("Asset Pipeline"))
        assertTrue(md.contains("Texture Streamer"))
        assertTrue(md.contains("Network & Simulator"))
        assertTrue(md.contains("polls=`12`"))
        assertTrue(md.contains("idleTimeouts=`5`"))
        assertTrue(md.contains("errorPolls=`2`"))

        val nullCompat = populated.copy(
            assetTelemetry = null,
            streamerStats = null,
            networkTelemetry = null,
            simTelemetry = null,
        )
        val nullJson = SceneDiagnosticsFormatter.toJson(nullCompat, prettyPrint = false)
        val nullRoot = Json.parseToJsonElement(nullJson).jsonObject
        assertTrue(nullRoot["assetTelemetry"] == null || nullRoot["assetTelemetry"] == JsonNull)
        assertTrue(nullRoot["streamerStats"] == null || nullRoot["streamerStats"] == JsonNull)
        assertTrue(nullRoot["networkTelemetry"] == null || nullRoot["networkTelemetry"] == JsonNull)
        assertTrue(nullRoot["simTelemetry"] == null || nullRoot["simTelemetry"] == JsonNull)

        val nullMd = SceneDiagnosticsFormatter.toMarkdown(nullCompat)
        assertFalse(nullMd.contains("## Asset Pipeline"))
        assertFalse(nullMd.contains("## Texture Streamer"))
        assertFalse(nullMd.contains("## Network & Simulator"))
    }

    @Test
    fun `json and markdown include asset http fetch latency and all 6 sim subsystem times`() {
        val snap = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "Latency Test",
            waterHeight = 20.0f,
            cameraEye = Vec3.ZERO,
            cameraLookAt = Vec3(0f, 1f, 0f),
            cameraMode = "ORBIT",
            fovDegrees = 60.0f,
            drawDistanceMeters = 64.0f,
            drawnCount = 10,
            inSightTotalCount = 12,
            regionObjectCount = 50,
            avatarsCount = 2,
            attachmentsCount = 1,
            particlesCount = 0,
            lightsCount = 1,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            filter = RenderDebugFilter(),
            assetTelemetry = AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(
                    httpFetchCount = 12,
                    httpFetchAvgMs = 41.5f,
                    httpFetchMaxMs = 95.2f,
                    httpFetchLastMs = 28.4f,
                ),
                meshes = AssetFetcherTelemetry(
                    httpFetchCount = 4,
                    httpFetchAvgMs = 22.0f,
                    httpFetchMaxMs = 34.5f,
                    httpFetchLastMs = 19.1f,
                ),
                materials = AssetFetcherTelemetry(
                    httpFetchCount = 2,
                    httpFetchAvgMs = 14.2f,
                    httpFetchMaxMs = 18.0f,
                    httpFetchLastMs = 10.4f,
                ),
            ),
            simTelemetry = SimTelemetry(
                timeDilation = 0.98f,
                simFps = 44.5f,
                physicsFps = 45.0f,
                activeAgents = 14,
                activeScripts = 210,
                pingRttMs = 52L,
                updatedAtMs = 1_735_000_000_000L,
                frameTimeMs = 22.3f,
                netTimeMs = 1.4f,
                physicsTimeMs = 3.6f,
                scriptsTimeMs = 9.8f,
                agentTimeMs = 2.5f,
                imageTimeMs = 1.1f,
                simObjects = 4321,
                activeObjects = 87,
                spareTimeMs = 3.25f,
                sleepTimeMs = 0.65f,
                scriptIps = 12450.5f,
                inPps = 312.4f,
                outPps = 489.75f,
            ),
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val root = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(snap, prettyPrint = false)).jsonObject
        val texJson = root["assetTelemetry"]!!.jsonObject["textures"]!!.jsonObject
        assertEquals(12, texJson["httpFetchCount"]!!.jsonPrimitive.int)
        assertEquals(41.5f, texJson["httpFetchAvgMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(95.2f, texJson["httpFetchMaxMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(28.4f, texJson["httpFetchLastMs"]!!.jsonPrimitive.float, 0.01f)
        val simJson = root["simTelemetry"]!!.jsonObject
        assertEquals(4321, simJson["simObjects"]!!.jsonPrimitive.int)
        assertEquals(87, simJson["activeObjects"]!!.jsonPrimitive.int)
        assertEquals(3.25f, simJson["spareTimeMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(0.65f, simJson["sleepTimeMs"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(12450.5f, simJson["scriptIps"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(312.4f, simJson["inPps"]!!.jsonPrimitive.float, 0.01f)
        assertEquals(489.75f, simJson["outPps"]!!.jsonPrimitive.float, 0.01f)

        val md = SceneDiagnosticsFormatter.toMarkdown(snap)
        assertTrue(md.contains("tex=`avg 41.50 ms / max 95.20 ms / last 28.40 ms` (n=12)"))
        assertTrue(md.contains("mesh=`avg 22.00 ms / max 34.50 ms / last 19.10 ms` (n=4)"))
        assertTrue(md.contains("mat=`avg 14.20 ms / max 18.00 ms / last 10.40 ms` (n=2)"))
        assertTrue(md.contains("Simulator Times"))
        assertTrue(md.contains("frame=`22.30 ms`"))
        assertTrue(md.contains("net=`1.40 ms`"))
        assertTrue(md.contains("physics=`3.60 ms`"))
        assertTrue(md.contains("scripts=`9.80 ms`"))
        assertTrue(md.contains("agent=`2.50 ms`"))
        assertTrue(md.contains("image=`1.10 ms`"))
        assertTrue(md.contains("spare=`3.25 ms`"))
        assertTrue(md.contains("sleep=`0.65 ms`"))
        assertTrue(md.contains("Simulator Load & Packets"))
        assertTrue(md.contains("simObjects=`4321`"))
        assertTrue(md.contains("activeObjects=`87`"))
        assertTrue(md.contains("scriptIps=`12450.50`"))
        assertTrue(md.contains("inPps=`312.40`"))
        assertTrue(md.contains("outPps=`489.75`"))

        val nullFieldsSnap = snap.copy(
            simTelemetry = SimTelemetry(
                timeDilation = 0.99f,
                simFps = 45.0f,
                updatedAtMs = 1_735_000_000_000L,
            ),
        )
        val nullSimJson = Json.parseToJsonElement(
            SceneDiagnosticsFormatter.toJson(nullFieldsSnap, prettyPrint = false),
        ).jsonObject["simTelemetry"]!!.jsonObject
        assertEquals(JsonNull, nullSimJson["simObjects"])
        assertEquals(JsonNull, nullSimJson["activeObjects"])
        assertEquals(JsonNull, nullSimJson["spareTimeMs"])
        assertEquals(JsonNull, nullSimJson["sleepTimeMs"])
        assertEquals(JsonNull, nullSimJson["scriptIps"])
        assertEquals(JsonNull, nullSimJson["inPps"])
        assertEquals(JsonNull, nullSimJson["outPps"])

        val nullFieldsMd = SceneDiagnosticsFormatter.toMarkdown(nullFieldsSnap)
        assertTrue(nullFieldsMd.contains("spare=`—`, sleep=`—`"))
        assertTrue(
            nullFieldsMd.contains(
                "- **Simulator Load & Packets:** simObjects=`—`, activeObjects=`—`, " +
                    "scriptIps=`—`, inPps=`—`, outPps=`—`",
            ),
        )

        val nonFiniteSnap = snap.copy(
            simTelemetry = SimTelemetry(
                timeDilation = 0.99f,
                simFps = 45.0f,
                updatedAtMs = 1_735_000_000_000L,
                simObjects = 100,
                activeObjects = 10,
                spareTimeMs = Float.NaN,
                sleepTimeMs = Float.POSITIVE_INFINITY,
                scriptIps = Float.NEGATIVE_INFINITY,
                inPps = Float.NaN,
                outPps = Float.POSITIVE_INFINITY,
            ),
        )
        val nonFiniteJsonStr = SceneDiagnosticsFormatter.toJson(nonFiniteSnap, prettyPrint = false)
        assertFalse(nonFiniteJsonStr.contains("NaN"))
        assertFalse(nonFiniteJsonStr.contains("Infinity"))
        val nonFiniteSimJson = Json.parseToJsonElement(nonFiniteJsonStr).jsonObject["simTelemetry"]!!.jsonObject
        assertEquals(100, nonFiniteSimJson["simObjects"]!!.jsonPrimitive.int)
        assertEquals(10, nonFiniteSimJson["activeObjects"]!!.jsonPrimitive.int)
        assertEquals(JsonNull, nonFiniteSimJson["spareTimeMs"])
        assertEquals(JsonNull, nonFiniteSimJson["sleepTimeMs"])
        assertEquals(JsonNull, nonFiniteSimJson["scriptIps"])
        assertEquals(JsonNull, nonFiniteSimJson["inPps"])
        assertEquals(JsonNull, nonFiniteSimJson["outPps"])

        val nonFiniteMd = SceneDiagnosticsFormatter.toMarkdown(nonFiniteSnap)
        assertFalse(nonFiniteMd.contains("NaN"))
        assertFalse(nonFiniteMd.contains("Infinity"))
        assertTrue(nonFiniteMd.contains("spare=`—`, sleep=`—`"))
        assertTrue(
            nonFiniteMd.contains(
                "- **Simulator Load & Packets:** simObjects=`100`, activeObjects=`10`, " +
                    "scriptIps=`—`, inPps=`—`, outPps=`—`",
            ),
        )
    }

    @Test
    fun `diagnostics trace section balances begin and end even when block throws`() {
        val events = mutableListOf<String>()
        val prevBegin = DiagnosticsTrace.beginSection
        val prevEnd = DiagnosticsTrace.endSection
        try {
            DiagnosticsTrace.beginSection = { name -> events += "begin:$name" }
            DiagnosticsTrace.endSection = { events += "end" }

            val result = DiagnosticsTrace.section("Linkpoint.Test") { 42 }
            assertEquals(42, result)
            assertEquals(listOf("begin:Linkpoint.Test", "end"), events)

            events.clear()
            var threw = false
            try {
                val _ = DiagnosticsTrace.section("Linkpoint.Throw") {
                    throw IllegalStateException("boom")
                }
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue(threw)
            assertEquals(listOf("begin:Linkpoint.Throw", "end"), events)
        } finally {
            DiagnosticsTrace.beginSection = prevBegin
            DiagnosticsTrace.endSection = prevEnd
        }
    }

    @Test
    fun `formatter serializes additive rate metrics and coalesced joins in json and markdown`() {
        val snap = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "RateMetricSim",
            waterHeight = 20.0f,
            cameraEye = Vec3(128f, 128f, 30f),
            cameraLookAt = Vec3(128f, 138f, 30f),
            cameraMode = "ORBIT",
            fovDegrees = 60.0f,
            drawDistanceMeters = 128.0f,
            drawnCount = 0,
            inSightTotalCount = 0,
            regionObjectCount = 0,
            avatarsCount = 0,
            attachmentsCount = 0,
            particlesCount = 0,
            lightsCount = 0,
            skyEnabled = false,
            cloudsActive = false,
            starsActive = false,
            terrainActive = false,
            waterActive = false,
            filter = RenderDebugFilter(),
            networkTelemetry = NetworkTelemetry(
                packetsSent = 100L,
                packetsReceived = 95L,
                packetsResent = 10L,
                packetLossRatio = 0.10f,
                windowPacketLossRatio = 0.04f,
                windowResendRate = 0.05f,
            ),
            assetTelemetry = AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(
                    ramHits = 12L,
                    diskHits = 4L,
                    misses = 4L,
                    coalescedJoins = 7L,
                    windowHttpErrorRate = 0.125f,
                    windowHttpRequests = 16L,
                    windowHttpErrors = 2L,
                ),
            ),
            textureDecodeTelemetry = app.linkpoint.core.diagnostics.TextureDecodeTelemetry(
                j2kDecodeCount = 10L,
                j2kDecodeMegapixelsPerSec = 14.5f,
                j2kDecodeMegabytesPerSec = 42.25f,
                textureCacheHits = 16L,
                textureCacheMisses = 4L,
            ),
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val root = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(snap, prettyPrint = false)).jsonObject
        val netJson = root["networkTelemetry"]!!.jsonObject
        assertEquals(0.05f, netJson["windowResendRate"]!!.jsonPrimitive.float, 1e-4f)
        assertEquals(0.04f, netJson["windowPacketLossRatio"]!!.jsonPrimitive.float, 1e-4f)
        assertEquals(0.10f, netJson["packetLossRatio"]!!.jsonPrimitive.float, 1e-4f)

        val assetJson = root["assetTelemetry"]!!.jsonObject
        assertEquals(0.125f, assetJson["windowHttpErrorRate"]!!.jsonPrimitive.float, 1e-4f)
        val texAssetJson = assetJson["textures"]!!.jsonObject
        assertEquals(7, texAssetJson["coalescedJoins"]!!.jsonPrimitive.int)
        assertEquals(0.125f, texAssetJson["windowHttpErrorRate"]!!.jsonPrimitive.float, 1e-4f)

        val decodeJson = root["textureDecodeTelemetry"]!!.jsonObject
        assertEquals(14.5f, decodeJson["j2kDecodeMegapixelsPerSec"]!!.jsonPrimitive.float, 1e-3f)
        assertEquals(42.25f, decodeJson["j2kDecodeMegabytesPerSec"]!!.jsonPrimitive.float, 1e-3f)

        val md = SceneDiagnosticsFormatter.toMarkdown(snap)
        assertTrue("Markdown should include windowed resend rate", md.contains("resendRateWindow=`5.00%`"))
        assertTrue("Markdown should include HTTP error rate", md.contains("windowErrRate=`12.50%`"))
        assertTrue("Markdown should include J2K MP/s", md.contains("14.50 MP/s"))
        assertTrue("Markdown should include J2K MB/s", md.contains("42.25 MB/s"))
    }

    @Test
    fun `diagnostics trace section skips begin and end when isEnabled returns false`() {
        val events = mutableListOf<String>()
        val prevEnabled = DiagnosticsTrace.isEnabled
        val prevBegin = DiagnosticsTrace.beginSection
        val prevEnd = DiagnosticsTrace.endSection
        try {
            assertTrue("DiagnosticsTrace.isEnabled must default to true in :core", prevEnabled())
            DiagnosticsTrace.isEnabled = { false }
            DiagnosticsTrace.beginSection = { name -> events += "begin:$name" }
            DiagnosticsTrace.endSection = { events += "end" }

            val result = DiagnosticsTrace.section("Linkpoint.Disabled") { 99 }
            assertEquals(99, result)
            assertTrue("Expected zero trace events when disabled, got $events", events.isEmpty())

            DiagnosticsTrace.isEnabled = { true }
            val enabledResult = DiagnosticsTrace.section("Linkpoint.Enabled") { 100 }
            assertEquals(100, enabledResult)
            assertEquals(listOf("begin:Linkpoint.Enabled", "end"), events)
        } finally {
            DiagnosticsTrace.isEnabled = prevEnabled
            DiagnosticsTrace.beginSection = prevBegin
            DiagnosticsTrace.endSection = prevEnd
        }
    }

    @Test
    fun `markdown includes compose ui gpu p50 coalescedJoins and sculpts http fetch latency`() {
        val snap = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "ParitySim",
            waterHeight = 20.0f,
            cameraEye = Vec3(128f, 128f, 30f),
            cameraLookAt = Vec3(128f, 138f, 30f),
            cameraMode = "ORBIT",
            fovDegrees = 60.0f,
            drawDistanceMeters = 128.0f,
            drawnCount = 1,
            inSightTotalCount = 1,
            regionObjectCount = 1,
            avatarsCount = 0,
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
                backendLabel = "Filament",
                maxRenderScalePercent = 90,
                skipFrameIdleCount = 3L,
                skipFrameSpuriousCount = 1L,
                skipFrameDisplayStuffedCount = 2L,
                skipFrameReclaimMemoryCount = 4L,
            ),
            uiFrameTelemetry = app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry(
                cpuFrameMs = 3.1f,
                gpuFrameMs = 5.4f,
                p50FrameMs = 9.0f,
                p95FrameMs = 14.0f,
                p99FrameMs = 18.0f,
                uiToSwapMs = 7.5f,
                jankFrames = 1,
                sampleCount = 30,
                gpuDurationMeanMs = 5.4f,
                gpuDurationP50Ms = 5.1f,
                gpuDurationP95Ms = 8.2f,
                gpuDurationSampleCount = 30,
                gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS,
            ),
            assetTelemetry = AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(coalescedJoins = 5L),
                meshes = AssetFetcherTelemetry(coalescedJoins = 3L),
                materials = AssetFetcherTelemetry(coalescedJoins = 2L),
                sculpts = AssetFetcherTelemetry(
                    coalescedJoins = 4L,
                    httpFetchCount = 6L,
                    httpFetchAvgMs = 12.5f,
                    httpFetchMaxMs = 24.0f,
                    httpFetchLastMs = 9.25f,
                ),
            ),
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val md = SceneDiagnosticsFormatter.toMarkdown(snap)
        assertTrue(
            "Markdown must include Compose UI GPU p50",
            md.contains("gpuDuration=`mean 5.40 ms / p50 5.10 ms / p95 8.20 ms`"),
        )
        assertTrue(
            "Markdown must include total and per-fetcher coalescedJoins",
            md.contains("coalescedJoins=`14` (tex=5, mesh=3, mat=2, sculpt=4)"),
        )
        assertTrue(
            "Markdown must include sculpts HTTP fetch latency",
            md.contains("sculpt=`avg 12.50 ms / max 24.00 ms / last 9.25 ms` (n=6)"),
        )
        assertTrue(
            "Markdown must render unmeasured pipeline toggles as em-dash",
            md.contains("**Post-Processing:** `—` · **Tone Mapping:** `—`"),
        )
        assertTrue(
            "Markdown must render skip-frame counters",
            md.contains("idle=`3`, spurious=`1`, displayStuffed=`2`, reclaimMemory=`4`"),
        )

        val root = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(snap, prettyPrint = false)).jsonObject
        val pipelineJson = root["pipeline"]!!.jsonObject
        assertEquals("Filament", pipelineJson["backendLabel"]!!.jsonPrimitive.content)
        assertEquals(90, pipelineJson["maxRenderScalePercent"]!!.jsonPrimitive.int)
        assertEquals(3L, pipelineJson["skipFrameIdleCount"]!!.jsonPrimitive.content.toLong())
        assertEquals(1L, pipelineJson["skipFrameSpuriousCount"]!!.jsonPrimitive.content.toLong())
        assertEquals(2L, pipelineJson["skipFrameDisplayStuffedCount"]!!.jsonPrimitive.content.toLong())
        assertEquals(4L, pipelineJson["skipFrameReclaimMemoryCount"]!!.jsonPrimitive.content.toLong())
        assertTrue(pipelineJson["postProcessingEnabled"] is kotlinx.serialization.json.JsonNull)
        assertTrue(pipelineJson["bloomEnabled"] is kotlinx.serialization.json.JsonNull)
    }

    @Test
    fun `json export includes aggregate asset pipeline totals and streamer worker pool sizing`() {
        val snap = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "ParitySim",
            waterHeight = 20.0f,
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(128f, 132f, 25f),
            cameraMode = "ORBIT",
            fovDegrees = 60f,
            drawDistanceMeters = 128.0f,
            drawnCount = 10,
            inSightTotalCount = 10,
            regionObjectCount = 10,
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
            assetTelemetry = AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(
                    ramHits = 10L,
                    diskHits = 4L,
                    misses = 3L,
                    coalescedJoins = 5L,
                    httpErrors = 1L,
                ),
                meshes = AssetFetcherTelemetry(
                    ramHits = 6L,
                    diskHits = 2L,
                    misses = 1L,
                    coalescedJoins = 2L,
                    httpErrors = 0L,
                ),
                materials = AssetFetcherTelemetry(
                    ramHits = 3L,
                    diskHits = 1L,
                    misses = 0L,
                    coalescedJoins = 1L,
                    httpErrors = 2L,
                ),
                sculpts = AssetFetcherTelemetry(
                    ramHits = 1L,
                    diskHits = 0L,
                    misses = 2L,
                    coalescedJoins = 4L,
                    httpErrors = 1L,
                ),
            ),
            streamerStats = TextureStreamerTelemetry(
                queuedCount = 3,
                activeCount = 2,
                readyForGpuCount = 5,
                readyForGpuBytes = 1_048_576L,
                asyncStreamsCompleted = 12L,
                asyncPrefetchesCompleted = 4L,
                failedStreams = 1L,
                workerPoolCoreSize = 2,
                workerPoolMaxSize = 4,
            ),
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val root = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(snap, prettyPrint = false)).jsonObject
        val assetJson = root["assetTelemetry"]!!.jsonObject
        assertEquals(20L, assetJson["totalRamHits"]!!.jsonPrimitive.content.toLong())
        assertEquals(7L, assetJson["totalDiskHits"]!!.jsonPrimitive.content.toLong())
        assertEquals(6L, assetJson["totalMisses"]!!.jsonPrimitive.content.toLong())
        assertEquals(12L, assetJson["totalCoalescedJoins"]!!.jsonPrimitive.content.toLong())
        assertEquals(4L, assetJson["totalHttpErrors"]!!.jsonPrimitive.content.toLong())

        val streamerJson = root["streamerStats"]!!.jsonObject
        assertEquals(2, streamerJson["workerPoolCoreSize"]!!.jsonPrimitive.int)
        assertEquals(4, streamerJson["workerPoolMaxSize"]!!.jsonPrimitive.int)
    }

    @Test
    fun `json and markdown formatters export http asset bandwidth, raw texture cache hits, and capped avatar complexity summary`() {
        val selfId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000001")
        val reports = (1..7).associate { idx ->
            val id = java.util.UUID.fromString("00000000-0000-0000-0000-00000000000$idx")
            id to app.linkpoint.core.scene.AvatarComplexityReport(
                avatarId = id,
                localId = idx.toLong(),
                score = idx * 30_000,
                attachmentCount = idx * 2,
                triangleEstimate = idx * 10_000,
                isJellyDoll = idx >= 6,
                isCrasherSpike = idx == 7,
            )
        }
        val selfReport = reports[selfId]
        val arcSummary = app.linkpoint.core.diagnostics.AvatarComplexitySummary.fromReports(
            nearbyReports = reports,
            selfReport = selfReport,
            maxComplexityLimit = 120_000,
        )!!

        assertEquals(7, arcSummary.nearbyAvatarCount)
        assertEquals(840_000L, arcSummary.totalNearbyArc)
        assertEquals(30_000, arcSummary.selfArc)
        assertEquals(2, arcSummary.jellyDollCount)
        assertEquals(3, arcSummary.overLimitCount) // scores 150k, 180k, 210k > 120k
        assertEquals(120_000, arcSummary.maxComplexityLimit)
        assertEquals(5, arcSummary.topHeaviestAvatars.size)
        assertEquals(210_000, arcSummary.topHeaviestAvatars.first().score)
        assertEquals(90_000, arcSummary.topHeaviestAvatars.last().score)
        assertTrue(arcSummary.topHeaviestAvatars.first().isCrasherSpike)
        assertTrue(arcSummary.topHeaviestAvatars.first().isJellyDoll)
        assertTrue(arcSummary.topHeaviestAvatars.first().isOverLimit)

        val snap = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "BandwidthRegion",
            waterHeight = 20.0f,
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(128f, 132f, 25f),
            cameraMode = "ORBIT",
            fovDegrees = 60f,
            drawDistanceMeters = 128.0f,
            drawnCount = 10,
            inSightTotalCount = 10,
            regionObjectCount = 10,
            avatarsCount = 7,
            attachmentsCount = 28,
            particlesCount = 0,
            lightsCount = 0,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            filter = RenderDebugFilter(),
            assetTelemetry = AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(
                    ramHits = 10L,
                    diskHits = 4L,
                    rawRamHits = 6L,
                    rawDiskHits = 3L,
                    misses = 9L,
                    httpBytesIn = 512_000L,
                    httpInKbps = 409.6f,
                ),
                meshes = AssetFetcherTelemetry(
                    ramHits = 5L,
                    httpBytesIn = 128_000L,
                    httpInKbps = 102.4f,
                ),
            ),
            avatarComplexity = arcSummary,
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val root = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(snap, prettyPrint = false)).jsonObject
        val assetJson = root["assetTelemetry"]!!.jsonObject
        assertEquals(640_000L, assetJson["totalHttpBytesIn"]!!.jsonPrimitive.content.toLong())
        assertEquals(512.0f, assetJson["totalHttpInKbps"]!!.jsonPrimitive.float, 0.1f)
        val texJson = assetJson["textures"]!!.jsonObject
        assertEquals(6L, texJson["rawRamHits"]!!.jsonPrimitive.content.toLong())
        assertEquals(3L, texJson["rawDiskHits"]!!.jsonPrimitive.content.toLong())
        assertEquals(512_000L, texJson["httpBytesIn"]!!.jsonPrimitive.content.toLong())
        assertEquals(409.6f, texJson["httpInKbps"]!!.jsonPrimitive.float, 0.1f)

        val arcJson = root["avatarComplexity"]!!.jsonObject
        assertEquals(7, arcJson["nearbyAvatarCount"]!!.jsonPrimitive.int)
        assertEquals(840_000L, arcJson["totalNearbyArc"]!!.jsonPrimitive.content.toLong())
        assertEquals(30_000, arcJson["selfArc"]!!.jsonPrimitive.int)
        assertEquals(2, arcJson["jellyDollCount"]!!.jsonPrimitive.int)
        assertEquals(3, arcJson["overLimitCount"]!!.jsonPrimitive.int)
        assertEquals(120_000, arcJson["maxComplexityLimit"]!!.jsonPrimitive.int)
        val topArray = arcJson["topHeaviestAvatars"] as kotlinx.serialization.json.JsonArray
        assertEquals(5, topArray.size)

        val fullMd = SceneDiagnosticsFormatter.toFullSceneMarkdown(snap)
        assertTrue("Expected HTTP asset bandwidth in full scene markdown", fullMd.contains("512.00 kbps"))
        assertTrue("Expected ARC summary in full scene markdown", fullMd.contains("Avatar Complexity (ARC)"))
        assertTrue("Expected JellyDoll count in full scene markdown", fullMd.contains("2"))
    }

    @Test
    fun `frameTelemetry serializes distinct Filament and GLES GPU duration sources`() {
        val sources = setOf(
            FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
            FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP,
            FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS,
        )
        assertEquals(4, sources.size)

        for (source in listOf(
            FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
        )) {
            val snap = SceneDiagnosticsSnapshot(
                regionName = "GpuSourceRegion",
                cameraEye = Vec3(128f, 128f, 25f),
                cameraLookAt = Vec3(128f, 138f, 25f),
                cameraMode = "ORBIT",
                fovDegrees = 60f,
                drawDistanceMeters = 128f,
                waterHeight = 20f,
                drawnCount = 10,
                inSightTotalCount = 10,
                regionObjectCount = 10,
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
                frameTelemetry = FramePerformanceTelemetry(
                    fps = 60,
                    targetFps = 60,
                    meanFrameMs = 16.0f,
                    cpuFrameMs = 5.0f,
                    gpuFrameMs = 6.5f,
                    p50FrameMs = 16.0f,
                    p95FrameMs = 17.0f,
                    p99FrameMs = 18.0f,
                    jankFrames = 0,
                    sampleCount = 60,
                    gpuDurationMeanMs = 6.5f,
                    gpuDurationP50Ms = 6.0f,
                    gpuDurationP95Ms = 9.0f,
                    gpuDurationSampleCount = 60,
                    gpuDurationSource = source,
                ),
                materialStatuses = emptyList(),
                objects = emptyList(),
            )
            val root = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(snap, prettyPrint = false)).jsonObject
            val gpuObj = root["frameTelemetry"]!!.jsonObject["gpu"]!!.jsonObject
            assertEquals(source, gpuObj["source"]!!.jsonPrimitive.content)
            val markdown = SceneDiagnosticsFormatter.toMarkdown(snap)
            assertTrue("Expected markdown to contain GPU source $source", markdown.contains(source))
        }
    }

    @Test
    fun `asset fetcher and pipeline telemetry hit rates include raw ram and disk hits`() {
        val emptyFetcher = AssetFetcherTelemetry()
        assertNull(emptyFetcher.ramHitRate)
        assertNull(emptyFetcher.diskHitRate)
        assertNull(emptyFetcher.overallCacheHitRate)

        val emptyPipeline = AssetPipelineTelemetry()
        assertNull(emptyPipeline.ramHitRate)
        assertNull(emptyPipeline.diskHitRate)
        assertNull(emptyPipeline.overallCacheHitRate)

        val textures = AssetFetcherTelemetry(
            ramHits = 2L,
            diskHits = 1L,
            rawRamHits = 3L,
            rawDiskHits = 2L,
            misses = 2L,
        )
        // Effective RAM hits = 5, effective disk hits = 3, misses = 2, total = 10.
        assertEquals(0.5f, textures.ramHitRate!!, 1e-4f)
        assertEquals(0.6f, textures.diskHitRate!!, 1e-4f)
        assertEquals(0.8f, textures.overallCacheHitRate!!, 1e-4f)

        val rawOnly = AssetFetcherTelemetry(rawRamHits = 2L, rawDiskHits = 1L, misses = 1L)
        assertEquals(0.5f, rawOnly.ramHitRate!!, 1e-4f)
        assertEquals(0.5f, rawOnly.diskHitRate!!, 1e-4f)
        assertEquals(0.75f, rawOnly.overallCacheHitRate!!, 1e-4f)

        val pipeline = AssetPipelineTelemetry(
            textures = textures,
            meshes = AssetFetcherTelemetry(ramHits = 5L, diskHits = 2L, misses = 3L),
        )
        // Decoded-only totals remain unchanged.
        assertEquals(7L, pipeline.totalRamHits)
        assertEquals(3L, pipeline.totalDiskHits)
        assertEquals(5L, pipeline.totalMisses)
        // Effective aggregate: RAM = 7 + 3 = 10, disk = 3 + 2 = 5, misses = 5, total = 20.
        assertEquals(0.5f, pipeline.ramHitRate!!, 1e-4f)
        assertEquals(0.5f, pipeline.diskHitRate!!, 1e-4f)
        assertEquals(0.75f, pipeline.overallCacheHitRate!!, 1e-4f)
    }

    @Test(timeout = 10_000L)
    fun `pipeline telemetry exports GLES PBO counters in JSON and Markdown and clamps negatives`() {
        fun snapshotWith(pipeline: RenderPipelineTelemetry): SceneDiagnosticsSnapshot = SceneDiagnosticsSnapshot(
            regionName = "PboRegion",
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(128f, 130f, 25f),
            cameraMode = "ORBIT",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            drawnCount = 4,
            inSightTotalCount = 4,
            regionObjectCount = 4,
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
            pipelineTelemetry = pipeline,
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val activeSnap = snapshotWith(
            RenderPipelineTelemetry(
                backendLabel = "OpenGL ES 3.0",
                pboStagingBytes = 1_572_864L,
                pboUploadCount = 48L,
                pboCpuFallbackCount = 2L,
            ),
        )
        val activeRoot = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(activeSnap, prettyPrint = false)).jsonObject
        val activePipeline = activeRoot["pipeline"]!!.jsonObject
        assertEquals(1_572_864L, activePipeline["pboStagingBytes"]!!.jsonPrimitive.long)
        assertEquals(48L, activePipeline["pboUploadCount"]!!.jsonPrimitive.long)
        assertEquals(2L, activePipeline["pboCpuFallbackCount"]!!.jsonPrimitive.long)

        val activeMarkdown = SceneDiagnosticsFormatter.toMarkdown(activeSnap)
        assertTrue(
            "Expected Markdown to include GLES PBO Staging line, got:\n$activeMarkdown",
            activeMarkdown.contains("- **GLES PBO Staging:** stagingBytes=`1572864`, uploads=`48`, cpuFallbacks=`2`"),
        )

        val negativeSnap = snapshotWith(
            RenderPipelineTelemetry(
                backendLabel = "OpenGL ES 3.0",
                pboStagingBytes = -1024L,
                pboUploadCount = -5L,
                pboCpuFallbackCount = -1L,
            ),
        )
        val clampedRoot = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(negativeSnap, prettyPrint = false)).jsonObject
        val clampedPipeline = clampedRoot["pipeline"]!!.jsonObject
        assertEquals(0L, clampedPipeline["pboStagingBytes"]!!.jsonPrimitive.long)
        assertEquals(0L, clampedPipeline["pboUploadCount"]!!.jsonPrimitive.long)
        assertEquals(0L, clampedPipeline["pboCpuFallbackCount"]!!.jsonPrimitive.long)

        val clampedMarkdown = SceneDiagnosticsFormatter.toMarkdown(negativeSnap)
        assertTrue(
            "Expected negative PBO counters to clamp to 0 in Markdown, got:\n$clampedMarkdown",
            clampedMarkdown.contains("- **GLES PBO Staging:** stagingBytes=`0`, uploads=`0`, cpuFallbacks=`0`"),
        )
    }

    @Test
    fun `json and markdown formatters export rolling asset percentiles and http error breakdown`() {
        val pipeline = AssetPipelineTelemetry(
            textures = AssetFetcherTelemetry(
                ramHits = 10L,
                misses = 5L,
                httpErrors = 6L,
                httpErrors429 = 2L,
                httpErrors5xx = 1L,
                httpErrors4xx = 1L,
                httpTimeouts = 2L,
                httpRetries = 3L,
                decodeCount = 12L,
                decodeAvgMs = 4.2f,
                decodeP50Ms = 3.5f,
                decodeP95Ms = 9.8f,
                decodeMaxMs = 15.0f,
                decodeLastMs = 2.9f,
                httpFetchCount = 8L,
                httpFetchAvgMs = 45.0f,
                httpFetchP50Ms = 38.5f,
                httpFetchP95Ms = 120.25f,
                httpFetchMaxMs = 180.0f,
                httpFetchLastMs = 40.0f,
            ),
            meshes = AssetFetcherTelemetry(
                httpErrors = 3L,
                httpErrors429 = 1L,
                httpErrors5xx = 2L,
                httpTimeouts = 0L,
                httpRetries = 1L,
                decodeCount = 4L,
                decodeAvgMs = 2.0f,
                decodeP50Ms = 1.8f,
                decodeP95Ms = 4.5f,
                decodeMaxMs = 5.0f,
                httpFetchCount = 4L,
                httpFetchAvgMs = 22.0f,
                httpFetchP50Ms = 20.0f,
                httpFetchP95Ms = 55.0f,
                httpFetchMaxMs = 60.0f,
                httpFetchLastMs = 19.0f,
            ),
            materials = AssetFetcherTelemetry(
                httpErrors = 1L,
                httpErrors4xx = 1L,
            ),
            sculpts = AssetFetcherTelemetry(
                httpErrors = 1L,
                httpTimeouts = 1L,
            ),
        )
        assertEquals(11L, pipeline.totalHttpErrors)
        assertEquals(3L, pipeline.totalHttpErrors429)
        assertEquals(3L, pipeline.totalHttpErrors5xx)
        assertEquals(2L, pipeline.totalHttpErrors4xx)
        assertEquals(3L, pipeline.totalHttpTimeouts)
        assertEquals(4L, pipeline.totalHttpRetries)

        val snap = SceneDiagnosticsSnapshot(
            regionName = "TelemetryRegion",
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(128f, 138f, 25f),
            cameraMode = "ORBIT",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            drawnCount = 10,
            inSightTotalCount = 10,
            regionObjectCount = 10,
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
            assetTelemetry = pipeline,
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val root = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(snap, prettyPrint = false)).jsonObject
        val assetJson = root["assetTelemetry"]!!.jsonObject
        assertEquals(11L, assetJson["totalHttpErrors"]!!.jsonPrimitive.content.toLong())
        assertEquals(3L, assetJson["totalHttpErrors429"]!!.jsonPrimitive.content.toLong())
        assertEquals(3L, assetJson["totalHttpErrors5xx"]!!.jsonPrimitive.content.toLong())
        assertEquals(2L, assetJson["totalHttpErrors4xx"]!!.jsonPrimitive.content.toLong())
        assertEquals(3L, assetJson["totalHttpTimeouts"]!!.jsonPrimitive.content.toLong())
        assertEquals(4L, assetJson["totalHttpRetries"]!!.jsonPrimitive.content.toLong())

        val texJson = assetJson["textures"]!!.jsonObject
        assertEquals(2L, texJson["httpErrors429"]!!.jsonPrimitive.content.toLong())
        assertEquals(1L, texJson["httpErrors5xx"]!!.jsonPrimitive.content.toLong())
        assertEquals(1L, texJson["httpErrors4xx"]!!.jsonPrimitive.content.toLong())
        assertEquals(2L, texJson["httpTimeouts"]!!.jsonPrimitive.content.toLong())
        assertEquals(3L, texJson["httpRetries"]!!.jsonPrimitive.content.toLong())
        assertEquals(3.5f, texJson["decodeP50Ms"]!!.jsonPrimitive.float, 1e-3f)
        assertEquals(9.8f, texJson["decodeP95Ms"]!!.jsonPrimitive.float, 1e-3f)
        assertEquals(38.5f, texJson["httpFetchP50Ms"]!!.jsonPrimitive.float, 1e-3f)
        assertEquals(120.25f, texJson["httpFetchP95Ms"]!!.jsonPrimitive.float, 1e-3f)

        val md = SceneDiagnosticsFormatter.toMarkdown(snap)
        assertTrue("Expected HTTP error breakdown in Markdown", md.contains("429=3, 5xx=3, 4xx=2, timeouts=3, retries=4"))
        assertTrue("Expected texture decode p50/p95 in Markdown", md.contains("p50 3.50 ms / p95 9.80 ms"))
        assertTrue("Expected texture HTTP fetch p50/p95 in Markdown", md.contains("p50 38.50 ms / p95 120.25 ms"))
    }

    @Test
    fun `shouldDrawObjectForReflection retains mouselook-hidden self geometry while respecting explicit debug hides`() {
        val hideAll = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.HIDE_ALL)
        val hideHead = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY)

        // Main pass hides self avatar in HIDE_ALL and head attachments in HIDE_HEAD_ONLY,
        // while reflection pass retains both.
        assertFalse(
            hideAll.shouldDrawObject(
                localId = 1L,
                isAvatar = true,
                isSelfAvatar = true,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
                isMouselook = true,
            ),
        )
        assertTrue(
            hideAll.shouldDrawObjectForReflection(
                localId = 1L,
                isAvatar = true,
                isSelfAvatar = true,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
            ),
        )
        assertTrue(
            hideAll.shouldDrawObjectForReflection(
                localId = 2L,
                isAvatar = false,
                isSelfAvatar = false,
                isAttachment = true,
                isSelfAttachment = true,
                isMesh = true,
                isSculpt = false,
                isPrim = false,
            ),
        )
        assertTrue(
            hideHead.shouldDrawObjectForReflection(
                localId = 3L,
                isAvatar = false,
                isSelfAvatar = false,
                isAttachment = true,
                isSelfAttachment = true,
                isMesh = true,
                isSculpt = false,
                isPrim = false,
            ),
        )

        // Explicit debug hide toggles still hide self avatar/attachments in reflections.
        val hideSelfToggle = hideAll.copy(showSelfAvatar = false)
        assertFalse(
            hideSelfToggle.shouldDrawObjectForReflection(
                localId = 1L,
                isAvatar = true,
                isSelfAvatar = true,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
            ),
        )
        val hideSelfAttToggle = hideHead.copy(showSelfAttachments = false)
        assertFalse(
            hideSelfAttToggle.shouldDrawObjectForReflection(
                localId = 3L,
                isAvatar = false,
                isSelfAvatar = false,
                isAttachment = true,
                isSelfAttachment = true,
                isMesh = true,
                isSculpt = false,
                isPrim = false,
            ),
        )

        // hiddenLocalIds and isolatedLocalId still apply in reflections.
        val explicitlyHidden = hideAll.copy(hiddenLocalIds = setOf(1L))
        assertFalse(
            explicitlyHidden.shouldDrawObjectForReflection(
                localId = 1L,
                isAvatar = true,
                isSelfAvatar = true,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
            ),
        )
        val isolatedOther = hideAll.copy(isolatedLocalId = 99L)
        assertFalse(
            isolatedOther.shouldDrawObjectForReflection(
                localId = 1L,
                isAvatar = true,
                isSelfAvatar = true,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
            ),
        )
        assertTrue(
            isolatedOther.shouldDrawObjectForReflection(
                localId = 99L,
                isAvatar = false,
                isSelfAvatar = false,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = true,
                isSculpt = false,
                isPrim = false,
            ),
        )
    }

    @Test
    fun `frame performance telemetry formats split main and offscreen draw load and culling scope in json and markdown`() {
        val defaultPerf = FramePerformanceTelemetry()
        assertEquals(0, defaultPerf.drawCalls)
        assertEquals(0, defaultPerf.triangleCount)
        assertEquals(0, defaultPerf.mainPassDrawCalls)
        assertEquals(0, defaultPerf.mainPassTriangleCount)
        assertEquals(0, defaultPerf.offscreenDrawCalls)
        assertEquals(0, defaultPerf.offscreenTriangleCount)
        assertNull(defaultPerf.drawTelemetryScope)

        val splitPerf = FramePerformanceTelemetry(
            fps = 55,
            targetFps = 60,
            meanFrameMs = 18.2f,
            drawCalls = 420,
            triangleCount = 150_000,
            mainPassDrawCalls = 300,
            mainPassTriangleCount = 110_000,
            offscreenDrawCalls = 120,
            offscreenTriangleCount = 40_000,
            drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT,
        )
        val snap = SceneDiagnosticsSnapshot(
            timestampMs = 1_735_000_000_000L,
            regionName = "TestRegion",
            waterHeight = 20.0f,
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(128f, 138f, 25f),
            cameraMode = "ORBIT",
            fovDegrees = 60.0f,
            drawDistanceMeters = 128.0f,
            drawnCount = 5,
            inSightTotalCount = 6,
            regionObjectCount = 10,
            avatarsCount = 1,
            attachmentsCount = 0,
            particlesCount = 0,
            lightsCount = 1,
            skyEnabled = true,
            cloudsActive = false,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            filter = RenderDebugFilter(),
            frameTelemetry = splitPerf,
            materialStatuses = emptyList(),
            objects = emptyList(),
        )

        val jsonText = SceneDiagnosticsFormatter.toJson(snap)
        val root = Json.parseToJsonElement(jsonText).jsonObject
        val drawLoad = root["frameTelemetry"]!!.jsonObject["drawLoad"]!!.jsonObject
        assertEquals(420, drawLoad["drawCalls"]!!.jsonPrimitive.int)
        assertEquals(150_000, drawLoad["triangleCount"]!!.jsonPrimitive.int)
        assertEquals(300, drawLoad["mainPassDrawCalls"]!!.jsonPrimitive.int)
        assertEquals(110_000, drawLoad["mainPassTriangleCount"]!!.jsonPrimitive.int)
        assertEquals(120, drawLoad["offscreenDrawCalls"]!!.jsonPrimitive.int)
        assertEquals(40_000, drawLoad["offscreenTriangleCount"]!!.jsonPrimitive.int)
        assertEquals(
            FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT,
            drawLoad["scope"]!!.jsonPrimitive.content,
        )

        val markdown = SceneDiagnosticsFormatter.toMarkdown(snap)
        assertTrue("Markdown should contain total draw calls", markdown.contains("drawCalls=`420`, triangles=`150000` (`150.00 KTris`)"))
        assertTrue("Markdown should contain main-pass breakdown", markdown.contains("main=`300` calls / `110000` tris (`110.00 KTris`)"))
        assertTrue("Markdown should contain offscreen breakdown", markdown.contains("offscreen=`120` calls / `40000` tris (`40.00 KTris`)"))
        assertTrue("Markdown should contain scope label", markdown.contains("scope=`culled_exact`"))

        // Default/legacy snapshot without offscreen load or scope keeps defaults cleanly.
        val legacySnap = snap.copy(
            frameTelemetry = FramePerformanceTelemetry(
                fps = 60,
                targetFps = 60,
                meanFrameMs = 16.6f,
                drawCalls = 95,
                triangleCount = 24_000,
            ),
        )
        val legacyJson = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(legacySnap)).jsonObject
        val legacyDrawLoad = legacyJson["frameTelemetry"]!!.jsonObject["drawLoad"]!!.jsonObject
        assertEquals(95, legacyDrawLoad["drawCalls"]!!.jsonPrimitive.int)
        assertEquals(24_000, legacyDrawLoad["triangleCount"]!!.jsonPrimitive.int)
        assertEquals(95, legacyDrawLoad["mainPassDrawCalls"]!!.jsonPrimitive.int)
        assertEquals(24_000, legacyDrawLoad["mainPassTriangleCount"]!!.jsonPrimitive.int)
        assertEquals(0, legacyDrawLoad["offscreenDrawCalls"]!!.jsonPrimitive.int)
        assertEquals(0, legacyDrawLoad["offscreenTriangleCount"]!!.jsonPrimitive.int)
        assertEquals(JsonNull, legacyDrawLoad["scope"])
    }
}
