package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

data class ThemedOutlinedButtonBorderPolicy(
    val useFrostedRimBorder: Boolean,
    val buttonBorder: BorderStroke?,
    val frostedRimBorderColor: Color,
    val frostedRimBorderWidth: Dp,
)

fun resolveThemedOutlinedButtonBorderPolicy(
    enabled: Boolean,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    glassEnabled: Boolean,
    callerBorder: BorderStroke? = null,
): ThemedOutlinedButtonBorderPolicy {
    val effectiveCallerBorder = if (isRetroBevel && callerBorder?.brush is SolidColor) {
        null
    } else {
        callerBorder
    }
    val resolvedBorder = effectiveCallerBorder ?: resolveThemedOutlinedButtonBorder(
        enabled = enabled,
        isRetroBevel = isRetroBevel,
        look = look,
        stateTokens = stateTokens,
    )
    val defaultRimColor = if (enabled) {
        look.outlinedButtonBorder
    } else {
        stateTokens.buttonOutlinedDisabledBorderColor
    }
    val isFrostedShader = !isRetroBevel &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled &&
        enabled
    val solidBorderColor = (resolvedBorder?.brush as? SolidColor)?.value
    val routeToFrostedRim = isFrostedShader && (resolvedBorder == null || solidBorderColor != null)
    return ThemedOutlinedButtonBorderPolicy(
        useFrostedRimBorder = routeToFrostedRim,
        buttonBorder = if (routeToFrostedRim) null else resolvedBorder,
        frostedRimBorderColor = solidBorderColor ?: defaultRimColor,
        frostedRimBorderWidth = resolvedBorder?.width ?: look.controlBorderWidth,
    )
}

data class FrostedSurfaceTreatmentSpec(
    val tint: Color,
    val highlight: Color,
    val isLight: Boolean,
    val compositeEnvelope: List<Color>,
    val rimBorderColor: Color,
    val contentColor: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val onSecondary: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val error: Color,
    val onError: Color,
    val onPrimaryContainer: Color,
    val onSecondaryContainer: Color,
    val onTertiaryContainer: Color,
    val onErrorContainer: Color,
    val outline: Color = rimBorderColor,
    val outlineVariant: Color = rimBorderColor,
    val linkpointColors: LinkpointColors? = null,
)

/**
 * Calibrates the semantic foreground tokens on [linkpointColors] (`ok`, `warn`, `info`,
 * `mutedOnSurface`, and `mutedTabOnBackground`) against every stop in [compositeEnvelope] so
 * direct `LocalLinkpoint.current` consumers inside frosted hosts satisfy [minTextContrast].
 */
fun calibrateFrostedLinkpointColors(
    linkpointColors: LinkpointColors,
    compositeEnvelope: List<Color>,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): LinkpointColors {
    if (compositeEnvelope.isEmpty()) return linkpointColors
    val calibratedOk = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.ok,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedWarn = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.warn,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedInfo = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.info,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedMutedOnSurface = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.mutedOnSurface,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedMutedTabOnBackground = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.mutedTabOnBackground,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    return if (
        calibratedOk != linkpointColors.ok ||
        calibratedWarn != linkpointColors.warn ||
        calibratedInfo != linkpointColors.info ||
        calibratedMutedOnSurface != linkpointColors.mutedOnSurface ||
        calibratedMutedTabOnBackground != linkpointColors.mutedTabOnBackground
    ) {
        linkpointColors.copy(
            ok = calibratedOk,
            warn = calibratedWarn,
            info = calibratedInfo,
            mutedOnSurface = calibratedMutedOnSurface,
            mutedTabOnBackground = calibratedMutedTabOnBackground,
        )
    } else {
        linkpointColors
    }
}

/**
 * Pure, JVM-testable resolver for frosted [Modifier.themedSurfaceTreatment] containers.
 * Derives polarity from [resolvedContainer] via [ColorContrast.isLightSurface], applies palette
 * overlays before [ColorContrast.resolveLiquidGlassTint], and calibrates rim, primary content,
 * `onSurface`, `onSurfaceVariant`, `primary`, `secondary`, `tertiary`, `error`, their paired
 * `onPrimary`/`onSecondary`/`onTertiary`/`onError` tokens, role-matched `on*Container` tokens,
 * `outline`, `outlineVariant`, and optional [linkpointColors] against the full frosted composite
 * envelope.
 */
