package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Resolves a structural hairline rule width, stepping up to at least `2.dp` when High Contrast
 * mode is enabled while preserving [baseWidth] in standard mode.
 */
fun resolveHighContrastHairlineWidth(
    highContrast: Boolean,
    baseWidth: Dp = 1.dp,
): Dp = if (highContrast) baseWidth.coerceAtLeast(2.dp) else baseWidth

/**
 * Shared density-independent stroke widths for Cyberpunk radar perimeters, crosshairs, polar range
 * rings, snap-grid guides, and world HUD reticles. Every token is routed through
 * [resolveHighContrastHairlineWidth] so standard-mode widths stay intact while High Contrast clamps
 * every tactical stroke to at least `2.dp`.
 */
@Immutable
data class TacticalStrokeTokens(
    val radarGrid: Dp,
    val radarCrosshair: Dp,
    val radarPerimeter: Dp,
    val radarCardinalTick: Dp,
    val radarDiagonalTick: Dp,
    val radarShoutRing: Dp,
    val radarChatRing: Dp,
    val radarWhisperRing: Dp,
    val snapGridFrame: Dp,
    val snapGridInterior: Dp,
    val snapCrosshair: Dp,
    val viewportReticle: Dp,
    val safeRectGuide: Dp,
    val lookAtRing: Dp,
    val lookAtSightline: Dp,
    val stylusHoverReticle: Dp,
    val loupeCrosshair: Dp,
    val loupeInnerReticle: Dp,
)

private fun buildTacticalStrokeTokens(highContrast: Boolean): TacticalStrokeTokens = TacticalStrokeTokens(
    radarGrid = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.dp),
    radarCrosshair = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.dp),
    radarPerimeter = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.6.dp),
    radarCardinalTick = resolveHighContrastHairlineWidth(highContrast, baseWidth = 2.2.dp),
    radarDiagonalTick = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.4.dp),
    radarShoutRing = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.4.dp),
    radarChatRing = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.5.dp),
    radarWhisperRing = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.6.dp),
    snapGridFrame = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.25.dp),
    snapGridInterior = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.dp),
    snapCrosshair = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.5.dp),
    viewportReticle = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.5.dp),
    safeRectGuide = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.25.dp),
    lookAtRing = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.25.dp),
    lookAtSightline = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.5.dp),
    stylusHoverReticle = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.75.dp),
    loupeCrosshair = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.dp),
    loupeInnerReticle = resolveHighContrastHairlineWidth(highContrast, baseWidth = 1.5.dp),
)

private val STANDARD_TACTICAL_STROKE_TOKENS = buildTacticalStrokeTokens(highContrast = false)
private val HIGH_CONTRAST_TACTICAL_STROKE_TOKENS = buildTacticalStrokeTokens(highContrast = true)

/**
 * Resolves cached [TacticalStrokeTokens] for the active High Contrast setting with zero per-frame
 * allocations.
 */
fun resolveTacticalStrokeTokens(highContrast: Boolean): TacticalStrokeTokens = if (highContrast) HIGH_CONTRAST_TACTICAL_STROKE_TOKENS else STANDARD_TACTICAL_STROKE_TOKENS

/**
 * Resolves the baseline bottom hairline stroke width for `SegStyle.TEXT` segmented bars and tabs.
 */
fun resolveSegmentedTextHairlineWidth(look: ResolvedLook): Dp = look.controlBorderWidth

/**
 * Resolves the active tab underline stroke width for `SegStyle.TEXT` segmented bars, stepping up
 * from `2.dp` to `3.dp` in High Contrast mode so active indicators stay thicker than `2.dp`
 * baseline hairlines.
 */
fun resolveSegmentedTextActiveUnderlineWidth(look: ResolvedLook): Dp = if (look.highContrast) 3.dp else 2.dp
