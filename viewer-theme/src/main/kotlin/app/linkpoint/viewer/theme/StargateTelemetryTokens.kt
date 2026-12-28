package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp

/**
 * Immutable canonical Stargate Command telemetry geometry, tactical corner framing,
 * and responsive compaction breakpoints generated from `linkpoint-design`
 * (`docs/layout-variations.json` and `docs/shared/layouts.js`).
 */
@Immutable
data class StargateTelemetryTokens(
    val chevronCount: Int,
    val narrowWidthThreshold: Dp,
    val fullPreferredGap: Dp,
    val narrowMinGapDp: Float,
    val narrowMaxGapDp: Float,
    val tipMaxWidthRatio: Float,
    val tipMaxHeightRatio: Float,
    val maxTip: Dp,
    val tacticalFrameChamfer: Dp,
    val tacticalFrameStrokeWidth: Dp,
    val bracketArmRatio: Float,
    val bracketMaxArmRatio: Float,
    val notchMinSurfaceWidth: Dp,
    val notchMinSurfaceHeight: Dp,
    val notchWidth: Dp,
    val notchHeight: Dp,
    val notchGap: Dp,
    val notchTip: Dp,
    val notchCount: Int,
    val notchSideAlpha: Float,
    val compactInlineMinWidth: Dp,
    val compactInlineWideWidth: Dp,
    val compactInlineStripWideWidth: Dp,
    val compactInlineStripCompactWidth: Dp,
    val compactInlineStripHeight: Dp,
    val compactHairlineStripHeight: Dp,
    val fullStripHeight: Dp,
    val desktopMenuReadoutBreakpoint: Dp,
    val desktopMenuMediumBreakpoint: Dp,
    val desktopMenuStripMinBreakpoint: Dp,
    val desktopMenuStripWideWidth: Dp,
    val desktopMenuStripMediumWidth: Dp,
    val desktopMenuStripCompactWidth: Dp,
    val desktopMenuReadoutMaxWidth: Dp,
)
