package app.linkpoint.core

import app.linkpoint.core.scene.FovLodSyncDebouncer
import app.linkpoint.core.scene.FovZoomPolicy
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

    @Test
    fun policyOverridesWidenThresholdsAndIntervalsOnConstrainedDevices() {
        val debouncer = FovLodSyncDebouncer()
        val constrained = FovZoomPolicy.CONSTRAINED
        assertFalse(debouncer.shouldTriggerSync(60f, 0L, constrained))

        // 3° change is below CONSTRAINED 4° threshold even after waiting well past debounce delay.
        assertFalse(debouncer.shouldTriggerSync(57f, 1_000_000_000L, constrained))
        debouncer.recordSynced(60f, 1_000_000_000L, constrained)

        // 10° discrete jump does not fire at baseline 120ms, fires at CONSTRAINED 250ms.
        assertFalse(debouncer.shouldTriggerSync(50f, 1_050_000_000L, constrained))
        assertFalse(debouncer.shouldTriggerSync(50f, 1_200_000_000L, constrained))
        assertTrue(debouncer.shouldTriggerSync(50f, 1_300_000_000L, constrained))
        debouncer.recordSynced(50f, 1_300_000_000L, constrained)

        // Continuous drag waits until CONSTRAINED maxDeferIntervalNs (600ms), not baseline 300ms.
        assertFalse(debouncer.shouldTriggerSync(44f, 1_450_000_000L, constrained))
        assertFalse(debouncer.shouldTriggerSync(38f, 1_600_000_000L, constrained))
        assertFalse(debouncer.shouldTriggerSync(32f, 1_750_000_000L, constrained))
        assertTrue(debouncer.shouldTriggerSync(26f, 1_900_000_000L, constrained))
    }

    @Test
    fun hardLoadSheddingSuppressesZoomDragsAndAllowsOneDownwardTransitionPass() {
        val debouncer = FovLodSyncDebouncer()
        // Baseline at 60° under UNRESTRICTED, then zoom to 15° and sync.
        assertFalse(debouncer.shouldTriggerSync(60f, 0L, FovZoomPolicy.UNRESTRICTED))
        assertFalse(debouncer.shouldTriggerSync(15f, 50_000_000L, FovZoomPolicy.UNRESTRICTED))
        assertTrue(debouncer.shouldTriggerSync(15f, 200_000_000L, FovZoomPolicy.UNRESTRICTED))
        debouncer.recordSynced(15f, 200_000_000L, FovZoomPolicy.UNRESTRICTED)

        // Transitioning FULL -> CONSERVE while zoomed at 15° allows ONE downward sync pass
        // so already-promoted meshes step back down instead of staying stuck at high LOD.
        assertTrue(debouncer.shouldTriggerSync(15f, 216_000_000L, FovZoomPolicy.HARD_LOAD_SHEDDING))
        debouncer.recordSynced(15f, 216_000_000L, FovZoomPolicy.HARD_LOAD_SHEDDING)

        // Subsequent zoom drags under CONSERVE never trigger forceSync.
        assertFalse(debouncer.shouldTriggerSync(30f, 500_000_000L, FovZoomPolicy.HARD_LOAD_SHEDDING))
        assertFalse(debouncer.shouldTriggerSync(60f, 1_000_000_000L, FovZoomPolicy.HARD_LOAD_SHEDDING))
        assertFalse(debouncer.shouldTriggerSync(15f, 2_000_000_000L, FovZoomPolicy.HARD_LOAD_SHEDDING))
    }

    @Test
    fun hardLoadSheddingFromDefaultFovNeverTriggersOnTelephotoZoom() {
        val debouncer = FovLodSyncDebouncer()
        assertFalse(debouncer.shouldTriggerSync(60f, 0L, FovZoomPolicy.HARD_LOAD_SHEDDING))
        assertFalse(debouncer.shouldTriggerSync(30f, 200_000_000L, FovZoomPolicy.HARD_LOAD_SHEDDING))
        assertFalse(debouncer.shouldTriggerSync(15f, 500_000_000L, FovZoomPolicy.HARD_LOAD_SHEDDING))
        assertFalse(debouncer.shouldTriggerSync(15f, 2_000_000_000L, FovZoomPolicy.HARD_LOAD_SHEDDING))
    }
}