fun resolveFrostedSurfaceTreatment(
    resolvedContainer: Color,
    isLight: Boolean,
    colorScheme: ColorScheme,
    frostedRimBorderColor: Color = colorScheme.outlineVariant,
    rawContentColor: Color = colorScheme.onSurface,
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    alpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    refractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
    linkpointColors: LinkpointColors? = null,
    highContrast: Boolean = false,
): FrostedSurfaceTreatmentSpec {
    val effectiveTextContrast = maxOf(minTextContrast, ColorContrast.textFloor(highContrast))
    val effectiveChromeContrast = maxOf(minChromeContrast, ColorContrast.chromeFloor(highContrast))
    val opaqueContainer = resolvedContainer.copy(alpha = 1f)
    val isLightBackdrop = if (resolvedContainer == Color.Unspecified || resolvedContainer == Color.Transparent) {
        isLight
    } else {
        ColorContrast.isLightSurface(opaqueContainer)
    }
    val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLightBackdrop)
    val overlaidContainer = applyLiquidGlassOverlayTint(
        tint = opaqueContainer,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val calibratedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = overlaidContainer,
        alpha = alpha,
        highlight = highlight,
        isLight = isLightBackdrop,
        refractionStrength = refractionStrength,
        minTextContrast = effectiveTextContrast,
        accent = colorScheme.primary,
    )
    val envelope = listOf(opaqueContainer) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = calibratedTint,
        highlight = highlight,
        isLight = isLightBackdrop,
        refractionStrength = refractionStrength,
        accent = colorScheme.primary,
    )
    val calibratedPrimary = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = envelope,
        minRatio = effectiveTextContrast,
    )
    val calibratedSecondary = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.secondary,
        backgrounds = envelope,
        minRatio = effectiveTextContrast,
    )
    val calibratedTertiary = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.tertiary,
        backgrounds = envelope,
        minRatio = effectiveTextContrast,
    )
    val calibratedError = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.error,
        backgrounds = envelope,
        minRatio = effectiveTextContrast,
    )
    val calibratedOnPrimary = ColorContrast.bestOnColor(
        container = calibratedPrimary,
        preferred = colorScheme.onPrimary,
        alternate = if (ColorContrast.isLightSurface(calibratedPrimary)) ColorContrast.BLACK else ColorContrast.WHITE,
        minRatio = effectiveTextContrast,
    )
    val calibratedOnSecondary = ColorContrast.bestOnColor(
        container = calibratedSecondary,
        preferred = colorScheme.onSecondary,
        alternate = if (ColorContrast.isLightSurface(calibratedSecondary)) ColorContrast.BLACK else ColorContrast.WHITE,
        minRatio = effectiveTextContrast,
    )
    val calibratedOnTertiary = ColorContrast.bestOnColor(
        container = calibratedTertiary,
        preferred = colorScheme.onTertiary,
        alternate = if (ColorContrast.isLightSurface(calibratedTertiary)) ColorContrast.BLACK else ColorContrast.WHITE,
        minRatio = effectiveTextContrast,
    )
    val calibratedOnError = ColorContrast.bestOnColor(
        container = calibratedError,
        preferred = colorScheme.onError,
        alternate = if (ColorContrast.isLightSurface(calibratedError)) ColorContrast.BLACK else ColorContrast.WHITE,
        minRatio = effectiveTextContrast,
    )
    val isRealContainer = resolvedContainer != Color.Unspecified && resolvedContainer != Color.Transparent
    val calibratedOnPrimaryContainer = if (isRealContainer && opaqueContainer == colorScheme.primaryContainer.copy(alpha = 1f)) {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onPrimaryContainer,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        )
    } else {
        colorScheme.onPrimaryContainer
    }
    val calibratedOnSecondaryContainer = if (isRealContainer && opaqueContainer == colorScheme.secondaryContainer.copy(alpha = 1f)) {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSecondaryContainer,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        )
    } else {
        colorScheme.onSecondaryContainer
    }
    val calibratedOnTertiaryContainer = if (isRealContainer && opaqueContainer == colorScheme.tertiaryContainer.copy(alpha = 1f)) {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onTertiaryContainer,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        )
    } else {
        colorScheme.onTertiaryContainer
    }
    val calibratedOnErrorContainer = if (isRealContainer && opaqueContainer == colorScheme.errorContainer.copy(alpha = 1f)) {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onErrorContainer,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        )
    } else {
        colorScheme.onErrorContainer
    }
    return FrostedSurfaceTreatmentSpec(
        tint = calibratedTint,
        highlight = highlight,
        isLight = isLightBackdrop,
        compositeEnvelope = envelope,
        rimBorderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = frostedRimBorderColor,
            backgrounds = envelope,
            minRatio = effectiveChromeContrast,
        ),
        contentColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawContentColor,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        onSurface = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        onSurfaceVariant = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        primary = calibratedPrimary,
        onPrimary = calibratedOnPrimary,
        secondary = calibratedSecondary,
        onSecondary = calibratedOnSecondary,
        tertiary = calibratedTertiary,
        onTertiary = calibratedOnTertiary,
        error = calibratedError,
        onError = calibratedOnError,
        onPrimaryContainer = calibratedOnPrimaryContainer,
        onSecondaryContainer = calibratedOnSecondaryContainer,
        onTertiaryContainer = calibratedOnTertiaryContainer,
        onErrorContainer = calibratedOnErrorContainer,
        outline = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.outline,
            backgrounds = envelope,
            minRatio = effectiveChromeContrast,
        ),
        outlineVariant = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.outlineVariant,
            backgrounds = envelope,
            minRatio = effectiveChromeContrast,
        ),
        linkpointColors = linkpointColors?.let { lp ->
            calibrateFrostedLinkpointColors(
                linkpointColors = lp,
                compositeEnvelope = envelope,
                minTextContrast = effectiveTextContrast,
            )
        },
    )
}

