package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment

@Composable
fun GlossedSurfaceContentTheme(
    glossedSpec: GlossedSurfaceTreatmentSpec?,
    colorScheme: ColorScheme,
    content: @Composable () -> Unit,
) {
    if (glossedSpec == null) {
        content()
        return
    }
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val calibratedLp = glossedSpec.linkpointColors ?: calibrateGlossedLinkpointColors(
        linkpointColors = lp,
        compositeEnvelope = glossedSpec.compositeEnvelope,
        minTextContrast = look.textFloor,
    )
    val needsLinkpointOverride = calibratedLp !== lp
    val needsColorSchemeOverride =
        glossedSpec.onSurface != colorScheme.onSurface ||
            glossedSpec.onSurfaceVariant != colorScheme.onSurfaceVariant ||
            glossedSpec.primary != colorScheme.primary ||
            glossedSpec.secondary != colorScheme.secondary ||
            glossedSpec.tertiary != colorScheme.tertiary ||
            glossedSpec.error != colorScheme.error

    if (needsColorSchemeOverride) {
        val calibratedColorScheme = colorScheme.copy(
            primary = glossedSpec.primary,
            secondary = glossedSpec.secondary,
            tertiary = glossedSpec.tertiary,
            error = glossedSpec.error,
            onSurface = glossedSpec.onSurface,
            onSurfaceVariant = glossedSpec.onSurfaceVariant,
        )
        MaterialTheme(colorScheme = calibratedColorScheme) {
            CompositionLocalProvider(
                LocalLinkpointColorScheme provides calibratedColorScheme,
                LocalLinkpoint provides calibratedLp,
            ) {
                content()
            }
        }
    } else if (needsLinkpointOverride) {
        CompositionLocalProvider(
            LocalLinkpoint provides calibratedLp,
        ) {
            content()
        }
    } else {
        content()
    }
}

/**
 * Shared Frutiger Aero gloss backdrop host scope for chrome containers (dialogs, bottom sheets,
 * and HUD overlays) that paint a gloss shader outside [ThemedSurface]/[ThemedCard].
 *
 * When [active] is `true` and the active look uses [SurfaceTreatment.GLOSS], resolves a
 * [GlossedSurfaceTreatmentSpec] via [resolveGlossedSurfaceTreatment] and provides calibrated
 * [MaterialTheme.colorScheme], [LocalLinkpointColorScheme], [LocalLinkpoint], and
 * [LocalContentColor] tokens so all 64 canonical palettes satisfy WCAG 2.2 AA (>= 4.5:1)
 * foreground contrast across opaque and translucent glossed containers.
 *
 * Acts as a pure pass-through when [active] is `false` or the active look does not use
 * [SurfaceTreatment.GLOSS] (including High Contrast mode, which downgrades `GLOSS` to `STANDARD`).
 */
@Composable
fun GlossedBackdropScope(
    active: Boolean,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    rawContentColor: Color = LocalContentColor.current,
    containerAlpha: Float = containerColor.alpha,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    if (!active || look.surfaceTreatment != SurfaceTreatment.GLOSS) {
        content()
        return
    }
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isFallbackContainer = containerColor == Color.Unspecified || containerColor == Color.Transparent
    val resolvedContainer = if (isFallbackContainer) {
        cs.surfaceContainerHigh
    } else {
        containerColor
    }
    val resolvedAlpha = if (glassEnabled) {
        if (isFallbackContainer) {
            containerAlpha.takeIf { it > 0f } ?: 1f
        } else {
            containerAlpha
        }
    } else {
        1f
    }
    val glossedSpec = resolveGlossedSurfaceTreatment(
        resolvedContainer = resolvedContainer,
        colorScheme = cs,
        specularHighlight = ColorContrast.specularHighlightFor(cs, lp),
        rawContentColor = rawContentColor,
        containerAlpha = resolvedAlpha,
        minTextContrast = look.textFloor,
        linkpointColors = lp,
    )
    GlossedSurfaceContentTheme(glossedSpec = glossedSpec, colorScheme = cs) {
        if (glossedSpec.contentColor != rawContentColor) {
            CompositionLocalProvider(
                LocalContentColor provides glossedSpec.contentColor,
            ) {
                content()
            }
        } else {
            content()
        }
    }
}
