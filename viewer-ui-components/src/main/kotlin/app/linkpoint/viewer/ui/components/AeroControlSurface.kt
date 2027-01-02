package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

enum class AeroControlSurfaceMode {
    NONE,
    STANDALONE_GLOSS,
    NESTED_INSET,
}

/**
 * Resolves how a Frutiger Aero-capable interactive control should render its surface based on the
 * active [SurfaceTreatment], [LocalGlassEffectsEnabled], retro bevel state, and
 * [LocalAeroGlossHost].
 */
fun resolveAeroControlSurfaceMode(
    surfaceTreatment: SurfaceTreatment,
    glassEnabled: Boolean,
    inAeroGlossHost: Boolean,
    isRetroBevel: Boolean = false,
): AeroControlSurfaceMode = when {
    surfaceTreatment != SurfaceTreatment.GLOSS || !glassEnabled || isRetroBevel -> AeroControlSurfaceMode.NONE
    inAeroGlossHost -> AeroControlSurfaceMode.NESTED_INSET
    else -> AeroControlSurfaceMode.STANDALONE_GLOSS
}

@Composable
fun rememberAeroControlSurfaceMode(
    look: ResolvedLook = LocalLinkpointLook.current,
    glassEnabled: Boolean = LocalGlassEffectsEnabled.current,
    inAeroGlossHost: Boolean = LocalAeroGlossHost.current,
): AeroControlSurfaceMode = resolveAeroControlSurfaceMode(
    surfaceTreatment = look.surfaceTreatment,
    glassEnabled = glassEnabled,
    inAeroGlossHost = inAeroGlossHost,
    isRetroBevel = look.usesRetroBevelChrome() || look.retroControlBevel.enabled,
)

/**
 * Resolves an opaque non-gloss inset container fill for an interactive control nested inside an
 * active Frutiger Aero gloss host (`LocalAeroGlossHost == true`), compositing translucent
 * [baseContainer] tokens against [hostSurface] (or [fallbackSurface]).
 */
fun resolveAeroNestedInsetContainerColor(
    baseContainer: Color,
    hostSurface: Color,
    fallbackSurface: Color,
): Color {
    val opaqueHost = when {
        hostSurface == Color.Unspecified || hostSurface == Color.Transparent || hostSurface.alpha <= 0f ->
            fallbackSurface.copy(alpha = 1f)

        hostSurface.alpha < 1f ->
            ColorContrast.compositeOver(hostSurface, fallbackSurface.copy(alpha = 1f))

        else -> hostSurface
    }
    return when {
        baseContainer == Color.Unspecified || baseContainer == Color.Transparent || baseContainer.alpha <= 0f ->
            opaqueHost

        baseContainer.alpha < 1f ->
            ColorContrast.compositeOver(baseContainer, opaqueHost)

        else -> baseContainer
    }
}

/**
 * Calibrates a foreground color over a non-gloss nested Aero inset [containerColor] to satisfy
 * [ResolvedLook.textFloor] using [ColorContrast.bestOnColor].
 */
fun resolveAeroNestedInsetForeground(
    containerColor: Color,
    preferred: Color,
    alternate: Color,
    look: ResolvedLook,
): Color = ColorContrast.bestOnColor(
    container = containerColor.copy(alpha = 1f),
    preferred = preferred,
    alternate = alternate,
    minRatio = look.textFloor,
)

/**
 * Calibrates a subtle rim border color for a non-gloss nested Aero inset control so it satisfies
 * [ResolvedLook.chromeFloor] against both the [insetContainer] and the glossed [hostSurface],
 * matching [resolveThemedTabColors].
 */
fun resolveAeroNestedInsetRimColor(
    preferredRim: Color,
    insetContainer: Color,
    hostSurface: Color,
    look: ResolvedLook,
    specularHighlight: Color = look.specularHighlight,
): Color {
    val opaqueInset = insetContainer.copy(alpha = 1f)
    val opaqueHost = if (hostSurface == Color.Unspecified || hostSurface == Color.Transparent || hostSurface.alpha <= 0f) {
        opaqueInset
    } else {
        hostSurface.copy(alpha = 1f)
    }
    val glossedHost = ColorContrast.aeroGlossCompositedSurface(
        base = opaqueHost,
        highlight = specularHighlight,
    )
    return ColorContrast.ensureMinContrastAgainstBoth(
        fg = preferredRim,
        bg1 = opaqueInset,
        bg2 = glossedHost,
        minRatio = look.chromeFloor,
    )
}
