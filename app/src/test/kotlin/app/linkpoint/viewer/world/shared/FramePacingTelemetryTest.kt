package app.linkpoint.viewer.world.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

class FramePacingTelemetryTest {

    private fun completionResult(
        presentedIntervalNanos: Long,
        effectiveFrameDurationNanos: Long = presentedIntervalNanos,
        deadlineMissed: Boolean = false,
    ): SharedFramePacingCoordinator.FrameCompletionResult = SharedFramePacingCoordinator.FrameCompletionResult(
        presentedIntervalNanos = presentedIntervalNanos,
        effectiveFrameDurationNanos = effectiveFrameDurationNanos,
        adpfCpuDurationNanos = effectiveFrameDurationNanos,
        adpfGpuDurationNanos = 0L,
        adpfTotalDurationNanos = effectiveFrameDurationNanos,
        deadlineMissed = deadlineMissed,
        vsyncDirty = false,
        renderScaleDirty = false,
        shadowsDirty = false,
        postProcessingDirty = false,
        budgetTierChanged = false,
        budget = AdaptiveFrameGovernor().currentSnapshot,
    )

    @Test
    fun `rolling percentiles jank counts phases and draw load compute accurately in fallback mode`() {
        val telemetry = FramePacingTelemetry(windowSize = 100)
        var nowNs = 1_000_000_000L

        // Feed 100 frames: 1ms..100ms in 1ms increments.
        for (i in 1..100) {
            val durationNs = i * 1_000_000L
            nowNs += durationNs
            telemetry.recordRenderLoopFrame(
                frameResult = completionResult(
                    presentedIntervalNanos = durationNs,
                    deadlineMissed = durationNs > 19_000_000L,
                ),
                syncNanos = 2_000_000L,
                avatarSkinNanos = 1_500_000L,
                uiNanos = 500_000L,
                swapNanos = 3_000_000L,
                drawCalls = 240,
                triangles = 96_500,
                targetFps = 60f,
                nowNanos = nowNs,
            )
        }

        val snap = telemetry.snapshot(
            memory = UnifiedMemorySnapshot(
                textureBytes = 100L * 1024L * 1024L,
                geometryBytes = 24L * 1024L * 1024L,
                shadowBufferBytes = 16L * 1024L * 1024L,
                nativePssKb = 256 * 1024,
                graphicsPssKb = 192 * 1024,
            ),
            fps = 55,
            targetFps = 60,
            meanFrameMs = 18.2f,
            nowNanos = nowNs,
        )

        assertFalse("Fallback mode must report frameMetricsActive=false", snap.frameMetricsActive)
        assertEquals(50f, snap.p50FrameMs, 0.01f)
        assertEquals(95f, snap.p95FrameMs, 0.01f)
        assertEquals(99f, snap.p99FrameMs, 0.01f)
        // At 60 FPS, target interval is 16.67ms + 2ms tolerance = 18.67ms, so 19ms..100ms (82 frames) are janky.
        assertEquals(82, snap.jankCount)
        assertEquals(100, snap.totalFrames)
        assertEquals(2.0f, snap.syncPhaseMs, 0.01f)
        assertEquals(1.5f, snap.avatarSkinPhaseMs, 0.01f)
        assertEquals(0.5f, snap.uiPhaseMs, 0.01f)
        assertEquals(3.0f, snap.swapPhaseMs, 0.01f)
        assertEquals(240, snap.drawCalls)
        assertEquals(96_500, snap.triangles)
        assertEquals(96.5f, snap.kTris, 0.01f)
        assertEquals(100, snap.textureMemoryMb)
        assertEquals(24, snap.geometryMemoryMb)
        assertEquals(16, snap.shadowMemoryMb)
        assertEquals(140, snap.trackedGpuMemoryMb)
        assertEquals(256, snap.nativePssMb)
        assertEquals(192, snap.graphicsPssMb)
    }

    @Test
    fun `ring buffer wraparound evicts old jank spikes and retains recent window`() {
        val telemetry = FramePacingTelemetry(windowSize = 10)
        var nowNs = 1_000_000_000L

        // Push 10 janky 40ms frames.
        repeat(10) {
            nowNs += 40_000_000L
            telemetry.recordRenderLoopFrame(
                frameResult = completionResult(40_000_000L, deadlineMissed = true),
                syncNanos = 4_000_000L,
                avatarSkinNanos = 2_000_000L,
                uiNanos = 1_000_000L,
                swapNanos = 5_000_000L,
                drawCalls = 100,
                triangles = 50_000,
                targetFps = 60f,
                nowNanos = nowNs,
            )
        }
        val spikeSnap = telemetry.snapshot(UnifiedMemorySnapshot(), 25, 60, 40f, nowNs)
        assertEquals(10, spikeSnap.jankCount)
        assertEquals(40f, spikeSnap.p99FrameMs, 0.01f)

        // Now push 10 smooth 16ms frames; all old 40ms spikes must be evicted.
        repeat(10) {
            nowNs += 16_000_000L
            telemetry.recordRenderLoopFrame(
                frameResult = completionResult(16_000_000L, deadlineMissed = false),
                syncNanos = 1_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 1_500_000L,
                drawCalls = 80,
                triangles = 30_000,
                targetFps = 60f,
                nowNanos = nowNs,
            )
        }
        val recoveredSnap = telemetry.snapshot(UnifiedMemorySnapshot(), 60, 60, 16f, nowNs)
        assertEquals(0, recoveredSnap.jankCount)
        assertEquals(16f, recoveredSnap.p50FrameMs, 0.01f)
        assertEquals(16f, recoveredSnap.p99FrameMs, 0.01f)
        assertEquals(1.0f, recoveredSnap.syncPhaseMs, 0.01f)
        assertEquals(20, recoveredSnap.totalFrames)
    }

