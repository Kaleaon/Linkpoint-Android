package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlayBorderColor
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.hudRecessedOverlayContentColor

/**
 * Resolves a WCAG 2.2 SC 1.4.11 (`>= 3.0:1`, or `>= 4.5:1` when [highContrast] is enabled) border
 * color for floating 3D HUD icon buttons (such as [WorldZenToggleButton]) built on
 * [hudChipBorderColor], ensuring reliable edge separation against both [colorScheme.surface] and
 * matching bright/dark 3D scene backdrops.
 */
fun resolveHudFloatingButtonBorderColor(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    highContrast: Boolean = false,
): Color {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val baseBorder = hudChipBorderColor(
        active = active,
        accent = accent,
        navChrome = navChrome,
        colorScheme = colorScheme,
        highContrast = highContrast,
    )
    // Geometric contrast midpoint between pure black and pure white is luminance ~0.18:
    // L >= 0.18 already exceeds 4.5:1 vs Black (so border must contrast vs White),
    // while L < 0.18 already exceeds 4.5:1 vs White (so border must contrast vs Black).
    val matchingExtremeBackdrop = if (ColorContrast.relativeLuminance(colorScheme.surface) >= 0.18) {
        Color(red = 1f, green = 1f, blue = 1f)
    } else {
        Color(red = 0f, green = 0f, blue = 0f)
    }
    return ColorContrast.ensureMinContrastAgainstBoth(
        fg = baseBorder,
        bg1 = colorScheme.surface,
        bg2 = matchingExtremeBackdrop,
        minRatio = chromeFloor,
    )
}

data class HudIconButtonTokens(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
    val borderWidth: Dp,
    val drawExplicitBorder: Boolean,
    val shape: Shape,
)

fun shouldDrawHudIconButtonExplicitBorder(
    surfaceTreatment: SurfaceTreatment,
    glassEnabled: Boolean,
): Boolean = !(surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled)

fun resolveHudIconButtonTokens(
    active: Boolean,
    accent: Color,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean = true,
    recessed: Boolean = false,
): HudIconButtonTokens {
    if (recessed) {
        val recessedColors = colorScheme.hudRecessedOverlayColors(look, glassEnabled = glassEnabled)
        val contentColor = if (active) {
            colorScheme.hudRecessedOverlayContentColor(
                look = look,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.content
        }
        val borderColor = if (active) {
            colorScheme.hudRecessedOverlayBorderColor(
                look = look,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.border
        }
        return HudIconButtonTokens(
            containerColor = recessedColors.surface,
            contentColor = contentColor,
            borderColor = borderColor,
            borderWidth = look.hudOverlayBorderWidth,
            drawExplicitBorder = true,
            shape = look.buttonShape,
        )
    }
    val containerColor = when {
        active -> colorScheme.primaryContainer
        look.surfaceTreatment == SurfaceTreatment.FROSTED && !glassEnabled -> colorScheme.surface.copy(alpha = 1f)
        else -> colorScheme.hudOverlaySurface(look, colorScheme.surface, glassEnabled = glassEnabled)
    }
    val contentColor = if (active) colorScheme.onPrimaryContainer else colorScheme.onSurface
    val baseBorder = resolveHudFloatingButtonBorderColor(
        active = active,
        accent = accent,
        navChrome = look.navChrome,
        colorScheme = if (active) {
            colorScheme.copy(surface = containerColor.copy(alpha = 1f))
        } else {
            colorScheme
        },
        highContrast = look.highContrast,
    )
    val containerOpaque = containerColor.copy(alpha = 1f)
    // Geometric contrast midpoint between pure black and pure white is luminance ~0.18:
    // L >= 0.18 already exceeds 4.5:1 vs Black (so border must contrast vs White),
    // while L < 0.18 already exceeds 4.5:1 vs White (so border must contrast vs Black).
    val extremeBackdrop = if (ColorContrast.relativeLuminance(containerOpaque) >= 0.18) {
        Color(red = 1f, green = 1f, blue = 1f)
    } else {
        Color(red = 0f, green = 0f, blue = 0f)
    }
    val borderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = baseBorder,
        bg1 = containerOpaque,
        bg2 = extremeBackdrop,
        minRatio = look.chromeFloor,
    )
    return HudIconButtonTokens(
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        borderWidth = look.hudOverlayBorderWidth,
        drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
            surfaceTreatment = look.surfaceTreatment,
            glassEnabled = glassEnabled,
        ),
        shape = look.buttonShape,
    )
}

/**
 * Shared floating 3D HUD icon button primitive that enforces 48.dp minimum touch targets,
 * pack-native [ResolvedLook.buttonShape], active/inactive overlay fills, and WCAG 2.2 AA
 * (`>= 3.0:1`) edge separation over bright and dark 3D viewports while delegating rim rendering
 * to frosted glass when active.
 */
@Composable
fun ThemedHudIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    recessed: Boolean = false,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val tokens = resolveHudIconButtonTokens(
        active = active,
        accent = accent,
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        recessed = recessed,
    )
    val borderModifier = if (tokens.drawExplicitBorder) {
        Modifier.themedBorder(color = tokens.borderColor, width = tokens.borderWidth, shape = tokens.shape)
    } else {
        Modifier
    }
    ThemedFilledTonalIconButton(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(
                minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
            )
            .then(borderModifier),
        enabled = enabled,
        shape = tokens.shape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = tokens.containerColor,
            contentColor = tokens.contentColor,
        ),
        interactionSource = interactionSource,
        playInteractionSound = playInteractionSound,
        active = active,
        drawBevelRim = !tokens.drawExplicitBorder,
        frostedBorderColor = tokens.borderColor,
        content = content,
    )
}
