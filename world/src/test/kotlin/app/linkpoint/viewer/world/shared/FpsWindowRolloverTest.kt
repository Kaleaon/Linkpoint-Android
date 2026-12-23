package app.linkpoint.viewer.world.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FpsWindowRolloverTest {

    @Test
    fun `returns null until elapsed window exceeds one second`() {
        val startNanos = 10_000_000_000L
        assertNull(
            FpsWindowRollover.evaluate(
                frames = 60,
                fpsClockNanos = startNanos,
                frameTimeNanos = startNanos + 1_000_000_000L,
            ),
        )
        assertNull(
            FpsWindowRollover.evaluate(
                frames = 30,
                fpsClockNanos = startNanos,
                frameTimeNanos = startNanos + 500_000_000L,
            ),
        )
    }

    @Test
    fun `normalizes steady 60 Hz window of 61 frames over 1_0167 seconds to 60 FPS`() {
        val startNanos = 5_000_000_000L
        val sample = FpsWindowRollover.evaluate(
            frames = 61,
            fpsClockNanos = startNanos,
            frameTimeNanos = startNanos + 1_016_700_000L,
        )

        assertNotNull(sample)
        assertEquals(60, sample!!.normalizedFps)
        assertEquals(16.6672f, sample.avgFrameMs, 0.01f)
    }

    @Test
    fun `normalizes hitch window of 58 frames over 1_5 seconds to 39 FPS`() {
        val startNanos = 8_000_000_000L
        val sample = FpsWindowRollover.evaluate(
            frames = 58,
            fpsClockNanos = startNanos,
            frameTimeNanos = startNanos + 1_500_000_000L,
        )

        assertNotNull(sample)
        assertEquals(39, sample!!.normalizedFps)
        assertEquals(25.8621f, sample.avgFrameMs, 0.01f)
    }

    @Test
    fun `returns zero FPS and zero frame time on unseeded startup window or zero frames`() {
        val unseeded = FpsWindowRollover.evaluate(
            frames = 1,
            fpsClockNanos = 0L,
            frameTimeNanos = 2_000_000_000L,
        )
        assertNotNull(unseeded)
        assertEquals(0, unseeded!!.normalizedFps)
        assertEquals(0f, unseeded.avgFrameMs, 1e-4f)

        val zeroFrames = FpsWindowRollover.evaluate(
            frames = 0,
            fpsClockNanos = 2_000_000_000L,
            frameTimeNanos = 3_500_000_000L,
        )
        assertNotNull(zeroFrames)
        assertEquals(0, zeroFrames!!.normalizedFps)
        assertEquals(0f, zeroFrames.avgFrameMs, 1e-4f)
    }
}
