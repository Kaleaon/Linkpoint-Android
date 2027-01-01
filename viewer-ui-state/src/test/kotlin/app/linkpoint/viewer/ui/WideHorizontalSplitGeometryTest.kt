package app.linkpoint.viewer.ui

import app.linkpoint.viewer.theme.AdaptiveSplitCockpitTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WideHorizontalSplitGeometryTest {

    @Test(timeout = 10_000L)
    fun windowPostureConstantsMatchCanonicalAdaptiveSplitTokens() {
        assertEquals(AdaptiveSplitCockpitTokens.WIDE_LAYOUT_MIN_WIDTH_DP, WIDE_SPLIT_MIN_WIDTH_DP, 1e-5f)
        assertEquals(AdaptiveSplitCockpitTokens.MIN_PANE_WIDTH_DP, ADAPTIVE_SPLIT_MIN_PANE_WIDTH_DP, 1e-5f)
        assertEquals(AdaptiveSplitCockpitTokens.MAX_PANE_WIDTH_DP, ADAPTIVE_SPLIT_MAX_PANE_WIDTH_DP, 1e-5f)
        assertEquals(AdaptiveSplitCockpitTokens.PREFERRED_PANE_FRACTION, ADAPTIVE_SPLIT_PREFERRED_PANE_FRACTION, 1e-5f)
        assertEquals(AdaptiveSplitCockpitTokens.MAX_VIEWPORT_FRACTION, ADAPTIVE_SPLIT_MAX_VIEWPORT_FRACTION, 1e-5f)
        assertEquals(320f, ADAPTIVE_SPLIT_MIN_PANE_WIDTH.value, 1e-5f)
        assertEquals(420f, ADAPTIVE_SPLIT_MAX_PANE_WIDTH.value, 1e-5f)
    }

    @Test(timeout = 10_000L)
    fun wideHorizontalSplitClampsFloorPreferredFractionAndCeiling() {
        // 840dp post-rail: 36% = 302.4dp -> clamps up to 320dp floor (38.1%).
        val at840 = resolveWideHorizontalSplitGeometry(containerWidthDp = 840f)
        assertEquals(320f, at840.secondaryWidthDp, 0.01f)
        assertEquals(520f, at840.primaryWidthDp, 0.01f)
        assertEquals(520f, at840.unobstructedPrimaryWidthDp, 0.01f)
        assertEquals(1f, at840.primaryWeight + at840.secondaryWeight, 1e-5f)

        // 1000dp post-rail: 36% = 360dp (within [320dp, 420dp]).
        val at1000 = resolveWideHorizontalSplitGeometry(containerWidthDp = 1000f)
        assertEquals(360f, at1000.secondaryWidthDp, 0.01f)
        assertEquals(640f, at1000.primaryWidthDp, 0.01f)
        assertEquals(0.64f, at1000.primaryWeight, 1e-5f)
        assertEquals(0.36f, at1000.secondaryWeight, 1e-5f)

        // 1280dp tablet with 108dp start rail (1172dp post-rail): 36% = 421.92dp -> caps at 420dp, primary gets 752dp.
        val at1280Floating = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 1280f,
            floatingStartInsetDp = 108f,
        )
        assertEquals(420f, at1280Floating.secondaryWidthDp, 0.01f)
        assertEquals(752f, at1280Floating.unobstructedPrimaryWidthDp, 0.01f)
        assertEquals(860f, at1280Floating.primaryWidthDp, 0.01f)
        assertEquals(1f, at1280Floating.primaryWeight + at1280Floating.secondaryWeight, 1e-5f)

        val at1172Docked = resolveWideHorizontalSplitGeometry(containerWidthDp = 1172f)
        assertEquals(420f, at1172Docked.secondaryWidthDp, 0.01f)
        assertEquals(752f, at1172Docked.primaryWidthDp, 0.01f)

        // 1400dp tablet with 108dp start rail (1292dp post-rail): caps at 420dp, primary gets 872dp.
        val at1400Floating = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 1400f,
            floatingStartInsetDp = 108f,
        )
        assertEquals(420f, at1400Floating.secondaryWidthDp, 0.01f)
        assertEquals(872f, at1400Floating.unobstructedPrimaryWidthDp, 0.01f)
        assertEquals(980f, at1400Floating.primaryWidthDp, 0.01f)

        val at1292Docked = resolveWideHorizontalSplitGeometry(containerWidthDp = 1292f)
        assertEquals(420f, at1292Docked.secondaryWidthDp, 0.01f)
        assertEquals(872f, at1292Docked.primaryWidthDp, 0.01f)
    }

    @Test(timeout = 10_000L)
    fun wideHorizontalSplitRespects50PercentCeilingDividerAndTrailingRail() {
        // Narrow 560dp unobstructed span: 50% ceiling (280dp) caps 320dp floor cleanly.
        val narrow = resolveWideHorizontalSplitGeometry(containerWidthDp = 560f)
        assertEquals(280f, narrow.secondaryWidthDp, 0.01f)
        assertEquals(280f, narrow.primaryWidthDp, 0.01f)
        assertEquals(0.5f, narrow.primaryWeight, 1e-5f)
        assertEquals(0.5f, narrow.secondaryWeight, 1e-5f)

        // Divider (1dp) and trailing rail (48dp) reduce available pane span before clamping.
        val withChrome = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 1049f,
            dividerWidthDp = 1f,
            trailingRailWidthDp = 48f,
        )
        assertEquals(360f, withChrome.secondaryWidthDp, 0.01f)
        assertEquals(640f, withChrome.primaryWidthDp, 0.01f)
    }

    @Test(timeout = 10_000L)
    fun wideHorizontalSplitGuardsDegenerateAndNonFiniteInputs() {
        for (badWidth in listOf(0f, -100f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val g = resolveWideHorizontalSplitGeometry(containerWidthDp = badWidth)
            assertEquals(0f, g.primaryWidthDp, 1e-5f)
            assertEquals(0f, g.secondaryWidthDp, 1e-5f)
            assertTrue(g.primaryWeight > 0f && g.primaryWeight.isFinite())
            assertTrue(g.secondaryWeight > 0f && g.secondaryWeight.isFinite())
            assertEquals(1f, g.primaryWeight + g.secondaryWeight, 1e-5f)
        }

        // Divider + trailing rail >= container width returns safe 0 widths and valid weights.
        val exhausted = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 40f,
            dividerWidthDp = 10f,
            trailingRailWidthDp = 48f,
        )
        assertEquals(0f, exhausted.primaryWidthDp, 1e-5f)
        assertEquals(0f, exhausted.secondaryWidthDp, 1e-5f)
        assertTrue(exhausted.primaryWeight > 0f && exhausted.secondaryWeight > 0f)
    }
}
