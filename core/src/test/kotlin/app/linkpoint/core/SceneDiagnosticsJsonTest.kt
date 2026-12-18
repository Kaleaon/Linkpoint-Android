package app.linkpoint.core

import app.linkpoint.core.diagnostics.FrameTelemetrySnapshot
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.SceneDiagnosticLabel
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneDiagnosticsJsonTest {

    private fun sampleSnapshot(
        regionName: String = "Benchmark Plaza",
        pipelineTelemetry: RenderPipelineTelemetry? = RenderPipelineTelemetry(
            backendLabel = "Filament (Vulkan)",
            postProcessingEnabled = true,
            toneMapping = "ACES",
            bloomEnabled = true,
            bloomStrength = 0.125f,
            bloomLevels = 4,
            bloomHighlightClamp = 2.0f,
            viewFogEnabled = true,
            viewFogIblColor = false,
            dynamicResolutionEnabled = true,
            maxRenderScalePercent = 100,
            auroraSkyActive = false,
            godRaysActive = true,
            godRaysStrength = 0.35f,
            refractionPassActive = true,
            shaderVariantsWarmed = 12,
            shaderVariantsScheduled = 14,
        ),
        frameTelemetry: FrameTelemetrySnapshot? = FrameTelemetrySnapshot(
            fps = 58,
            targetFps = 60,
            meanFrameMs = 17.24f,
            p50FrameMs = 16.41f,
            p95FrameMs = 21.85f,
            p99FrameMs = 28.92f,
            jankCount = 3,
            totalFrames = 120,
            uiToSwapMs = 11.35f,
            frameMetricsActive = true,
            syncPhaseMs = 2.45f,
            avatarSkinPhaseMs = 1.85f,
            uiPhaseMs = 0.65f,
            swapPhaseMs = 3.12f,
            drawCalls = 412,
            triangles = 185_400,
            textureMemoryMb = 142,
            geometryMemoryMb = 36,
            shadowMemoryMb = 16,
            trackedGpuMemoryMb = 194,
            nativePssMb = 310,
            graphicsPssMb = 228,
        ),
    ): SceneDiagnosticsSnapshot {
        val objA = SceneObjectDiagnostics(
            localId = 101L,
            fullId = null,
            displayName = "Sky Dome",
            rawSimName = "Sky Dome",
            hoverText = null,
            category = SceneObjectCategory.WORLD_MESH,
            renderState = "DRAWN",
            attachmentPointName = null,
            ownerAvatarId = null,
            ownerName = "Sensitive Resident Name",
            worldPos = Vec3(128f, 128f, 25f),
            worldRot = Quat.IDENTITY,
            scale = Vec3(10f, 10f, 10f),
            boundingRadius = 10f,
            distanceMeters = 5f,
            screenFillPercent = 45f,
            inFrustum = true,
            cameraInsideBounds = false,
            geometryKind = "Mesh",
            assetId = null,
            lod = "HIGH",
            skinningMode = "Static",
            meshAnomalySummary = null,
            labels = listOf(SceneDiagnosticLabel.UNLIT_WHITE_UNTEXTURED, SceneDiagnosticLabel.NEGATIVE_SCALE),
            suspectScore = 50,
            faces = emptyList(),
        )
        return SceneDiagnosticsSnapshot(
            timestampMs = 1700000000000L,
            regionName = regionName,
            cameraEye = Vec3(128f, 128f, 30f),
            cameraLookAt = Vec3(128f, 132f, 30f),
            cameraMode = "Orbit",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            filter = RenderDebugFilter(),
            drawnCount = 42,
            inSightTotalCount = 48,
            regionObjectCount = 210,
            avatarsCount = 4,
            attachmentsCount = 18,
            particlesCount = 120,
            lightsCount = 6,
            skyEnabled = true,
            cloudsActive = true,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            materialStatuses = listOf(
                MaterialCompileRecord("prim_lit", "cache", 8192, 9L, null),
            ),
            objects = listOf(objA),
            pipelineTelemetry = pipelineTelemetry,
            frameTelemetry = frameTelemetry,
        )
    }

    @Test
    fun `toJson emits valid versioned schema with scene counts pipeline and frame telemetry`() {
        val snap = sampleSnapshot()
        val jsonText = SceneDiagnosticsFormatter.toJson(snap)
        val root = Json.parseToJsonElement(jsonText).jsonObject

        assertEquals(SceneDiagnosticsFormatter.JSON_SCHEMA_VERSION, root.getValue("schemaVersion").jsonPrimitive.int)
        assertEquals(1700000000000L, root.getValue("timestampMs").jsonPrimitive.long)

        val counts = root.getValue("counts").jsonObject
        assertEquals(42, counts.getValue("drawn").jsonPrimitive.int)
        assertEquals(210, counts.getValue("regionObjects").jsonPrimitive.int)
        assertEquals(4, counts.getValue("avatars").jsonPrimitive.int)
        assertEquals(6, counts.getValue("lights").jsonPrimitive.int)

        val pipeline = root.getValue("pipelineTelemetry").jsonObject
        assertEquals("Filament (Vulkan)", pipeline.getValue("backendLabel").jsonPrimitive.content)
        assertEquals("ACES", pipeline.getValue("toneMapping").jsonPrimitive.content)
        assertEquals(12, pipeline.getValue("shaderVariantsWarmed").jsonPrimitive.int)

        val frame = root.getValue("frameTelemetry").jsonObject
        assertEquals(58, frame.getValue("fps").jsonPrimitive.int)
        assertEquals(60, frame.getValue("targetFps").jsonPrimitive.int)
        assertEquals(16.41, frame.getValue("p50FrameMs").jsonPrimitive.double, 0.01)
        assertEquals(21.85, frame.getValue("p95FrameMs").jsonPrimitive.double, 0.01)
        assertEquals(28.92, frame.getValue("p99FrameMs").jsonPrimitive.double, 0.01)
        assertEquals(3, frame.getValue("jankCount").jsonPrimitive.int)
        assertEquals(120, frame.getValue("totalFrames").jsonPrimitive.int)
        assertEquals(11.35, frame.getValue("uiToSwapMs").jsonPrimitive.double, 0.01)
        assertTrue(frame.getValue("frameMetricsActive").jsonPrimitive.boolean)

        val phases = frame.getValue("phases").jsonObject
        assertEquals(2.45, phases.getValue("syncMs").jsonPrimitive.double, 0.01)
        assertEquals(1.85, phases.getValue("avatarSkinMs").jsonPrimitive.double, 0.01)
        assertEquals(0.65, phases.getValue("uiMs").jsonPrimitive.double, 0.01)
        assertEquals(3.12, phases.getValue("swapMs").jsonPrimitive.double, 0.01)

        val drawLoad = frame.getValue("drawLoad").jsonObject
        assertEquals(412, drawLoad.getValue("drawCalls").jsonPrimitive.int)
        assertEquals(185_400, drawLoad.getValue("triangles").jsonPrimitive.int)
        assertEquals(185.4, drawLoad.getValue("kTris").jsonPrimitive.double, 0.01)

        val memory = frame.getValue("memory").jsonObject
        assertEquals(142, memory.getValue("textureMb").jsonPrimitive.int)
        assertEquals(36, memory.getValue("geometryMb").jsonPrimitive.int)
        assertEquals(16, memory.getValue("shadowMb").jsonPrimitive.int)
        assertEquals(194, memory.getValue("trackedGpuMb").jsonPrimitive.int)
        assertEquals(310, memory.getValue("nativePssMb").jsonPrimitive.int)
        assertEquals(228, memory.getValue("graphicsPssMb").jsonPrimitive.int)

        assertEquals(1, root.getValue("materials").jsonArray.size)
        assertEquals(1, root.getValue("suspectCount").jsonPrimitive.int)
    }

    @Test
    fun `toJson is deterministic and omits PII and unmeasured PSS values`() {
        val snap = sampleSnapshot(
            regionName = "Region?token=supersecret123",
            frameTelemetry = FrameTelemetrySnapshot(
                fps = 60,
                p50FrameMs = Float.NaN,
                p95FrameMs = Float.POSITIVE_INFINITY,
                nativePssMb = -1,
                graphicsPssMb = -1,
            ),
        )
        val first = SceneDiagnosticsFormatter.toJson(snap)
        val second = SceneDiagnosticsFormatter.toJson(snap)
        assertEquals(first, second)
        assertFalse("Owner PII must not appear in JSON diagnostics", first.contains("Sensitive Resident Name"))
        assertFalse("Query secret must be sanitized", first.contains("supersecret123"))

        val root = Json.parseToJsonElement(first).jsonObject
        val memory = root.getValue("frameTelemetry").jsonObject.getValue("memory").jsonObject
        assertEquals(JsonNull, memory.getValue("nativePssMb"))
        assertEquals(JsonNull, memory.getValue("graphicsPssMb"))
        assertEquals(0.0, root.getValue("frameTelemetry").jsonObject.getValue("p50FrameMs").jsonPrimitive.double, 0.0)
        assertEquals(0.0, root.getValue("frameTelemetry").jsonObject.getValue("p95FrameMs").jsonPrimitive.double, 0.0)
    }

    @Test
    fun `toJson handles null telemetry sections cleanly`() {
        val snap = sampleSnapshot(pipelineTelemetry = null, frameTelemetry = null)
        val root = Json.parseToJsonElement(SceneDiagnosticsFormatter.toJson(snap, prettyPrint = true)).jsonObject
        assertEquals(JsonNull, root.getValue("pipelineTelemetry"))
        assertEquals(JsonNull, root.getValue("frameTelemetry"))
    }
}
