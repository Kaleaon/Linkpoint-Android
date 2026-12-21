package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

class TextureAnimParamsTest {
    private val base = FaceAppearance(
        textureId = UUID(0L, 0L),
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 2f,
        repeatV = 3f,
        glow = 0f,
        offsetU = 0.1f,
        offsetV = 0.2f,
        rotation = 0.5f,
    )

    private fun expectedCellOffset(col: Int, row: Int, cols: Int, rows: Int): Pair<Float, Float> {
        val cellU = 1f / cols
        val cellV = 1f / rows
        val offU = (col + 0.5f) * cellU - 0.5f
        val offV = 0.5f - (row + 0.5f) * cellV
        return offU to offV
    }

    @Test
    fun disabledAndNonMatchingFaceReturnBaseUnchanged() {
        val disabled = TextureAnimParams(
            mode = TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
            face = TextureAnimParams.ALL_SIDES,
            sizeX = 1,
            sizeY = 1,
            start = 0.25f,
            length = 1f,
            rate = 1f,
        )
        assertSame(base, disabled.applyTo(base, faceIndex = 0, timeSeconds = 2f))

        val faceTwoOnly = disabled.copy(mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH, face = 2)
        assertSame(base, faceTwoOnly.applyTo(base, faceIndex = 1, timeSeconds = 2f))
    }

    @Test
    fun rotateModeRespectsDefaultTwoPiSpanCustomLengthLoopPingPongReverseStartAndDiscreteSteps() {
        val twoPi = (2.0 * PI).toFloat()

        // Default span = 2*PI when length <= 0, looping smoothly with non-zero start.
        val defaultLoop = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH or TextureAnimParams.ROTATE,
            face = TextureAnimParams.ALL_SIDES,
            sizeX = 1,
            sizeY = 1,
            start = 0.25f,
            length = 0f,
            rate = 1f,
        )
        assertEquals(
            base.rotation + 0.25f + 1.0f,
            defaultLoop.applyTo(base, 0, timeSeconds = twoPi + 1.0f).rotation,
            1e-4f,
        )

