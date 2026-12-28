package app.linkpoint.viewer.world.shared

import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.BuildStudioFramePacer
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.DressingRoomFrameScheduler
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.ThermalPressure
import app.linkpoint.viewer.world.VSyncDecision
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.gles.GlesPresentationPacingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresentationPacingPolicyTest {
    private fun telemetryFor(
        refreshRateHz: Float,
        deadlineNanos: Long = (1_000_000_000.0 / refreshRateHz).toLong(),
        vsyncOffsetNanos: Long = 0L,
    ): DisplayPowerTelemetry = DisplayPowerTelemetry(
        refreshRateHz = refreshRateHz,
        presentationDeadlineNanos = deadlineNanos,
        appVsyncOffsetNanos = vsyncOffsetNanos,
        powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
    )

    private fun resolveDecision(
        refreshRateHz: Float,
        cap: FrameRateCap,
        mode: VSyncMode = VSyncMode.ADAPTIVE,
    ): VSyncDecision = AdaptiveVSyncController().resolve(
        mode = mode,
        displayRefreshHz = refreshRateHz,
        power = DevicePowerState(isCharging = true, batteryPercent = 100),
        userFrameRateCap = cap,
    )

    @Test
    fun `integer divisor caps produce steady monotonic presentation intervals on 90 and 120 Hz`() {
        val policy = PresentationPacingPolicy()
        val telemetry120 = telemetryFor(120f)
        val decision30 = resolveDecision(120f, FrameRateCap.FPS_30)
        val period30 = PresentationPacingPolicy.targetFramePeriodNanos(30f)

        val t0 = 10_000_000_000L
        val p0 = policy.computePresentationTimeNanos(t0, decision30, telemetry120)
        val p1 = policy.computePresentationTimeNanos(t0 + 33_333_333L, decision30, telemetry120)
        val p2 = policy.computePresentationTimeNanos(t0 + 66_666_666L, decision30, telemetry120)

        assertNotNull(p0)
        assertEquals(p0!! + period30, p1)
        assertEquals(p1!! + period30, p2)

        // 60 FPS cap on 120 Hz
        val decision60 = resolveDecision(120f, FrameRateCap.FPS_60)
        val period60 = PresentationPacingPolicy.targetFramePeriodNanos(60f)
        policy.onVSyncDecisionChanged(decision60)
        assertEquals(0L, policy.lastTargetPresentationNanos)

        val q0 = policy.computePresentationTimeNanos(t0 + 100_000_000L, decision60, telemetry120)
        val q1 = policy.computePresentationTimeNanos(t0 + 116_666_666L, decision60, telemetry120)
        assertEquals(q0!! + period60, q1)
    }

    @Test
    fun `non divisor caps 24 and 45 FPS eliminate VSync boundary judder`() {
        val policy = PresentationPacingPolicy()
        val telemetry120 = telemetryFor(120f)
        val decision45 = resolveDecision(120f, FrameRateCap.FPS_45)
        val period45 = PresentationPacingPolicy.targetFramePeriodNanos(45f)

        // 120 Hz VSync ticks (8.333ms) delivering alternating 3-tick (25ms) and 2-tick (16.667ms) steps for 45 FPS
        val vsync120 = 8_333_333L
        val t0 = 20_000_000_000L
        val p0 = policy.computePresentationTimeNanos(t0, decision45, telemetry120)!!
        val p1 = policy.computePresentationTimeNanos(t0 + 3 * vsync120, decision45, telemetry120)!!
        val p2 = policy.computePresentationTimeNanos(t0 + 5 * vsync120, decision45, telemetry120)!!
        val p3 = policy.computePresentationTimeNanos(t0 + 8 * vsync120, decision45, telemetry120)!!

        assertEquals(period45, p1 - p0)
        assertEquals(period45, p2 - p1)
        assertEquals(period45, p3 - p2)

        // 24 FPS on 60 Hz (alternating 2-tick 33.33ms and 3-tick 50ms VSync steps)
        val telemetry60 = telemetryFor(60f)
        val decision24 = resolveDecision(60f, FrameRateCap.FPS_24)
        val period24 = PresentationPacingPolicy.targetFramePeriodNanos(24f)
        val vsync60 = 16_666_667L
        val s0 = 30_000_000_000L
        val r0 = policy.computePresentationTimeNanos(s0, decision24, telemetry60)!!
        val r1 = policy.computePresentationTimeNanos(s0 + 2 * vsync60, decision24, telemetry60)!!
        val r2 = policy.computePresentationTimeNanos(s0 + 5 * vsync60, decision24, telemetry60)!!

        assertEquals(period24, r1 - r0)
        assertEquals(period24, r2 - r1)
    }

    @Test
    fun `drift exceeding one target period clamps cleanly to nominal presentation time`() {
        val policy = PresentationPacingPolicy()
        val telemetry60 = telemetryFor(60f)
        val decision30 = resolveDecision(60f, FrameRateCap.FPS_30)
        val lead = PresentationPacingPolicy.presentationLeadNanos(telemetry60)
        val period30 = PresentationPacingPolicy.targetFramePeriodNanos(30f)

        val t0 = 40_000_000_000L
        val p0 = policy.computePresentationTimeNanos(t0, decision30, telemetry60)!!
        assertEquals(t0 + lead, p0)

        // Small drift (5 ms) stays anchored to p0 + period30
        val p1 = policy.computePresentationTimeNanos(t0 + period30 + 5_000_000L, decision30, telemetry60)!!
        assertEquals(p0 + period30, p1)

        // Large stall (> 2 target periods) snaps back to nominalPresentNanos
        val tStall = t0 + period30 * 5L
        val pStall = policy.computePresentationTimeNanos(tStall, decision30, telemetry60)!!
        assertEquals(tStall + lead, pStall)
    }

    @Test
    fun `uncapped native refresh, capture bypass, and non positive frameTimeNanos bypass and clear anchor`() {
        val policy = PresentationPacingPolicy()
        val telemetry120 = telemetryFor(120f)
        val decision30 = resolveDecision(120f, FrameRateCap.FPS_30)
        val decisionNative = resolveDecision(120f, FrameRateCap.AUTO)

        val t0 = 50_000_000_000L
        assertNotNull(policy.computePresentationTimeNanos(t0, decision30, telemetry120))
        assertTrue(policy.lastTargetPresentationNanos > 0L)

        // Capture bypass (cubemap / portrait) returns null and resets anchor
        assertNull(policy.computePresentationTimeNanos(t0 + 33_333_333L, decision30, telemetry120, bypassForCapture = true))
        assertEquals(0L, policy.lastTargetPresentationNanos)

        // Re-anchor then switch to uncapped native refresh
        assertNotNull(policy.computePresentationTimeNanos(t0 + 66_666_666L, decision30, telemetry120))
        assertNull(policy.computePresentationTimeNanos(t0 + 75_000_000L, decisionNative, telemetry120))
        assertEquals(0L, policy.lastTargetPresentationNanos)

        // Non-positive frameTimeNanos returns null and resets anchor
        assertNotNull(policy.computePresentationTimeNanos(t0 + 100_000_000L, decision30, telemetry120))
        assertNull(policy.computePresentationTimeNanos(0L, decision30, telemetry120))
        assertEquals(0L, policy.lastTargetPresentationNanos)
        assertNull(policy.computePresentationTimeNanos(-1L, decision30, telemetry120))
        assertEquals(0L, policy.lastTargetPresentationNanos)
    }

    @Test
    fun `SharedFramePacingCoordinator exposes presentation pacing, resets on cadence or lifecycle, and preserves ADPF guardrail`() {
        val coordinator = SharedFramePacingCoordinator()
        val telemetry120 = telemetryFor(120f)

        val sync30 = coordinator.syncDisplayTelemetry(
            telemetry = telemetry120,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(30f, sync30.decision.targetFps, 0.5f)

        val t0 = 60_000_000_000L
        val p0 = coordinator.computePresentationTimeNanos(t0)!!
        val p1 = coordinator.computePresentationTimeNanos(t0 + 33_333_333L)!!
        assertEquals(PresentationPacingPolicy.targetFramePeriodNanos(30f), p1 - p0)

        // Cadence transition to 60 FPS via syncDisplayTelemetry resets anchor
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = telemetry120,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_60,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(0L, coordinator.presentationPacing.lastTargetPresentationNanos)

        // Lifecycle reset clears anchor
        assertNotNull(coordinator.computePresentationTimeNanos(t0 + 50_000_000L))
        val _ = coordinator.resetOnLifecycleTransition(resetRenderedTimestamp = false, resetLoadState = false)
        assertEquals(0L, coordinator.presentationPacing.lastTargetPresentationNanos)

        // Guardrail: synthetic presentationTimeNanos does not mask deadline misses or alter ADPF duration
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = t0,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            presentationTimeNanos = t0 + 16_666_667L,
        )
        val stallResult = coordinator.recordRenderedFrame(
            frameTimeNanos = t0 + 50_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            presentationTimeNanos = t0 + 33_333_334L,
        )
        assertTrue("Synthetic presentation timestamp must never mask real deadline miss", stallResult.deadlineMissed)
    }

    @Test
    fun `GlesPresentationPacingPolicy delegates identically to shared PresentationPacingPolicy`() {
        val shared = PresentationPacingPolicy()
        val gles = GlesPresentationPacingPolicy()
        val telemetry120 = telemetryFor(120f)
        val decision45 = resolveDecision(120f, FrameRateCap.FPS_45)
        val vsync120 = 8_333_333L
        val base = 70_000_000_000L

        val offsets = longArrayOf(0L, 3 * vsync120, 5 * vsync120, 8 * vsync120, 20 * vsync120)
        for (offset in offsets) {
            val expected = shared.computePresentationTimeNanos(base + offset, decision45, telemetry120)
            val actual = gles.computePresentationTimeNanos(base + offset, decision45, telemetry120)
            assertEquals(expected, actual)
            assertEquals(shared.lastTargetPresentationNanos, gles.lastTargetPresentationNanos)
            assertEquals(shared.lastTargetFps, gles.lastTargetFps, 0f)
        }

        // EGL probing and fallback swap interval remain unchanged
        assertTrue(GlesPresentationPacingPolicy.supportsPresentationTime("EGL_KHR_image EGL_ANDROID_presentation_time"))
        assertFalse(GlesPresentationPacingPolicy.supportsPresentationTime("EGL_ANDROID_presentation_time_extra"))
        val decision30On60 = resolveDecision(60f, FrameRateCap.FPS_30)
        assertEquals(1, GlesPresentationPacingPolicy.resolveFallbackSwapInterval(decision30On60, supportsPresentationTime = true))
        assertEquals(2, GlesPresentationPacingPolicy.resolveFallbackSwapInterval(decision30On60, supportsPresentationTime = false))
    }

    @Test
    fun `BuildStudioFramePacer chains active frames and re anchors cleanly after idle gap or pause`() {
        val telemetry60 = telemetryFor(60f)
        val decision30 = resolveDecision(60f, FrameRateCap.FPS_30)
        val period30 = PresentationPacingPolicy.targetFramePeriodNanos(30f)
        val lead60 = PresentationPacingPolicy.presentationLeadNanos(telemetry60)
        val scheduled = ArrayList<Long>()
        val pacer = BuildStudioFramePacer(
            capTo30Fps = true,
            scheduleFrame = {},
            cancelFrame = {},
            initialVSyncDecision = decision30,
        )

        val t0 = 80_000_000_000L
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = t0,
                started = true,
                destroyed = false,
                hasSurface = true,
            ) {
                scheduled.add(pacer.computePresentationTimeNanos(t0, telemetry60)!!)
                true
            },
        )
        // Continuous active frame at +33.33ms chains smoothly
        pacer.markDirty(started = true, destroyed = false)
        val t1 = t0 + period30
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = t1,
                started = true,
                destroyed = false,
                hasSurface = true,
            ) {
                scheduled.add(pacer.computePresentationTimeNanos(t1, telemetry60)!!)
                true
            },
        )
        assertEquals(scheduled[0] + period30, scheduled[1])

        // Moderate idle gap (50ms on 30 FPS) would have yielded anchored == t2 (past/now) without idle reset
        pacer.markDirty(started = true, destroyed = false)
        val tIdle = t1 + 50_000_000L
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = tIdle,
                started = true,
                destroyed = false,
                hasSurface = true,
            ) {
                scheduled.add(pacer.computePresentationTimeNanos(tIdle, telemetry60)!!)
                true
            },
        )
        assertEquals("Idle gap must re-anchor to nominal future presentation time", tIdle + lead60, scheduled[2])
        assertTrue("Re-anchored timestamp must stay strictly in the future", scheduled[2] > tIdle)

        // Pause resets anchor
        pacer.setPaused(paused = true, started = true, destroyed = false)
        assertEquals(0L, pacer.presentationPacing.lastTargetPresentationNanos)
    }

    @Test
    fun `DressingRoomFrameScheduler re anchors after idle gap and bypasses portrait capture`() {
        val coordinator = SharedFramePacingCoordinator()
        val telemetry60 = telemetryFor(60f)
        val sync30 = coordinator.syncDisplayTelemetry(
            telemetry = telemetry60,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val period30 = PresentationPacingPolicy.targetFramePeriodNanos(30f)
        val lead60 = PresentationPacingPolicy.presentationLeadNanos(telemetry60)
        val scheduler = DressingRoomFrameScheduler(
            postFrameCallback = {},
            removeFrameCallback = {},
            onResetPresentationPacing = { coordinator.resetPresentationPacing() },
        )
        scheduler.onStarted()
        scheduler.onSurfaceReady()

        val t0 = 90_000_000_000L
        var p0: Long? = null
        assertTrue(
            scheduler.onDoFrame(t0, sync30.decision) { _, _, _, _, _ ->
                p0 = coordinator.computePresentationTimeNanos(t0, telemetry60)
                true
            },
        )
        assertEquals(t0 + lead60, p0)

        // Idle gap of 66.67ms triggers onResetPresentationPacing before renderFrame
        scheduler.markCameraDirty()
        val tIdle = t0 + 66_666_667L
        var pIdle: Long? = null
        assertTrue(
            scheduler.onDoFrame(tIdle, sync30.decision) { _, _, _, _, _ ->
                pIdle = coordinator.computePresentationTimeNanos(tIdle, telemetry60)
                true
            },
        )
        assertEquals(tIdle + lead60, pIdle)
        assertTrue(pIdle!! > tIdle)

        // Portrait capture bypasses setPresentationTime and clears anchor
        var pCapture: Long? = 1L
        assertTrue(
            scheduler.renderForCapture(tIdle + period30) { _, _, _, _, _ ->
                pCapture = coordinator.computePresentationTimeNanos(
                    frameTimeNanos = tIdle + period30,
                    telemetry = telemetry60,
                    bypassForCapture = true,
                )
                true
            },
        )
        assertNull(pCapture)
        assertEquals(0L, coordinator.presentationPacing.lastTargetPresentationNanos)

        // Surface destroyed resets anchor
        scheduler.markCameraDirty()
        assertTrue(
            scheduler.onDoFrame(tIdle + period30 * 2, sync30.decision) { _, _, _, _, _ ->
                assertNotNull(coordinator.computePresentationTimeNanos(tIdle + period30 * 2, telemetry60))
                true
            },
        )
        assertTrue(coordinator.presentationPacing.lastTargetPresentationNanos > 0L)
        scheduler.onSurfaceDestroyed()
        assertEquals(0L, coordinator.presentationPacing.lastTargetPresentationNanos)
    }
}
