package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.diagnostics.BugReportSaveResult
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewerHostTelemetryUnificationTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val sp = app.getSharedPreferences("telemetry_unification_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val host = ViewerHost(app, Prefs(sp))
        val _ = createdHosts.add(host)
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedWorldAndTelemetry(host: ViewerHost): UUID {
        val selfId = UUID(0L, 9001L)
        val regionField = host.session.javaClass.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Telemetry Sandbox",
            access = 21,
            handle = 1_099_511_628_032L,
            waterHeight = 20f,
        )
        host.session.scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
            ),
        )
        host.latestWorldStats.value = WorldStats(
            engineLabel = "Filament (Vulkan)",
            fps = 57,
            targetFps = 60,
            frameTimeMs = 17.5f,
            cpuFrameMs = 9.2f,
            gpuFrameMs = 7.1f,
            p50FrameMs = 16.4f,
            p95FrameMs = 21.8f,
            p99FrameMs = 28.1f,
            jankFrames = 3,
            frameSampleCount = 120,
            jankPercent = 2.5f,
            drawCalls = 240,
            triangleCount = 180_000,
            textureMemoryMb = 96,
            geometryMemoryMb = 32,
            shadowBufferMemoryMb = 12,
            trackedGpuMemoryMb = 140,
            nativePssMb = 280,
            graphicsPssMb = 190,
            totalPssMb = 590,
            maxRenderScalePercent = 90,
            skipFrameIdleCount = 4L,
            skipFrameSpuriousCount = 1L,
            skipFrameDisplayStuffedCount = 2L,
            skipFrameReclaimMemoryCount = 0L,
            pboStagingBytes = 8192L,
            pboUploadCount = 15L,
            pboCpuFallbackCount = 1L,
            uiFrameTelemetry = UiFramePerformanceTelemetry(
                cpuFrameMs = 3.1f,
                gpuFrameMs = 2.2f,
                p50FrameMs = 4.0f,
                p95FrameMs = 8.4f,
                p99FrameMs = 12.6f,
                uiToSwapMs = 5.2f,
                jankFrames = 1,
                sampleCount = 50,
                jankPercent = 2.0f,
            ),
            thermalGovernor = ThermalGovernorTelemetry(
                budgetTier = "BALANCED",
                emaFrameTimeMs = 17.5f,
                targetFrameTimeMs = 16.67f,
                thermalPressure = "ELEVATED",
                thermalHeadroom = 0.72f,
                thermalHeadroomTier = "WARM",
                effectiveBatterySaver = false,
                androidGameMode = "PERFORMANCE",
                preferPowerEfficiency = false,
                gpuOverloaded = false,
            ),
            gpuTextureEvictions = 17L,
            gpuTextureEvictedBytes = 6L * 1024L * 1024L,
        )
        val selfComplexity = AvatarComplexityReport(
            avatarId = selfId,
            localId = 10L,
            score = 72_500,
            attachmentCount = 9,
            triangleEstimate = 48_000,
            isJellyDoll = false,
            isCrasherSpike = false,
        )
        host._nearbyAvatarComplexity.value = mapOf(selfId to selfComplexity)
        host._selfAvatarComplexity.value = selfComplexity
        return selfId
    }

    @Test
    fun fallbackSceneCaptureMatchesMcpTelemetryBlocks() = runTest {
        val host = newHost("fallback_matches_mcp")
        val _ = seedWorldAndTelemetry(host)

        val fallbackBundle = host.captureFullSceneForBugReport(
            includeScene = true,
            includeSnapshot = false,
            resolveMissingNames = false,
        )
        val fallbackJson = Json.parseToJsonElement(fallbackBundle.sceneReportJson).jsonObject
        val mcpJson = Json.parseToJsonElement(McpSessionBridgeImpl(host).buildRenderStatsJson()).jsonObject

        // Verify all eight previously omitted telemetry blocks are populated and match MCP diagnostics.
        assertEquals(mcpJson["pipeline"], fallbackJson["pipeline"])
        assertEquals(mcpJson["frameTelemetry"], fallbackJson["frameTelemetry"])
        assertEquals(mcpJson["uiFrameTelemetry"], fallbackJson["uiFrameTelemetry"])
        assertEquals(mcpJson["networkDiagnosticsTelemetry"], fallbackJson["networkDiagnosticsTelemetry"])
        assertEquals(mcpJson["textureDecodeTelemetry"], fallbackJson["textureDecodeTelemetry"])
        assertEquals(mcpJson["thermalGovernor"], fallbackJson["thermalGovernor"])
        assertEquals(17L, fallbackJson["gpuTextureEvictions"]!!.jsonPrimitive.long)
        assertEquals(6L * 1024L * 1024L, fallbackJson["gpuTextureEvictedBytes"]!!.jsonPrimitive.long)
        assertEquals(
            mcpJson["gpuTextureEvictions"]!!.jsonPrimitive.long,
            fallbackJson["gpuTextureEvictions"]!!.jsonPrimitive.long,
        )
        assertEquals(
            mcpJson["gpuTextureEvictedBytes"]!!.jsonPrimitive.long,
            fallbackJson["gpuTextureEvictedBytes"]!!.jsonPrimitive.long,
        )
        assertEquals(57, fallbackJson["frameTelemetry"]!!.jsonObject["fps"]!!.jsonPrimitive.int)
        assertEquals("Filament (Vulkan)", fallbackJson["pipeline"]!!.jsonObject["backendLabel"]!!.jsonPrimitive.content)
        assertEquals("BALANCED", fallbackJson["thermalGovernor"]!!.jsonObject["budgetTier"]!!.jsonPrimitive.content)

        // Verify Markdown output includes the unified telemetry sections.
        assertTrue(fallbackBundle.sceneReportMarkdown.contains("## Render Pipeline & Post-Processing Telemetry"))
        assertTrue(fallbackBundle.sceneReportMarkdown.contains("## Frame Pacing, Phase Splits & Memory Telemetry"))
        assertTrue(fallbackBundle.sceneReportMarkdown.contains("## JPEG 2000 Decode & Texture Cache Telemetry"))
        assertTrue(fallbackBundle.sceneReportMarkdown.contains("## Thermal, Power & Frame Governor Telemetry"))
    }

    @Test
    fun bugReporterContextProviderForwardsAllSixClientTelemetryBlocksAndExportsMarkdown() {
        val host = newHost("context_provider_forwarding")
        val _ = seedWorldAndTelemetry(host)

        val ctxSnap = host.bugReporter.contextProvider?.invoke()
        assertNotNull("bugReporter.contextProvider must be wired", ctxSnap)
        val snap = ctxSnap!!

        assertNotNull("pipelineTelemetry must be forwarded", snap.pipelineTelemetry)
        assertEquals("Filament (Vulkan)", snap.pipelineTelemetry!!.backendLabel)
        val frameTelemetry = requireNotNull(snap.frameTelemetry) { "frameTelemetry must be forwarded" }
        assertEquals(57, frameTelemetry.fps)
        assertEquals(140, frameTelemetry.trackedGpuMemoryMb)
        assertEquals(590, frameTelemetry.totalPssMb)
        assertNotNull("uiFrameTelemetry must be forwarded", snap.uiFrameTelemetry)
        assertEquals(1, snap.uiFrameTelemetry!!.jankFrames)
        assertNotNull("textureDecodeTelemetry must be forwarded", snap.textureDecodeTelemetry)
        assertNotNull("streamerStats must be forwarded", snap.streamerStats)
        assertNotNull("avatarComplexity must be forwarded", snap.avatarComplexity)
        assertEquals(72_500, snap.avatarComplexity!!.selfArc)
        assertEquals(17L, snap.gpuTextureEvictions)
        assertEquals(6L * 1024L * 1024L, snap.gpuTextureEvictedBytes)

        val reportsDir = Files.createTempDirectory("linkpoint-host-telemetry-export-test").toFile()
        try {
            var exportedMarkdown = ""
            val app = ApplicationProvider.getApplicationContext<Application>()
            val sp = app.getSharedPreferences("telemetry_export_${UUID.randomUUID()}", Context.MODE_PRIVATE)
            val reporter = AutoBugReporter(
                context = null,
                prefs = Prefs(sp),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                downloadsExporter = { _, fileName, markdown ->
                    exportedMarkdown = markdown
                    BugReportSaveResult.Saved(fileName, "/tmp/$fileName")
                },
            )
            reporter.contextProvider = host.bugReporter.contextProvider
            val exportResult = reporter.exportSessionLogToDownloads(ctx = null)
            assertTrue("Expected Saved result, got $exportResult", exportResult is BugReportSaveResult.Saved)
            assertTrue(exportedMarkdown.contains("## Render Pipeline & Post-Processing Telemetry"))
            assertTrue(exportedMarkdown.contains("Filament (Vulkan)"))
            assertTrue(exportedMarkdown.contains("## Frame Pacing, Phase Splits & Memory Telemetry"))
            assertTrue(exportedMarkdown.contains("fps=`57/60`"))
            assertTrue(exportedMarkdown.contains("trackedGpu=`140 MB`"))
            assertTrue(exportedMarkdown.contains("total=`590 MB`"))
            assertTrue(exportedMarkdown.contains("- **Compose UI Frame Pacing:**"))
            assertTrue(exportedMarkdown.contains("## JPEG 2000 Decode & Texture Cache Telemetry"))
            assertTrue(exportedMarkdown.contains("## Asset Pipeline & Texture Streamer Telemetry"))
            assertTrue(exportedMarkdown.contains("- **Texture Streamer:**"))
            assertTrue(exportedMarkdown.contains("count=`17`, evictedBytes=`6291456` (6.00 MB)"))
            assertTrue(exportedMarkdown.contains("## Thermal, Power & Frame Governor Telemetry"))
            assertTrue(exportedMarkdown.contains("budgetTier=`BALANCED`"))
            assertTrue(exportedMarkdown.contains("## Avatar Complexity (ARC) Telemetry"))
            assertTrue(exportedMarkdown.contains("selfArc=`72500`"))
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }
}