@Immutable
data class GlossedSurfaceTreatmentSpec(
    val highlight: Color,
    val compositeEnvelope: List<Color>,
    val contentColor: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val error: Color,
    val linkpointColors: LinkpointColors? = null,
)

/**
 * Calibrates the semantic foreground tokens on [linkpointColors] (`ok`, `warn`, `info`,
 * `mutedOnSurface`, and `mutedTabOnBackground`) against every stop in [compositeEnvelope] so
 * direct `LocalLinkpoint.current` consumers inside glossed hosts satisfy [minTextContrast].
 * Keeps `warn` distinct from `ok` via [ColorContrast.ensureStatusDistinctFromAnchor] with
 * [ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG], and updates `onOk`, `onWarn`, and `onInfo`
 * via [ColorContrast.bestOnColor] when their corresponding status fill changes.
 */
fun calibrateGlossedLinkpointColors(
    linkpointColors: LinkpointColors,
    compositeEnvelope: List<Color>,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): LinkpointColors {
    if (compositeEnvelope.isEmpty()) return linkpointColors
    val calibratedOk = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.ok,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedWarnRaw = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.warn,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedWarn = ColorContrast.ensureStatusDistinctFromAnchor(
        status = calibratedWarnRaw,
        anchor = calibratedOk,
        backgrounds = compositeEnvelope,
        minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
        minRatio = minTextContrast,
    )
    val calibratedInfo = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.info,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedMutedOnSurface = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.mutedOnSurface,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedMutedTabOnBackground = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.mutedTabOnBackground,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedOnOk = if (calibratedOk != linkpointColors.ok) {
        ColorContrast.bestOnColor(
            container = calibratedOk,
            preferred = linkpointColors.onOk,
            alternate = if (ColorContrast.isLightSurface(calibratedOk)) ColorContrast.BLACK else ColorContrast.WHITE,
            minRatio = minTextContrast,
        )
    } else {
        linkpointColors.onOk
    }
    val calibratedOnWarn = if (calibratedWarn != linkpointColors.warn) {
        ColorContrast.bestOnColor(
            container = calibratedWarn,
            preferred = linkpointColors.onWarn,
            alternate = if (ColorContrast.isLightSurface(calibratedWarn)) ColorContrast.BLACK else ColorContrast.WHITE,
            minRatio = minTextContrast,
        )
    } else {
        linkpointColors.onWarn
    }
    val calibratedOnInfo = if (calibratedInfo != linkpointColors.info) {
        ColorContrast.bestOnColor(
            container = calibratedInfo,
            preferred = linkpointColors.onInfo,
            alternate = if (ColorContrast.isLightSurface(calibratedInfo)) ColorContrast.BLACK else ColorContrast.WHITE,
            minRatio = minTextContrast,
        )
    } else {
        linkpointColors.onInfo
    }
    return if (
        calibratedOk != linkpointColors.ok ||
        calibratedWarn != linkpointColors.warn ||
        calibratedInfo != linkpointColors.info ||
        calibratedMutedOnSurface != linkpointColors.mutedOnSurface ||
        calibratedMutedTabOnBackground != linkpointColors.mutedTabOnBackground ||
        calibratedOnOk != linkpointColors.onOk ||
        calibratedOnWarn != linkpointColors.onWarn ||
        calibratedOnInfo != linkpointColors.onInfo
    ) {
        linkpointColors.copy(
            ok = calibratedOk,
            warn = calibratedWarn,
            info = calibratedInfo,
            onOk = calibratedOnOk,
            onWarn = calibratedOnWarn,
            onInfo = calibratedOnInfo,
            mutedOnSurface = calibratedMutedOnSurface,
            mutedTabOnBackground = calibratedMutedTabOnBackground,
        )
    } else {
        linkpointColors
    }
}