        // Custom length, non-looping clamps to [0, length].
        val nonLoop = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH or TextureAnimParams.ROTATE,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 0.3f,
            length = 2f,
            rate = 1f,
        )
        assertEquals(base.rotation + 0.3f + 2f, nonLoop.applyTo(base, 0, timeSeconds = 5f).rotation, 1e-5f)

        // PING_PONG mirrors over 2 * length.
        val pingPong = nonLoop.copy(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.PING_PONG or TextureAnimParams.SMOOTH or TextureAnimParams.ROTATE,
        )
        assertEquals(base.rotation + 0.3f + 1.5f, pingPong.applyTo(base, 0, timeSeconds = 1.5f).rotation, 1e-5f)
        assertEquals(base.rotation + 0.3f + 1.5f, pingPong.applyTo(base, 0, timeSeconds = 2.5f).rotation, 1e-5f)
        assertEquals(base.rotation + 0.3f + 0.0f, pingPong.applyTo(base, 0, timeSeconds = 4.0f).rotation, 1e-5f)

        // REVERSE traverses span - phase and adds start.
        val reverseLoop = nonLoop.copy(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.REVERSE or TextureAnimParams.SMOOTH or TextureAnimParams.ROTATE,
        )
        assertEquals(base.rotation + 0.3f + 1.25f, reverseLoop.applyTo(base, 0, timeSeconds = 0.75f).rotation, 1e-5f)

        // Non-SMOOTH quantizes wrapped phase with floor before applying reverse and start.
        val discrete = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.ROTATE,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 0.2f,
            length = 4f,
            rate = 1f,
        )
        assertEquals(base.rotation + 0.2f + 1f, discrete.applyTo(base, 0, timeSeconds = 1.8f).rotation, 1e-5f)
        val discreteReverse = discrete.copy(mode = discrete.mode or TextureAnimParams.REVERSE)
        assertEquals(base.rotation + 0.2f + 3f, discreteReverse.applyTo(base, 0, timeSeconds = 1.8f).rotation, 1e-5f)
    }

    @Test
    fun scaleModeRespectsLoopPingPongReverseDiscreteFloorStartAndMinimumClamp() {
        // Non-SMOOTH quantizes phase with floor and applies REVERSE via span - phase.
        val discreteScale = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SCALE,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 1f,
            length = 3f,
            rate = 1f,
        )
        val fwd = discreteScale.applyTo(base, 0, timeSeconds = 1.7f)
        assertEquals(base.repeatU * 2f, fwd.repeatU, 1e-5f)
        assertEquals(base.repeatV * 2f, fwd.repeatV, 1e-5f)

        val rev = discreteScale.copy(mode = discreteScale.mode or TextureAnimParams.REVERSE)
            .applyTo(base, 0, timeSeconds = 1.7f)
        // wrapped=1.7 -> floor=1 -> directed=3-1=2 -> s=1+2=3
        assertEquals(base.repeatU * 3f, rev.repeatU, 1e-5f)
        assertEquals(base.repeatV * 3f, rev.repeatV, 1e-5f)

        // Smooth PING_PONG.
        val pingPongScale = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.PING_PONG or TextureAnimParams.SMOOTH or TextureAnimParams.SCALE,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 0.5f,
            length = 2f,
            rate = 1f,
        )
        val goingDown = pingPongScale.applyTo(base, 0, timeSeconds = 2.75f)
        // m=2.75 -> 4 - 2.75 = 1.25 -> s = 0.5 + 1.25 = 1.75
        assertEquals(base.repeatU * 1.75f, goingDown.repeatU, 1e-5f)
        assertEquals(base.repeatV * 1.75f, goingDown.repeatV, 1e-5f)

        // Negative start clamps final scale factor to at least 0.01f.
        val negativeStart = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH or TextureAnimParams.SCALE,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = -5f,
            length = 1f,
            rate = 1f,
        )
        val clamped = negativeStart.applyTo(base, 0, timeSeconds = 0.5f)
        assertEquals(base.repeatU * 0.01f, clamped.repeatU, 1e-5f)
        assertEquals(base.repeatV * 0.01f, clamped.repeatV, 1e-5f)
    }

    @Test
    fun smoothSlideModeAppliesStartReverseLoopPingPongAndNonLoopClamp() {
        val smoothLoop = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 0.25f,
            length = 2f,
            rate = 1f,
        )
        assertEquals(base.offsetU + 0.25f + 0.5f, smoothLoop.applyTo(base, 0, timeSeconds = 2.5f).offsetU, 1e-5f)

        // REVERSE traverses span - phase and adds start.
        val smoothReverse = smoothLoop.copy(mode = smoothLoop.mode or TextureAnimParams.REVERSE)
        assertEquals(base.offsetU + 0.25f + 1.5f, smoothReverse.applyTo(base, 0, timeSeconds = 2.5f).offsetU, 1e-5f)

        // PING_PONG.
        val smoothPingPong = smoothLoop.copy(mode = smoothLoop.mode or TextureAnimParams.PING_PONG)
        assertEquals(base.offsetU + 0.25f + 1.25f, smoothPingPong.applyTo(base, 0, timeSeconds = 2.75f).offsetU, 1e-5f)

        // Non-loop clamps at span.
        val smoothOnce = smoothLoop.copy(mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH)
        assertEquals(base.offsetU + 0.25f + 2f, smoothOnce.applyTo(base, 0, timeSeconds = 10f).offsetU, 1e-5f)
    }

    @Test
    fun spriteSheetNonLoopingClampsToLastFrameInRange() {
        // 4x2 sheet (8 cells), playing only 4 frames starting at frame 0.
        val anim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON,
            face = 0,
            sizeX = 4,
            sizeY = 2,
            start = 0f,
            length = 4f,
            rate = 1f,
        )
        // Past the end (t=4f, t=10f) must clamp to frame 3 (col=3, row=0), never frame 4 (col=0, row=1).
        val (expU, expV) = expectedCellOffset(col = 3, row = 0, cols = 4, rows = 2)
        for (t in listOf(3.0f, 3.9f, 4.0f, 10.0f)) {
            val out = anim.applyTo(base, 0, timeSeconds = t)
            assertEquals(0.25f, out.repeatU, 1e-5f)
            assertEquals(0.5f, out.repeatV, 1e-5f)
            assertEquals(expU, out.offsetU, 1e-5f)
            assertEquals(expV, out.offsetV, 1e-5f)
        }

        // Reverse non-looping at t >= 3 lands on frame 0.
        val revAnim = anim.copy(mode = TextureAnimParams.ANIM_ON or TextureAnimParams.REVERSE)
        val (revU, revV) = expectedCellOffset(col = 0, row = 0, cols = 4, rows = 2)
        val revOut = revAnim.applyTo(base, 0, timeSeconds = 10f)
        assertEquals(revU, revOut.offsetU, 1e-5f)
        assertEquals(revV, revOut.offsetV, 1e-5f)
    }

    @Test
    fun spriteSheetLoopAndPingPongWrapStrictlyWithinFrameCount() {
        val cols = 4
        val rows = 2

        // LOOP over 4 frames starting at frame 2 -> visits cells 2, 3, 4, 5, 2, ...
        val loopAnim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP,
            face = 0,
            sizeX = cols,
            sizeY = rows,
            start = 2f,
            length = 4f,
            rate = 1f,
        )
        val expectedLoopIndices = listOf(2, 3, 4, 5, 2, 3)
        for ((t, expectedIdx) in expectedLoopIndices.withIndex()) {
            val out = loopAnim.applyTo(base, 0, timeSeconds = t + 0.25f)
            val (expU, expV) = expectedCellOffset(expectedIdx % cols, expectedIdx / cols, cols, rows)
            assertEquals("t=$t", expU, out.offsetU, 1e-5f)
            assertEquals("t=$t", expV, out.offsetV, 1e-5f)
        }

        // PING_PONG over 4 frames (period = 2*(4-1) = 6): 0, 1, 2, 3, 2, 1, 0, 1.
        val pingPongAnim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.PING_PONG,
            face = 0,
            sizeX = cols,
            sizeY = rows,
            start = 0f,
            length = 4f,
            rate = 1f,
        )
        val expectedPingPong = listOf(0, 1, 2, 3, 2, 1, 0, 1)
        for ((t, expectedIdx) in expectedPingPong.withIndex()) {
            val out = pingPongAnim.applyTo(base, 0, timeSeconds = t + 0.1f)
            val (expU, expV) = expectedCellOffset(expectedIdx % cols, expectedIdx / cols, cols, rows)
            assertEquals("t=$t", expU, out.offsetU, 1e-5f)
            assertEquals("t=$t", expV, out.offsetV, 1e-5f)
        }

        // PING_PONG + REVERSE over 4 frames: 3, 2, 1, 0, 1, 2, 3.
        val revPingPong = pingPongAnim.copy(mode = pingPongAnim.mode or TextureAnimParams.REVERSE)
        val expectedRevPingPong = listOf(3, 2, 1, 0, 1, 2, 3)
        for ((t, expectedIdx) in expectedRevPingPong.withIndex()) {
            val out = revPingPong.applyTo(base, 0, timeSeconds = t + 0.1f)
            val (expU, expV) = expectedCellOffset(expectedIdx % cols, expectedIdx / cols, cols, rows)
            assertEquals("t=$t", expU, out.offsetU, 1e-5f)
            assertEquals("t=$t", expV, out.offsetV, 1e-5f)
        }
    }

    @Test
    fun edgeCasesSingleFramePingPongNegativeLengthRateAndStartNeverProduceNanOrInvalidIndices() {
        // frameCount <= 1 in PING_PONG must not divide by zero.
        val singleFramePingPong = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.PING_PONG,
            face = 0,
            sizeX = 2,
            sizeY = 2,
            start = 1f,
            length = 1f,
            rate = 5f,
        )
        val singleOut = singleFramePingPong.applyTo(base, 0, timeSeconds = 3.5f)
        val (cell1U, cell1V) = expectedCellOffset(col = 1, row = 0, cols = 2, rows = 2)
        assertEquals(cell1U, singleOut.offsetU, 1e-5f)
        assertEquals(cell1V, singleOut.offsetV, 1e-5f)

        // Negative start and negative rate with positive modulo over cols * rows.
        val negStartAndRate = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP,
            face = 0,
            sizeX = 4,
            sizeY = 2,
            start = -1f,
            length = -3f, // <= 0 falls back to cols * rows = 8
            rate = -1f,
        )
        // t=1.2 -> rawPhase=-1.2 -> floor=-2 -> wrapFrameIndex(-2 mod 8)=6 -> startFrame(-1)+6=5 -> 5 mod 8 = 5 (col=1, row=1)
        val negOut = negStartAndRate.applyTo(base, 0, timeSeconds = 1.2f)
        val (cell5U, cell5V) = expectedCellOffset(col = 1, row = 1, cols = 4, rows = 2)
        assertEquals(cell5U, negOut.offsetU, 1e-5f)
        assertEquals(cell5V, negOut.offsetV, 1e-5f)

        // Negative rate & zero length in ROTATE, SCALE, and SMOOTH slide produce finite, valid values.
        for (modeFlag in listOf(
            TextureAnimParams.ROTATE,
            TextureAnimParams.SCALE,
            TextureAnimParams.SMOOTH,
        )) {
            val anim = TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.PING_PONG or modeFlag,
                face = 0,
                sizeX = 1,
                sizeY = 1,
                start = -2f,
                length = -1f,
                rate = -2.5f,
            )
            val out = anim.applyTo(base, 0, timeSeconds = 1.3f)
            assertTrue(out.repeatU.isFinite() && out.repeatU > 0f)
            assertTrue(out.repeatV.isFinite() && out.repeatV > 0f)
            assertTrue(out.offsetU.isFinite())
            assertTrue(out.offsetV.isFinite())
            assertTrue(out.rotation.isFinite())
        }
    }

    @Test
    fun nonLoopingNegativeRateMapsFromEndOfSpanAndFrameRange() {
        // Sprite-sheet 4x2, 4 frames (0..3), non-looping negative rate = -1f -> plays 3, 2, 1, 0 and clamps at 0.
        val spriteNeg = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON,
            face = 0,
            sizeX = 4,
            sizeY = 2,
            start = 0f,
            length = 4f,
            rate = -1f,
        )
        val expectedFrames = listOf(0.0f to 3, 0.5f to 3, 1.0f to 2, 1.5f to 2, 2.5f to 1, 3.0f to 0, 10.0f to 0)
        for ((t, expectedIdx) in expectedFrames) {
            val out = spriteNeg.applyTo(base, 0, timeSeconds = t)
            val (expU, expV) = expectedCellOffset(expectedIdx % 4, expectedIdx / 4, cols = 4, rows = 2)
            assertEquals("sprite neg rate offsetU at t=$t", expU, out.offsetU, 1e-5f)
            assertEquals("sprite neg rate offsetV at t=$t", expV, out.offsetV, 1e-5f)
        }

        // REVERSE + negative rate cancels out to play forward 0, 1, 2, 3.
        val spriteRevNeg = spriteNeg.copy(mode = TextureAnimParams.ANIM_ON or TextureAnimParams.REVERSE)
        for ((t, expectedIdx) in listOf(0.0f to 0, 1.2f to 1, 2.2f to 2, 5.0f to 3)) {
            val out = spriteRevNeg.applyTo(base, 0, timeSeconds = t)
            val (expU, expV) = expectedCellOffset(expectedIdx % 4, expectedIdx / 4, cols = 4, rows = 2)
            assertEquals("sprite rev+neg offsetU at t=$t", expU, out.offsetU, 1e-5f)
            assertEquals("sprite rev+neg offsetV at t=$t", expV, out.offsetV, 1e-5f)
        }

        // Non-looping negative rate in SMOOTH slide (1x1): starts at span (2f) and decreases to 0f.
        val smoothNeg = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 0.25f,
            length = 2f,
            rate = -1f,
        )
        assertEquals(base.offsetU + 0.25f + 2.0f, smoothNeg.applyTo(base, 0, timeSeconds = 0f).offsetU, 1e-5f)
        assertEquals(base.offsetU + 0.25f + 1.5f, smoothNeg.applyTo(base, 0, timeSeconds = 0.5f).offsetU, 1e-5f)
        assertEquals(base.offsetU + 0.25f + 0.0f, smoothNeg.applyTo(base, 0, timeSeconds = 5f).offsetU, 1e-5f)

        // Non-looping negative rate in ROTATE and SCALE.
        val rotateNeg = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH or TextureAnimParams.ROTATE,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 0.3f,
            length = 2f,
            rate = -1f,
        )
        assertEquals(base.rotation + 0.3f + 2.0f, rotateNeg.applyTo(base, 0, timeSeconds = 0f).rotation, 1e-5f)
        assertEquals(base.rotation + 0.3f + 0.75f, rotateNeg.applyTo(base, 0, timeSeconds = 1.25f).rotation, 1e-5f)
        assertEquals(base.rotation + 0.3f + 0.0f, rotateNeg.applyTo(base, 0, timeSeconds = 5f).rotation, 1e-5f)

        val scaleNeg = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH or TextureAnimParams.SCALE,
            face = 0,
            sizeX = 1,
            sizeY = 1,
            start = 1f,
            length = 3f,
            rate = -1f,
        )
        assertEquals(base.repeatU * 4.0f, scaleNeg.applyTo(base, 0, timeSeconds = 0f).repeatU, 1e-5f)
        assertEquals(base.repeatU * 2.5f, scaleNeg.applyTo(base, 0, timeSeconds = 1.5f).repeatU, 1e-5f)
        assertEquals(base.repeatU * 1.0f, scaleNeg.applyTo(base, 0, timeSeconds = 5f).repeatU, 1e-5f)
    }

    @Test
    fun smoothModeScalesRepeatAndWrapsAcrossRowsForMultiCellGridsAndTreatsNonPositiveSizesAsOne() {
        // 4x2 smooth grid: repeatU scaled by 1/4, repeatV scaled by 1/2, wraps across rows.
        val smoothGrid = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
            face = 0,
            sizeX = 4,
            sizeY = 2,
            start = 0f,
            length = 0f, // falls back to 4 * 2 = 8 cells
            rate = 1f,
        )
        // t=1.5 -> row=0, colPos=1.5
        val row0 = smoothGrid.applyTo(base, 0, timeSeconds = 1.5f)
        assertEquals(base.repeatU * 0.25f, row0.repeatU, 1e-5f)
        assertEquals(base.repeatV * 0.5f, row0.repeatV, 1e-5f)
        assertEquals(base.offsetU + ((1.5f + 0.5f) * 0.25f - 0.5f), row0.offsetU, 1e-5f)
        assertEquals(base.offsetV + (0.5f - (0 + 0.5f) * 0.5f), row0.offsetV, 1e-5f)

        // t=5.25 -> row=1, colPos=1.25
        val row1 = smoothGrid.applyTo(base, 0, timeSeconds = 5.25f)
        assertEquals(base.repeatU * 0.25f, row1.repeatU, 1e-5f)
        assertEquals(base.repeatV * 0.5f, row1.repeatV, 1e-5f)
        assertEquals(base.offsetU + ((1.25f + 0.5f) * 0.25f - 0.5f), row1.offsetU, 1e-5f)
        assertEquals(base.offsetV + (0.5f - (1 + 0.5f) * 0.5f), row1.offsetV, 1e-5f)

        // t=8.5 wraps back to row=0, colPos=0.5 in LOOP mode.
        val wrapped = smoothGrid.applyTo(base, 0, timeSeconds = 8.5f)
        assertEquals(base.offsetU + ((0.5f + 0.5f) * 0.25f - 0.5f), wrapped.offsetU, 1e-5f)
        assertEquals(base.offsetV + (0.5f - (0 + 0.5f) * 0.5f), wrapped.offsetV, 1e-5f)

        // sizeX <= 0 and sizeY <= 0 are treated as 1 (falls back to 1x1 smooth slide without scaling repeat).
        val nonPositiveSizes = smoothGrid.copy(sizeX = 0, sizeY = -3, length = 1f)
        val out1x1 = nonPositiveSizes.applyTo(base, 0, timeSeconds = 0.25f)
        assertEquals(base.repeatU, out1x1.repeatU, 1e-5f)
        assertEquals(base.repeatV, out1x1.repeatV, 1e-5f)
        assertEquals(base.offsetU + 0.25f, out1x1.offsetU, 1e-5f)
        assertEquals(base.offsetV, out1x1.offsetV, 1e-5f)

        // sizeX <= 0 with sizeY = 2 treats cols = 1, rows = 2.
        val verticalStrip = smoothGrid.copy(sizeX = 0, sizeY = 2, length = 2f)
        val row1Vert = verticalStrip.applyTo(base, 0, timeSeconds = 1.25f)
        assertEquals(base.repeatU, row1Vert.repeatU, 1e-5f)
        assertEquals(base.repeatV * 0.5f, row1Vert.repeatV, 1e-5f)
        assertEquals(base.offsetU + ((0.25f + 0.5f) * 1f - 0.5f), row1Vert.offsetU, 1e-5f)
        assertEquals(base.offsetV + (0.5f - (1 + 0.5f) * 0.5f), row1Vert.offsetV, 1e-5f)
    }

    @Test
    fun elapsedSecondsSinceComputesPerObjectElapsedAndClampsNegativeToZero() {
        val start = 50_000_000_000L
        assertEquals(0f, TextureAnimParams.elapsedSecondsSince(start, start), 1e-6f)
        assertEquals(1.5f, TextureAnimParams.elapsedSecondsSince(start, start + 1_500_000_000L), 1e-6f)
        assertEquals(0f, TextureAnimParams.elapsedSecondsSince(start, start - 500_000_000L), 1e-6f)
        // Unset timestamps fall back to fallbackElapsedSeconds clamped >= 0f.
        assertEquals(3.25f, TextureAnimParams.elapsedSecondsSince(0L, start, fallbackElapsedSeconds = 3.25f), 1e-6f)
        assertEquals(2.5f, TextureAnimParams.elapsedSecondsSince(start, 0L, fallbackElapsedSeconds = 2.5f), 1e-6f)
        assertEquals(0f, TextureAnimParams.elapsedSecondsSince(0L, 0L, fallbackElapsedSeconds = -4f), 1e-6f)
    }
}
