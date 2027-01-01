package app.linkpoint.core

import app.linkpoint.core.scene.FovLodSyncDebouncer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FovLodSyncDebouncerTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun ignoresSmallFovChangesBelowThreshold() {
        val debouncer = FovLodSyncDebouncer(
            fovThresholdDegrees = 2.0f,
            debounceDelayNs = 100_000_000L,
            maxDeferIntervalNs = 300_000_000L,
        )
        assertFalse(debouncer.shouldTriggerSync(60f, 0L))
        // 1.5° change is below the 2.0° threshold even after waiting well past debounceDelayNs.
        assertFalse(debouncer.shouldTriggerSync(58.5f, 50_000_000L))
        assertFalse(debouncer.shouldTriggerSync(58.5f, 500_000_000L))
    }

    @Test
    fun debouncesContinuousSliderScrubbingAndTriggersOnPauseOrMaxDefer() {
        val debouncer = FovLodSyncDebouncer(
            fovThresholdDegrees = 2.0f,
            debounceDelayNs = 120_000_000L,
            maxDeferIntervalNs = 300_000_000L,
        )
        // Baseline at t = 0
        assertFalse(debouncer.shouldTriggerSync(60f, 0L))

        // Scrubbing every 50 ms from 60° down toward 30° should not trigger per frame
        // until maxDeferIntervalNs (300 ms) is reached.
        assertFalse(debouncer.shouldTriggerSync(54f, 50_000_000L))
        assertFalse(debouncer.shouldTriggerSync(48f, 100_000_000L))
        assertFalse(debouncer.shouldTriggerSync(42f, 150_000_000L))
        assertFalse(debouncer.shouldTriggerSync(36f, 200_000_000L))
        assertFalse(debouncer.shouldTriggerSync(30f, 250_000_000L))

        // At 300 ms since last sync, maxDeferIntervalNs fires even while still dragging.
        assertTrue(debouncer.shouldTriggerSync(24f, 300_000_000L))
        debouncer.recordSynced(24f, 300_000_000L)

        // Immediately after syncing, no redundant trigger.
        assertFalse(debouncer.shouldTriggerSync(24f, 316_000_000L))

        // Discrete jump to 18° triggers after the 120 ms quiet window.
        assertFalse(debouncer.shouldTriggerSync(18f, 350_000_000L))
        assertFalse(debouncer.shouldTriggerSync(18f, 450_000_000L))
        assertTrue(debouncer.shouldTriggerSync(18f, 470_000_000L))
    }

    @Test
    fun resetClearsTrackedFovBaseline() {
        val debouncer = FovLodSyncDebouncer(
            fovThresholdDegrees = 2.0f,
            debounceDelayNs = 100_000_000L,
            maxDeferIntervalNs = 300_000_000L,
        )
        assertFalse(debouncer.shouldTriggerSync(60f, 0L))
        assertFalse(debouncer.shouldTriggerSync(18f, 50_000_000L))
        debouncer.reset()
        // First evaluation after reset re-establishes the baseline without firing immediately.
        assertFalse(debouncer.shouldTriggerSync(18f, 200_000_000L))
    }
}
