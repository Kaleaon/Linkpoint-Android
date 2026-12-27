package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalFrostedCompositeEnvelope
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import kotlin.math.max

internal data class FrostedSurfaceTreatmentSpec(
    val tint: Color,
    val highlight: Color,
    val isLight: Boolean,
    val compositeEnvelope: List<Color>,
    val rimBorderColor: Color,
    val contentColor: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val error: Color,
    val outline: Color = rimBorderColor,
    val outlineVariant: Color = rimBorderColor,
    val linkpointColors: LinkpointColors? = null,
)

internal fun calibrateFrostedLinkpointColors(
    linkpointColors: LinkpointColors,
    compositeEnvelope: List<Color>,
    minTextContrast: Double,
): LinkpointColors {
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
 * `onSurface`, `onSurfaceVariant`, `primary`, `secondary`, `tertiary`, `error`, `outline`,
 * `outlineVariant`, and optional [LinkpointColors] tokens against the full frosted composite
 * envelope.
 */
internal fun resolveFrostedSurfaceTreatment(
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
    highContrast: Boolean = false,
    minTextContrast: Double = ColorContrast.textFloor(highContrast),
    minChromeContrast: Double = ColorContrast.chromeFloor(highContrast),
    linkpointColors: LinkpointColors? = null,
): FrostedSurfaceTreatmentSpec {
    val effectiveTextContrast = max(minTextContrast, ColorContrast.textFloor(highContrast))
    val effectiveChromeContrast = max(minChromeContrast, ColorContrast.chromeFloor(highContrast))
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
    )
    val opaqueEnvelopeStop = if (
        ColorContrast.contrastRatio(ColorContrast.anchorInk(isLightBackdrop), opaqueContainer) >= effectiveTextContrast
    ) {
        opaqueContainer
    } else {
        calibratedTint.copy(alpha = 1f)
    }
    val envelope = listOf(opaqueEnvelopeStop) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = calibratedTint,
        highlight = highlight,
        isLight = isLightBackdrop,
        refractionStrength = refractionStrength,
    )
    val calibratedOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.outline,
        backgrounds = envelope,
        minRatio = effectiveChromeContrast,
    )
    val calibratedOutlineVariant = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.outlineVariant,
        backgrounds = envelope,
        minRatio = effectiveChromeContrast,
    )
    val calibratedLinkpointColors = linkpointColors?.let { lp ->
        calibrateFrostedLinkpointColors(
            linkpointColors = lp,
            compositeEnvelope = envelope,
            minTextContrast = effectiveTextContrast,
        )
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
        primary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        secondary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        tertiary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.tertiary,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        error = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.error,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        outline = calibratedOutline,
        outlineVariant = calibratedOutlineVariant,
        linkpointColors = calibratedLinkpointColors,
    )
}

internal fun calibrateFrostedControlLook(
    look: ResolvedLook,
    frostedSpec: FrostedSurfaceTreatmentSpec,
    colorScheme: ColorScheme,
): ResolvedLook {
    val calibratedControlTrackOn = frostedSpec.primary
    val calibratedControlThumbOn = ColorContrast.bestOnColor(
        container = calibratedControlTrackOn,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.background,
        minRatio = look.textFloor,
    )
    val calibratedControlBorder = frostedSpec.outline
    return if (
        calibratedControlTrackOn != look.controlTrackOn ||
        calibratedControlThumbOn != look.controlThumbOn ||
        calibratedControlBorder != look.controlBorder
    ) {
        look.copy(
            controlTrackOn = calibratedControlTrackOn,
            controlThumbOn = calibratedControlThumbOn,
            controlBorder = calibratedControlBorder,
        )
    } else {
        look
    }
}

