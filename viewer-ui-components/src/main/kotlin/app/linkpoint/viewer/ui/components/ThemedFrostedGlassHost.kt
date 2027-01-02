package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalFrostedCompositeEnvelope
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

fun calibrateFrostedControlLook(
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
    val calibratedControlBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.outline,
        backgrounds = frostedSpec.compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    return if (
        calibratedControlTrackOn != look.controlTrackOn ||
        calibratedControlThumbOn != look.controlThumbOn ||
        calibratedControlBorder != look.controlBorder ||
        frostedSpec.compositeEnvelope != look.frostedCardEnvelope
    ) {
        look.copy(
            controlTrackOn = calibratedControlTrackOn,
            controlThumbOn = calibratedControlThumbOn,
            controlBorder = calibratedControlBorder,
            frostedCardEnvelope = frostedSpec.compositeEnvelope,
        )
    } else {
        look
    }
}

@Composable
fun FrostedSurfaceContentTheme(
    frostedSpec: FrostedSurfaceTreatmentSpec?,
    colorScheme: ColorScheme,
    content: @Composable () -> Unit,
) {
    if (frostedSpec == null) {
        content()
        return
    }
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val calibratedLook = calibrateFrostedControlLook(
        look = look,
        frostedSpec = frostedSpec,
        colorScheme = colorScheme,
    )
    val calibratedLp = frostedSpec.linkpointColors ?: calibrateFrostedLinkpointColors(
        linkpointColors = lp,
        compositeEnvelope = frostedSpec.compositeEnvelope,
        minTextContrast = look.textFloor,
    )
    val needsColorSchemeOverride =
        frostedSpec.onSurface != colorScheme.onSurface ||
            frostedSpec.onSurfaceVariant != colorScheme.onSurfaceVariant ||
            frostedSpec.primary != colorScheme.primary ||
            frostedSpec.onPrimary != colorScheme.onPrimary ||
            frostedSpec.secondary != colorScheme.secondary ||
            frostedSpec.onSecondary != colorScheme.onSecondary ||
            frostedSpec.tertiary != colorScheme.tertiary ||
            frostedSpec.onTertiary != colorScheme.onTertiary ||
            frostedSpec.error != colorScheme.error ||
            frostedSpec.onError != colorScheme.onError ||
            frostedSpec.onPrimaryContainer != colorScheme.onPrimaryContainer ||
            frostedSpec.onSecondaryContainer != colorScheme.onSecondaryContainer ||
            frostedSpec.onTertiaryContainer != colorScheme.onTertiaryContainer ||
            frostedSpec.onErrorContainer != colorScheme.onErrorContainer ||
            frostedSpec.outline != colorScheme.outline ||
            frostedSpec.outlineVariant != colorScheme.outlineVariant

    if (needsColorSchemeOverride) {
        val calibratedColorScheme = colorScheme.copy(
            primary = frostedSpec.primary,
            onPrimary = frostedSpec.onPrimary,
            secondary = frostedSpec.secondary,
            onSecondary = frostedSpec.onSecondary,
            tertiary = frostedSpec.tertiary,
            onTertiary = frostedSpec.onTertiary,
            error = frostedSpec.error,
            onError = frostedSpec.onError,
            onPrimaryContainer = frostedSpec.onPrimaryContainer,
            onSecondaryContainer = frostedSpec.onSecondaryContainer,
            onTertiaryContainer = frostedSpec.onTertiaryContainer,
            onErrorContainer = frostedSpec.onErrorContainer,
            onSurface = frostedSpec.onSurface,
            onSurfaceVariant = frostedSpec.onSurfaceVariant,
            outline = frostedSpec.outline,
            outlineVariant = frostedSpec.outlineVariant,
        )
        MaterialTheme(colorScheme = calibratedColorScheme) {
            CompositionLocalProvider(
                LocalLinkpointColorScheme provides calibratedColorScheme,
                LocalLinkpointLook provides calibratedLook,
                LocalLinkpoint provides calibratedLp,
                LocalFrostedCompositeEnvelope provides frostedSpec.compositeEnvelope,
            ) {
                content()
            }
        }
    } else {
        CompositionLocalProvider(
            LocalLinkpointLook provides calibratedLook,
            LocalLinkpoint provides calibratedLp,
            LocalFrostedCompositeEnvelope provides frostedSpec.compositeEnvelope,
        ) {
            content()
        }
    }
}

