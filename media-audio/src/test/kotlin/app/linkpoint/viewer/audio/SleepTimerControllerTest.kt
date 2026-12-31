package app.linkpoint.viewer.audio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerControllerTest {

    @Test
    fun fadeCurveStaysFullBeforeFadeWindowAndTapersMonotonicallyToZero() {
        val fadeMs = 30_000L
        assertEquals(1f, SleepTimerFadeCurve.computeMultiplier(60_000L, fadeMs), 0.0001f)
        assertEquals(1f, SleepTimerFadeCurve.computeMultiplier(30_000L, fadeMs), 0.0001f)
        assertEquals(0f, SleepTimerFadeCurve.computeFadeProgress(60_000L, fadeMs), 0.0001f)

        val threeQuarter = SleepTimerFadeCurve.computeMultiplier(22_500L, fadeMs)
        val half = SleepTimerFadeCurve.computeMultiplier(15_000L, fadeMs)
        val quarter = SleepTimerFadeCurve.computeMultiplier(7_500L, fadeMs)
        val end = SleepTimerFadeCurve.computeMultiplier(0L, fadeMs)

        assertTrue("Expected monotonic taper: 1 > $threeQuarter > $half > $quarter > 0", 1f > threeQuarter && threeQuarter > half && half > quarter && quarter > end)
        assertEquals(0.25f, half, 0.001f)
        assertEquals(0f, end, 0.0001f)
        assertEquals(0.5f, SleepTimerFadeCurve.computeFadeProgress(15_000L, fadeMs), 0.001f)
        assertEquals(1f, SleepTimerFadeCurve.computeFadeProgress(0L, fadeMs), 0.0001f)
    }

    @Test
    fun formatRemainingUsesCeilingSecondsAndHourPrefixWhenAppropriate() {
        assertEquals("00:00", SleepTimerFadeCurve.formatRemaining(0L))
        assertEquals("00:01", SleepTimerFadeCurve.formatRemaining(1L))
        assertEquals("28:14", SleepTimerFadeCurve.formatRemaining((28 * 60 + 14) * 1_000L))
        assertEquals("1:05:00", SleepTimerFadeCurve.formatRemaining(65 * 60_000L))
    }

    @Test
    fun countdownTicksSmoothlyFadesOutAndDispatchesConfiguredPostFadeAction() = runTest(StandardTestDispatcher()) {
        val expiredActions = mutableListOf<SleepTimerPostFadeAction>()
        val controller = SleepTimerController(
            scope = backgroundScope,
            onExpired = { expiredActions += it },
            clockMs = { testScheduler.currentTime },
            normalTickMs = 1_000L,
            fadeTickMs = 250L,
        )

        controller.startDurationMs(
            durationMs = 40_000L,
            fadeMs = 10_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_AND_AWAY,
        )
        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.isFading)
        assertEquals(1f, controller.volumeMultiplier.value, 0.0001f)

        // Advance 25s (15s remaining, still outside 10s fade window)
        advanceTimeBy(25_000L)
        runCurrent()
        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.isFading)
        assertEquals(1f, controller.volumeMultiplier.value, 0.0001f)
        assertTrue(expiredActions.isEmpty())

        // Advance 10s more (5s remaining, halfway into 10s fade window -> quadratic 0.25)
        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue(controller.state.value.isActive)
        assertTrue(controller.state.value.isFading)
        assertEquals(0.25f, controller.volumeMultiplier.value, 0.05f)
        assertTrue(expiredActions.isEmpty())

        // Advance to expiration (0s remaining)
        advanceTimeBy(5_500L)
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(1f, controller.volumeMultiplier.value, 0.0001f)
        assertEquals(listOf(SleepTimerPostFadeAction.PAUSE_AND_AWAY), expiredActions)
    }

    @Test
    fun extending15mDuringActiveFadeRestoresFullVolumeAndAddsRemainingTime() = runTest(StandardTestDispatcher()) {
        val expiredActions = mutableListOf<SleepTimerPostFadeAction>()
        val controller = SleepTimerController(
            scope = backgroundScope,
            onExpired = { expiredActions += it },
            clockMs = { testScheduler.currentTime },
            normalTickMs = 1_000L,
            fadeTickMs = 250L,
        )

        controller.startDurationMs(
            durationMs = 20_000L,
            fadeMs = 10_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT,
        )

        // Enter fade window (5s remaining)
        advanceTimeBy(15_000L)
        runCurrent()
        assertTrue(controller.state.value.isFading)
        assertTrue(controller.volumeMultiplier.value < 0.5f)

        // Extend by +15m during active fade
        val extended = controller.extend(15)
        assertTrue(extended)
        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.isFading)
        assertEquals(1f, controller.volumeMultiplier.value, 0.0001f)
        assertTrue(
            "Expected remainingMs >= 15m, got ${controller.state.value.remainingMs}",
            controller.state.value.remainingMs >= 15 * 60_000L,
        )

        // Advancing past original 20s deadline must NOT trigger expiration
        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue(controller.state.value.isActive)
        assertTrue(expiredActions.isEmpty())

        controller.cancel()
    }

    @Test
    fun cancelAndManualPlaybackStopRestoreVolumeAndSkipPostFadeAction() = runTest(StandardTestDispatcher()) {
        val expiredActions = mutableListOf<SleepTimerPostFadeAction>()
        val controller = SleepTimerController(
            scope = backgroundScope,
            onExpired = { expiredActions += it },
            clockMs = { testScheduler.currentTime },
            normalTickMs = 1_000L,
            fadeTickMs = 250L,
        )

        // 1. Explicit cancel mid-fade
        controller.startDurationMs(
            durationMs = 20_000L,
            fadeMs = 10_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_AND_AWAY,
        )
        advanceTimeBy(15_000L)
        runCurrent()
        assertTrue(controller.volumeMultiplier.value < 0.5f)

        controller.cancel()
        assertFalse(controller.state.value.isActive)
        assertEquals(1f, controller.volumeMultiplier.value, 0.0001f)

        advanceTimeBy(20_000L)
        runCurrent()
        assertTrue(expiredActions.isEmpty())

        // 2. Manual playback stop mid-fade
        controller.startDurationMs(
            durationMs = 20_000L,
            fadeMs = 10_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT,
        )
        advanceTimeBy(15_000L)
        runCurrent()
        assertTrue(controller.state.value.isFading)

        controller.onPlaybackManuallyStopped()
        assertFalse(controller.state.value.isActive)
        assertEquals(1f, controller.volumeMultiplier.value, 0.0001f)

        advanceTimeBy(20_000L)
        runCurrent()
        assertTrue(expiredActions.isEmpty())
    }

    @Test
    fun updatingFadeLengthAndPostFadeActionMidCountdownTakesEffectImmediately() = runTest(StandardTestDispatcher()) {
        val expiredActions = mutableListOf<SleepTimerPostFadeAction>()
        val controller = SleepTimerController(
            scope = backgroundScope,
            onExpired = { expiredActions += it },
            clockMs = { testScheduler.currentTime },
            normalTickMs = 1_000L,
            fadeTickMs = 250L,
        )

        controller.startDurationMs(
            durationMs = 60_000L,
            fadeMs = 10_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
        )
        advanceTimeBy(30_000L)
        runCurrent()
        assertFalse(controller.state.value.isFading)

        // Increase fade to 60s -> now 30s remaining is inside fade window
        controller.updateFadeSeconds(60)
        controller.updatePostFadeAction(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT)
        assertTrue(controller.state.value.isFading)
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT, controller.state.value.postFadeAction)

        advanceTimeBy(31_000L)
        runCurrent()
        assertEquals(listOf(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT), expiredActions)
    }

    @Test
    fun extendReturnsFalseWhenTimerIsInactive() = runTest(StandardTestDispatcher()) {
        val controller = SleepTimerController(
            scope = backgroundScope,
            clockMs = { testScheduler.currentTime },
        )
        assertFalse(controller.extend(15))
        assertFalse(controller.state.value.isActive)
    }

    @Test
    fun deepSleepClockJumpAdvancesCountdownAndExpiresImmediately() = runTest(StandardTestDispatcher()) {
        var elapsedRealtimeMs = 10_000L
        val expiredActions = mutableListOf<SleepTimerPostFadeAction>()
        val controller = SleepTimerController(
            scope = backgroundScope,
            onExpired = { expiredActions += it },
            clockMs = { elapsedRealtimeMs },
            normalTickMs = 1_000L,
            fadeTickMs = 250L,
        )

        controller.startDurationMs(
            durationMs = 30 * 60_000L,
            fadeMs = 30_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT,
        )
        assertEquals("30:00", controller.state.value.formattedRemaining)

        // Simulate a 10-minute deep-sleep gap where elapsedRealtime advances while coroutine ticks pause.
        elapsedRealtimeMs += 10 * 60_000L
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(controller.state.value.isActive)
        assertEquals(20 * 60_000L, controller.state.value.remainingMs)
        assertEquals("20:00", controller.state.value.formattedRemaining)
        assertTrue(expiredActions.isEmpty())

        // Simulate another 21-minute deep-sleep gap past the deadline.
        elapsedRealtimeMs += 21 * 60_000L
        advanceTimeBy(1_000L)
        runCurrent()
        assertFalse(controller.state.value.isActive)
        assertEquals(1f, controller.volumeMultiplier.value, 0.0001f)
        assertEquals(listOf(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT), expiredActions)
    }

    @Test
    fun formatRemainingRespectsLocaleDigitsThroughLocaleFormatters() {
        val arEg = Locale.forLanguageTag("ar-EG")
        val durationMs = (12 * 60 + 5) * 1_000L
        val formatted = SleepTimerFadeCurve.formatRemaining(durationMs, locale = arEg)
        assertEquals(
            app.linkpoint.viewer.ui.components.LocaleFormatters.formatMediaDuration(durationMs, arEg),
            formatted,
        )
        assertEquals("١٢:٠٥", formatted)
        assertEquals(
            "01:05",
            SleepTimerFadeCurve.formatRemaining(65_000L, locale = Locale.US),
        )
    }
}
