package app.linkpoint.viewer.world

import com.google.android.filament.Renderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilamentSkipFramePolicyTest {

    @Test
    fun `resolveSkipFrameHint maps every skip reason to exact Filament 1_82 SkipFrameHint`() {
        assertEquals(
            Renderer.SkipFrameHint.DISPLAY_STUFFED,
            resolveSkipFrameHint(FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF),
        )
        assertEquals(
            Renderer.SkipFrameHint.SPURIOUS,
            resolveSkipFrameHint(FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC),
        )
        assertEquals(
            Renderer.SkipFrameHint.IDLE,
            resolveSkipFrameHint(FilamentSkipFrameReason.IDLE_NO_WORK),
        )
        assertEquals(
            Renderer.SkipFrameHint.RECLAIM_MEMORY,
            resolveSkipFrameHint(FilamentSkipFrameReason.MEMORY_TRIM),
        )
    }

    @Test
    fun `shouldRenderOrSkipFilamentFrame passes SPURIOUS by default and respects custom reasons and guards`() {
        val recorded = mutableListOf<Pair<Long, Renderer.SkipFrameHint>>()

        assertFalse(
            shouldRenderOrSkipFilamentFrame(
                destroyed = false,
                hasRenderer = true,
                shouldRender = false,
                frameTimeNanos = 100L,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertEquals(listOf(100L to Renderer.SkipFrameHint.SPURIOUS), recorded)

        assertFalse(
            shouldRenderOrSkipFilamentFrame(
                destroyed = false,
                hasRenderer = true,
                shouldRender = false,
                frameTimeNanos = 200L,
                skipReason = FilamentSkipFrameReason.IDLE_NO_WORK,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertEquals(
            listOf(
                100L to Renderer.SkipFrameHint.SPURIOUS,
                200L to Renderer.SkipFrameHint.IDLE,
            ),
            recorded,
        )

        // When shouldRender is true, onSkipFrame must never be invoked.
        assertTrue(
            shouldRenderOrSkipFilamentFrame(
                destroyed = false,
                hasRenderer = true,
                shouldRender = true,
                frameTimeNanos = 300L,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertEquals(2, recorded.size)

        // Destroyed or missing renderer must never invoke onSkipFrame.
        assertFalse(
            shouldRenderOrSkipFilamentFrame(
                destroyed = true,
                hasRenderer = true,
                shouldRender = false,
                frameTimeNanos = 400L,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertFalse(
            shouldRenderOrSkipFilamentFrame(
                destroyed = false,
                hasRenderer = false,
                shouldRender = false,
                frameTimeNanos = 500L,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertEquals(2, recorded.size)
    }

    @Test
    fun `beginFrameBackoff cooldown deferral invokes DISPLAY_STUFFED and guards destroyed or missing renderer`() {
        val backoff = FilamentBeginFrameBackoff()
        val tracker = FilamentSkipFrameStatsTracker()
        val recorded = mutableListOf<Pair<Long, Renderer.SkipFrameHint>>()

        // Two consecutive beginFrame skips arm a 1-tick cooldown.
        backoff.onBeginFrameSkipped()
        backoff.onBeginFrameSkipped()
        assertEquals(1, backoff.remainingCooldownTicks)

        val deferredTickNs = 16_666_667L
        assertFalse(backoff.shouldAttemptBeginFrame(bypassForCapture = false))
        assertTrue(
            skipFilamentFrameIfAlive(
                destroyed = false,
                hasRenderer = true,
                frameTimeNanos = deferredTickNs,
                reason = FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF,
                onSkipFrame = { ts, hint ->
                    tracker.record(hint)
                    recorded += ts to hint
                },
            ),
        )
        assertEquals(listOf(deferredTickNs to Renderer.SkipFrameHint.DISPLAY_STUFFED), recorded)
        assertEquals(1L, tracker.displayStuffedCount)

        // Guarded against destroyed and missing renderer.
        assertFalse(
            skipFilamentFrameIfAlive(
                destroyed = true,
                hasRenderer = true,
                frameTimeNanos = 33_333_334L,
                reason = FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF,
                onSkipFrame = { ts, hint ->
                    tracker.record(hint)
                    recorded += ts to hint
                },
            ),
        )
        assertFalse(
            skipFilamentFrameIfAlive(
                destroyed = false,
                hasRenderer = false,
                frameTimeNanos = 50_000_000L,
                reason = FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF,
                onSkipFrame = { ts, hint ->
                    tracker.record(hint)
                    recorded += ts to hint
                },
            ),
        )
        assertEquals(1, recorded.size)
        assertEquals(1L, tracker.displayStuffedCount)
    }

    @Test
    fun `reclaimFilamentMemoryOnTrimIfNeeded runs once on aggressive or stopped trims and skips light foreground trims`() {
        val recorded = mutableListOf<Pair<Long, Renderer.SkipFrameHint>>()

        // Light / moderate foreground trim must NOT call RECLAIM_MEMORY.
        assertFalse(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = true,
                aggressive = false,
                fromStoppedHandler = false,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertTrue(recorded.isEmpty())

        // Aggressive foreground trim invokes RECLAIM_MEMORY with vsync = 0L once.
        assertTrue(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = true,
                aggressive = true,
                fromStoppedHandler = false,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertEquals(listOf(0L to Renderer.SkipFrameHint.RECLAIM_MEMORY), recorded)

        // Non-aggressive stopped trim invokes RECLAIM_MEMORY with vsync = 0L once.
        assertTrue(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = true,
                aggressive = false,
                fromStoppedHandler = true,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertEquals(2, recorded.size)
        assertEquals(0L to Renderer.SkipFrameHint.RECLAIM_MEMORY, recorded[1])

        // Both aggressive AND stopped trim still invokes RECLAIM_MEMORY only once for that cycle.
        assertTrue(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = true,
                aggressive = true,
                fromStoppedHandler = true,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertEquals(3, recorded.size)
        assertEquals(0L to Renderer.SkipFrameHint.RECLAIM_MEMORY, recorded[2])

        // Guarded against destroyed, missing renderer, or active beginFrame/endFrame window.
        assertFalse(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = true,
                hasRenderer = true,
                aggressive = true,
                fromStoppedHandler = true,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertFalse(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = false,
                aggressive = true,
                fromStoppedHandler = true,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertFalse(
            reclaimFilamentMemoryOnTrimIfNeeded(
                destroyed = false,
                hasRenderer = true,
                aggressive = true,
                fromStoppedHandler = false,
                inFrame = true,
                onSkipFrame = { ts, hint -> recorded += ts to hint },
            ),
        )
        assertEquals(3, recorded.size)
    }

    @Test
    fun `FilamentSkipFrameStatsTracker records every SkipFrameHint and resets cleanly`() {
        val tracker = FilamentSkipFrameStatsTracker()
        assertEquals(0L, tracker.totalCount)

        tracker.record(Renderer.SkipFrameHint.IDLE)
        tracker.record(Renderer.SkipFrameHint.SPURIOUS)
        tracker.record(Renderer.SkipFrameHint.SPURIOUS)
        tracker.record(Renderer.SkipFrameHint.DISPLAY_STUFFED)
        tracker.record(Renderer.SkipFrameHint.DISPLAY_STUFFED)
        tracker.record(Renderer.SkipFrameHint.DISPLAY_STUFFED)
        tracker.record(Renderer.SkipFrameHint.RECLAIM_MEMORY)

        assertEquals(1L, tracker.idleCount)
        assertEquals(2L, tracker.spuriousCount)
        assertEquals(3L, tracker.displayStuffedCount)
        assertEquals(1L, tracker.reclaimMemoryCount)
        assertEquals(7L, tracker.totalCount)
        assertEquals(1L, tracker.countFor(Renderer.SkipFrameHint.IDLE))
        assertEquals(2L, tracker.countFor(Renderer.SkipFrameHint.SPURIOUS))
        assertEquals(3L, tracker.countFor(Renderer.SkipFrameHint.DISPLAY_STUFFED))
        assertEquals(1L, tracker.countFor(Renderer.SkipFrameHint.RECLAIM_MEMORY))

        tracker.reset()
        assertEquals(0L, tracker.idleCount)
        assertEquals(0L, tracker.spuriousCount)
        assertEquals(0L, tracker.displayStuffedCount)
        assertEquals(0L, tracker.reclaimMemoryCount)
        assertEquals(0L, tracker.totalCount)
    }
}
