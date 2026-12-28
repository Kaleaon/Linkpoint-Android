package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

internal enum class FrostedControlSurfaceMode {
    NONE,
    STANDALONE_GLASS,
    NESTED_INSET,
    OPAQUE_FALLBACK,
}

/**
 * Resolves how a frosted-capable interactive control should render its surface based on the
 * active [SurfaceTreatment], [LocalGlassEffectsEnabled], and [LocalFrostedBackdropHost].
 */
internal fun resolveFrostedControlSurfaceMode(
    surfaceTreatment: SurfaceTreatment,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedControlSurfaceMode = when {
    surfaceTreatment != SurfaceTreatment.FROSTED -> FrostedControlSurfaceMode.NONE
    !glassEnabled -> FrostedControlSurfaceMode.OPAQUE_FALLBACK
    inFrostedHost -> FrostedControlSurfaceMode.NESTED_INSET
    else -> FrostedControlSurfaceMode.STANDALONE_GLASS
}

@Composable
internal fun rememberFrostedControlSurfaceMode(
    look: ResolvedLook = LocalLinkpointLook.current,
    glassEnabled: Boolean = LocalGlassEffectsEnabled.current,
    inFrostedHost: Boolean = LocalFrostedBackdropHost.current,
): FrostedControlSurfaceMode = resolveFrostedControlSurfaceMode(
    surfaceTreatment = look.surfaceTreatment,
    glassEnabled = glassEnabled,
    inFrostedHost = inFrostedHost,
)

internal data class FrostedControlSurfaceSpec(
    val tint: Color,
    val effectiveTint: Color,
    val compositeEnvelope: List<Color>,
    val rimBorderColor: Color,
    val isLight: Boolean,
) {
    /**
     * Calibrates [rawForeground] against the full frosted [compositeEnvelope] so text or icons
     * meet [minRatio] (defaulting to [ColorContrast.WCAG_AA_TEXT], 4.5:1) over worst-case
     * `#000000` and `#FFFFFF` backdrops in both fallback and AGSL modes.
     */
    fun calibrateForeground(
        rawForeground: Color,
        minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    ): Color = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawForeground,
        backgrounds = compositeEnvelope,
        minRatio = minRatio,
    )
}

/**
 * Pure, JVM-testable resolver for translucent frosted control tints, surface polarity, and
 * contrast-clamped rim borders. Derives polarity from [baseContainer] via
 * [ColorContrast.isLightSurface], applies any active palette overlay before
 * [ColorContrast.resolveLiquidGlassTint], and clamps [rawBorderColor] against the full
 * [ColorContrast.liquidGlassCompositeEnvelope].
 */
internal fun resolveFrostedControlSurface(
    baseContainer: Color,
    alpha: Float,
    refractionStrength: Float,
    rawBorderColor: Color,
    look: ResolvedLook,
    highlight: Color,
    isLight: Boolean,
): FrostedControlSurfaceSpec {
    val opaqueBase = baseContainer.copy(alpha = 1f)
    val resolvedIsLight = if (baseContainer == Color.Unspecified || baseContainer == Color.Transparent) {
        isLight
    } else {
        ColorContrast.isLightSurface(opaqueBase)
    }
    val overlaidBase = if (look.paletteOverlayEnabled) {
        applyLiquidGlassOverlayTint(
            tint = opaqueBase,
            overlayColor = look.paletteOverlayColor,
            overlayOpacity = look.paletteOverlayOpacity,
            overlayBlendMode = look.paletteOverlayBlendMode,
        )
    } else {
        opaqueBase
    }
    val calibratedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = overlaidBase,
        alpha = alpha,
        highlight = highlight,
        isLight = resolvedIsLight,
        refractionStrength = refractionStrength,
    )
    val envelope = listOf(opaqueBase) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = calibratedTint,
        highlight = highlight,
        isLight = resolvedIsLight,
        refractionStrength = refractionStrength,
    )
    val rimBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawBorderColor,
        backgrounds = envelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return FrostedControlSurfaceSpec(
        tint = calibratedTint,
        effectiveTint = calibratedTint,
        compositeEnvelope = envelope,
        rimBorderColor = rimBorderColor,
        isLight = resolvedIsLight,
    )
}

internal data class FrostedControlCornerSpec(
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
    val cornerRadii: SurfaceCornerRadii?,
)

/**
 * Resolves uniform, circular (`999.dp`), rectangular (`0.dp`), or asymmetric four-corner radii
 * for standalone frosted controls before invoking [Modifier.liquidGlassSurface].
 */
