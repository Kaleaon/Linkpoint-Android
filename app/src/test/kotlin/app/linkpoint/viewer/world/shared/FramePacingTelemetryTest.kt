package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePacingTelemetryTest {

    @Test
    fun `empty telemetry returns zeroes and unmeasured PSS sentinel`() {
        val telemetry = FramePacingTelemetry(windowSize = 32)
        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L)

        assertEquals(0, snap.sampleCount)
        assertEquals(0f, snap.p50FrameMs, 1e-4f)
        assertEquals(0f, snap.p95FrameMs, 1e-4f)
        assertEquals(0f, snap.p99FrameMs, 1e-4f)
        assertEquals(0f, snap.cpuFrameMs, 1e-4f)
        assertEquals(0f, snap.gpuFrameMs, 1e-4f)
        assertEquals(0, snap.jankFrames)
        assertEquals(0f, snap.jankPercent, 1e-4f)
        assertEquals(0f, snap.uiToSwapMs, 1e-4f)
        assertFalse(snap.frameMetricsActive)
        assertEquals(0f, snap.syncPhaseMs, 1e-4f)
        assertEquals(0f, snap.avatarSkinPhaseMs, 1e-4f)
        assertEquals(0f, snap.uiPhaseMs, 1e-4f)
        assertEquals(0f, snap.swapPhaseMs, 1e-4f)
        assertEquals(0, snap.drawCalls)
        assertEquals(0, snap.triangleCount)
        assertEquals(0f, snap.kTris, 1e-4f)
        assertEquals(0, snap.trackedGpuMemoryMb)
        assertEquals(FramePerformanceTelemetry.UNMEASURED_PSS_MB, snap.nativePssMb)
        assertEquals(FramePerformanceTelemetry.UNMEASURED_PSS_MB, snap.graphicsPssMb)
        assertEquals(FramePerformanceTelemetry.UNMEASURED_PSS_MB, snap.totalPssMb)
        assertNull(snap.uiSnapshot)
        assertNull(telemetry.toUiDiagnosticsTelemetry(nowNanos = 1_000_000_000L))
    }

    @Test
    fun `render loop fallback computes exact p50 p95 p99 percentiles and jank counts`() {
        val telemetry = FramePacingTelemetry(windowSize = 100)
        // Feed 100 frames with durations 1ms..100ms; frames > 20ms count as deadline missed (80 jank).
        for (i in 1..100) {
            val durNs = i * 1_000_000L
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = durNs,
                deadlineMissed = i > 20,
                syncNanos = 2_000_000L,
                avatarSkinNanos = 3_000_000L,
                uiNanos = 1_000_000L,
                swapNanos = 4_000_000L,
                drawCalls = 420,
                triangleCount = 185_500,
                textureBytes = 64L * 1024L * 1024L,
                geometryBytes = 24L * 1024L * 1024L,
                shadowBufferBytes = 12L * 1024L * 1024L,
                cpuWorkNanos = 6_000_000L,
                gpuWaitNanos = 4_000_000L,
            )
        }

        val snap = telemetry.snapshot(nowNanos = 5_000_000_000L)
        assertFalse(snap.frameMetricsActive)
        assertEquals(100, snap.sampleCount)
        assertEquals(50f, snap.p50FrameMs, 0.01f)
        assertEquals(95f, snap.p95FrameMs, 0.01f)
        assertEquals(99f, snap.p99FrameMs, 0.01f)
        assertEquals(6.0f, snap.cpuFrameMs, 0.01f)
        assertEquals(4.0f, snap.gpuFrameMs, 0.01f)
        assertEquals(80, snap.jankFrames)
        assertEquals(80.0f, snap.jankPercent, 0.01f)
        assertEquals(2.0f, snap.syncPhaseMs, 0.01f)
        assertEquals(3.0f, snap.avatarSkinPhaseMs, 0.01f)
        assertEquals(1.0f, snap.uiPhaseMs, 0.01f)
        assertEquals(4.0f, snap.swapPhaseMs, 0.01f)
        assertEquals(420, snap.drawCalls)
        assertEquals(185_500, snap.triangleCount)
        assertEquals(185.5f, snap.kTris, 0.01f)
        assertEquals(64, snap.textureMemoryMb)
        assertEquals(24, snap.geometryMemoryMb)
        assertEquals(12, snap.shadowBufferMemoryMb)
        assertEquals(100, snap.trackedGpuMemoryMb)
    }

    @Test
    fun `ring buffer wraparound evicts old spikes from rolling window`() {
        val telemetry = FramePacingTelemetry(windowSize = 20)
        // First 20 frames have 50ms spikes.
        repeat(20) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 50_000_000L,
                deadlineMissed = true,
                syncNanos = 10_000_000L,
                avatarSkinNanos = 5_000_000L,
                uiNanos = 2_000_000L,
                swapNanos = 8_000_000L,
                drawCalls = 100,
                triangleCount = 50_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
            )
        }
        assertEquals(50f, telemetry.snapshot().p99FrameMs, 0.01f)
        assertEquals(20, telemetry.snapshot().jankFrames)

        // Next 20 frames are smooth 16ms frames -> completely overwrite the ring buffer.
        repeat(20) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_500_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 2_000_000L,
                drawCalls = 120,
                triangleCount = 60_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
            )
        }
        val snap = telemetry.snapshot()
        assertEquals(20, snap.sampleCount)
        assertEquals(16f, snap.p50FrameMs, 0.01f)
        assertEquals(16f, snap.p99FrameMs, 0.01f)
        assertEquals(0, snap.jankFrames)
        assertEquals(1.5f, snap.syncPhaseMs, 0.01f)
        assertEquals(1.0f, snap.avatarSkinPhaseMs, 0.01f)
        assertEquals(0.5f, snap.uiPhaseMs, 0.01f)
        assertEquals(2.0f, snap.swapPhaseMs, 0.01f)
    }

    @Test
    fun `frame metrics populates isolated UI telemetry without altering 3D pacing and clears when stale`() {
        val staleTimeoutNs = 2_000_000_000L
        val telemetry = FramePacingTelemetry(windowSize = 20, frameMetricsStaleTimeoutNanos = staleTimeoutNs)

        // Populate authoritative 3D render loop with 20ms frames (6ms CPU / 4ms GPU, 2 jank frames).
        repeat(10) { idx ->
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 20_000_000L,
                deadlineMissed = idx < 2,
                syncNanos = 2_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 1_500_000L,
                drawCalls = 50,
                triangleCount = 12_000,
                textureBytes = 10L * 1024L * 1024L,
                geometryBytes = 5L * 1024L * 1024L,
                shadowBufferBytes = 1L * 1024L * 1024L,
                cpuWorkNanos = 6_000_000L,
                gpuWaitNanos = 4_000_000L,
            )
        }
        val baselineSnap = telemetry.snapshot(nowNanos = 9_000_000_000L)
        val baselineDiag = telemetry.toDiagnosticsTelemetry(
            fps = 50,
            targetFps = 60,
            meanFrameMs = 20.0f,
            nowNanos = 9_000_000_000L,
        )

        // Feed fresh Window FrameMetrics samples at t = 10s with 12ms/30ms UI frames and 9ms UI-to-swap.
        val sampleTimeNs = 10_000_000_000L
        repeat(5) { idx ->
            telemetry.recordFrameMetricsSample(
                totalDurationNanos = if (idx == 4) 30_000_000L else 12_000_000L,
                uiToSwapNanos = 9_000_000L,
                jank = idx == 4,
                sampleTimestampNanos = sampleTimeNs,
                cpuDurationNanos = 3_000_000L,
                gpuDurationNanos = 9_000_000L,
            )
        }

        // Within stale timeout (t = 11s): 3D pacing and CPU/GPU are completely unchanged.
        val freshSnap = telemetry.snapshot(nowNanos = sampleTimeNs + 1_000_000_000L)
        assertTrue(freshSnap.frameMetricsActive)
        assertEquals(baselineSnap.sampleCount, freshSnap.sampleCount)
        assertEquals(baselineSnap.p50FrameMs, freshSnap.p50FrameMs, 1e-4f)
        assertEquals(baselineSnap.p95FrameMs, freshSnap.p95FrameMs, 1e-4f)
        assertEquals(baselineSnap.p99FrameMs, freshSnap.p99FrameMs, 1e-4f)
        assertEquals(baselineSnap.jankFrames, freshSnap.jankFrames)
        assertEquals(baselineSnap.jankPercent, freshSnap.jankPercent, 1e-4f)
        assertEquals(baselineSnap.cpuFrameMs, freshSnap.cpuFrameMs, 1e-4f)
        assertEquals(baselineSnap.gpuFrameMs, freshSnap.gpuFrameMs, 1e-4f)
        assertEquals(9f, freshSnap.uiToSwapMs, 0.01f)

        val freshDiag = telemetry.toDiagnosticsTelemetry(
            fps = 50,
            targetFps = 60,
            meanFrameMs = 20.0f,
            nowNanos = sampleTimeNs + 1_000_000_000L,
        )
        assertEquals(baselineDiag, freshDiag)
        assertEquals(FramePerformanceTelemetry.SOURCE_RENDER_LOOP_FALLBACK, freshDiag.source)

        // Dedicated UI snapshot and uiFrameTelemetry carry the Compose HUD FrameMetrics.
        val uiSnap = freshSnap.uiSnapshot
        assertNotNull(uiSnap)
        assertTrue(uiSnap!!.active)
        assertEquals(5, uiSnap.sampleCount)
        assertEquals(12f, uiSnap.p50FrameMs, 0.01f)
        assertEquals(30f, uiSnap.p99FrameMs, 0.01f)
        assertEquals(1, uiSnap.jankFrames)
        assertEquals(20f, uiSnap.jankPercent, 0.01f)
        assertEquals(9f, uiSnap.uiToSwapMs, 0.01f)
        assertEquals(3f, uiSnap.cpuFrameMs, 0.01f)
        assertEquals(9f, uiSnap.gpuFrameMs, 0.01f)

        val uiDiag = telemetry.toUiDiagnosticsTelemetry(nowNanos = sampleTimeNs + 1_000_000_000L)
        assertNotNull(uiDiag)
        assertTrue(uiDiag!!.active)
        assertEquals(FramePerformanceTelemetry.SOURCE_FRAME_METRICS, uiDiag.source)
        assertEquals(5, uiDiag.sampleCount)
        assertEquals(12f, uiDiag.p50FrameMs, 0.01f)
        assertEquals(30f, uiDiag.p99FrameMs, 0.01f)
        assertEquals(1, uiDiag.jankFrames)
        assertEquals(20f, uiDiag.jankPercent, 0.01f)
        assertEquals(9f, uiDiag.uiToSwapMs, 0.01f)

        // Past stale timeout (t = 13s): UI telemetry clears while 3D pacing stays unchanged.
        val staleSnap = telemetry.snapshot(nowNanos = sampleTimeNs + staleTimeoutNs + 1_000_000L)
        assertFalse(staleSnap.frameMetricsActive)
        assertNull(staleSnap.uiSnapshot)
        assertEquals(10, staleSnap.sampleCount)
        assertEquals(20f, staleSnap.p50FrameMs, 0.01f)
        assertEquals(0f, staleSnap.uiToSwapMs, 0.01f)
        assertNull(telemetry.toUiDiagnosticsTelemetry(nowNanos = sampleTimeNs + staleTimeoutNs + 1_000_000L))
    }

    @Test
    fun `skipped frames increment jank and PSS updates convert KiB to MB`() {
        val telemetry = FramePacingTelemetry(windowSize = 20)
        telemetry.recordSkippedFrame(targetFrameIntervalNanos = 16_666_667L, workNanos = 4_000_000L)
        telemetry.updateProcessMemoryPssKb(
            nativePssKb = 128 * 1024,
            graphicsPssKb = 96 * 1024,
            totalPssKb = 320 * 1024,
        )

        val diag = telemetry.toDiagnosticsTelemetry(
            fps = 58,
            targetFps = 60,
            meanFrameMs = 17.2f,
            nowNanos = 1_000_000_000L,
        )
        assertEquals(1, diag.sampleCount)
        assertEquals(1, diag.jankFrames)
        assertEquals(100f, diag.jankPercent, 0.01f)
        assertEquals(4.0f, diag.cpuFrameMs, 0.01f)
        assertEquals(0f, diag.gpuFrameMs, 0.01f)
        assertEquals(FramePerformanceTelemetry.SOURCE_RENDER_LOOP_FALLBACK, diag.source)
        assertEquals(128, diag.nativePssMb)
        assertEquals(96, diag.graphicsPssMb)
        assertEquals(320, diag.totalPssMb)

        // Resetting window clears frame samples but preserves latest PSS sample.
        telemetry.resetWindow()
        val afterReset = telemetry.snapshot()
        assertEquals(0, afterReset.sampleCount)
        assertEquals(0f, afterReset.jankPercent, 1e-4f)
        assertEquals(0f, afterReset.cpuFrameMs, 1e-4f)
        assertEquals(0f, afterReset.gpuFrameMs, 1e-4f)
        assertEquals(128, afterReset.nativePssMb)
        assertEquals(96, afterReset.graphicsPssMb)
    }

    @Test
    fun `window frame metrics bridge captures GPU_DURATION on API 31+ and ignores it on API 30`() {
        val metrics = mapOf(
            android.view.FrameMetrics.TOTAL_DURATION to 16_000_000L,
            android.view.FrameMetrics.INPUT_HANDLING_DURATION to 500_000L,
            android.view.FrameMetrics.ANIMATION_DURATION to 500_000L,
            android.view.FrameMetrics.LAYOUT_MEASURE_DURATION to 1_000_000L,
            android.view.FrameMetrics.DRAW_DURATION to 2_000_000L,
            android.view.FrameMetrics.SYNC_DURATION to 1_000_000L,
            android.view.FrameMetrics.COMMAND_ISSUE_DURATION to 1_500_000L,
            android.view.FrameMetrics.SWAP_BUFFERS_DURATION to 1_500_000L,
            WindowFrameMetricsBridge.GPU_DURATION_METRIC_ID to 7_500_000L,
            WindowFrameMetricsBridge.DEADLINE_METRIC_ID to 16_666_666L,
        )
        val sampleTimeNs = 10_000_000_000L

        val telemetryApi31 = FramePacingTelemetry(windowSize = 16)
        val bridgeApi31 = WindowFrameMetricsBridge(telemetry = telemetryApi31, sdkInt = android.os.Build.VERSION_CODES.S) { 60f }
        bridgeApi31.handleFrameMetrics(
            getMetric = { key -> metrics[key] ?: -1L },
            sampleTimestampNanos = sampleTimeNs,
        )
        val snap31 = telemetryApi31.snapshot(nowNanos = sampleTimeNs + 100_000_000L)
        assertEquals(0, snap31.sampleCount)
        assertEquals(0, snap31.gpuDurationSampleCount)
        assertNull(snap31.gpuDurationMeanMs)
        assertNull(snap31.gpuDurationSource)
        val ui31 = snap31.uiSnapshot!!
        assertEquals(1, ui31.gpuDurationSampleCount)
        assertEquals(7.5f, ui31.gpuDurationMeanMs!!, 0.01f)
        assertEquals(7.5f, ui31.gpuDurationP50Ms!!, 0.01f)
        assertEquals(7.5f, ui31.gpuDurationP95Ms!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS, ui31.gpuDurationSource)

        val telemetryApi30 = FramePacingTelemetry(windowSize = 16)
        val bridgeApi30 = WindowFrameMetricsBridge(telemetry = telemetryApi30, sdkInt = android.os.Build.VERSION_CODES.R) { 60f }
        bridgeApi30.handleFrameMetrics(
            getMetric = { key -> metrics[key] ?: -1L },
            sampleTimestampNanos = sampleTimeNs,
        )
        val snap30 = telemetryApi30.snapshot(nowNanos = sampleTimeNs + 100_000_000L)
        assertEquals(0, snap30.gpuDurationSampleCount)
        assertNull(snap30.gpuDurationMeanMs)
        assertNull(snap30.gpuDurationSource)
        val ui30 = snap30.uiSnapshot!!
        assertEquals(0, ui30.gpuDurationSampleCount)
        assertNull(ui30.gpuDurationMeanMs)
        assertNull(ui30.gpuDurationSource)
    }

    @Test
    fun `GPU duration keeps 3D render-loop wait isolated from Window FrameMetrics and wraps ring buffer`() {
        val staleTimeoutNs = 2_000_000_000L
        val telemetry = FramePacingTelemetry(windowSize = 20, frameMetricsStaleTimeoutNanos = staleTimeoutNs)

        // Populate 20 render-loop GPU wait samples: 1ms..20ms.
        for (i in 1..20) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = i * 1_000_000L,
                drawCalls = 100,
                triangleCount = 50_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                gpuWaitNanos = i * 1_000_000L,
            )
        }
        val loopSnap = telemetry.snapshot(nowNanos = 5_000_000_000L)
        assertEquals(20, loopSnap.gpuDurationSampleCount)
        assertEquals(10.5f, loopSnap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(10.0f, loopSnap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(19.0f, loopSnap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP, loopSnap.gpuDurationSource)

        // Feed fresh FrameMetrics GPU samples at t = 10s: 4, 5, 6, 7, 12 ms -> mean 6.8ms, p50 6ms, p95 12ms.
        val sampleTimeNs = 10_000_000_000L
        for (ms in listOf(4L, 5L, 6L, 7L, 12L)) {
            telemetry.recordFrameMetricsSample(
                totalDurationNanos = 16_000_000L,
                uiToSwapNanos = 8_000_000L,
                jank = false,
                sampleTimestampNanos = sampleTimeNs,
                gpuDurationNanos = ms * 1_000_000L,
            )
        }
        // 3D frameTelemetry remains anchored to SurfaceView render-loop GPU wait.
        val fmDiag = telemetry.toDiagnosticsTelemetry(
            fps = 60,
            targetFps = 60,
            meanFrameMs = 16.0f,
            nowNanos = sampleTimeNs + 500_000_000L,
        )
        assertEquals(20, fmDiag.gpuDurationSampleCount)
        assertEquals(10.5f, fmDiag.gpuDurationMeanMs!!, 0.01f)
        assertEquals(10.0f, fmDiag.gpuDurationP50Ms!!, 0.01f)
        assertEquals(19.0f, fmDiag.gpuDurationP95Ms!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP, fmDiag.gpuDurationSource)

        // UI telemetry carries the Window FrameMetrics GPU samples.
        val uiDiag = telemetry.toUiDiagnosticsTelemetry(nowNanos = sampleTimeNs + 500_000_000L)!!
        assertEquals(5, uiDiag.gpuDurationSampleCount)
        assertEquals(6.8f, uiDiag.gpuDurationMeanMs!!, 0.01f)
        assertEquals(6.0f, uiDiag.gpuDurationP50Ms!!, 0.01f)
        assertEquals(12.0f, uiDiag.gpuDurationP95Ms!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS, uiDiag.gpuDurationSource)

        // Past stale timeout: UI telemetry clears while 3D SurfaceView GPU wait stays intact.
        val staleSnap = telemetry.snapshot(nowNanos = sampleTimeNs + staleTimeoutNs + 1_000_000L)
        assertEquals(20, staleSnap.gpuDurationSampleCount)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP, staleSnap.gpuDurationSource)
        assertNull(staleSnap.uiSnapshot)

        // Overwrite render-loop GPU ring buffer with 20 smooth 3ms samples -> old 20ms spikes evicted.
        repeat(20) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 3_000_000L,
                drawCalls = 100,
                triangleCount = 50_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                gpuWaitNanos = 3_000_000L,
            )
        }
        val wrappedSnap = telemetry.snapshot(nowNanos = sampleTimeNs + staleTimeoutNs + 2_000_000L)
        assertEquals(3.0f, wrappedSnap.gpuDurationP95Ms!!, 0.01f)

        telemetry.resetWindow()
        val resetSnap = telemetry.snapshot(nowNanos = sampleTimeNs + staleTimeoutNs + 3_000_000L)
        assertEquals(0, resetSnap.gpuDurationSampleCount)
        assertNull(resetSnap.gpuDurationMeanMs)
        assertNull(resetSnap.gpuDurationSource)
    }

    @Test
    fun `frame metrics API 31 GPU duration populates UI CPU-GPU split without modifying 3D render-loop split`() {
        val staleTimeoutNs = 2_000_000_000L
        val telemetry = FramePacingTelemetry(windowSize = 20, frameMetricsStaleTimeoutNanos = staleTimeoutNs)

        // Populate 3D render loop with 7ms CPU / 5ms GPU.
        repeat(4) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 12_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 100,
                triangleCount = 20_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 7_000_000L,
                gpuWaitNanos = 5_000_000L,
            )
        }

        // Verify WindowFrameMetricsBridge helper clamping (GPU > total clamps CPU to 0).
        assertEquals(
            6_000_000L,
            WindowFrameMetricsBridge.deriveCpuDurationNanos(
                totalDurationNanos = 15_000_000L,
                gpuDurationNanos = 9_000_000L,
            ),
        )
        assertEquals(
            0L,
            WindowFrameMetricsBridge.deriveCpuDurationNanos(
                totalDurationNanos = 10_000_000L,
                gpuDurationNanos = 14_000_000L,
            ),
        )
        assertEquals(
            FramePacingTelemetry.UNMEASURED_DURATION_NS,
            WindowFrameMetricsBridge.sanitizeGpuDurationNanos(-1L),
        )

        // FrameMetrics sample without GPU_DURATION (API 29-30) leaves 3D CPU/GPU intact and UI CPU/GPU at 0.
        val t0 = 10_000_000_000L
        telemetry.recordFrameMetricsSample(
            totalDurationNanos = 16_000_000L,
            uiToSwapNanos = 11_000_000L,
            jank = false,
            sampleTimestampNanos = t0,
        )
        val preS = telemetry.snapshot(nowNanos = t0 + 100_000_000L)
        assertTrue(preS.frameMetricsActive)
        assertEquals(7.0f, preS.cpuFrameMs, 0.01f)
        assertEquals(5.0f, preS.gpuFrameMs, 0.01f)
        assertEquals(0f, preS.jankPercent, 0.01f)
        val preSUi = preS.uiSnapshot!!
        assertEquals(0f, preSUi.cpuFrameMs, 0.01f)
        assertEquals(0f, preSUi.gpuFrameMs, 0.01f)

        // FrameMetrics sample with API 31+ GPU_DURATION populates UI CPU/GPU split and leaves 3D split untouched.
        val sampleTs = 20_000_000_000L
        repeat(4) { idx ->
            val totalNs = 16_000_000L
            val gpuNs = 10_000_000L
            val cpuNs = WindowFrameMetricsBridge.deriveCpuDurationNanos(totalNs, gpuNs)
            telemetry.recordFrameMetricsSample(
                totalDurationNanos = totalNs,
                uiToSwapNanos = 8_000_000L,
                jank = idx == 0,
                sampleTimestampNanos = sampleTs,
                cpuDurationNanos = cpuNs,
                gpuDurationNanos = gpuNs,
            )
        }
        val api31Snap = telemetry.snapshot(nowNanos = sampleTs + 500_000_000L)
        assertTrue(api31Snap.frameMetricsActive)
        // 3D render-loop metrics remain untouched (7ms CPU / 5ms GPU / 0% jank).
        assertEquals(7.0f, api31Snap.cpuFrameMs, 0.01f)
        assertEquals(5.0f, api31Snap.gpuFrameMs, 0.01f)
        assertEquals(0.0f, api31Snap.jankPercent, 0.01f)

        // UI snapshot reflects API 31+ FrameMetrics CPU/GPU split and jankPercent.
        val uiSnap = api31Snap.uiSnapshot!!
        assertEquals(6.0f, uiSnap.cpuFrameMs, 0.01f)
        assertEquals(10.0f, uiSnap.gpuFrameMs, 0.01f)
        assertEquals(20.0f, uiSnap.jankPercent, 0.01f)

        val diag = telemetry.toDiagnosticsTelemetry(
            fps = 60,
            targetFps = 60,
            meanFrameMs = 16.0f,
            nowNanos = sampleTs + 500_000_000L,
        )
        assertEquals(7.0f, diag.cpuFrameMs, 0.01f)
        assertEquals(5.0f, diag.gpuFrameMs, 0.01f)
        assertEquals(0.0f, diag.jankPercent, 0.01f)

        val uiDiag = telemetry.toUiDiagnosticsTelemetry(nowNanos = sampleTs + 500_000_000L)!!
        assertEquals(6.0f, uiDiag.cpuFrameMs, 0.01f)
        assertEquals(10.0f, uiDiag.gpuFrameMs, 0.01f)
        assertEquals(20.0f, uiDiag.jankPercent, 0.01f)
    }
}