@Composable
internal fun FrostedSurfaceContentTheme(
    frostedSpec: FrostedSurfaceTreatmentSpec?,
    colorScheme: ColorScheme,
    content: @Composable () -> Unit,
) {
    if (frostedSpec == null) {
        content()
        return
    }
    val look = LocalLinkpointLook.current
    val currentLp = LocalLinkpoint.current
    val calibratedLook = calibrateFrostedControlLook(
        look = look,
        frostedSpec = frostedSpec,
        colorScheme = colorScheme,
    )
    val calibratedLp = frostedSpec.linkpointColors ?: calibrateFrostedLinkpointColors(
        linkpointColors = currentLp,
        compositeEnvelope = frostedSpec.compositeEnvelope,
        minTextContrast = look.textFloor,
    )
    val needsColorSchemeOverride =
        frostedSpec.onSurface != colorScheme.onSurface ||
            frostedSpec.onSurfaceVariant != colorScheme.onSurfaceVariant ||
            frostedSpec.primary != colorScheme.primary ||
            frostedSpec.secondary != colorScheme.secondary ||
            frostedSpec.tertiary != colorScheme.tertiary ||
            frostedSpec.error != colorScheme.error ||
            frostedSpec.outline != colorScheme.outline ||
            frostedSpec.outlineVariant != colorScheme.outlineVariant

    val provideFrostedLocals: @Composable () -> Unit = {
        val providers = buildList {
            add(LocalFrostedCompositeEnvelope provides frostedSpec.compositeEnvelope)
            if (calibratedLook != look) {
                add(LocalLinkpointLook provides calibratedLook)
            }
            if (calibratedLp !== currentLp) {
                add(LocalLinkpoint provides calibratedLp)
            }
        }
        CompositionLocalProvider(*providers.toTypedArray()) {
            content()
        }
    }

    if (needsColorSchemeOverride) {
        val calibratedColorScheme = colorScheme.copy(
            primary = frostedSpec.primary,
            secondary = frostedSpec.secondary,
            tertiary = frostedSpec.tertiary,
            error = frostedSpec.error,
            onSurface = frostedSpec.onSurface,
            onSurfaceVariant = frostedSpec.onSurfaceVariant,
            outline = frostedSpec.outline,
            outlineVariant = frostedSpec.outlineVariant,
        )
        MaterialTheme(colorScheme = calibratedColorScheme) {
            CompositionLocalProvider(LocalLinkpointColorScheme provides calibratedColorScheme) {
                provideFrostedLocals()
            }
        }
    } else {
        provideFrostedLocals()
    }
}

/**
 * Shared frosted backdrop host scope for chrome containers (navigation bars, dialogs, HUD
 * overlays, standalone tool panels, dropdown menus, and login cards) that paint a frosted glass
 * shader outside [ThemedSurface]/[ThemedCard].
 *
 * When [active] is `true`, [LocalGlassEffectsEnabled] is enabled, and the active look uses
 * [SurfaceTreatment.FROSTED], resolves a [FrostedSurfaceTreatmentSpec] via
 * [resolveFrostedSurfaceTreatment] and provides [LocalFrostedBackdropHost],
 * [LocalFrostedCompositeEnvelope], calibrated [LocalContentColor], calibrated [LocalLinkpoint],
 * and calibrated [MaterialTheme.colorScheme] / [LocalLinkpointColorScheme] tokens so nested cards
 * render inset containers instead of double-stacking frosted glass and all 64 canonical palettes
 * satisfy WCAG 2.2 AA (>= 4.5:1) and High-Contrast (>= 7.0:1) foreground contrast.
 *
 * Acts as a pure pass-through when [active] is `false`, glass effects are disabled, or the active
 * layout pack does not use frosted backdrops.
 */
@Composable
internal fun FrostedBackdropScope(
    active: Boolean,
    containerTint: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    rawContentColor: Color = LocalContentColor.current,
    glassAlpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    refractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    content: @Composable () -> Unit,
) {
    val glassEnabled = LocalGlassEffectsEnabled.current
    val look = LocalLinkpointLook.current
    if (!active || !glassEnabled || look.surfaceTreatment != SurfaceTreatment.FROSTED) {
        content()
        return
    }
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current
    val resolvedTint = if (containerTint == Color.Unspecified || containerTint == Color.Transparent) {
        cs.surfaceContainerHigh
    } else {
        containerTint
    }
    val frostedSpec = resolveFrostedSurfaceTreatment(
        resolvedContainer = resolvedTint,
        isLight = lp.isLight,
        colorScheme = cs,
        rawContentColor = rawContentColor,
        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
        overlayBlendMode = look.paletteOverlayBlendMode,
        alpha = glassAlpha,
        refractionStrength = refractionStrength,
        highContrast = highContrast,
        minTextContrast = look.textFloor,
        minChromeContrast = look.chromeFloor,
        linkpointColors = lp,
    )
    FrostedSurfaceContentTheme(frostedSpec = frostedSpec, colorScheme = cs) {
        CompositionLocalProvider(
            LocalFrostedBackdropHost provides true,
            LocalContentColor provides frostedSpec.contentColor,
        ) {
            content()
        }
    }
}