/**
 * Shared frosted backdrop host scope for chrome containers (navigation bars, dialogs, HUD
 * overlays, standalone tool panels, dropdown menus, and login cards) that paint a frosted glass
 * shader outside [ThemedSurface]/[ThemedCard].
 *
 * When [active] is `true`, [LocalGlassEffectsEnabled] is enabled, and the active look uses
 * [SurfaceTreatment.FROSTED], resolves a [FrostedSurfaceTreatmentSpec] via
 * [resolveFrostedSurfaceTreatment] and provides [LocalFrostedBackdropHost], calibrated
 * [LocalContentColor], and calibrated [MaterialTheme.colorScheme] / [LocalLinkpointColorScheme]
 * tokens so nested cards render inset containers instead of double-stacking frosted glass and all
 * 64 canonical palettes satisfy WCAG 2.2 AA (>= 4.5:1) foreground contrast.
 *
 * Acts as a pure pass-through when [active] is `false`, glass effects are disabled, or the active
 * layout pack does not use frosted backdrops.
 */
@Composable
fun FrostedBackdropScope(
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
        minTextContrast = look.textFloor,
        minChromeContrast = look.chromeFloor,
        linkpointColors = lp,
        highContrast = look.highContrast,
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

/**
 * Unified frosted Liquid Glass host container that pairs [Modifier.themedLiquidGlass] with
 * [FrostedBackdropScope] using matching container tint, glass alpha, and refraction parameters.
 *
 * When [active] is `true`, [LocalFrostedBackdropHost] is `false`, [LocalGlassEffectsEnabled] is
 * enabled, and the active look uses [SurfaceTreatment.FROSTED], paints the frosted glass backdrop
 * and provides calibrated [MaterialTheme.colorScheme], [LocalLinkpointColorScheme],
 * [LocalContentColor], and [LocalFrostedBackdropHost] to all descendants. Acts as a transparent
 * pass-through [Box] when inactive, when already nested inside an active frosted backdrop host
 * (preserving the outer host's calibrated tokens without stacking a second shader pass), or when
 * non-frosted layout packs are active.
 */
@Composable
fun ThemedFrostedGlassHost(
    active: Boolean,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    bottomCornerRadius: Dp = cornerRadius,
    glassAlpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    refractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    containerTint: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    tintOverride: Color? = null,
    rawContentColor: Color = LocalContentColor.current,
    borderColor: Color? = null,
    rimWidth: Dp = 1.dp,
    drawRim: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    isLightOverride: Boolean? = null,
    propagateMinConstraints: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val glassEnabled = LocalGlassEffectsEnabled.current
    val look = LocalLinkpointLook.current
    val inFrostedBackdropHost = LocalFrostedBackdropHost.current
    val frostedActive = active &&
        !inFrostedBackdropHost &&
        glassEnabled &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED
    val resolvedTint = tintOverride ?: containerTint
    val effectiveGlassTint = resolvedTint.takeUnless {
        it == Color.Unspecified || it == Color.Transparent
    }
    val hostModifier = if (frostedActive) {
        modifier.themedLiquidGlass(
            cornerRadius = cornerRadius,
            alpha = glassAlpha,
            refractionStrength = refractionStrength,
            bottomCornerRadius = bottomCornerRadius,
            borderColor = borderColor,
            tintOverride = effectiveGlassTint,
            rimWidth = rimWidth,
            drawRim = drawRim,
            cornerRadii = cornerRadii,
            isLightOverride = isLightOverride,
        )
    } else {
        modifier
    }
    Box(
        modifier = hostModifier,
        propagateMinConstraints = propagateMinConstraints,
    ) {
        FrostedBackdropScope(
            active = frostedActive,
            containerTint = resolvedTint,
            rawContentColor = rawContentColor,
            glassAlpha = glassAlpha,
            refractionStrength = refractionStrength,
        ) {
            content()
        }
    }
}

/**
 * Resets inherited frosted and Aero gloss backdrop host locals at standalone window or preview
 * boundaries (modals, dialogs, sheets, popups, and live theme previews) so nested
 * [ThemedFrostedGlassHost] and [ThemedSurface] containers can activate their own standalone
 * surface treatments instead of inheriting an outer panel's backdrop state.
 *
 * Intentionally leaves [LocalGlassEffectsEnabled], [LocalLinkpointLook], and
 * [LocalLinkpointLayout] unchanged.
 */
@Composable
fun ProvideStandaloneModalSurfaceScope(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalFrostedBackdropHost provides false,
        LocalAeroGlossHost provides false,
        LocalFrostedCompositeEnvelope provides emptyList(),
    ) {
        content()
    }
}