/**
 * Pure, JVM-testable resolver for Frutiger Aero glossed ([SurfaceTreatment.GLOSS]) containers.
 * Builds the full specular gloss composite envelope via [ColorContrast.aeroGlossCompositeEnvelope]
 * (covering both AGSL sRGB `mix()` and Compose Oklab compositing, plus `#000000`/`#FFFFFF`
 * backdrop compositing when [containerAlpha] is below `1f`) and calibrates primary content,
 * `onSurface`, `onSurfaceVariant`, `primary`, `secondary`, `tertiary`, `error`, and optional
 * [linkpointColors] (`ok`, `warn`, `info`, `mutedOnSurface`, `mutedTabOnBackground`, plus
 * `onOk`/`onWarn`/`onInfo`) to at least [minTextContrast], keeping `error` distinct from `primary`
 * and `warn` distinct from `ok` via [ColorContrast.ensureStatusDistinctFromAnchor].
 */
fun resolveGlossedSurfaceTreatment(
    resolvedContainer: Color,
    colorScheme: ColorScheme,
    specularHighlight: Color = ColorContrast.specularHighlightFor(colorScheme),
    rawContentColor: Color = colorScheme.onSurface,
    containerAlpha: Float = resolvedContainer.alpha,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    linkpointColors: LinkpointColors? = null,
): GlossedSurfaceTreatmentSpec {
    val isFallbackContainer = resolvedContainer == Color.Unspecified || resolvedContainer == Color.Transparent
    val effectiveContainer = if (isFallbackContainer) {
        colorScheme.surfaceContainerHigh
    } else {
        resolvedContainer
    }
    val effectiveAlpha = if (isFallbackContainer) {
        containerAlpha.takeIf { it > 0f } ?: 1f
    } else {
        containerAlpha
    }
    val envelope = ColorContrast.aeroGlossCompositeEnvelope(
        base = effectiveContainer,
        highlight = specularHighlight,
        alpha = effectiveAlpha,
    )
    val calibratedPrimary = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = envelope,
        minRatio = minTextContrast,
    )
    val calibratedErrorRaw = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.error,
        backgrounds = envelope,
        minRatio = minTextContrast,
    )
    val calibratedError = ColorContrast.ensureStatusDistinctFromAnchor(
        status = calibratedErrorRaw,
        anchor = calibratedPrimary,
        backgrounds = envelope,
        minRatio = minTextContrast,
    )
    return GlossedSurfaceTreatmentSpec(
        highlight = specularHighlight,
        compositeEnvelope = envelope,
        contentColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawContentColor,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        onSurface = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        onSurfaceVariant = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        primary = calibratedPrimary,
        secondary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        tertiary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.tertiary,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        error = calibratedError,
        linkpointColors = linkpointColors?.let { lp ->
            calibrateGlossedLinkpointColors(
                linkpointColors = lp,
                compositeEnvelope = envelope,
                minTextContrast = minTextContrast,
            )
        },
    )
}