    @Test
    fun `frame metrics takes precedence and falls back cleanly when stale`() {
        val telemetry = FramePacingTelemetry(
            windowSize = 20,
            frameMetricsStaleTimeoutNanos = 2_000_000_000L,
        )
        var nowNs = 10_000_000_000L

        // Record FrameMetrics samples (12ms total, 8ms ui-to-swap).
        repeat(5) {
            nowNs += 16_000_000L
            telemetry.recordFrameMetricsSample(
                totalDurationNanos = 12_000_000L,
                uiToSwapNanos = 8_000_000L,
                targetFps = 60f,
                nowNanos = nowNs,
            )
            // Render-loop call while FrameMetrics is active must record phases without overwriting FrameMetrics durations.
            telemetry.recordRenderLoopFrame(
                frameResult = completionResult(35_000_000L, deadlineMissed = true),
                syncNanos = 2_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 2_500_000L,
                drawCalls = 120,
                triangles = 45_000,
                targetFps = 60f,
                nowNanos = nowNs,
            )
        }
        val metricsSnap = telemetry.snapshot(UnifiedMemorySnapshot(), 60, 60, 16f, nowNs)
        assertTrue(metricsSnap.frameMetricsActive)
        assertEquals(12f, metricsSnap.p50FrameMs, 0.01f)
        assertEquals(8f, metricsSnap.uiToSwapMs, 0.01f)
        assertEquals(0, metricsSnap.jankCount)
        assertEquals(2.0f, metricsSnap.syncPhaseMs, 0.01f)

        // Advance time beyond stale timeout without FrameMetrics callbacks -> must fall back cleanly.
        nowNs += 3_000_000_000L
        telemetry.recordRenderLoopFrame(
            frameResult = completionResult(28_000_000L, deadlineMissed = true),
            syncNanos = 3_000_000L,
            avatarSkinNanos = 2_000_000L,
            uiNanos = 1_000_000L,
            swapNanos = 4_000_000L,
            drawCalls = 150,
            triangles = 60_000,
            targetFps = 60f,
            nowNanos = nowNs,
        )
        val fallbackSnap = telemetry.snapshot(UnifiedMemorySnapshot(), 36, 60, 28f, nowNs)
        assertFalse(fallbackSnap.frameMetricsActive)
        assertEquals(28f, fallbackSnap.p50FrameMs, 0.01f)
        assertEquals(1, fallbackSnap.jankCount)
        assertEquals(0f, fallbackSnap.uiToSwapMs, 0.01f)
    }

    @Test
    fun `skipped frame increments fallback jank count and reset clears state`() {
        val telemetry = FramePacingTelemetry(windowSize = 10)
        telemetry.recordSkippedFrame(targetFps = 60f, nowNanos = 1_000_000_000L)
        val snap = telemetry.snapshot(UnifiedMemorySnapshot(), 30, 60, 33.3f, 1_000_000_000L)
        assertEquals(1, snap.jankCount)
        assertTrue(snap.p99FrameMs >= 30f)

        telemetry.reset()
        val cleared = telemetry.snapshot(UnifiedMemorySnapshot(), 0, 60, 0f, 2_000_000_000L)
        assertEquals(0, cleared.jankCount)
        assertEquals(0, cleared.totalFrames)
        assertEquals(0f, cleared.p50FrameMs, 0.0f)
    }

    @Test
    fun `shadow buffer estimate and throttled ProcessMemorySampler enforce 2s cadence`() {
        val shadowBytes = UnifiedMemorySnapshot.estimateShadowBufferBytes(
            sunShadowsActive = true,
            sunMapSize = 1024,
            sunCascades = 3,
            spotShadowMapSizes = listOf(512, 512),
        )
        // 3 * (1024*1024*4) + 2 * (512*512*4) = 12 MiB + 2 MiB = 14 MiB
        assertEquals(14, UnifiedMemorySnapshot.bytesToMb(shadowBytes))

        var sampleCalls = 0
        val sampler = ProcessMemorySampler(
            minIntervalNanos = ProcessMemorySampler.DEFAULT_SAMPLE_INTERVAL_NS,
            sampleProvider = {
                sampleCalls++
                (128 * 1024) to (96 * 1024)
            },
            executorFactory = { DirectExecutorService() },
        )

        assertTrue(sampler.maybeScheduleSample(10_000_000_000L))
        assertEquals(1, sampleCalls)
        assertEquals(128 * 1024, sampler.nativePssKb)
        assertEquals(96 * 1024, sampler.graphicsPssKb)

        // Within 2s window -> must be throttled.
        assertFalse(sampler.maybeScheduleSample(11_500_000_000L))
        assertEquals(1, sampleCalls)

        // At >= 2s elapsed -> allowed again.
        assertTrue(sampler.maybeScheduleSample(12_000_000_000L))
        assertEquals(2, sampleCalls)

        sampler.close()
        assertFalse(sampler.maybeScheduleSample(20_000_000_000L))
    }

    private class DirectExecutorService : AbstractExecutorService() {
        private var shutdown = false
        override fun shutdown() {
            shutdown = true
        }
        override fun shutdownNow(): MutableList<Runnable> {
            shutdown = true
            return mutableListOf()
        }
        override fun isShutdown(): Boolean = shutdown
        override fun isTerminated(): Boolean = shutdown
        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
        override fun execute(command: Runnable) {
            if (!shutdown) command.run()
        }
    }
}
