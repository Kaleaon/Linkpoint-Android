package app.linkpoint.core

import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.StitchKthemeCodec
import app.linkpoint.core.diagnostics.StitchLoopPillar
import app.linkpoint.core.diagnostics.StitchLoopService
import app.linkpoint.core.scene.Vec3
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StitchLoopIntegrationTest {

    private fun sampleColorMap(): Map<String, Long> = mapOf(
        "bg" to 0xFF0A1112,
        "surf" to 0xFF101A1C,
        "surf2" to 0xFF1B2A2D,
        "ink" to 0xFFD7F5E6,
        "ink2" to 0xFFA7C8BC,
        "pri" to 0xFF6CFF9A,
        "onpri" to 0xFF0A1112,
        "priC" to 0xFF1F6640,
        "onpriC" to 0xFFD7F5E6,
        "sec" to 0xFF3E4E5E,
        "onsec" to 0xFFD7F5E6,
        "sec2" to 0xFF8AD0B0,
        "bdg" to 0xFF8AD0B0,
        "onbdg" to 0xFF0A1112,
        "info" to 0xFF8AD0B0,
        "outv" to 0xFF365047,
        "ok" to 0xFF6CFF9A,
        "err" to 0xFFCF6679,
        "warn" to 0xFFFFC98A,
        "sky1" to 0xFF1C4A5C,
        "sky2" to 0xFF12333A,
        "gnd" to 0xFF10241D,
        "gnd2" to 0xFF0A1112,
    )

    @Test
    fun viewerIdentityFallbackIsTheLocalBuildDefault() {
        // Cycle 452: no source file pins a release number (it goes stale on
        // the next publish). The fallback matches the local-build defaults
        // in app/build.gradle.kts; CI stamps the real version per run.
        assertEquals("2.0.0", ViewerIdentity.VERSION)
        assertEquals(0, ViewerIdentity.BUILD_RUN)
        assertEquals(1, ViewerIdentity.VERSION_CODE)
        assertEquals("Linkpoint Viewer 2.0.0", ViewerIdentity.IDENTITY)
    }

    @Test
    fun stitchKthemeCodecExportsAndValidatesAllRequiredTokens() {
        val payload = StitchKthemeCodec.buildPayload(
            key = "ink",
            name = "Ink Terminal",
            light = false,
            note = "ink-terminal-modern",
            pairedLayoutKey = "polished",
            colorMap = sampleColorMap(),
        )
        assertTrue(payload.darkMode)
        assertEquals("#0A1112", payload.tokens["bg"])
        assertEquals("#6CFF9A", payload.tokens["pri"])
        assertTrue(StitchKthemeCodec.validateKthemePayload(payload).isEmpty())

        val json = StitchKthemeCodec.exportKthemeJson(payload)
        val parsed = StitchKthemeCodec.parseKthemeJson(json)
        assertNotNull(parsed)
        assertEquals(payload, parsed)
        assertEquals(0xFF6CFF9AL, StitchKthemeCodec.parseColorHexToArgb(parsed!!.tokens.getValue("pri")))

        val incomplete = payload.copy(tokens = payload.tokens - "pri")
        val errors = StitchKthemeCodec.validateKthemePayload(incomplete)
        assertTrue(errors.any { it.contains("pri") })
    }

    @Test
    fun stitchLoopBundleEvaluatesHealthyAndFlaggedPillarsAndRoundTripsJson() {
        val ktheme = StitchKthemeCodec.buildPayload(
            key = "ink",
            name = "Ink Terminal",
            light = false,
            note = "note",
            pairedLayoutKey = "orbital",
            colorMap = sampleColorMap(),
        )
        val healthyBundle = StitchLoopService.buildBundle(
            appVersion = "2.0.0.27",
            versionCode = 1027,
            activeLayoutPack = "orbital",
            activePalette = "ink",
            connectionState = "CONNECTED",
            regionName = "Ahern",
            capabilitiesCount = 32,
            cacheUsedBytes = 512L * 1024 * 1024,
            cacheLimitBytes = 4096L * 1024 * 1024,
            bugReports = emptyList(),
            materialRecords = listOf(MaterialCompileRecord("prim_lit.filamat", "cache", 42_000, 14L)),
            meshScan = SceneMeshScanSummary(
                timestampMs = 1733000000000L,
                totalAssetsScanned = 12,
                healthyCount = 12,
                flaggedCount = 0,
                reversedNormalsCount = 0,
                invertedUvsCount = 0,
                negativeScalingCount = 0,
                reports = emptyList(),
            ),
            activeKtheme = ktheme,
            timestampMs = 1733000000000L,
        )

        assertTrue(healthyBundle.allPillarsHealthy)
        assertEquals(100, healthyBundle.overallScorePercent)
        assertEquals("https://stitch.google.com/loop/", healthyBundle.loopUrl)
        assertEquals("2.0.0.27", healthyBundle.appVersion)
        assertEquals(1027, healthyBundle.versionCode)

        val json = StitchLoopService.toJson(healthyBundle)
        val roundTripped = StitchLoopService.fromJson(json)
        assertEquals(healthyBundle, roundTripped)

        val md = StitchLoopService.toMarkdown(healthyBundle)
        assertTrue(md.contains("https://stitch.google.com/loop/"))
        assertTrue(md.contains("v2.0.0.27"))
        assertTrue(md.contains("versionCode 1027"))
        assertTrue(md.contains("1. Suggestions"))
        assertTrue(md.contains("2. Solutions"))
        assertTrue(md.contains("3. Build"))
        assertTrue(md.contains("4. Monitor"))

        val launchUrl = StitchLoopService.buildStitchLoopLaunchUrl(healthyBundle)
        assertTrue(launchUrl.startsWith("https://stitch.google.com/loop/?"))
        assertTrue(launchUrl.contains("repo=Kaleaon%2FLinkpoint-Android"))
        assertTrue(launchUrl.contains("version=2.0.0.27"))
        assertTrue(launchUrl.contains("versionCode=1027"))
        assertTrue(launchUrl.contains("layout=orbital"))
        assertTrue(launchUrl.contains("palette=ink"))

        // Verify flagged crash + flagged mesh lowers pillar health and redacts sensitive fields
        val crashReport = BugReport(
            fingerprint = "deadbeef1234",
            severity = BugReportSeverity.FATAL_CRASH,
            title = "Crash with password=mysecret and 192.168.1.44",
            message = "boom",
            status = BugReportStatus.PENDING,
        )
        val flaggedMesh = MeshAssetDiagnosticReport(
            assetId = "mesh-1",
            name = "Inverted Crate",
            sourceKind = MeshAssetSourceKind.LLMESH,
            lod = "HIGH",
            totalVertices = 24,
            totalTriangles = 12,
            objectScale = Vec3(-1f, 1f, 1f),
            hasNegativeObjectScale = true,
            bindShapeDeterminant = null,
            negativeInverseBindJoints = emptyList(),
            negativeTextureRepeatFaces = listOf(0),
            faceReports = emptyList(),
            anomalies = listOf(
                MeshAnomalyType.REVERSED_NORMALS,
                MeshAnomalyType.INVERTED_UV_COORDS,
                MeshAnomalyType.NEGATIVE_OBJECT_SCALE,
            ),
            summaryMessage = "Flagged",
        )
        val flaggedBundle = StitchLoopService.buildBundle(
            bugReports = listOf(crashReport),
            meshScan = SceneMeshScanSummary(
                timestampMs = 1733000000000L,
                totalAssetsScanned = 1,
                healthyCount = 0,
                flaggedCount = 1,
                reversedNormalsCount = 1,
                invertedUvsCount = 1,
                negativeScalingCount = 1,
                reports = listOf(flaggedMesh),
            ),
        )
        assertFalse(flaggedBundle.allPillarsHealthy)
        assertTrue(flaggedBundle.overallScorePercent < 100)
        val crashEv = flaggedBundle.pillarEvaluations.first { it.pillar == StitchLoopPillar.CRASH_AND_STABILITY }
        assertFalse(crashEv.healthy)
        val meshEv = flaggedBundle.pillarEvaluations.first { it.pillar == StitchLoopPillar.MESH_AND_RENDERER }
        assertFalse(meshEv.healthy)
        assertFalse(flaggedBundle.topBugFingerprints.first().contains("mysecret"))
        assertFalse(flaggedBundle.topBugFingerprints.first().contains("192.168.1.44"))
    }

    @Test
    fun repositoryStitchLoopManifestExistsAndMatches2_0_0_27() {
        val candidates = listOf(
            File(".stitch/loop.json"),
            File("../.stitch/loop.json"),
        )
        val manifest = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected .stitch/loop.json at repository root", manifest)
        val text = manifest!!.readText()
        assertTrue(text.contains("https://stitch.google.com/loop/"))
        assertTrue(text.contains("\"versionName\": \"2.0.0\""))
        assertTrue(text.contains("\"versionCode\": 1"))
        assertTrue(text.contains("Kaleaon/Linkpoint-Android"))
    }
}
