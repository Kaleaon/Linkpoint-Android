package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment

internal data class ThemedSurfaceBackdropPolicy(
    val useShaderBackdrop: Boolean,
    val surfaceColor: Color,
    val surfaceBorder: BorderStroke?,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
    val frostedRimBorderColor: Color,
)

internal typealias ThemedCardSurfacePolicy = ThemedSurfaceBackdropPolicy

/**
 * Pure, Android-framework-free shader-backdrop policy shared by [ThemedCard], [ThemedSurface],
 * [ThemedDropdownMenu], and [ThemedExposedDropdownMenu].
 *
 * When a `FROSTED` or `GLOSS` shader owns the container fill:
 * - sets [ThemedSurfaceBackdropPolicy.surfaceColor] to [Color.Transparent]
 * - zeroes [ThemedSurfaceBackdropPolicy.tonalElevation] and [ThemedSurfaceBackdropPolicy.shadowElevation]
 * - omits the default container border while preserving any explicit [callerBorder]
 *
 * When glass effects are disabled on a `FROSTED` surface, forces an opaque fallback surface color.
 * Always computes a WCAG 2.2 AA (`>= 3.0:1`) [ThemedSurfaceBackdropPolicy.frostedRimBorderColor].
 */
internal fun resolveThemedSurfaceBackdropPolicy(
    surfaceTreatment: SurfaceTreatment,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    resolvedContainerColor: Color,
    defaultBorder: BorderStroke?,
    callerBorder: BorderStroke? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    minBackdropAlpha: Float = 0f,
): ThemedSurfaceBackdropPolicy {
    val eligibleForBackdrop = resolvedContainerColor != Color.Transparent &&
        resolvedContainerColor.alpha >= minBackdropAlpha
    val resolvedBorder = callerBorder ?: if (useDefaultBorder) defaultBorder else null
    val useShaderBackdrop = eligibleForBackdrop &&
        glassEnabled &&
        surfaceTreatment.usesShaderBackdrop()
    val surfaceColor = when {
        useShaderBackdrop -> Color.Transparent

        surfaceTreatment == SurfaceTreatment.FROSTED && !glassEnabled && eligibleForBackdrop ->
            resolvedContainerColor.copy(alpha = 1f)

        else -> resolvedContainerColor
    }
    val surfaceBorder = if (useShaderBackdrop) callerBorder else resolvedBorder
    val contrastRef = if (resolvedContainerColor == Color.Transparent) {
        colorScheme.surface
    } else {
        resolvedContainerColor.copy(alpha = 1f)
    }
    val frostedRimBorderColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = contrastRef,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return ThemedSurfaceBackdropPolicy(
        useShaderBackdrop = useShaderBackdrop,
        surfaceColor = surfaceColor,
        surfaceBorder = surfaceBorder,
        tonalElevation = if (useShaderBackdrop) 0.dp else tonalElevation,
        shadowElevation = if (useShaderBackdrop) 0.dp else shadowElevation,
        frostedRimBorderColor = frostedRimBorderColor,
    )
}

internal fun resolveThemedCardSurfacePolicy(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    containerColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
): ThemedCardSurfacePolicy = resolveThemedSurfaceBackdropPolicy(
    surfaceTreatment = look.surfaceTreatment,
    colorScheme = colorScheme,
    glassEnabled = glassEnabled,
    resolvedContainerColor = containerColor ?: look.cardSurface,
    defaultBorder = look.cardBorder,
    callerBorder = border ?: borderColor?.let { look.borderStroke(it) },
    useDefaultBorder = useDefaultBorder,
    tonalElevation = resolveThemedSurfaceTonalElevation(
        look = look,
        styleElevation = look.cardElevation,
        tonalElevation = tonalElevation,
        useShaderBackdrop = false,
    ),
    shadowElevation = resolveThemedSurfaceShadowElevation(
        look = look,
        styleElevation = look.cardElevation,
        shadowElevation = shadowElevation,
        useShaderBackdrop = false,
    ),
)

internal fun resolveThemedSurfacePolicy(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
): Pair<ThemedSurfaceStyle, ThemedSurfaceBackdropPolicy> {
    val effectiveBorder = border ?: borderColor?.let { look.borderStroke(it) }
    val style = resolveThemedSurfaceStyle(
        look = look,
        colorScheme = colorScheme,
        role = role,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = effectiveBorder,
        useDefaultBorder = useDefaultBorder,
        elevation = tonalElevation ?: shadowElevation,
    )
    val defaultBorder = when (role) {
        ThemedSurfaceRole.PANEL -> look.panelBorder
        ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> look.cardBorder
    }
    val resolvedTonalElevation = resolveThemedSurfaceTonalElevation(
        look = look,
        styleElevation = style.elevation,
        tonalElevation = tonalElevation,
        useShaderBackdrop = false,
    )
    val resolvedShadowElevation = resolveThemedSurfaceShadowElevation(
        look = look,
        styleElevation = style.elevation,
        shadowElevation = shadowElevation,
        useShaderBackdrop = false,
    )
    val policy = resolveThemedSurfaceBackdropPolicy(
        surfaceTreatment = look.surfaceTreatment,
        colorScheme = colorScheme,
        glassEnabled = glassEnabled,
        resolvedContainerColor = style.containerColor,
        defaultBorder = defaultBorder,
        callerBorder = effectiveBorder,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = resolvedTonalElevation,
        shadowElevation = resolvedShadowElevation,
        minBackdropAlpha = 0.7f,
    )
    return style to policy
}

