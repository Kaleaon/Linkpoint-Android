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
        assertNull(snap.uiFrameTelemetry)
        assertNull(telemetry.toUiDiagnosticsTelemetry())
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
    fun `fresh frame metrics never overwrite 3d render loop metrics and populate separate uiFrameTelemetry`() {
        val telemetry = FramePacingTelemetry(windowSize = 20)

        // Populate 3D render loop with 20ms frames (7ms CPU / 5ms GPU, 0 jank).
        repeat(10) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 20_000_000L,
                deadlineMissed = false,
                syncNanos = 2_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 1_500_000L,
                drawCalls = 50,
                triangleCount = 12_000,
                textureBytes = 10L * 1024L * 1024L,
                geometryBytes = 5L * 1024L * 1024L,
                shadowBufferBytes = 1L * 1024L * 1024L,
                cpuWorkNanos = 7_000_000L,
                gpuWaitNanos = 5_000_000L,
            )
        }
        val beforeUiSnap = telemetry.snapshot(nowNanos = 10_000_000_000L)
        assertNull(beforeUiSnap.uiFrameTelemetry)

        // Feed fresh Activity window FrameMetrics samples at t = 10s with 12ms/30ms UI frames and 9ms UI-to-swap.
        val sampleTimeNs = 10_000_000_000L
        repeat(5) { idx ->
            telemetry.recordFrameMetricsSample(
                totalDurationNanos = if (idx == 4) 30_000_000L else 12_000_000L,
                uiToSwapNanos = 9_000_000L,
                jank = idx == 4,
                sampleTimestampNanos = sampleTimeNs,
                cpuDurationNanos = 4_000_000L,
                gpuDurationNanos = 8_000_000L,
            )
        }

        // Even immediately after fresh FrameMetrics samples arrive (within 1s), 3D viewport metrics stay invariant.
        val afterUiSnap = telemetry.snapshot(nowNanos = sampleTimeNs + 1_000_000_000L)
        assertEquals(beforeUiSnap.sampleCount, afterUiSnap.sampleCount)
        assertEquals(beforeUiSnap.p50FrameMs, afterUiSnap.p50FrameMs, 0.01f)
        assertEquals(beforeUiSnap.p95FrameMs, afterUiSnap.p95FrameMs, 0.01f)
        assertEquals(beforeUiSnap.p99FrameMs, afterUiSnap.p99FrameMs, 0.01f)
        assertEquals(beforeUiSnap.cpuFrameMs, afterUiSnap.cpuFrameMs, 0.01f)
        assertEquals(beforeUiSnap.gpuFrameMs, afterUiSnap.gpuFrameMs, 0.01f)
        assertEquals(beforeUiSnap.jankFrames, afterUiSnap.jankFrames)
        assertEquals(beforeUiSnap.jankPercent, afterUiSnap.jankPercent, 0.01f)
        assertEquals(20f, afterUiSnap.p50FrameMs, 0.01f)
        assertEquals(7f, afterUiSnap.cpuFrameMs, 0.01f)
        assertEquals(5f, afterUiSnap.gpuFrameMs, 0.01f)
        assertEquals(0, afterUiSnap.jankFrames)
        assertEquals(10, afterUiSnap.sampleCount)

        // Compose/Activity HWUI metrics are exposed separately via uiFrameTelemetry (never copied into 3D Snapshot.uiToSwapMs).
        assertTrue(afterUiSnap.frameMetricsActive)
        assertEquals(0f, afterUiSnap.uiToSwapMs, 0.01f)
        val ui = afterUiSnap.uiFrameTelemetry
        assertNotNull(ui)
        assertEquals(5, ui!!.sampleCount)
        assertEquals(12f, ui.p50FrameMs, 0.01f)
        assertEquals(30f, ui.p95FrameMs, 0.01f)
        assertEquals(30f, ui.p99FrameMs, 0.01f)
        assertEquals(4f, ui.cpuFrameMs, 0.01f)
        assertEquals(8f, ui.gpuFrameMs, 0.01f)
        assertEquals(9f, ui.uiToSwapMs, 0.01f)
        assertEquals(1, ui.jankFrames)
        assertEquals(20f, ui.jankPercent, 0.01f)

        // Diagnostics exports keep 3D frameTelemetry and Compose uiFrameTelemetry cleanly separated.
        val diag3d = telemetry.toDiagnosticsTelemetry(
            fps = 50,
            targetFps = 60,
            meanFrameMs = 20.0f,
            snapshot = afterUiSnap,
        )
        assertEquals(FramePerformanceTelemetry.SOURCE_RENDER_LOOP, diag3d.source)
        assertEquals(20f, diag3d.p50FrameMs, 0.01f)
        assertEquals(7f, diag3d.cpuFrameMs, 0.01f)
        assertEquals(5f, diag3d.gpuFrameMs, 0.01f)
        assertEquals(0f, diag3d.uiToSwapMs, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP, diag3d.gpuDurationSource)

        val diagUi = telemetry.toUiDiagnosticsTelemetry(snapshot = afterUiSnap)
        assertNotNull(diagUi)
        assertEquals(FramePerformanceTelemetry.SOURCE_FRAME_METRICS, diagUi!!.source)
        assertEquals(12f, diagUi.p50FrameMs, 0.01f)
        assertEquals(30f, diagUi.p99FrameMs, 0.01f)
        assertEquals(4f, diagUi.cpuFrameMs, 0.01f)
        assertEquals(8f, diagUi.gpuFrameMs, 0.01f)
        assertEquals(9f, diagUi.uiToSwapMs, 0.01f)
        assertEquals(1, diagUi.jankFrames)
        assertEquals(5, diagUi.sampleCount)
        assertEquals(20f, diagUi.jankPercent, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS, diagUi.gpuDurationSource)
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
        assertEquals(FramePerformanceTelemetry.SOURCE_RENDER_LOOP, diag.source)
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
        assertEquals(0, snap31.gpuDurationSampleCount)
        assertNull(snap31.gpuDurationMeanMs)
        assertNull(snap31.gpuDurationSource)
        val ui31 = snap31.uiFrameTelemetry
        assertNotNull(ui31)
        assertEquals(1, ui31!!.gpuDurationSampleCount)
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
        val ui30 = snap30.uiFrameTelemetry
        assertNotNull(ui30)
        assertEquals(0, ui30!!.gpuDurationSampleCount)
        assertNull(ui30.gpuDurationMeanMs)
        assertNull(ui30.gpuDurationSource)
    }

    @Test
    fun `GPU duration keeps 3d render loop and window frame metrics separated and wraps ring buffer`() {
        val telemetry = FramePacingTelemetry(windowSize = 20)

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
        assertNull(loopSnap.uiFrameTelemetry)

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
        // 3D diagnostics GPU telemetry remains SurfaceView render-loop GPU wait.
        val diag3d = telemetry.toDiagnosticsTelemetry(
            fps = 60,
            targetFps = 60,
            meanFrameMs = 16.0f,
            nowNanos = sampleTimeNs + 500_000_000L,
        )
        assertEquals(20, diag3d.gpuDurationSampleCount)
        assertEquals(10.5f, diag3d.gpuDurationMeanMs!!, 0.01f)
        assertEquals(10.0f, diag3d.gpuDurationP50Ms!!, 0.01f)
        assertEquals(19.0f, diag3d.gpuDurationP95Ms!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP, diag3d.gpuDurationSource)

        // UI diagnostics GPU telemetry reports Activity window FrameMetrics separately.
        val diagUi = telemetry.toUiDiagnosticsTelemetry(nowNanos = sampleTimeNs + 500_000_000L)
        assertNotNull(diagUi)
        assertEquals(5, diagUi!!.gpuDurationSampleCount)
        assertEquals(6.8f, diagUi.gpuDurationMeanMs!!, 0.01f)
        assertEquals(6.0f, diagUi.gpuDurationP50Ms!!, 0.01f)
        assertEquals(12.0f, diagUi.gpuDurationP95Ms!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS, diagUi.gpuDurationSource)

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
        val wrappedSnap = telemetry.snapshot(nowNanos = sampleTimeNs + 2_000_000_000L)
        assertEquals(3.0f, wrappedSnap.gpuDurationP95Ms!!, 0.01f)

        telemetry.resetWindow()
        val resetSnap = telemetry.snapshot(nowNanos = sampleTimeNs + 3_000_000_000L)
        assertEquals(0, resetSnap.gpuDurationSampleCount)
        assertNull(resetSnap.gpuDurationMeanMs)
        assertNull(resetSnap.gpuDurationSource)
        assertNull(resetSnap.uiFrameTelemetry)
    }

    @Test
    fun `frame metrics API 31 GPU duration derives UI CPU split without contaminating 3d render loop`() {
        val telemetry = FramePacingTelemetry(windowSize = 20)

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

        // Verify WindowFrameMetricsBridge explicit CPU stage sum (INPUT_HANDLING through COMMAND_ISSUE).
        val explicitStageMetrics = mapOf(
            android.view.FrameMetrics.INPUT_HANDLING_DURATION to 500_000L,
            android.view.FrameMetrics.ANIMATION_DURATION to 1_000_000L,
            android.view.FrameMetrics.LAYOUT_MEASURE_DURATION to 1_500_000L,
            android.view.FrameMetrics.DRAW_DURATION to 2_000_000L,
            android.view.FrameMetrics.SYNC_DURATION to 500_000L,
            android.view.FrameMetrics.COMMAND_ISSUE_DURATION to 500_000L,
            android.view.FrameMetrics.SWAP_BUFFERS_DURATION to 3_000_000L,
            android.view.FrameMetrics.TOTAL_DURATION to 25_000_000L,
        )
        assertEquals(
            6_000_000L,
            WindowFrameMetricsBridge.deriveCpuDurationNanos { id -> explicitStageMetrics[id] ?: 0L },
        )
        assertEquals(
            FramePacingTelemetry.UNMEASURED_DURATION_NS,
            WindowFrameMetricsBridge.sanitizeGpuDurationNanos(-1L),
        )

        // FrameMetrics sample without explicit CPU/GPU durations: 3D stays 7ms/5ms, UI CPU/GPU stays 0ms.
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
        assertEquals(0f, preS.uiFrameTelemetry!!.cpuFrameMs, 0.01f)
        assertEquals(0f, preS.uiFrameTelemetry.gpuFrameMs, 0.01f)
        assertEquals(11.0f, preS.uiFrameTelemetry.uiToSwapMs, 0.01f)

        // FrameMetrics sample with API 31+ GPU_DURATION populates UI CPU/GPU split and jankPercent separately.
        telemetry.resetWindow()
        val sampleTs = 20_000_000_000L
        repeat(4) { idx ->
            val totalNs = 16_000_000L
            val gpuNs = 10_000_000L
            val cpuNs = WindowFrameMetricsBridge.deriveCpuDurationNanos { id -> explicitStageMetrics[id] ?: 0L }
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
        assertEquals(0, api31Snap.sampleCount)
        assertEquals(0f, api31Snap.cpuFrameMs, 0.01f)
        assertEquals(0f, api31Snap.gpuFrameMs, 0.01f)
        val uiSnap = api31Snap.uiFrameTelemetry!!
        assertEquals(6.0f, uiSnap.cpuFrameMs, 0.01f)
        assertEquals(10.0f, uiSnap.gpuFrameMs, 0.01f)
        assertEquals(25.0f, uiSnap.jankPercent, 0.01f)

        val diagUi = telemetry.toUiDiagnosticsTelemetry(nowNanos = sampleTs + 500_000_000L)!!
        assertEquals(6.0f, diagUi.cpuFrameMs, 0.01f)
        assertEquals(10.0f, diagUi.gpuFrameMs, 0.01f)
        assertEquals(25.0f, diagUi.jankPercent, 0.01f)
    }

    @Test
    fun `unmeasured and zero GPU durations keep GPU stats null and do not dilute gpuFrameMs`() {
        val telemetry = FramePacingTelemetry(windowSize = 20)

        // Record frames with both UNMEASURED_DURATION_NS (-1L) and 0L -> no GPU samples recorded.
        repeat(5) { idx ->
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 80,
                triangleCount = 24_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 6_000_000L,
                gpuWaitNanos = if (idx % 2 == 0) FramePacingTelemetry.UNMEASURED_DURATION_NS else 0L,
            )
        }

        val unmeasuredSnap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(5, unmeasuredSnap.sampleCount)
        assertEquals(6.0f, unmeasuredSnap.cpuFrameMs, 0.01f)
        assertEquals(0, unmeasuredSnap.gpuDurationSampleCount)
        assertNull(unmeasuredSnap.gpuDurationMeanMs)
        assertNull(unmeasuredSnap.gpuDurationP50Ms)
        assertNull(unmeasuredSnap.gpuDurationP95Ms)
        assertNull(unmeasuredSnap.gpuDurationSource)
        assertEquals(0f, unmeasuredSnap.gpuFrameMs, 1e-4f)

        // Adding a single 8ms hardware GPU sample alongside unmeasured frames must not dilute gpuFrameMs.
        telemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 1_000_000L,
            uiNanos = 500_000L,
            swapNanos = 1_000_000L,
            drawCalls = 80,
            triangleCount = 24_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            cpuWorkNanos = 6_000_000L,
            gpuWaitNanos = 8_000_000L,
        )
        repeat(3) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 1_000_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 80,
                triangleCount = 24_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 6_000_000L,
                gpuWaitNanos = FramePacingTelemetry.UNMEASURED_DURATION_NS,
            )
        }

        val mixedSnap = telemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(9, mixedSnap.sampleCount)
        assertEquals(1, mixedSnap.gpuDurationSampleCount)
        assertEquals(8.0f, mixedSnap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(8.0f, mixedSnap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(8.0f, mixedSnap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(8.0f, mixedSnap.gpuFrameMs, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP, mixedSnap.gpuDurationSource)
    }

    @Test
    fun `render loop telemetry records only positive GPU durations and averages gpuFrameMs over measured frames only`() {
        val telemetry = FramePacingTelemetry(windowSize = 16)

        // Record unmeasured (-1) and zero (0) GPU frames -> gpuDurationSampleCount stays 0 and percentiles stay null.
        repeat(3) { idx ->
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 50,
                triangleCount = 10_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 5_000_000L,
                gpuWaitNanos = if (idx == 0) 0L else FramePacingTelemetry.UNMEASURED_DURATION_NS,
            )
        }
        val unmeasuredSnap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(3, unmeasuredSnap.sampleCount)
        assertEquals(0, unmeasuredSnap.gpuDurationSampleCount)
        assertNull(unmeasuredSnap.gpuDurationMeanMs)
        assertNull(unmeasuredSnap.gpuDurationP50Ms)
        assertNull(unmeasuredSnap.gpuDurationP95Ms)
        assertNull(unmeasuredSnap.gpuDurationSource)
        assertEquals(0f, unmeasuredSnap.gpuFrameMs, 1e-4f)

        // Add 2 positive measured GPU frames (6ms and 10ms) plus 1 skipped frame -> gpuFrameMs averages only measured frames (8ms).
        for (gpuNs in listOf(6_000_000L, 10_000_000L)) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 50,
                triangleCount = 10_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 5_000_000L,
                gpuWaitNanos = gpuNs,
            )
        }
        telemetry.recordSkippedFrame(targetFrameIntervalNanos = 16_666_667L, workNanos = 4_000_000L)

        val mixedSnap = telemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(6, mixedSnap.sampleCount)
        assertEquals(2, mixedSnap.gpuDurationSampleCount)
        assertEquals(8.0f, mixedSnap.gpuFrameMs, 0.01f)
        assertEquals(8.0f, mixedSnap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(6.0f, mixedSnap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(10.0f, mixedSnap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP, mixedSnap.gpuDurationSource)
    }

    @Test
    fun `gpu duration percentiles clear to null once measured frames roll out of active window`() {
        val telemetry = FramePacingTelemetry(windowSize = 16)

        // Seed 2 measured GPU frames into the 16-frame window.
        for (gpuNs in listOf(4_000_000L, 8_000_000L)) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 20,
                triangleCount = 5_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 5_000_000L,
                gpuWaitNanos = gpuNs,
            )
        }
        val measuredSnap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(2, measuredSnap.gpuDurationSampleCount)
        assertEquals(6.0f, measuredSnap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(4.0f, measuredSnap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(8.0f, measuredSnap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP, measuredSnap.gpuDurationSource)

        // Record 16 unmeasured frames so every slot in the 16-frame rolling window is unmeasured.
        repeat(16) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 20,
                triangleCount = 5_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 5_000_000L,
                gpuWaitNanos = FramePacingTelemetry.UNMEASURED_DURATION_NS,
            )
        }
        val rolledOutSnap = telemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(16, rolledOutSnap.sampleCount)
        assertEquals(0, rolledOutSnap.gpuDurationSampleCount)
        assertEquals(0f, rolledOutSnap.gpuFrameMs, 1e-4f)
        assertNull(rolledOutSnap.gpuDurationMeanMs)
        assertNull(rolledOutSnap.gpuDurationP50Ms)
        assertNull(rolledOutSnap.gpuDurationP95Ms)
        assertNull(rolledOutSnap.gpuDurationSource)
    }

    @Test
    fun `telemetry emits configured backend GPU source and preserves multi-frame completion bursts`() {
        val filamentTelemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
        )
        val glesTelemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
        )

        // Multi-frame completion burst of 3 samples arriving on a single rendered frame: 4ms, 8ms, 12ms.
        val burst = longArrayOf(4_000_000L, 8_000_000L, 12_000_000L, 99_000_000L)
        filamentTelemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 1_000_000L,
            drawCalls = 40,
            triangleCount = 12_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            cpuWorkNanos = 5_000_000L,
            gpuWaitNanos = FramePacingTelemetry.UNMEASURED_DURATION_NS,
            gpuSamplesNanos = burst,
            gpuSampleCount = 3,
        )
        val filamentSnap = filamentTelemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(1, filamentSnap.sampleCount)
        assertEquals(3, filamentSnap.gpuDurationSampleCount)
        assertEquals(8.0f, filamentSnap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(8.0f, filamentSnap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(12.0f, filamentSnap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            filamentSnap.gpuDurationSource,
        )

        val filamentDiag = filamentTelemetry.toDiagnosticsTelemetry(
            fps = 60,
            targetFps = 60,
            meanFrameMs = 16.0f,
            snapshot = filamentSnap,
        )
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            filamentDiag.gpuDurationSource,
        )

        // GLES telemetry records multi-frame burst via recordGpuDurationSamples and rolls out after 16 unmeasured frames.
        glesTelemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 1_000_000L,
            drawCalls = 40,
            triangleCount = 12_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            cpuWorkNanos = 5_000_000L,
            gpuWaitNanos = FramePacingTelemetry.UNMEASURED_DURATION_NS,
        )
        glesTelemetry.recordGpuDurationSamples(longArrayOf(3_000_000L, 9_000_000L), 2)
        val glesSnap = glesTelemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(2, glesSnap.gpuDurationSampleCount)
        assertEquals(6.0f, glesSnap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(3.0f, glesSnap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(9.0f, glesSnap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
            glesSnap.gpuDurationSource,
        )

        repeat(16) {
            glesTelemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 40,
                triangleCount = 12_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 5_000_000L,
                gpuWaitNanos = FramePacingTelemetry.UNMEASURED_DURATION_NS,
            )
        }
        val expiredSnap = glesTelemetry.snapshot(nowNanos = 3_000_000_000L)
        assertEquals(0, expiredSnap.gpuDurationSampleCount)
        assertNull(expiredSnap.gpuDurationMeanMs)
        assertNull(expiredSnap.gpuDurationSource)
    }

    @Test
    fun `distinct Filament and GLES gpuDurationSource constants propagate to snapshot and diagnostics`() {
        val filamentTelemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
        )
        val glesTelemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
        )

        filamentTelemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 1_000_000L,
            drawCalls = 40,
            triangleCount = 8_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            cpuWorkNanos = 4_000_000L,
            gpuWaitNanos = 9_500_000L,
        )
        glesTelemetry.recordGpuDurationSample(3_500_000L)
        glesTelemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 1_000_000L,
            drawCalls = 40,
            triangleCount = 8_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            cpuWorkNanos = 4_000_000L,
            gpuWaitNanos = FramePacingTelemetry.UNMEASURED_DURATION_NS,
        )

        val filamentSnap = filamentTelemetry.snapshot(nowNanos = 1_000_000_000L)
        val glesSnap = glesTelemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            filamentSnap.gpuDurationSource,
        )
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
            glesSnap.gpuDurationSource,
        )

        val filamentDiag = filamentTelemetry.toDiagnosticsTelemetry(
            fps = 60,
            targetFps = 60,
            meanFrameMs = 16.0f,
            snapshot = filamentSnap,
        )
        val glesDiag = glesTelemetry.toDiagnosticsTelemetry(
            fps = 60,
            targetFps = 60,
            meanFrameMs = 16.0f,
            snapshot = glesSnap,
        )
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            filamentDiag.gpuDurationSource,
        )
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
            glesDiag.gpuDurationSource,
        )
    }

    @Test
    fun `recordGpuDurationSample preserves multiple drained samples per frame clears on resetWindow and expires after capacity unmeasured frames`() {
        val telemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
        )

        // Non-positive samples are ignored.
        telemetry.recordGpuDurationSample(0L)
        telemetry.recordGpuDurationSample(FramePacingTelemetry.UNMEASURED_DURATION_NS)
        assertEquals(0, telemetry.snapshot(nowNanos = 1_000_000_000L).gpuDurationSampleCount)

        // Drain 3 samples in a single frame without double-counting in recordRenderLoopFrame.
        telemetry.recordGpuDurationSample(2_000_000L)
        telemetry.recordGpuDurationSample(5_000_000L)
        telemetry.recordGpuDurationSample(8_000_000L)
        telemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 1_000_000L,
            drawCalls = 20,
            triangleCount = 5_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            cpuWorkNanos = 5_000_000L,
            gpuWaitNanos = FramePacingTelemetry.UNMEASURED_DURATION_NS,
        )

        val drainedSnap = telemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(1, drainedSnap.sampleCount)
        assertEquals(3, drainedSnap.gpuDurationSampleCount)
        assertEquals(5.0f, drainedSnap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(5.0f, drainedSnap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(8.0f, drainedSnap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(
            FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
            drainedSnap.gpuDurationSource,
        )

        // After 15 more unmeasured frames (16 total frames since seq 0), the drained samples expire.
        repeat(15) {
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = 16_000_000L,
                deadlineMissed = false,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 500_000L,
                swapNanos = 1_000_000L,
                drawCalls = 20,
                triangleCount = 5_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = 5_000_000L,
                gpuWaitNanos = FramePacingTelemetry.UNMEASURED_DURATION_NS,
            )
        }
        val expiredSnap = telemetry.snapshot(nowNanos = 3_000_000_000L)
        assertEquals(16, expiredSnap.sampleCount)
        assertEquals(0, expiredSnap.gpuDurationSampleCount)
        assertEquals(0f, expiredSnap.gpuFrameMs, 1e-4f)
        assertNull(expiredSnap.gpuDurationMeanMs)
        assertNull(expiredSnap.gpuDurationP50Ms)
        assertNull(expiredSnap.gpuDurationP95Ms)
        assertNull(expiredSnap.gpuDurationSource)

        // Re-seed and verify resetWindow() clears the 3D GPU sample ring immediately.
        telemetry.recordGpuDurationSample(4_000_000L)
        assertEquals(1, telemetry.snapshot(nowNanos = 4_000_000_000L).gpuDurationSampleCount)
        telemetry.resetWindow()
        val resetSnap = telemetry.snapshot(nowNanos = 5_000_000_000L)
        assertEquals(0, resetSnap.gpuDurationSampleCount)
        assertNull(resetSnap.gpuDurationMeanMs)
        assertNull(resetSnap.gpuDurationSource)
    }

    @Test
    fun `WindowFrameMetricsBridge sums explicit CPU stages on API 29-30 and API 31+ without VSync or GPU overlap skew`() {
        // Explicit CPU stages sum to 4.5ms; SWAP_BUFFERS is 2.5ms (so uiToSwap = 7.0ms).
        // TOTAL_DURATION is 24.0ms (includes VSync wait) and GPU_DURATION is 26.0ms (concurrent overlap > total).
        val metrics = mapOf(
            android.view.FrameMetrics.INPUT_HANDLING_DURATION to 400_000L,
            android.view.FrameMetrics.ANIMATION_DURATION to 600_000L,
            android.view.FrameMetrics.LAYOUT_MEASURE_DURATION to 1_000_000L,
            android.view.FrameMetrics.DRAW_DURATION to 1_200_000L,
            android.view.FrameMetrics.SYNC_DURATION to 800_000L,
            android.view.FrameMetrics.COMMAND_ISSUE_DURATION to 500_000L,
            android.view.FrameMetrics.SWAP_BUFFERS_DURATION to 2_500_000L,
            android.view.FrameMetrics.TOTAL_DURATION to 24_000_000L,
            WindowFrameMetricsBridge.GPU_DURATION_METRIC_ID to 26_000_000L,
            WindowFrameMetricsBridge.DEADLINE_METRIC_ID to 16_666_667L,
        )

        // API 30 (pre-S, no GPU_DURATION): CPU stage sum is still recorded cleanly while GPU stays unmeasured.
        val preSTelemetry = FramePacingTelemetry(windowSize = 16)
        val preSBridge = WindowFrameMetricsBridge(
            telemetry = preSTelemetry,
            sdkInt = 30,
            targetFpsProvider = { 60f },
        )
        preSBridge.handleFrameMetrics(
            getMetric = { id -> metrics[id] ?: -1L },
            sampleTimestampNanos = 1_000_000_000L,
        )
        val preSUi = preSTelemetry.snapshot(nowNanos = 1_000_000_000L).uiFrameTelemetry!!
        assertEquals(4.5f, preSUi.cpuFrameMs, 0.01f)
        assertEquals(7.0f, preSUi.uiToSwapMs, 0.01f)
        assertEquals(0f, preSUi.gpuFrameMs, 0.01f)
        assertNull(preSUi.gpuDurationMeanMs)

        // API 31+ (with GPU_DURATION > TOTAL_DURATION): CPU stage sum stays 4.5ms (not clamped to 0 or inflated by VSync).
        val api31Telemetry = FramePacingTelemetry(windowSize = 16)
        val api31Bridge = WindowFrameMetricsBridge(
            telemetry = api31Telemetry,
            sdkInt = 31,
            targetFpsProvider = { 60f },
        )
        api31Bridge.handleFrameMetrics(
            getMetric = { id -> metrics[id] ?: -1L },
            sampleTimestampNanos = 2_000_000_000L,
        )
        val api31Ui = api31Telemetry.snapshot(nowNanos = 2_000_000_000L).uiFrameTelemetry!!
        assertEquals(4.5f, api31Ui.cpuFrameMs, 0.01f)
        assertEquals(7.0f, api31Ui.uiToSwapMs, 0.01f)
        assertEquals(26.0f, api31Ui.gpuFrameMs, 0.01f)
        assertEquals(26.0f, api31Ui.gpuDurationMeanMs!!, 0.01f)
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS, api31Ui.gpuDurationSource)
    }

    @Test
    fun `render loop splits main and offscreen draw load sums totals propagates scope and clears on reset`() {
        val telemetry = FramePacingTelemetry(
            windowSize = 16,
            drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT,
        )

        telemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 1_000_000L,
            drawCalls = 240,
            triangleCount = 90_000,
            textureBytes = 16L * 1024L * 1024L,
            geometryBytes = 8L * 1024L * 1024L,
            shadowBufferBytes = 4L * 1024L * 1024L,
            offscreenDrawCalls = 85,
            offscreenTriangleCount = 32_500,
        )

        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(240, snap.mainPassDrawCalls)
        assertEquals(90_000, snap.mainPassTriangleCount)
        assertEquals(85, snap.offscreenDrawCalls)
        assertEquals(32_500, snap.offscreenTriangleCount)
        assertEquals(325, snap.drawCalls)
        assertEquals(122_500, snap.triangleCount)
        assertEquals(122.5f, snap.kTris, 0.01f)
        assertEquals(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT, snap.drawTelemetryScope)

        val diag = telemetry.toDiagnosticsTelemetry(
            fps = 60,
            targetFps = 60,
            meanFrameMs = 16.0f,
            snapshot = snap,
        )
        assertEquals(325, diag.drawCalls)
        assertEquals(122_500, diag.triangleCount)
        assertEquals(240, diag.mainPassDrawCalls)
        assertEquals(90_000, diag.mainPassTriangleCount)
        assertEquals(85, diag.offscreenDrawCalls)
        assertEquals(32_500, diag.offscreenTriangleCount)
        assertEquals(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT, diag.drawTelemetryScope)

        // Negative values clamp to zero, and omitting offscreen args keeps offscreen at 0.
        telemetry.setDrawTelemetryScope(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE)
        telemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 0L,
            avatarSkinNanos = 0L,
            uiNanos = 0L,
            swapNanos = 0L,
            drawCalls = 110,
            triangleCount = 44_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            offscreenDrawCalls = -10,
            offscreenTriangleCount = -500,
        )
        val clampedSnap = telemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(110, clampedSnap.mainPassDrawCalls)
        assertEquals(44_000, clampedSnap.mainPassTriangleCount)
        assertEquals(0, clampedSnap.offscreenDrawCalls)
        assertEquals(0, clampedSnap.offscreenTriangleCount)
        assertEquals(110, clampedSnap.drawCalls)
        assertEquals(44_000, clampedSnap.triangleCount)
        assertEquals(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE, clampedSnap.drawTelemetryScope)

        // resetWindow clears split counters while preserving configured scope.
        telemetry.resetWindow()
        val resetSnap = telemetry.snapshot(nowNanos = 3_000_000_000L)
        assertEquals(0, resetSnap.drawCalls)
        assertEquals(0, resetSnap.triangleCount)
        assertEquals(0, resetSnap.mainPassDrawCalls)
        assertEquals(0, resetSnap.mainPassTriangleCount)
        assertEquals(0, resetSnap.offscreenDrawCalls)
        assertEquals(0, resetSnap.offscreenTriangleCount)
        assertEquals(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE, resetSnap.drawTelemetryScope)
    }

    @Test
    fun `recordDrawLoad updates snapshot draw counters without mutating frame pacing samples`() {
        val telemetry = FramePacingTelemetry(
            windowSize = 16,
            drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE,
        )
        telemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 250_000L,
            swapNanos = 1_500_000L,
            drawCalls = 40,
            triangleCount = 12_000,
            textureBytes = 4L * 1024L * 1024L,
            geometryBytes = 2L * 1024L * 1024L,
            shadowBufferBytes = 1L * 1024L * 1024L,
            offscreenDrawCalls = 10,
            offscreenTriangleCount = 3_000,
        )

        // Updating draw load at rollover or diagnostics snapshot updates counters without adding a frame sample.
        telemetry.recordDrawLoad(
            drawCalls = 125,
            triangleCount = 48_000,
            offscreenDrawCalls = 35,
            offscreenTriangleCount = 14_000,
        )
        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(1, snap.sampleCount)
        assertEquals(0, snap.jankFrames)
        assertEquals(16.0f, snap.p50FrameMs, 0.01f)
        assertEquals(125, snap.mainPassDrawCalls)
        assertEquals(48_000, snap.mainPassTriangleCount)
        assertEquals(35, snap.offscreenDrawCalls)
        assertEquals(14_000, snap.offscreenTriangleCount)
        assertEquals(160, snap.drawCalls)
        assertEquals(62_000, snap.triangleCount)
        assertEquals(FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE, snap.drawTelemetryScope)

        // Negative values clamp to zero.
        telemetry.recordDrawLoad(
            drawCalls = -5,
            triangleCount = -100,
            offscreenDrawCalls = -2,
            offscreenTriangleCount = -50,
        )
        val clampedSnap = telemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(1, clampedSnap.sampleCount)
        assertEquals(0, clampedSnap.mainPassDrawCalls)
        assertEquals(0, clampedSnap.mainPassTriangleCount)
        assertEquals(0, clampedSnap.offscreenDrawCalls)
        assertEquals(0, clampedSnap.offscreenTriangleCount)
        assertEquals(0, clampedSnap.drawCalls)
        assertEquals(0, clampedSnap.triangleCount)
    }
}
