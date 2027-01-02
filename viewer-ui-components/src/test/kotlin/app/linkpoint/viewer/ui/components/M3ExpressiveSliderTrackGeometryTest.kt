package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class M3ExpressiveSliderTrackGeometryTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun handleWidthNarrowsOnlyWhenEnabledAndPressedOrDragged() {
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = true, isPressed = false, isDragged = false),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = true, isPressed = true, isDragged = false),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = true, isPressed = false, isDragged = true),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_ACTIVE_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = true, isPressed = true, isDragged = true),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = false, isPressed = true, isDragged = false),
        )
        assertEquals(
            M3_EXPRESSIVE_SLIDER_HANDLE_RESTING_WIDTH,
            resolveM3ExpressiveSliderHandleWidth(enabled = false, isPressed = false, isDragged = true),
        )
    }

    @Test
    fun splitTrackGeometrySplitsActiveAndInactiveSegmentsAroundThumbInLtr() {
        val geometry = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )

        assertEquals(100f, geometry.thumbCenterX, 0.001f)
        assertEquals(92f, geometry.gapStartX, 0.001f)
        assertEquals(108f, geometry.gapEndX, 0.001f)

        assertTrue(geometry.activeSegment.isVisible)
        assertEquals(0f, geometry.activeSegment.startX, 0.001f)
        assertEquals(92f, geometry.activeSegment.width, 0.001f)
        assertEquals(92f, geometry.activeSegment.endX, 0.001f)

        assertTrue(geometry.inactiveSegment.isVisible)
        assertEquals(108f, geometry.inactiveSegment.startX, 0.001f)
        assertEquals(92f, geometry.inactiveSegment.width, 0.001f)
        assertEquals(200f, geometry.inactiveSegment.endX, 0.001f)
    }

    @Test
    fun splitTrackGeometryMirrorsActiveAndInactiveSegmentsInRtl() {
        val geometry = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.25f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = true,
        )

        assertEquals(150f, geometry.thumbCenterX, 0.001f)
        assertEquals(142f, geometry.gapStartX, 0.001f)
        assertEquals(158f, geometry.gapEndX, 0.001f)

        assertTrue(geometry.activeSegment.isVisible)
        assertEquals(158f, geometry.activeSegment.startX, 0.001f)
        assertEquals(42f, geometry.activeSegment.width, 0.001f)
        assertEquals(200f, geometry.activeSegment.endX, 0.001f)

        assertTrue(geometry.inactiveSegment.isVisible)
        assertEquals(0f, geometry.inactiveSegment.startX, 0.001f)
        assertEquals(142f, geometry.inactiveSegment.width, 0.001f)
        assertEquals(142f, geometry.inactiveSegment.endX, 0.001f)
    }

    @Test
    fun splitTrackGeometryClampsEndpointsAtZeroAndOneInLtrAndRtl() {
        val ltrZero = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertFalse(ltrZero.activeSegment.isVisible)
        assertEquals(0f, ltrZero.activeSegment.width, 0.001f)
        assertTrue(ltrZero.inactiveSegment.isVisible)
        assertEquals(8f, ltrZero.inactiveSegment.startX, 0.001f)
        assertEquals(192f, ltrZero.inactiveSegment.width, 0.001f)

        val ltrOne = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 1f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertTrue(ltrOne.activeSegment.isVisible)
        assertEquals(0f, ltrOne.activeSegment.startX, 0.001f)
        assertEquals(192f, ltrOne.activeSegment.width, 0.001f)
        assertFalse(ltrOne.inactiveSegment.isVisible)
        assertEquals(0f, ltrOne.inactiveSegment.width, 0.001f)

        val rtlZero = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = true,
        )
        assertFalse(rtlZero.activeSegment.isVisible)
        assertEquals(0f, rtlZero.activeSegment.width, 0.001f)
        assertTrue(rtlZero.inactiveSegment.isVisible)
        assertEquals(0f, rtlZero.inactiveSegment.startX, 0.001f)
        assertEquals(192f, rtlZero.inactiveSegment.width, 0.001f)

        val rtlOne = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 1f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = true,
        )
        assertTrue(rtlOne.activeSegment.isVisible)
        assertEquals(8f, rtlOne.activeSegment.startX, 0.001f)
        assertEquals(192f, rtlOne.activeSegment.width, 0.001f)
        assertFalse(rtlOne.inactiveSegment.isVisible)
        assertEquals(0f, rtlOne.inactiveSegment.width, 0.001f)
    }

    @Test
    fun splitTrackGeometryHandlesDegenerateAndNarrowTracksSafely() {
        val zeroTrack = resolveSplitSliderTrackGeometry(
            trackWidthPx = 0f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertFalse(zeroTrack.activeSegment.isVisible)
        assertFalse(zeroTrack.inactiveSegment.isVisible)

        val nanTrack = resolveSplitSliderTrackGeometry(
            trackWidthPx = Float.NaN,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertFalse(nanTrack.activeSegment.isVisible)
        assertFalse(nanTrack.inactiveSegment.isVisible)

        val narrowTrack = resolveSplitSliderTrackGeometry(
            trackWidthPx = 10f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        assertFalse(narrowTrack.activeSegment.isVisible)
        assertFalse(narrowTrack.inactiveSegment.isVisible)
        assertEquals(0f, narrowTrack.gapStartX, 0.001f)
        assertEquals(10f, narrowTrack.gapEndX, 0.001f)
    }

    @Test
    fun continuousTrackShowsTrailingStopIndicatorInLtrAndMirrorsInRtl() {
        val ltrSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        val ltrIndicators = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 0,
            splitGeometry = ltrSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertTrue(ltrIndicators.ticks.isEmpty())
        assertEquals(1.5f, ltrIndicators.dotRadiusPx, 0.001f)
        val ltrStop = ltrIndicators.stopIndicator
        assertNotNull(ltrStop)
        assertEquals(196f, ltrStop!!.centerX, 0.001f)
        assertFalse(ltrStop.isActive)

        val rtlSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = true,
        )
        val rtlIndicators = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 0,
            splitGeometry = rtlSplit,
            isRtl = true,
            nominalDotRadiusPx = 1.5f,
        )
        assertTrue(rtlIndicators.ticks.isEmpty())
        val rtlStop = rtlIndicators.stopIndicator
        assertNotNull(rtlStop)
        assertEquals(4f, rtlStop!!.centerX, 0.001f)
        assertFalse(rtlStop.isActive)
    }

    @Test
    fun continuousTrackHidesStopIndicatorNearEndCapToAvoidClipping() {
        for (isRtl in listOf(false, true)) {
            val atOneSplit = resolveSplitSliderTrackGeometry(
                trackWidthPx = 200f,
                fraction = 1f,
                handleWidthPx = 8f,
                gapInsetPx = 4f,
                isRtl = isRtl,
            )
            val atOne = resolveSplitSliderTrackIndicators(
                trackWidthPx = 200f,
                trackHeightPx = 8f,
                strokeWidthPx = 1f,
                steps = 0,
                splitGeometry = atOneSplit,
                isRtl = isRtl,
                nominalDotRadiusPx = 1.5f,
            )
            assertNull(atOne.stopIndicator)

            // At 0.93f, inactive segment width is 6f, so inner span after 1f stroke cannot fit the 3f dot without clipping.
            val nearOneSplit = resolveSplitSliderTrackGeometry(
                trackWidthPx = 200f,
                fraction = 0.93f,
                handleWidthPx = 8f,
                gapInsetPx = 4f,
                isRtl = isRtl,
            )
            val nearOne = resolveSplitSliderTrackIndicators(
                trackWidthPx = 200f,
                trackHeightPx = 8f,
                strokeWidthPx = 1f,
                steps = 0,
                splitGeometry = nearOneSplit,
                isRtl = isRtl,
                nominalDotRadiusPx = 1.5f,
            )
            assertNull(nearOne.stopIndicator)

            // At 0.90f, inactive segment width is 12f, which fits the end-cap dot cleanly.
            val safeSplit = resolveSplitSliderTrackGeometry(
                trackWidthPx = 200f,
                fraction = 0.90f,
                handleWidthPx = 8f,
                gapInsetPx = 4f,
                isRtl = isRtl,
            )
            val safe = resolveSplitSliderTrackIndicators(
                trackWidthPx = 200f,
                trackHeightPx = 8f,
                strokeWidthPx = 1f,
                steps = 0,
                splitGeometry = safeSplit,
                isRtl = isRtl,
                nominalDotRadiusPx = 1.5f,
            )
            assertNotNull(safe.stopIndicator)
        }
    }

    @Test
    fun discreteTrackPlacesStepsPlusTwoTicksSuppressesThumbGapAndOmitsSeparateStopDot() {
        val midSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        val midIndicators = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 3,
            splitGeometry = midSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertNull(midIndicators.stopIndicator)
        assertEquals(4, midIndicators.ticks.size)
        assertEquals(4f, midIndicators.ticks[0].centerX, 0.001f)
        assertTrue(midIndicators.ticks[0].isActive)
        assertEquals(52f, midIndicators.ticks[1].centerX, 0.001f)
        assertTrue(midIndicators.ticks[1].isActive)
        assertEquals(148f, midIndicators.ticks[2].centerX, 0.001f)
        assertFalse(midIndicators.ticks[2].isActive)
        assertEquals(196f, midIndicators.ticks[3].centerX, 0.001f)
        assertFalse(midIndicators.ticks[3].isActive)

        // At fraction = 0f, leading tick (4f) is inside the thumb gap [0, 8] and suppressed.
        val zeroSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        val zeroIndicators = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 3,
            splitGeometry = zeroSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertNull(zeroIndicators.stopIndicator)
        assertEquals(4, zeroIndicators.ticks.size)
        assertTrue(zeroIndicators.ticks.none { it.isActive })
        assertEquals(52f, zeroIndicators.ticks.first().centerX, 0.001f)
        assertEquals(196f, zeroIndicators.ticks.last().centerX, 0.001f)

        // At fraction = 1f, trailing tick (196f) is inside the thumb gap [192, 200] and suppressed.
        val oneSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 1f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        val oneIndicators = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 3,
            splitGeometry = oneSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertNull(oneIndicators.stopIndicator)
        assertEquals(4, oneIndicators.ticks.size)
        assertTrue(oneIndicators.ticks.all { it.isActive })
        assertEquals(4f, oneIndicators.ticks.first().centerX, 0.001f)
        assertEquals(148f, oneIndicators.ticks.last().centerX, 0.001f)
    }

    @Test
    fun discreteTrackMirrorsTickPositionsSymmetricallyInRtl() {
        val ltrSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.25f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        val rtlSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.25f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = true,
        )
        val ltrIndicators = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 3,
            splitGeometry = ltrSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        val rtlIndicators = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 3,
            splitGeometry = rtlSplit,
            isRtl = true,
            nominalDotRadiusPx = 1.5f,
        )
        assertEquals(ltrIndicators.ticks.size, rtlIndicators.ticks.size)
        for (i in ltrIndicators.ticks.indices) {
            assertEquals(200f - ltrIndicators.ticks[i].centerX, rtlIndicators.ticks[i].centerX, 0.001f)
            assertEquals(ltrIndicators.ticks[i].isActive, rtlIndicators.ticks[i].isActive)
        }
        assertTrue(
            rtlIndicators.ticks.none { tick ->
                tick.centerX + rtlIndicators.dotRadiusPx >= rtlSplit.gapStartX &&
                    tick.centerX - rtlIndicators.dotRadiusPx <= rtlSplit.gapEndX
            },
        )
    }

    @Test
    fun trackIndicatorsHandleDegenerateWidthsNegativeStepsCollisionsAndStrokeClamping() {
        val validSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 200f,
            fraction = 0.5f,
            handleWidthPx = 8f,
            gapInsetPx = 4f,
            isRtl = false,
        )
        val negativeSteps = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = -1,
            splitGeometry = validSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertTrue(negativeSteps.isEmpty)

        val zeroWidth = resolveSplitSliderTrackIndicators(
            trackWidthPx = 0f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 3,
            splitGeometry = validSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertTrue(zeroWidth.isEmpty)

        val nanWidth = resolveSplitSliderTrackIndicators(
            trackWidthPx = Float.NaN,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 0,
            splitGeometry = validSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertTrue(nanWidth.isEmpty)

        // Narrow track where adjacent discrete dots would collide (usableSpan = 12, intervals = 5, spacing = 2.4 <= 3.0).
        val narrowSplit = resolveSplitSliderTrackGeometry(
            trackWidthPx = 20f,
            fraction = 0f,
            handleWidthPx = 2f,
            gapInsetPx = 1f,
            isRtl = false,
        )
        val collidingTicks = resolveSplitSliderTrackIndicators(
            trackWidthPx = 20f,
            trackHeightPx = 8f,
            strokeWidthPx = 1f,
            steps = 4,
            splitGeometry = narrowSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertTrue(collidingTicks.isEmpty)

        // Thick stroke clamps dot radius inside the 8px track height.
        val clampedRadius = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 3f,
            steps = 0,
            splitGeometry = validSplit,
            isRtl = false,
            nominalDotRadiusPx = 2f,
        )
        assertEquals(1f, clampedRadius.dotRadiusPx, 0.001f)
        assertNotNull(clampedRadius.stopIndicator)

        // Stroke consuming the entire track height suppresses dots safely.
        val zeroInnerHeight = resolveSplitSliderTrackIndicators(
            trackWidthPx = 200f,
            trackHeightPx = 8f,
            strokeWidthPx = 4f,
            steps = 0,
            splitGeometry = validSplit,
            isRtl = false,
            nominalDotRadiusPx = 1.5f,
        )
        assertTrue(zeroInnerHeight.isEmpty)
    }

    @Test
    fun indicatorColorsMeetWcagChromeContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE, scheme, highContrast = highContrast)
                val colors = resolveM3ExpressiveSliderIndicatorColors(
                    colorScheme = scheme,
                    trackFill = extra.trackFill,
                    highContrast = highContrast,
                )
                val floor = ColorContrast.chromeFloor(highContrast)
                val activeRatio = ColorContrast.contrastRatio(colors.activeTick, scheme.primary.copy(alpha = 1f))
                val inactiveRatio = ColorContrast.contrastRatio(colors.inactiveTick, extra.trackFill.copy(alpha = 1f))
                val stopRatio = ColorContrast.contrastRatio(colors.stopIndicator, extra.trackFill.copy(alpha = 1f))

                assertTrue(
                    "Active tick contrast too low for ${palette.key} (highContrast=$highContrast): $activeRatio < $floor",
                    activeRatio >= floor - 0.01,
                )
                assertTrue(
                    "Inactive tick contrast too low for ${palette.key} (highContrast=$highContrast): $inactiveRatio < $floor",
                    inactiveRatio >= floor - 0.01,
                )
                assertTrue(
                    "Stop indicator contrast too low for ${palette.key} (highContrast=$highContrast): $stopRatio < $floor",
                    stopRatio >= floor - 0.01,
                )
            }
        }
    }
}