fun Modifier.themedSurfaceTreatment(
    surfaceTreatment: SurfaceTreatment,
    resolvedContainer: Color,
    isLight: Boolean,
    colorScheme: ColorScheme,
    cornerRadius: Dp,
    bevelThickness: Dp,
    glassEnabled: Boolean,
    useShaderBackdrop: Boolean,
    frostedRimBorderColor: Color = colorScheme.outlineVariant,
    frostedRimBorderWidth: Dp = 1.dp,
    glossRimBorderColor: Color? = null,
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    isSharpBevel: Boolean = false,
    bottomCornerRadius: Dp = cornerRadius,
    drawRim: Boolean = false,
    cornerRadii: SurfaceCornerRadii? = null,
    doubleBevel: Boolean = bevelThickness >= 2.dp,
    bevelRaised: Boolean = true,
    enabled: Boolean = true,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
    bevelInset: Dp = 0.dp,
): Modifier {
    val isLightBackdrop = if (resolvedContainer == Color.Unspecified || resolvedContainer == Color.Transparent) {
        isLight
    } else {
        ColorContrast.isLightSurface(resolvedContainer)
    }
    val highlightColor = if (isLightBackdrop) colorScheme.surfaceContainerLowest else colorScheme.onSurface
    return when {
        resolvedContainer == Color.Transparent -> this

        surfaceTreatment == SurfaceTreatment.BEVEL && isSharpBevel ->
            bevel3DFrame(
                raised = bevelRaised,
                thickness = bevelThickness,
                doubleBevel = doubleBevel,
                isLightSurface = isLightBackdrop,
                outerInset = bevelInset,
            )

        surfaceTreatment == SurfaceTreatment.BEVEL ->
            roundedTactileBevel(
                cornerRadius = cornerRadius,
                bottomCornerRadius = bottomCornerRadius,
                raised = bevelRaised,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
                enabled = enabled,
            )

        surfaceTreatment == SurfaceTreatment.GLOSS && useShaderBackdrop && glassEnabled -> {
            val glossColors = resolveFrutigerAeroGlossColors(colorScheme)
            frutigerAeroGloss(
                base = resolvedContainer,
                accent = glossColors.accent,
                highlight = glossColors.highlight,
                cornerRadius = cornerRadius,
                glassEnabled = true,
                bottomCornerRadius = bottomCornerRadius,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
                minRimRatio = minChromeContrast,
                rimColorOverride = glossRimBorderColor,
            )
        }

        surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val glossHighlight = resolveFrutigerAeroGlossColors(colorScheme).highlight
            val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(resolvedContainer))
            val upperFloor = upperPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO
            val edgeAlpha = (upperPeak * 1.8f).coerceAtMost(0.42f)
            drawWithCache {
                val sheenHeight = size.height * 0.48f
                val sheenBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to glossHighlight.copy(alpha = upperPeak),
                        0.85f to glossHighlight.copy(alpha = upperFloor),
                        1.0f to Color.Transparent,
                    ),
                    startY = 0f,
                    endY = sheenHeight,
                )
                val edgePx = 1.dp.toPx()
                val edgeColor = glossHighlight.copy(alpha = edgeAlpha)
                onDrawBehind {
                    drawRect(
                        brush = sheenBrush,
                        topLeft = Offset.Zero,
                        size = Size(size.width, sheenHeight),
                    )
                    drawRect(
                        color = edgeColor,
                        topLeft = Offset.Zero,
                        size = Size(size.width, edgePx),
                    )
                }
            }
        }

        surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> macAquaPorcelainSurface(
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
            cornerRadii = cornerRadii,
            containerColor = resolvedContainer,
        )

        surfaceTreatment == SurfaceTreatment.FROSTED && useShaderBackdrop && glassEnabled -> {
            val frostedSpec = resolveFrostedSurfaceTreatment(
                resolvedContainer = resolvedContainer,
                isLight = isLight,
                colorScheme = colorScheme,
                frostedRimBorderColor = frostedRimBorderColor,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
                minTextContrast = minTextContrast,
                minChromeContrast = minChromeContrast,
            )
            liquidGlassSurface(
                tint = frostedSpec.tint,
                accent = colorScheme.primary,
                highlight = frostedSpec.highlight,
                cornerRadius = cornerRadius,
                isLight = frostedSpec.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                glassEnabled = true,
                borderColor = frostedSpec.rimBorderColor,
                bottomCornerRadius = bottomCornerRadius,
                rimWidth = frostedRimBorderWidth,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled -> drawBehind {
            val edgePx = 1.dp.toPx()
            drawRect(
                color = highlightColor.copy(alpha = 0.16f),
                topLeft = Offset.Zero,
                size = Size(size.width, edgePx),
            )
        }

        else -> this
    }
}
