package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import com.google.android.filament.Renderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SecondaryRendererSkipFrameTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `BuildStudioFramePacer emits RATE_CAP_OR_DUPLICATE_VSYNC on VSync skip and BEGIN_FRAME_BACKOFF on declined beginFrame`() {
        val skipped = mutableListOf<Pair<Long, FilamentSkipFrameReason>>()
        val stats = FilamentSkipFrameStatsTracker()
        val pacer = BuildStudioFramePacer(
            capTo30Fps = true,
            scheduleFrame = {},
            cancelFrame = {},
        )

        fun recordSkip(frameTimeNanos: Long, reason: FilamentSkipFrameReason) {
            val _ = skipFilamentFrameIfAlive(
                destroyed = false,
                hasRenderer = true,
                frameTimeNanos = frameTimeNanos,
                reason = reason,
                onSkipFrame = { ts, hint ->
                    stats.record(hint)
                    skipped += ts to reason
                },
            )
        }

        // Initial render succeeds: no skip emitted.
        pacer.markDirty(started = true, destroyed = false)
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = 100_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                onSkippedFrame = ::recordSkip,
                renderFrame = { true },
            ),
        )
        assertTrue(skipped.isEmpty())
        assertEquals(0L, stats.totalCount)

        // 10 ms later under 30 FPS cap: VSync pacing skips frame -> RATE_CAP_OR_DUPLICATE_VSYNC (SPURIOUS).
        pacer.markDirty(started = true, destroyed = false)
        assertFalse(
            pacer.onDoFrame(
                frameTimeNanos = 110_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                onSkippedFrame = ::recordSkip,
                renderFrame = { true },
            ),
        )
        assertEquals(
            listOf(110_000_000L to FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC),
            skipped,
        )
        assertEquals(1L, stats.spuriousCount)
        assertEquals(0L, stats.displayStuffedCount)

        // 40 ms later: pacing allows render, but beginFrame declines (renderFrame returns false) -> BEGIN_FRAME_BACKOFF (DISPLAY_STUFFED).
        assertFalse(
            pacer.onDoFrame(
                frameTimeNanos = 150_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                onSkippedFrame = ::recordSkip,
                renderFrame = { false },
            ),
        )
        assertEquals(
            listOf(
                110_000_000L to FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC,
                150_000_000L to FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF,
            ),
            skipped,
        )
        assertEquals(1L, stats.spuriousCount)
        assertEquals(1L, stats.displayStuffedCount)
        assertEquals(2L, stats.totalCount)

        // Paused, destroyed, or missing surface early exits must never emit onSkippedFrame.
        pacer.setPaused(paused = true, started = true, destroyed = false)
        assertFalse(
            pacer.onDoFrame(
                frameTimeNanos = 200_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                onSkippedFrame = ::recordSkip,
                renderFrame = { true },
            ),
        )
        pacer.setPaused(paused = false, started = true, destroyed = false)
        assertFalse(
            pacer.onDoFrame(
                frameTimeNanos = 210_000_000L,
                started = true,
                destroyed = true,
                hasSurface = true,
                onSkippedFrame = ::recordSkip,
                renderFrame = { true },
            ),
        )
        assertFalse(
            pacer.onDoFrame(
                frameTimeNanos = 220_000_000L,
                started = true,
                destroyed = false,
                hasSurface = false,
                onSkippedFrame = ::recordSkip,
                renderFrame = { true },
            ),
        )
        assertEquals(2, skipped.size)
    }

    @Test
    fun `DressingRoomFrameScheduler emits RATE_CAP_OR_DUPLICATE_VSYNC on VSync skip and BEGIN_FRAME_BACKOFF on declined beginFrame`() {
        val skipped = mutableListOf<Pair<Long, FilamentSkipFrameReason>>()
        val stats = FilamentSkipFrameStatsTracker()
        val scheduler = DressingRoomFrameScheduler(
            postFrameCallback = {},
            removeFrameCallback = {},
        )
        scheduler.onStarted()
        scheduler.onSurfaceReady()

        val decision30 = AdaptiveVSyncController().resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(isCharging = true, batteryPercent = 90),
            userFrameRateCap = FrameRateCap.FPS_30,
            deviceTier = DeviceTier.STANDARD,
        )

        fun recordSkip(frameTimeNanos: Long, reason: FilamentSkipFrameReason) {
            val _ = skipFilamentFrameIfAlive(
                destroyed = false,
                hasRenderer = true,
                frameTimeNanos = frameTimeNanos,
                reason = reason,
                onSkipFrame = { ts, hint ->
                    stats.record(hint)
                    skipped += ts to reason
                },
            )
        }

        // First frame submits cleanly: no skip emitted.
        assertTrue(
            scheduler.onDoFrame(
                frameTimeNanos = 1_000_000_000L,
                vsyncDecision = decision30,
                onSkippedFrame = ::recordSkip,
            ) { _, _, _, _, _ -> true },
        )
        assertTrue(skipped.isEmpty())

        // 16.67 ms later under 30 FPS cap: VSync pacing skips -> RATE_CAP_OR_DUPLICATE_VSYNC (SPURIOUS).
        scheduler.markCameraDirty()
        assertFalse(
            scheduler.onDoFrame(
                frameTimeNanos = 1_016_666_667L,
                vsyncDecision = decision30,
                onSkippedFrame = ::recordSkip,
            ) { _, _, _, _, _ -> true },
        )
        assertEquals(
            listOf(1_016_666_667L to FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC),
            skipped,
        )
        assertEquals(1L, stats.spuriousCount)

        // 40 ms later: pacing allows render, but beginFrame declines -> BEGIN_FRAME_BACKOFF (DISPLAY_STUFFED).
        assertFalse(
            scheduler.onDoFrame(
                frameTimeNanos = 1_040_000_000L,
                vsyncDecision = decision30,
                onSkippedFrame = ::recordSkip,
            ) { _, _, _, _, _ -> false },
        )
        assertEquals(
            listOf(
                1_016_666_667L to FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC,
                1_040_000_000L to FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF,
            ),
            skipped,
        )
        assertEquals(1L, stats.spuriousCount)
        assertEquals(1L, stats.displayStuffedCount)
        assertEquals(2L, stats.totalCount)

        // Destroyed or surface-destroyed early exits must not emit onSkippedFrame.
        scheduler.onSurfaceDestroyed()
        assertFalse(
            scheduler.onDoFrame(
                frameTimeNanos = 1_100_000_000L,
                vsyncDecision = decision30,
                onSkippedFrame = ::recordSkip,
            ) { _, _, _, _, _ -> true },
        )
        scheduler.onDestroyed()
        assertFalse(
            scheduler.onDoFrame(
                frameTimeNanos = 1_150_000_000L,
                vsyncDecision = decision30,
                onSkippedFrame = ::recordSkip,
            ) { _, _, _, _, _ -> true },
        )
        assertEquals(2, skipped.size)
    }

    @Test
    fun `ArSpatialInspector pacing skip and beginFrame backoff emit SPURIOUS and DISPLAY_STUFFED`() {
        val pacingCoordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val telemetry = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            appVsyncOffsetNanos = 0L,
            presentationDeadlineNanos = 16_666_667L,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 90),
        )
        val _ = pacingCoordinator.syncDisplayTelemetry(
            telemetry = telemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
        )

        val stats = FilamentSkipFrameStatsTracker()
        val recorded = mutableListOf<Pair<Long, Renderer.SkipFrameHint>>()
        fun recordAndSkip(ts: Long, hint: Renderer.SkipFrameHint) {
            stats.record(hint)
            recorded += ts to hint
        }

        // First frame renders at t = 1_000 ms.
        val t0 = 1_000_000_000L
        assertTrue(pacingCoordinator.shouldRenderFrame(t0))
        pacingCoordinator.lastRenderedFrameNanos = t0

        // +16.67 ms is paced out by 30 FPS cap -> SPURIOUS.
        val tPaced = t0 + 16_666_667L
        assertFalse(pacingCoordinator.shouldRenderFrame(tPaced))
        assertTrue(
            skipFilamentFrameIfAlive(
                destroyed = false,
                hasRenderer = true,
                frameTimeNanos = tPaced,
                reason = FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC,
                onSkipFrame = ::recordAndSkip,
            ),
        )

        // +40 ms passes pacing, but beginFrame returns false -> DISPLAY_STUFFED.
        val tBackoff = t0 + 40_000_000L
        assertTrue(pacingCoordinator.shouldRenderFrame(tBackoff))
        assertTrue(
            skipFilamentFrameIfAlive(
                destroyed = false,
                hasRenderer = true,
                frameTimeNanos = tBackoff,
                reason = FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF,
                onSkipFrame = ::recordAndSkip,
            ),
        )

        assertEquals(
            listOf(
                tPaced to Renderer.SkipFrameHint.SPURIOUS,
                tBackoff to Renderer.SkipFrameHint.DISPLAY_STUFFED,
            ),
            recorded,
        )
        assertEquals(1L, stats.spuriousCount)
        assertEquals(1L, stats.displayStuffedCount)
        assertEquals(2L, stats.totalCount)
    }

    @Test
    fun `secondary renderer trim reclaim emits RECLAIM_MEMORY once for stopped and aggressive trims only`() {
        val stats = FilamentSkipFrameStatsTracker()
        val recorded = mutableListOf<Pair<Long, Renderer.SkipFrameHint>>()
        fun recordAndSkip(ts: Long, hint: Renderer.SkipFrameHint) {
            stats.record(hint)
            recorded += ts to hint
        }

        // Moderate and normal foreground trims must NOT emit RECLAIM_MEMORY.
        for (tier in listOf(MemoryTrimTier.MODERATE, MemoryTrimTier.NORMAL)) {
            assertFalse(
                reclaimFilamentMemoryOnTrimIfNeeded(
                    destroyed = false,
                    hasRenderer = true,
                    aggressive = tier.isAggressive,
                    fromStoppedHandler = false,
                    inFrame = false,
                    onSkipFrame = ::recordAndSkip,
                ),
            )
        }
        assertTrue(recorded.isEmpty())
        assertEquals(0L, stats.reclaimMemoryCount)

        // Stopped moderate trim emits RECLAIM_MEMORY once with vsyncTimeNanos = 0L.
        assertTrue(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = true,
                aggressive = MemoryTrimTier.MODERATE.isAggressive,
                fromStoppedHandler = true,
                inFrame = false,
                onSkipFrame = ::recordAndSkip,
            ),
        )
        assertEquals(listOf(0L to Renderer.SkipFrameHint.RECLAIM_MEMORY), recorded)
        assertEquals(1L, stats.reclaimMemoryCount)

        // Aggressive foreground trim emits RECLAIM_MEMORY once with vsyncTimeNanos = 0L.
        assertTrue(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = true,
                aggressive = MemoryTrimTier.AGGRESSIVE.isAggressive,
                fromStoppedHandler = false,
                inFrame = false,
                onSkipFrame = ::recordAndSkip,
            ),
        )
        assertEquals(2, recorded.size)
        assertEquals(0L to Renderer.SkipFrameHint.RECLAIM_MEMORY, recorded[1])
        assertEquals(2L, stats.reclaimMemoryCount)

        // Precondition guard: inFrame = true, destroyed = true, or hasRenderer = false suppress RECLAIM_MEMORY.
        assertFalse(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = true,
                aggressive = true,
                fromStoppedHandler = true,
                inFrame = true,
                onSkipFrame = ::recordAndSkip,
            ),
        )
        assertFalse(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = true,
                hasRenderer = true,
                aggressive = true,
                fromStoppedHandler = true,
                inFrame = false,
                onSkipFrame = ::recordAndSkip,
            ),
        )
        assertFalse(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = false,
                aggressive = true,
                fromStoppedHandler = true,
                inFrame = false,
                onSkipFrame = ::recordAndSkip,
            ),
        )
        assertEquals(2L, stats.reclaimMemoryCount)
    }
}