internal fun resolveFrostedControlCornerSpec(
    shape: Shape,
    defaultCornerRadius: Dp,
): FrostedControlCornerSpec {
    val cornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val cornerRadius = cornerRadii?.let { maxOf(it.topStart, it.topEnd) }
        ?: resolveThemedSurfaceUniformCornerRadius(shape)
        ?: defaultCornerRadius
    val bottomCornerRadius = cornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
        ?: cornerRadius
    return FrostedControlCornerSpec(
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        cornerRadii = cornerRadii,
    )
}

/**
 * Computes the worst-case composite background envelope for a nested tonal inset rendered over an
 * active frosted glass host container (`LocalFrostedBackdropHost == true`).
 */
internal fun resolveNestedFrostedInsetEnvelope(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean,
    insetColor: Color = resolveFrostedInsetContainerColor(colorScheme, isLight),
): List<Color> {
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = look.cardSurface.copy(alpha = 1f),
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = look.specularHighlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val surfaceHighEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = colorScheme.surfaceContainerHigh.copy(alpha = 1f),
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = look.specularHighlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    return (hostEnvelope + surfaceHighEnvelope).map { bg ->
        ColorContrast.compositeOver(insetColor, bg)
    }
}

/**
 * Ensures [rawForeground] meets [minRatio] (defaulting to [ResolvedLook.textFloor], >= 4.5:1)
 * over the composite [insetColor] rendered inside a frosted glass host.
 */
internal fun calibrateNestedFrostedForeground(
    rawForeground: Color,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean,
    insetColor: Color = resolveFrostedInsetContainerColor(colorScheme, isLight),
    minRatio: Double = look.textFloor,
): Color = ColorContrast.ensureMinContrastAgainstAll(
    fg = rawForeground,
    backgrounds = resolveNestedFrostedInsetEnvelope(
        look = look,
        colorScheme = colorScheme,
        isLight = isLight,
        insetColor = insetColor,
    ),
    minRatio = minRatio,
)

/**
 * Resolves the raw rim border color for a standalone frosted icon button, using
 * [frostedBorderColor] when explicitly specified and falling back to [ColorScheme.outlineVariant].
 */
internal fun resolveFrostedIconButtonBorderColor(
    frostedBorderColor: Color,
    colorScheme: ColorScheme,
): Color = if (frostedBorderColor != Color.Unspecified) {
    frostedBorderColor
} else {
    colorScheme.outlineVariant
}

/**
 * Resolves the border stroke for a nested frosted icon button inside an active frosted glass host.
 *
 * When [frostedBorderColor] is specified, calibrates it against the nested frosted inset composite
 * envelope to at least [ResolvedLook.chromeFloor] (>= 3.0:1 standard, >= 4.5:1 high contrast)
 * instead of falling back to [resolveFrostedInsetBorder].
 */
internal fun resolveNestedFrostedIconButtonBorder(
    frostedBorderColor: Color,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean,
    insetColor: Color = resolveFrostedInsetContainerColor(colorScheme, isLight),
): BorderStroke {
    if (frostedBorderColor == Color.Unspecified) {
        return resolveFrostedInsetBorder(look = look, colorScheme = colorScheme)
    }
    val calibratedBorder = calibrateNestedFrostedForeground(
        rawForeground = frostedBorderColor,
        look = look,
        colorScheme = colorScheme,
        isLight = isLight,
        insetColor = insetColor,
        minRatio = look.chromeFloor,
    )
    return look.borderStroke(
        color = calibratedBorder,
        width = 1.dp,
        enforceContrast = false,
    )
}

internal const val FROSTED_DISABLED_BORDER_MIN_CONTRAST: Double = 2.0
internal const val FROSTED_HIGH_CONTRAST_TEXT_FLOOR: Double = 7.0
internal const val FROSTED_HIGH_CONTRAST_CHROME_FLOOR: Double = 4.5

internal data class FrostedTextFieldCornerSpec(
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
    val cornerRadii: SurfaceCornerRadii?,
)

internal fun resolveFrostedTextFieldCornerSpec(
    shape: Shape,
    defaultCornerRadius: Dp,
): FrostedTextFieldCornerSpec {
    val cornerSpec = resolveFrostedControlCornerSpec(
        shape = shape,
        defaultCornerRadius = defaultCornerRadius,
    )
    return FrostedTextFieldCornerSpec(
        cornerRadius = cornerSpec.cornerRadius,
        bottomCornerRadius = cornerSpec.bottomCornerRadius,
        cornerRadii = cornerSpec.cornerRadii,
    )
}

