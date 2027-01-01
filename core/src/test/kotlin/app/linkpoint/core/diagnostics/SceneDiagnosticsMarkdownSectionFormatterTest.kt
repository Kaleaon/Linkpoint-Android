package app.linkpoint.core.diagnostics

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SimTelemetry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SceneDiagnosticsMarkdownSectionFormatterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `appendSimTelemetryMarkdown formats all 20 metric fields and guards non-finite values`() {
        val fullSim = SimTelemetry(
            simFps = 44.5f,
            timeDilation = 0.98f,
            physicsFps = 44.25f,
            pingRttMs = 72L,
            packetLossRatio = 0.0125f,
            activeAgents = 14,
            activeScripts = 320,
            updatedAtMs = 1_735_000_000_000L,
            frameTimeMs = 22.4f,
            netTimeMs = 1.2f,
            physicsTimeMs = 4.1f,
            scriptsTimeMs = 11.3f,
            agentTimeMs = 2.6f,
            imageTimeMs = 0.9f,
            simObjects = 4321,
            activeObjects = 87,
            spareTimeMs = 3.25f,
            sleepTimeMs = 0.65f,
            scriptIps = 12450.5f,
            inPps = 312.4f,
            outPps = 489.75f,
        )
        val md = buildString {
            SceneDiagnosticsFormatter.appendNetworkAndSimTelemetryMarkdown(
                out = this,
                networkTelemetry = null,
                simTelemetry = fullSim,
            )
        }
        assertTrue(md.contains("## Network & Simulator Telemetry"))
        assertTrue(md.contains("simFps=`44.50`"))
        assertTrue(md.contains("timeDilation=`0.98`"))
        assertTrue(md.contains("physicsFps=`44.25`"))
        assertTrue(md.contains("ping=`72 ms`"))
        assertTrue(md.contains("packetLoss=`1.25%`"))
        assertTrue(md.contains("agents=`14`"))
        assertTrue(md.contains("scripts=`320`"))
        assertTrue(md.contains("frame=`22.40 ms`"))
        assertTrue(md.contains("net=`1.20 ms`"))
        assertTrue(md.contains("physics=`4.10 ms`"))
        assertTrue(md.contains("scripts=`11.30 ms`"))
        assertTrue(md.contains("agent=`2.60 ms`"))
        assertTrue(md.contains("image=`0.90 ms`"))
        assertTrue(md.contains("spare=`3.25 ms`"))
        assertTrue(md.contains("sleep=`0.65 ms`"))
        assertTrue(md.contains("simObjects=`4321`"))
        assertTrue(md.contains("activeObjects=`87`"))
        assertTrue(md.contains("scriptIps=`12450.50`"))
        assertTrue(md.contains("inPps=`312.40`"))
        assertTrue(md.contains("outPps=`489.75`"))

        val nonFiniteSim = SimTelemetry(
            simFps = Float.NaN,
            timeDilation = Float.POSITIVE_INFINITY,
            physicsFps = Float.NEGATIVE_INFINITY,
            packetLossRatio = Float.NaN,
            frameTimeMs = Float.NaN,
            updatedAtMs = 1_735_000_000_000L,
        )
        val nonFiniteMd = buildString {
            appendSimTelemetryMarkdown(nonFiniteSim)
        }
        assertFalse(nonFiniteMd.contains("NaN"))
        assertFalse(nonFiniteMd.contains("Infinity"))
        assertTrue(nonFiniteMd.contains("simFps=`—`"))
        assertTrue(nonFiniteMd.contains("packetLoss=`—`"))
    }

    @Test
    fun `appendAssetAndStreamerTelemetryMarkdown guards non-finite latencies and renders standalone VRAM evictions`() {
        val nonFiniteAssets = AssetPipelineTelemetry(
            textures = AssetFetcherTelemetry(
                ramHits = 5L,
                windowHttpErrorRate = Float.NaN,
                decodeCount = 3L,
                decodeAvgMs = 4.0f,
                decodeMaxMs = Float.POSITIVE_INFINITY,
                decodeP50Ms = Float.NaN,
                decodeP95Ms = Float.POSITIVE_INFINITY,
                httpFetchCount = 2L,
                httpFetchAvgMs = Float.NaN,
                httpFetchMaxMs = Float.NEGATIVE_INFINITY,
                httpFetchLastMs = Float.NaN,
                httpFetchP50Ms = Float.NEGATIVE_INFINITY,
                httpFetchP95Ms = Float.NaN,
                httpInKbps = Float.NaN,
            ),
        )
        val md = buildString {
            SceneDiagnosticsFormatter.appendAssetAndStreamerTelemetryMarkdown(
                out = this,
                assetTelemetry = nonFiniteAssets,
                streamerStats = null,
                gpuTextureEvictions = 4L,
                gpuTextureEvictedBytes = 2L * 1024L * 1024L,
            )
        }
        assertFalse(md.contains("NaN"))
        assertFalse(md.contains("Infinity"))
        assertTrue(md.contains("windowErrRate=`—`"))
        assertTrue(md.contains("tex=`avg 4.00 ms / max —` (n=3) [p50 — / p95 —]"))
        assertTrue(md.contains("count=`4`, evictedBytes=`2097152` (2.00 MB)"))

        val evictionsOnlyMd = buildString {
            SceneDiagnosticsFormatter.appendAssetAndStreamerTelemetryMarkdown(
                out = this,
                assetTelemetry = null,
                streamerStats = null,
                gpuTextureEvictions = 7L,
                gpuTextureEvictedBytes = 4L * 1024L * 1024L,
            )
        }
        assertTrue(evictionsOnlyMd.contains("## Asset Pipeline & Texture Streamer Telemetry"))
        assertTrue(evictionsOnlyMd.contains("count=`7`, evictedBytes=`4194304` (4.00 MB)"))
    }
}
