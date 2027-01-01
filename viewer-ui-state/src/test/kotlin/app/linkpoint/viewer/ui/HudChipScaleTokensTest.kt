package app.linkpoint.viewer.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HudChipScaleTokensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun computeHudChipScaleTokensScalesProportionallyAcross075x100xAnd140x() {
        val standardDensity = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val baseLabelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)

        val compact = computeHudChipScaleTokens(scale = 0.75f, densityTokens = standardDensity)
        assertEquals(0.75f, compact.clampedScale, 1e-4f)
        assertEquals(12.0f, compact.labeledIconSize.value, 1e-3f)
        assertEquals(15.0f, compact.iconOnlySize.value, 1e-3f)
        assertEquals(10.5f, compact.activeConfirmationIconSize.value, 1e-3f)
        assertEquals(4.5f, compact.winampLedSize.value, 1e-3f)
        assertEquals(36.0f, compact.visualPillMinHeight.value, 1e-3f)
        assertEquals(48.0f, compact.touchTargetMinSize.value, 1e-3f)
        assertEquals(standardDensity.hudChipHorizontalPadding.value * 0.75f, compact.horizontalPadding.value, 1e-3f)
        assertEquals(standardDensity.menuItemVerticalPadding.value * 0.75f, compact.verticalPadding.value, 1e-3f)
        assertEquals(standardDensity.hudChipIconGap.value * 0.75f, compact.iconGap.value, 1e-3f)
        val compactText = compact.scaleTextStyle(baseLabelMedium)
        assertEquals(9.0f, compactText.fontSize.value, 1e-3f)
        assertEquals(12.0f, compactText.lineHeight.value, 1e-3f)

        val baseline = computeHudChipScaleTokens(scale = 1.00f, densityTokens = standardDensity)
        assertEquals(1.00f, baseline.clampedScale, 1e-4f)
        assertEquals(16.0f, baseline.labeledIconSize.value, 1e-3f)
        assertEquals(20.0f, baseline.iconOnlySize.value, 1e-3f)
        assertEquals(14.0f, baseline.activeConfirmationIconSize.value, 1e-3f)
        assertEquals(6.0f, baseline.winampLedSize.value, 1e-3f)
        assertEquals(48.0f, baseline.visualPillMinHeight.value, 1e-3f)
        assertEquals(48.0f, baseline.touchTargetMinSize.value, 1e-3f)
        assertEquals(standardDensity.hudChipHorizontalPadding, baseline.horizontalPadding)
        assertEquals(standardDensity.menuItemVerticalPadding, baseline.verticalPadding)
        assertEquals(standardDensity.hudChipIconGap, baseline.iconGap)
        val baselineText = baseline.scaleTextStyle(baseLabelMedium)
        assertEquals(12.0f, baselineText.fontSize.value, 1e-3f)
        assertEquals(16.0f, baselineText.lineHeight.value, 1e-3f)

        val large = computeHudChipScaleTokens(scale = 1.40f, densityTokens = standardDensity)
        assertEquals(1.40f, large.clampedScale, 1e-4f)
        assertEquals(22.4f, large.labeledIconSize.value, 1e-3f)
        assertEquals(28.0f, large.iconOnlySize.value, 1e-3f)
        assertEquals(19.6f, large.activeConfirmationIconSize.value, 1e-3f)
        assertEquals(8.4f, large.winampLedSize.value, 1e-3f)
        assertEquals(67.2f, large.visualPillMinHeight.value, 1e-3f)
        assertEquals(67.2f, large.touchTargetMinSize.value, 1e-3f)
        assertEquals(standardDensity.hudChipHorizontalPadding.value * 1.40f, large.horizontalPadding.value, 1e-3f)
        assertEquals(standardDensity.menuItemVerticalPadding.value * 1.40f, large.verticalPadding.value, 1e-3f)
        assertEquals(standardDensity.hudChipIconGap.value * 1.40f, large.iconGap.value, 1e-3f)
        val largeText = large.scaleTextStyle(baseLabelMedium)
        assertEquals(16.8f, largeText.fontSize.value, 1e-3f)
        assertEquals(22.4f, largeText.lineHeight.value, 1e-3f)
    }

    @Test
    fun computeHudChipScaleTokensClampsOutOfRangeAndNonFiniteScales() {
        val belowMin = computeHudChipScaleTokens(scale = 0.10f)
        assertEquals(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE, belowMin.clampedScale, 1e-4f)
        assertEquals(36.0f, belowMin.visualPillMinHeight.value, 1e-3f)
        assertEquals(48.0f, belowMin.touchTargetMinSize.value, 1e-3f)

        val aboveMax = computeHudChipScaleTokens(scale = 3.50f)
        assertEquals(HudOverlayLayoutSettings.MAX_CLUSTER_SCALE, aboveMax.clampedScale, 1e-4f)
        assertEquals(67.2f, aboveMax.visualPillMinHeight.value, 1e-3f)
        assertEquals(67.2f, aboveMax.touchTargetMinSize.value, 1e-3f)

        val nanScale = computeHudChipScaleTokens(scale = Float.NaN)
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, nanScale.clampedScale, 1e-4f)
        assertEquals(48.0f, nanScale.visualPillMinHeight.value, 1e-3f)
        assertEquals(48.0f, nanScale.touchTargetMinSize.value, 1e-3f)
    }

    @Test
    fun computeHudChipScaleTokensHonorsDensityProfilesAndMetadataLegibilityFloor() {
        for (profile in DensityProfile.entries) {
            val density = LookResolver.densityTokensFor(profile)
            val at075 = computeHudChipScaleTokens(scale = 0.75f, densityTokens = density)
            val at100 = computeHudChipScaleTokens(scale = 1.00f, densityTokens = density)
            val at140 = computeHudChipScaleTokens(scale = 1.40f, densityTokens = density)

            assertTrue(at075.horizontalPadding < at100.horizontalPadding)
            assertTrue(at100.horizontalPadding < at140.horizontalPadding)
            assertTrue(at075.verticalPadding < at100.verticalPadding)
            assertTrue(at100.verticalPadding < at140.verticalPadding)
            assertTrue(at075.iconGap < at100.iconGap)
            assertTrue(at100.iconGap < at140.iconGap)
            assertEquals(48.dp, at075.touchTargetMinSize)
        }

        val baseLabelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
        val terminalCompact = computeHudChipScaleTokens(scale = 0.75f, minMetadataDp = 12)
        val clampedText = terminalCompact.scaleTextStyle(baseLabelMedium)
        assertEquals(12.0f, clampedText.fontSize.value, 1e-3f)
        assertEquals(16.0f, clampedText.lineHeight.value, 1e-3f)
    }
}
