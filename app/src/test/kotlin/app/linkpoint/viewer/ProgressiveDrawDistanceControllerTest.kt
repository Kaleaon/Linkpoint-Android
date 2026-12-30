package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressiveDrawDistanceControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun doublesDrawDistanceEachIntervalUntilTargetIsReached() = runTest {
        val observed = mutableListOf<ProgressiveDrawDistanceState>()
        val controller = ProgressiveDrawDistanceController(
            scope = backgroundScope,
            onStateChanged = { observed += it },
        )

        controller.start(targetDrawDistanceMeters = 160f, intervalSeconds = 20)
        assertTrue(controller.isActive)
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(160f), 0.001f)

        advanceTimeBy(19_999L)
        runCurrent()
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(160f), 0.001f)

        advanceTimeBy(1L)
        runCurrent()
        assertTrue(controller.isActive)
        assertEquals(64f, controller.state.value.effectiveDrawDistanceMeters(160f), 0.001f)

        advanceTimeBy(20_000L)
        runCurrent()
        assertTrue(controller.isActive)
        assertEquals(128f, controller.state.value.effectiveDrawDistanceMeters(160f), 0.001f)

        advanceTimeBy(20_000L)
        runCurrent()
        assertFalse(controller.isActive)
        assertNull(controller.state.value.currentDrawDistanceMeters)
        assertEquals(160f, controller.state.value.effectiveDrawDistanceMeters(160f), 0.001f)

        assertEquals(
            listOf(32f, 64f, 128f, null),
            observed.map { it.currentDrawDistanceMeters },
        )
    }

    @Test
    fun clampsOutOfRangeIntervalsBeforeSchedulingSteps() = runTest {
        val controller = ProgressiveDrawDistanceController(scope = backgroundScope)

        controller.start(targetDrawDistanceMeters = 128f, intervalSeconds = 1)
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(128f), 0.001f)

        // Clamped minimum is 5 seconds.
        advanceTimeBy(4_999L)
        runCurrent()
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(128f), 0.001f)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(64f, controller.state.value.effectiveDrawDistanceMeters(128f), 0.001f)

        // Clamped maximum is 30 seconds.
        controller.start(targetDrawDistanceMeters = 128f, intervalSeconds = 120)
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(128f), 0.001f)

        advanceTimeBy(29_999L)
        runCurrent()
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(128f), 0.001f)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(64f, controller.state.value.effectiveDrawDistanceMeters(128f), 0.001f)
    }

    @Test
    fun skipsSteppingWhenTargetIsAtOrBelowThirtyTwoMeters() = runTest {
        var callbacks = 0
        val controller = ProgressiveDrawDistanceController(
            scope = backgroundScope,
            onStateChanged = { callbacks++ },
        )

        controller.start(targetDrawDistanceMeters = 32f, intervalSeconds = 20)
        assertFalse(controller.isActive)
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(32f), 0.001f)

        controller.start(targetDrawDistanceMeters = 16f, intervalSeconds = 20)
        assertFalse(controller.isActive)
        assertEquals(0, callbacks)

        controller.start(targetDrawDistanceMeters = Float.NaN, intervalSeconds = 20)
        assertFalse(controller.isActive)
        assertEquals(0, callbacks)
    }

    @Test
    fun cancelsImmediatelyOnManualEditOrDisconnectReset() = runTest {
        val observed = mutableListOf<ProgressiveDrawDistanceState>()
        val controller = ProgressiveDrawDistanceController(
            scope = backgroundScope,
            onStateChanged = { observed += it },
        )

        controller.start(targetDrawDistanceMeters = 256f, intervalSeconds = 10)
        assertTrue(controller.isActive)
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(256f), 0.001f)

        controller.cancel()
        assertFalse(controller.isActive)
        assertEquals(256f, controller.state.value.effectiveDrawDistanceMeters(256f), 0.001f)

        // Advancing time after cancel must not reactivate stepping.
        advanceTimeBy(60_000L)
        runCurrent()
        assertFalse(controller.isActive)
        assertEquals(2, observed.size)

        // Disconnect reset behaves identically.
        controller.start(targetDrawDistanceMeters = 256f, intervalSeconds = 10)
        assertTrue(controller.isActive)
        controller.reset()
        assertFalse(controller.isActive)
        advanceTimeBy(60_000L)
        runCurrent()
        assertFalse(controller.isActive)
    }

    @Test
    fun rapidBackToBackTeleportsCancelPreviousTimerAndRestartFromThirtyTwoMeters() = runTest {
        val controller = ProgressiveDrawDistanceController(scope = backgroundScope)

        controller.start(targetDrawDistanceMeters = 256f, intervalSeconds = 20)
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(256f), 0.001f)

        // Second teleport arrives 5s before the first timer would fire.
        controller.start(targetDrawDistanceMeters = 256f, intervalSeconds = 20)

        // 5s later (20s since first start), the cancelled first timer must NOT advance to 64m.
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(32f, controller.state.value.effectiveDrawDistanceMeters(256f), 0.001f)

        // 15s later (20s since second start), the new timer advances to 64m.
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(64f, controller.state.value.effectiveDrawDistanceMeters(256f), 0.001f)
    }

    @Test
    fun composesWithSafeArrivalOverrideByTakingMinimumOfBothCaps() = runTest {
        val controller = ProgressiveDrawDistanceController(scope = backgroundScope)
        val safeArrivalActive = SafeArrivalOverrideState(active = true, targetRegionName = "Crowded Hub")
        val safeArrivalInactive = SafeArrivalOverrideState(active = false)
        val savedTarget = 256f

        controller.start(targetDrawDistanceMeters = savedTarget, intervalSeconds = 10)

        // Step 0: progressive 32m < Safe Arrival 64m -> 32m.
        assertEquals(
            32f,
            resolveEffectiveDrawDistanceMeters(savedTarget, safeArrivalActive, controller.state.value),
            0.001f,
        )

        // Step 1: progressive 64m == Safe Arrival 64m -> 64m.
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(
            64f,
            resolveEffectiveDrawDistanceMeters(savedTarget, safeArrivalActive, controller.state.value),
            0.001f,
        )

        // Step 2: progressive 128m > Safe Arrival 64m -> Safe Arrival still caps at 64m.
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(128f, controller.state.value.effectiveDrawDistanceMeters(savedTarget), 0.001f)
        assertEquals(
            64f,
            resolveEffectiveDrawDistanceMeters(savedTarget, safeArrivalActive, controller.state.value),
            0.001f,
        )

        // Dismissing Safe Arrival exposes the current progressive step (128m) until completion.
        assertEquals(
            128f,
            resolveEffectiveDrawDistanceMeters(savedTarget, safeArrivalInactive, controller.state.value),
            0.001f,
        )

        // Step 3: progressive completes at 256m -> Safe Arrival still caps at 64m if active.
        advanceTimeBy(10_000L)
        runCurrent()
        assertFalse(controller.isActive)
        assertEquals(
            64f,
            resolveEffectiveDrawDistanceMeters(savedTarget, safeArrivalActive, controller.state.value),
            0.001f,
        )
        assertEquals(
            256f,
            resolveEffectiveDrawDistanceMeters(savedTarget, safeArrivalInactive, controller.state.value),
            0.001f,
        )
    }
}
