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
    fun wideHorizontalSplitCompactTierUses240DpFloorBelow840DpAndStaysNonOverlappingAcross600To1440Dp() {
        // 600dp post-rail: 36% = 216dp -> clamps up to 240dp compact floor (primary 360dp).
        val at600 = resolveWideHorizontalSplitGeometry(containerWidthDp = 600f)
        assertEquals(240f, at600.secondaryWidthDp, 0.01f)
        assertEquals(360f, at600.primaryWidthDp, 0.01f)
        assertEquals(360f, at600.unobstructedPrimaryWidthDp, 0.01f)
        assertEquals(1f, at600.primaryWeight + at600.secondaryWeight, 1e-5f)

        // 673dp flat foldable: 36% = 242.28dp (above 240dp compact floor).
        val at673 = resolveWideHorizontalSplitGeometry(containerWidthDp = 673f)
        assertEquals(242.28f, at673.secondaryWidthDp, 0.05f)
        assertEquals(430.72f, at673.primaryWidthDp, 0.05f)

        // 720dp flat foldable: 36% = 259.2dp.
        val at720 = resolveWideHorizontalSplitGeometry(containerWidthDp = 720f)
        assertEquals(259.2f, at720.secondaryWidthDp, 0.05f)
        assertEquals(460.8f, at720.primaryWidthDp, 0.05f)

        // 800dp flat foldable: 36% = 288dp.
        val at800 = resolveWideHorizontalSplitGeometry(containerWidthDp = 800f)
        assertEquals(288f, at800.secondaryWidthDp, 0.05f)
        assertEquals(512f, at800.primaryWidthDp, 0.05f)

        // 840dp flat foldable with 108dp floating start rail (732dp post-rail < 840dp): compact tier -> 263.52dp.
        val at840With108Rail = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 840f,
            floatingStartInsetDp = 108f,
        )
        assertEquals(263.52f, at840With108Rail.secondaryWidthDp, 0.05f)
        assertEquals(468.48f, at840With108Rail.unobstructedPrimaryWidthDp, 0.05f)
        assertEquals(576.48f, at840With108Rail.primaryWidthDp, 0.05f)

        // 840dp flat foldable with 160dp Metro rail (680dp post-rail < 840dp): compact tier -> 244.8dp.
        val at840With160Rail = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 840f,
            floatingStartInsetDp = 160f,
        )
        assertEquals(244.8f, at840With160Rail.secondaryWidthDp, 0.05f)
        assertEquals(435.2f, at840With160Rail.unobstructedPrimaryWidthDp, 0.05f)

        // 919dp flat foldable with 108dp rail (811dp post-rail) or 160dp Metro rail (759dp post-rail).
        val at919With160Rail = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 919f,
            floatingStartInsetDp = 160f,
        )
        assertEquals(273.24f, at919With160Rail.secondaryWidthDp, 0.05f)
        assertEquals(485.76f, at919With160Rail.unobstructedPrimaryWidthDp, 0.05f)

        // Exhaustive sweep across 600..1440dp post-rail widths (with 1dp divider): both panes >= 240dp, no overlap.
        for (width in 600..1440 step 7) {
            val g = resolveWideHorizontalSplitGeometry(containerWidthDp = width.toFloat(), dividerWidthDp = 1f)
            assertTrue("Expected secondary >= 240dp at ${width}dp, got ${g.secondaryWidthDp}", g.secondaryWidthDp >= 240f)
            assertTrue("Expected primary >= 240dp at ${width}dp, got ${g.primaryWidthDp}", g.primaryWidthDp >= 240f)
            assertEquals(width - 1f, g.primaryWidthDp + g.secondaryWidthDp, 0.05f)
            assertEquals(1f, g.primaryWeight + g.secondaryWeight, 1e-5f)
            if (width >= 840) {
                assertTrue("Expected secondary >= 320dp at ${width}dp, got ${g.secondaryWidthDp}", g.secondaryWidthDp >= 320f)
                assertTrue("Expected secondary <= 420dp at ${width}dp, got ${g.secondaryWidthDp}", g.secondaryWidthDp <= 420f)
            }
        }
    }

    @Test(timeout = 10_000L)
    fun wideHorizontalSplitRespects50PercentCeilingDividerAndTrailingRail() {
        // Narrow 440dp unobstructed span: 50% ceiling (220dp) caps the 240dp compact floor cleanly.
        val narrow = resolveWideHorizontalSplitGeometry(containerWidthDp = 440f)
        assertEquals(220f, narrow.secondaryWidthDp, 0.01f)
        assertEquals(220f, narrow.primaryWidthDp, 0.01f)
        assertEquals(0.5f, narrow.primaryWeight, 1e-5f)
        assertEquals(0.5f, narrow.secondaryWeight, 1e-5f)

        // 560dp unobstructed span uses the 240dp compact floor (primary 320dp).
        val compact560 = resolveWideHorizontalSplitGeometry(containerWidthDp = 560f)
        assertEquals(240f, compact560.secondaryWidthDp, 0.01f)
        assertEquals(320f, compact560.primaryWidthDp, 0.01f)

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