internal fun resolveFrostedTextFieldBaseContainer(
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    enabled: Boolean,
    isError: Boolean,
): Color = when {
    !enabled -> stateTokens.disabledContainerColor
    isError -> stateTokens.errorContainerColor
    else -> look.inputContainer
}

internal fun resolveFrostedTextFieldCompositeEnvelope(
    baseSurface: Color,
    look: ResolvedLook,
    includeHostCardEnvelope: Boolean = true,
): List<Color> {
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val wellEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = baseSurface,
        alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
        highlight = look.specularHighlight,
        isLight = look.isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    if (!includeHostCardEnvelope) return wellEnvelope
    val cardEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = look.cardSurface,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = look.specularHighlight,
        isLight = look.isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    return wellEnvelope + cardEnvelope
}

internal data class FrostedTextFieldStateColors(
    val errorLabelColor: Color,
    val errorTextColor: Color,
    val errorPlaceholderColor: Color,
    val errorLeadingIconColor: Color,
    val errorTrailingIconColor: Color,
    val errorSupportingTextColor: Color,
    val disabledTextColor: Color,
    val disabledPlaceholderColor: Color,
    val disabledLabelColor: Color,
    val disabledLeadingIconColor: Color,
    val disabledTrailingIconColor: Color,
    val disabledSupportingTextColor: Color,
)

internal fun resolveFrostedTextFieldStateColors(
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    highContrast: Boolean = stateTokens.highContrast,
): FrostedTextFieldStateColors {
    val errorFloor = if (highContrast) FROSTED_HIGH_CONTRAST_TEXT_FLOOR else ColorContrast.WCAG_AA_TEXT
    val disabledContentFloor = if (highContrast) FROSTED_HIGH_CONTRAST_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
    val errorEnvelope = resolveFrostedTextFieldCompositeEnvelope(
        baseSurface = stateTokens.errorContainerColor,
        look = look,
        includeHostCardEnvelope = true,
    )
    val disabledEnvelope = resolveFrostedTextFieldCompositeEnvelope(
        baseSurface = stateTokens.disabledContainerColor,
        look = look,
        includeHostCardEnvelope = true,
    )
    return FrostedTextFieldStateColors(
        errorLabelColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorLabelColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorTextColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorPlaceholderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorPlaceholderColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorLeadingIconColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorLeadingIconColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorTrailingIconColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorTrailingIconColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorSupportingTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorSupportingTextColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        disabledTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledTextColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledPlaceholderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledPlaceholderColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledLabelColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledLabelColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledLeadingIconColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledLeadingIconColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledTrailingIconColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledTrailingIconColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledSupportingTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledSupportingTextColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
    )
}

internal fun resolveFrostedTextFieldRimColor(
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    enabled: Boolean,
    isError: Boolean,
    isFocused: Boolean,
    highContrast: Boolean = stateTokens.highContrast,
): Color {
    val baseContainer = resolveFrostedTextFieldBaseContainer(
        look = look,
        stateTokens = stateTokens,
        enabled = enabled,
        isError = isError,
    )
    val inputEnvelope = resolveFrostedTextFieldCompositeEnvelope(
        baseSurface = baseContainer,
        look = look,
        includeHostCardEnvelope = true,
    )
    val chromeFloor = if (highContrast) FROSTED_HIGH_CONTRAST_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
    val disabledBorderFloor = if (highContrast) {
        FROSTED_HIGH_CONTRAST_CHROME_FLOOR
    } else {
        FROSTED_DISABLED_BORDER_MIN_CONTRAST
    }
    return when {
        isError -> ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorBorderColor,
            backgrounds = inputEnvelope,
            minRatio = chromeFloor,
        )

        isFocused -> ColorContrast.ensureMinContrastAgainstAll(
            fg = look.inputFocusedBorder,
            backgrounds = inputEnvelope,
            minRatio = chromeFloor,
        )

        !enabled -> ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledBorderColor,
            backgrounds = inputEnvelope,
            minRatio = disabledBorderFloor,
        )

        else -> ColorContrast.ensureMinContrastAgainstAll(
            fg = look.inputUnfocusedBorder,
            backgrounds = inputEnvelope,
            minRatio = chromeFloor,
        )
    }
}
