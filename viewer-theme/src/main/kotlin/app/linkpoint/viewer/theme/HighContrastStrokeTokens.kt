package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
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
 * Resolves a custom `Canvas` stroke width from [look], locking flat wireframe `CardStyle.BOX`
 * packs to [ResolvedLook.controlBorderWidth] (`1.dp` standard, `>= 2.dp` High Contrast) when
 * [lockWireframeToControlWidth] is `true`, and stepping up to at least
 * `max(look.controlBorderWidth, 2.dp)` in High Contrast mode via
 * [resolveHighContrastHairlineWidth].
 */
fun resolveThemedCanvasStrokeWidth(
    look: ResolvedLook,
    baseWidth: Dp = 1.dp,
    lockWireframeToControlWidth: Boolean = true,
): Dp {
    val preferredWidth = if (lockWireframeToControlWidth && (look.usesWireframeHudChrome || look.usesWireframeChromePolicy)) {
        look.controlBorderWidth
    } else {
        baseWidth
    }
    val highContrastAdjusted = resolveHighContrastHairlineWidth(
        highContrast = look.highContrast,
        baseWidth = preferredWidth,
    )
    return if (look.highContrast) {
        highContrastAdjusted.coerceAtLeast(look.controlBorderWidth)
    } else {
        highContrastAdjusted
    }
}

/**
 * Resolved border styling for structural or semantic dashed outlines derived from [ResolvedLook].
 */
@Immutable
data class ThemedDashedBorderSpec(
    val color: Color,
    val strokeWidth: Dp,
    val dashed: Boolean,
    val dashLength: Dp = 4.dp,
    val gapLength: Dp = 3.dp,
)

/**
 * Resolves border color, stroke width, and dash state for dashed containers from [look] and
 * [colorScheme].
 *
 * - Stroke width derives from [ResolvedLook.controlBorderWidth] (or [width] clamped to at least
 *   [ResolvedLook.controlBorderWidth] when [enforceMinWidth] is `true`).
 * - Border color defaults to [ResolvedLook.wireframeInactiveBorderColor] for [colorScheme]
 *   ([ColorScheme.primary] under [ChromeProfile.TERMINAL_CRT] and [ColorScheme.outlineVariant]
 *   elsewhere), then contrast-clamps via [ResolvedLook.resolveInteractiveBorderColor] against
 *   [containerColor] and look surfaces when [enforceContrast] is `true`.
 * - Under [ChromeProfile.TERMINAL_CRT] and High Contrast mode, structural dashed borders switch
 *   to solid strokes unless [preserveDashAsNonColorCue] is `true` (for example, color-vision
 *   preview badges where dashing is a required non-color distinction).
 */
fun resolveThemedDashedBorderSpec(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    color: Color? = null,
    width: Dp? = null,
    containerColor: Color? = null,
    dashLength: Dp = 4.dp,
    gapLength: Dp = 3.dp,
    enforceContrast: Boolean = true,
    enforceMinWidth: Boolean = true,
    preserveDashAsNonColorCue: Boolean = false,
): ThemedDashedBorderSpec {
    val baseColor = color ?: look.wireframeInactiveBorderColor(colorScheme)
    val resolvedColor = if (enforceContrast) {
        look.resolveInteractiveBorderColor(
            color = baseColor,
            enforceContrast = true,
            containerColor = containerColor,
            clampOpaque = true,
        )
    } else {
        baseColor
    }
    val rawWidth = width ?: look.controlBorderWidth
    val resolvedWidth = if (enforceMinWidth && rawWidth > 0.dp && resolvedColor != Color.Transparent) {
        rawWidth.coerceAtLeast(look.controlBorderWidth)
    } else {
        rawWidth
    }
    val isTerminalCrt = look.chromeProfile == ChromeProfile.TERMINAL_CRT
    val dashed = preserveDashAsNonColorCue || (!isTerminalCrt && !look.highContrast)
    return ThemedDashedBorderSpec(
        color = resolvedColor,
        strokeWidth = resolvedWidth,
        dashed = dashed,
        dashLength = dashLength,
        gapLength = gapLength,
    )
}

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