/**
 * Semantic container role for [ThemedSurface], mapping to [ResolvedLook] shape, surface color,
 * border, and elevation tokens without imposing `ColumnScope` or card accent bars.
 */
enum class ThemedSurfaceRole {
    CARD,
    TILE,
    BADGE,
    PANEL,
}

@Immutable
internal data class ThemedSurfaceStyle(
    val shape: Shape,
    val containerColor: Color,
    val contentColor: Color,
    val border: BorderStroke?,
    val elevation: Dp,
)

internal fun resolveThemedSurfaceStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    elevation: Dp? = null,
): ThemedSurfaceStyle {
    val resolvedShape = shape ?: when (role) {
        ThemedSurfaceRole.CARD -> look.cardShape
        ThemedSurfaceRole.TILE -> look.tileShape
        ThemedSurfaceRole.BADGE -> look.badgeShape
        ThemedSurfaceRole.PANEL -> look.panelShape
    }
    val resolvedContainer = containerColor ?: when (role) {
        ThemedSurfaceRole.CARD -> look.cardSurface
        ThemedSurfaceRole.TILE -> look.tileSurface
        ThemedSurfaceRole.BADGE -> look.sectionSurface
        ThemedSurfaceRole.PANEL -> look.panelSurface
    }
    val contrastBg = when {
        resolvedContainer == Color.Transparent -> colorScheme.surface
        resolvedContainer.alpha < 1f -> resolvedContainer.compositeOver(colorScheme.surface)
        else -> resolvedContainer
    }
    val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS && resolvedContainer != Color.Transparent
    val resolvedContent = contentColor ?: if (isGloss) {
        val glossHighlight = if (ColorContrast.relativeLuminance(colorScheme.surface) > 0.35) {
            colorScheme.surfaceContainerLowest
        } else {
            colorScheme.onSurface
        }
        ColorContrast.bestOnGlossedColor(
            base = contrastBg,
            highlight = glossHighlight,
            preferred = if (containerColor == null && role == ThemedSurfaceRole.CARD) {
                look.cardContentColor
            } else {
                colorScheme.onSurface
            },
            alternate = colorScheme.onBackground,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    } else if (containerColor == null && role == ThemedSurfaceRole.CARD) {
        look.cardContentColor
    } else {
        ColorContrast.ensureMinContrast(
            colorScheme.onSurface,
            contrastBg,
            ColorContrast.WCAG_AA_TEXT,
        )
    }
    val defaultBorder = when (role) {
        ThemedSurfaceRole.PANEL -> look.panelBorder
        ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> look.cardBorder
    }
    val resolvedBorder = border ?: borderColor?.let { look.borderStroke(it) } ?: if (useDefaultBorder) defaultBorder else null
    val resolvedElevation = if (look.shadowPolicy == ShadowPolicy.NONE) {
        0.dp
    } else {
        elevation ?: when (role) {
            ThemedSurfaceRole.CARD, ThemedSurfaceRole.PANEL -> look.cardElevation

            ThemedSurfaceRole.TILE -> if (
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                look.surfaceTreatment == SurfaceTreatment.GLOSS
            ) {
                look.cardElevation
            } else {
                0.dp
            }

            ThemedSurfaceRole.BADGE -> 0.dp
        }
    }
    return ThemedSurfaceStyle(
        shape = resolvedShape,
        containerColor = resolvedContainer,
        contentColor = resolvedContent,
        border = resolvedBorder,
        elevation = resolvedElevation,
    )
}

internal fun resolveThemedSurfaceTonalElevation(
    look: ResolvedLook,
    styleElevation: Dp,
    tonalElevation: Dp?,
    useShaderBackdrop: Boolean,
): Dp = when {
    useShaderBackdrop -> 0.dp
    look.shadowPolicy == ShadowPolicy.NONE -> 0.dp
    else -> tonalElevation ?: styleElevation
}

internal fun resolveThemedSurfaceShadowElevation(
    look: ResolvedLook,
    styleElevation: Dp,
    shadowElevation: Dp?,
    useShaderBackdrop: Boolean,
): Dp = when {
    useShaderBackdrop -> 0.dp
    look.shadowPolicy == ShadowPolicy.NONE -> 0.dp
    else -> shadowElevation ?: styleElevation
}
