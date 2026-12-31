package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator

/**
 * Propagates the effective opaque hosting backdrop color from [ThemedSurface], [ThemedCard],
 * and [ThemedClickableSurface] to descendant chrome (such as Art Deco section dividers,
 * [CardStyle.RULE] / [CardStyle.QUIET] hairline rules, and [ThemedInlineStatusBanner]) without
 * altering [LocalThemedContainerContrastColor] or [LocalThemedContainerBackgroundColor].
 */
val LocalThemedSurfaceBackdropColor = compositionLocalOf<Color?> { null }

/**
 * Resolves the effective opaque backdrop color painted by a container over [parentBackdropColor]
 * (or [fallbackSurface] at the root). Transparent or unspecified containers inherit the parent
 * backdrop rather than resetting to [fallbackSurface], while translucent containers are composited
 * over the parent backdrop via [ColorContrast.compositeOver].
 */
fun resolveEffectiveHostBackdropColor(
    containerColor: Color?,
    parentBackdropColor: Color?,
    fallbackSurface: Color,
): Color {
    val baseBackdrop = parentBackdropColor
        ?.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
        ?.let { backdrop ->
            if (backdrop.alpha < 1f) {
                ColorContrast.compositeOver(backdrop, fallbackSurface)
            } else {
                backdrop.copy(alpha = 1f)
            }
        }
        ?: fallbackSurface.copy(alpha = 1f)
    if (
        containerColor == null ||
        containerColor == Color.Unspecified ||
        containerColor == Color.Transparent ||
        containerColor.alpha <= 0f
    ) {
        return baseBackdrop
    }
    return if (containerColor.alpha < 1f) {
        ColorContrast.compositeOver(containerColor, baseBackdrop)
    } else {
        containerColor.copy(alpha = 1f)
    }
}

@Immutable
data class ThemedCardRuleStyle(
    val topRuleWidth: Dp,
    val bottomRuleWidth: Dp,
    val ruleColor: Color,
)

fun resolveThemedSurfaceRuleStyle(
    look: ResolvedLook,
    role: ThemedSurfaceRole,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    borderColor: Color?,
    containerColor: Color? = null,
    colorScheme: ColorScheme? = null,
    allowRuleBorderRouting: Boolean = true,
    hostBackdropColor: Color? = null,
): ThemedCardRuleStyle {
    val routeExplicitBorder = shouldRouteExplicitCardBorderToRule(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    if (
        (role != ThemedSurfaceRole.CARD && role != ThemedSurfaceRole.TILE) ||
        !useDefaultBorder ||
        (border != null && !routeExplicitBorder) ||
        (border == null && borderColor != null && !allowRuleBorderRouting)
    ) {
        return ThemedCardRuleStyle(
            topRuleWidth = 0.dp,
            bottomRuleWidth = 0.dp,
            ruleColor = Color.Transparent,
        )
    }
    val topWidth = look.cardTopRuleWidth
    val bottomWidth = look.cardBottomRuleWidth
    if (topWidth <= 0.dp && bottomWidth <= 0.dp) {
        return ThemedCardRuleStyle(
            topRuleWidth = 0.dp,
            bottomRuleWidth = 0.dp,
            ruleColor = Color.Transparent,
        )
    }
    val fallbackBackdrop = colorScheme?.surface ?: look.cardContrastSurface
    val effectiveHostBackdrop = hostBackdropColor
        ?.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
        ?.let { backdrop ->
            if (backdrop.alpha < 1f) {
                ColorContrast.compositeOver(backdrop, fallbackBackdrop)
            } else {
                backdrop.copy(alpha = 1f)
            }
        }
    val contrastBg = when {
        containerColor == null || containerColor == Color.Transparent || containerColor == Color.Unspecified ->
            effectiveHostBackdrop ?: look.cardContrastSurface

        containerColor.alpha < 1f ->
            ColorContrast.compositeOver(containerColor, effectiveHostBackdrop ?: fallbackBackdrop)

        else -> containerColor.copy(alpha = 1f)
    }
    val routedBorderColor = if (routeExplicitBorder) (border?.brush as? SolidColor)?.value else null
    val tintColor = routedBorderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?: borderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
    val resolvedRuleColor = ColorContrast.ensureMinContrast(
        fg = tintColor ?: look.headerDividerColor,
        bg = contrastBg,
        minRatio = look.chromeFloor,
    )
    return ThemedCardRuleStyle(
        topRuleWidth = topWidth,
        bottomRuleWidth = bottomWidth,
        ruleColor = resolvedRuleColor,
    )
}

fun resolveThemedCardRuleStyle(
    look: ResolvedLook,
    accentBarColor: Color?,
    containerColor: Color? = null,
    colorScheme: ColorScheme? = null,
    useDefaultBorder: Boolean = true,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    allowRuleBorderRouting: Boolean = true,
    hostBackdropColor: Color? = null,
): ThemedCardRuleStyle {
    val routeExplicitBorder = shouldRouteExplicitCardBorderToRule(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    if (
        !useDefaultBorder ||
        (border != null && !routeExplicitBorder) ||
        (border == null && borderColor != null && !allowRuleBorderRouting)
    ) {
        return ThemedCardRuleStyle(
            topRuleWidth = 0.dp,
            bottomRuleWidth = 0.dp,
            ruleColor = Color.Transparent,
        )
    }
    val topWidth = look.cardTopRuleWidth
    val bottomWidth = look.cardBottomRuleWidth
    if (topWidth <= 0.dp && bottomWidth <= 0.dp) {
        return ThemedCardRuleStyle(
            topRuleWidth = 0.dp,
            bottomRuleWidth = 0.dp,
            ruleColor = Color.Transparent,
        )
    }
    val fallbackBackdrop = colorScheme?.surface ?: look.cardContrastSurface
    val effectiveHostBackdrop = hostBackdropColor
        ?.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
        ?.let { backdrop ->
            if (backdrop.alpha < 1f) {
                ColorContrast.compositeOver(backdrop, fallbackBackdrop)
            } else {
                backdrop.copy(alpha = 1f)
            }
        }
    val contrastBg = when {
        containerColor == null || containerColor == Color.Transparent || containerColor == Color.Unspecified ->
            effectiveHostBackdrop ?: look.cardContrastSurface

        containerColor.alpha < 1f ->
            ColorContrast.compositeOver(containerColor, effectiveHostBackdrop ?: fallbackBackdrop)

        else -> containerColor.copy(alpha = 1f)
    }
    val routedBorderColor = if (routeExplicitBorder) (border?.brush as? SolidColor)?.value else null
    val tintColor = accentBarColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?: routedBorderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?: borderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
    val resolvedRuleColor = ColorContrast.ensureMinContrast(
        fg = tintColor ?: look.headerDividerColor,
        bg = contrastBg,
        minRatio = look.chromeFloor,
    )
    return ThemedCardRuleStyle(
        topRuleWidth = topWidth,
        bottomRuleWidth = bottomWidth,
        ruleColor = resolvedRuleColor,
    )
}

/**
 * Calibrates a resolved card start accent bar color against the card's effective surface (or full
 * frosted composite envelope when [frostedCardSpec] is active) so the drawn bar meets
 * [ResolvedLook.chromeFloor]. Returns [Color.Transparent] when no visible accent bar is requested.
 */
fun resolveThemedCardAccentBarDrawColor(
    accentColor: Color,
    look: ResolvedLook,
    containerColor: Color?,
    colorScheme: ColorScheme,
    hostBackdropColor: Color? = null,
    frostedCardSpec: FrostedSurfaceTreatmentSpec? = null,
): Color {
    if (accentColor == Color.Transparent || accentColor == Color.Unspecified || accentColor.alpha <= 0f) {
        return Color.Transparent
    }
    val contrastBg = resolveEffectiveHostBackdropColor(
        containerColor = containerColor,
        parentBackdropColor = hostBackdropColor,
        fallbackSurface = colorScheme.surface,
    )
    val frostedEnvelope = frostedCardSpec?.compositeEnvelope
    return if (frostedEnvelope != null && frostedEnvelope.isNotEmpty()) {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = accentColor,
            backgrounds = frostedEnvelope + contrastBg,
            minRatio = look.chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = accentColor,
            bg = contrastBg,
            minRatio = look.chromeFloor,
        )
    }
}

fun Modifier.drawTopHairlineRule(
    width: Dp,
    color: Color,
): Modifier = if (width > 0.dp && color != Color.Transparent && color != Color.Unspecified) {
    drawWithContent {
        drawContent()
        val rulePx = width.toPx()
        if (rulePx > 0f) {
            drawRect(
                color = color,
                topLeft = Offset.Zero,
                size = Size(size.width, rulePx),
            )
        }
    }
} else {
    this
}

fun Modifier.drawBottomHairlineRule(
    width: Dp,
    color: Color,
): Modifier = if (width > 0.dp && color != Color.Transparent && color != Color.Unspecified) {
    drawWithContent {
        drawContent()
        val rulePx = width.toPx()
        if (rulePx > 0f) {
            drawRect(
                color = color,
                topLeft = Offset(0f, size.height - rulePx),
                size = Size(size.width, rulePx),
            )
        }
    }
} else {
    this
}

private fun isDefaultQuietOrRuleCardSurface(
    look: ResolvedLook,
    containerColor: Color,
): Boolean = containerColor == look.cardSurface || containerColor == Color.Transparent || containerColor.alpha == 0f

fun resolveThemedCardHorizontalPadding(
    look: ResolvedLook,
    defaultHorizontal: Dp,
    containerColor: Color = look.cardSurface,
): Dp = if (look.look.card == CardStyle.QUIET && isDefaultQuietOrRuleCardSurface(look, containerColor)) {
    0.dp
} else {
    defaultHorizontal
}

fun resolveThemedCardRuleAwareHorizontalPadding(
    look: ResolvedLook,
    defaultHorizontal: Dp,
    containerColor: Color = look.cardSurface,
): Dp {
    val isDefaultSurface = isDefaultQuietOrRuleCardSurface(look, containerColor)
    return when (look.look.card) {
        CardStyle.RULE -> if (isDefaultSurface) 2.dp else defaultHorizontal
        CardStyle.QUIET -> if (isDefaultSurface) 0.dp else defaultHorizontal
        else -> defaultHorizontal
    }
}

fun resolveThemedCardContentPadding(
    look: ResolvedLook,
    contentPadding: PaddingValues?,
    containerColor: Color = look.cardSurface,
): PaddingValues {
    if (contentPadding != null) return contentPadding
    val defaultPadding = look.densityTokens.cardContentPadding
    val isDefaultSurface = isDefaultQuietOrRuleCardSurface(look, containerColor)
    return when (look.look.card) {
        CardStyle.RULE -> if (isDefaultSurface) {
            PaddingValues(
                start = 2.dp,
                top = defaultPadding.calculateTopPadding(),
                end = 2.dp,
                bottom = defaultPadding.calculateBottomPadding(),
            )
        } else {
            defaultPadding
        }

        CardStyle.QUIET -> if (isDefaultSurface) {
            PaddingValues(
                start = 0.dp,
                top = 4.dp,
                end = 0.dp,
                bottom = defaultPadding.calculateBottomPadding(),
            )
        } else {
            defaultPadding
        }

        else -> defaultPadding
    }
}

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
    val calibratedLook = calibrateFrostedControlLook(
        look = look,
        frostedSpec = frostedSpec,
        colorScheme = colorScheme,
    )
    val needsColorSchemeOverride =
        frostedSpec.onSurface != colorScheme.onSurface ||
            frostedSpec.onSurfaceVariant != colorScheme.onSurfaceVariant ||
            frostedSpec.primary != colorScheme.primary ||
            frostedSpec.secondary != colorScheme.secondary ||
            frostedSpec.tertiary != colorScheme.tertiary ||
            frostedSpec.error != colorScheme.error
    val needsLookOverride = calibratedLook != look

    if (needsColorSchemeOverride) {
        val calibratedColorScheme = colorScheme.copy(
            primary = frostedSpec.primary,
            secondary = frostedSpec.secondary,
            tertiary = frostedSpec.tertiary,
            error = frostedSpec.error,
            onSurface = frostedSpec.onSurface,
            onSurfaceVariant = frostedSpec.onSurfaceVariant,
        )
        MaterialTheme(colorScheme = calibratedColorScheme) {
            CompositionLocalProvider(
                LocalLinkpointColorScheme provides calibratedColorScheme,
                LocalLinkpointLook provides calibratedLook,
            ) {
                content()
            }
        }
    } else if (needsLookOverride) {
        CompositionLocalProvider(LocalLinkpointLook provides calibratedLook) {
            content()
        }
    } else {
        content()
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
 * When [active] is `true`, [LocalGlassEffectsEnabled] is enabled, and the active look uses
 * [SurfaceTreatment.FROSTED], paints the frosted glass backdrop and provides calibrated
 * [MaterialTheme.colorScheme], [LocalLinkpointColorScheme], [LocalContentColor], and
 * [LocalFrostedBackdropHost] to all descendants. Acts as a transparent pass-through [Box] when
 * inactive or when non-frosted layout packs are active.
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
    val frostedActive = active && glassEnabled && look.surfaceTreatment == SurfaceTreatment.FROSTED
    val resolvedTint = tintOverride ?: containerTint
    val hostModifier = if (frostedActive) {
        modifier.themedLiquidGlass(
            cornerRadius = cornerRadius,
            alpha = glassAlpha,
            refractionStrength = refractionStrength,
            bottomCornerRadius = bottomCornerRadius,
            borderColor = borderColor,
            tintOverride = tintOverride,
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

data class ResolvedSurfaceCornerGeometry(
    val effectiveCornerRadius: Dp,
    val effectiveBottomCornerRadius: Dp,
    val asymmetricCornerRadii: SurfaceCornerRadii?,
)

fun resolveThemedSurfaceCornerGeometry(
    shape: Shape,
    role: ThemedSurfaceRole,
    layout: LayoutPack,
): ResolvedSurfaceCornerGeometry {
    val defaultCornerRadius = when {
        shape == RectangleShape -> 0.dp
        role == ThemedSurfaceRole.BADGE -> layout.cornerSmall
        role == ThemedSurfaceRole.PANEL || role == ThemedSurfaceRole.VIEWPORT_OVERLAY -> layout.cornerLarge
        else -> layout.cornerMedium
    }
    val asymmetricCornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val uniformCornerRadius = resolveThemedSurfaceUniformCornerRadius(shape) ?: defaultCornerRadius
    val effectiveCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.topStart, asymmetricCornerRadii.topEnd)
    } else {
        uniformCornerRadius
    }
    val effectiveBottomCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.bottomStart, asymmetricCornerRadii.bottomEnd)
    } else {
        uniformCornerRadius
    }
    return ResolvedSurfaceCornerGeometry(
        effectiveCornerRadius = effectiveCornerRadius,
        effectiveBottomCornerRadius = effectiveBottomCornerRadius,
        asymmetricCornerRadii = asymmetricCornerRadii,
    )
}

private fun Modifier.themedViewportOverlayTacticalFrame(
    look: ResolvedLook,
    layout: LayoutPack,
    role: ThemedSurfaceRole,
    allowTacticalFrame: Boolean,
    showTacticalChevronNotches: Boolean,
    containerColor: Color,
    colorScheme: ColorScheme,
    cornerGeometry: ResolvedSurfaceCornerGeometry,
    highContrast: Boolean,
): Modifier {
    if (!shouldUseStargateViewportOverlayTacticalFrame(
            look = look,
            role = role,
            allowTacticalFrame = allowTacticalFrame,
            containerColor = containerColor,
        )
    ) {
        return this
    }
    val effectiveHighContrast = highContrast || look.highContrast
    return stargateTacticalFrameForSurface(
        accentColor = colorScheme.primary,
        containerColor = containerColor,
        colorScheme = colorScheme,
        chamferSize = layout.cornerSmall.coerceAtLeast(4.dp),
        strokeWidth = if (effectiveHighContrast) 2.dp else 1.5.dp,
        showChevronNotches = showTacticalChevronNotches,
        cornerRadii = resolveStargateChromeCornerRadii(
            cornerRadii = cornerGeometry.asymmetricCornerRadii,
            cornerRadius = cornerGeometry.effectiveCornerRadius,
            bottomCornerRadius = cornerGeometry.effectiveBottomCornerRadius,
        ),
        highContrast = effectiveHighContrast,
    )
}

/**
 * Dedicated look-driven wrapper for floating 3D viewport overlays (pills, badges, drag handles,
 * and HUD banners rendered over `WorldSurfaceView`).
 *
 * Enforces [ThemedSurfaceRole.VIEWPORT_OVERLAY] so flat layout packs such as Metro always retain
 * contrast-clamped 1dp (or 2dp high-contrast) borders instead of inheriting borderless `CARD`
 * suppression, while Stargate Command renders chamfered tactical corner brackets by default and
 * [containerColor] defaults to [hudOverlaySurface].
 */
@Composable
fun ThemedViewportOverlay(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    allowBorderlessInBrutalist: Boolean = false,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    applySurfaceTreatment: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    allowSurfaceTreatment: Boolean = true,
    bevelRaised: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    enabled: Boolean = true,
    allowTacticalFrame: Boolean = true,
    showTacticalChevronNotches: Boolean = false,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    ThemedSurface(
        modifier = modifier,
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = shape,
        containerColor = containerColor ?: MaterialTheme.colorScheme.hudOverlaySurface(look),
        contentColor = contentColor,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        applySurfaceTreatment = applySurfaceTreatment,
        contentPadding = contentPadding,
        allowSurfaceTreatment = allowSurfaceTreatment,
        bevelRaised = bevelRaised,
        allowRuleBorderRouting = allowRuleBorderRouting,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        enabled = enabled,
        allowTacticalFrame = allowTacticalFrame,
        showTacticalChevronNotches = showTacticalChevronNotches,
        content = content,
    )
}

/**
 * Lightweight look-driven container primitive backed by [LocalLinkpointLook].
 *
 * Applies the active layout pack's semantic shape ([ThemedSurfaceRole]), default border,
 * elevation, WCAG-checked content color, and [SurfaceTreatment] (`BEVEL`, `GLOSS`, `FROSTED`)
 * without forcing `ColumnScope`, `fillMaxWidth()`, or card accent bars.
 */
@Composable
fun ThemedSurface(
    modifier: Modifier = Modifier,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    allowBorderlessInBrutalist: Boolean = false,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    applySurfaceTreatment: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    allowSurfaceTreatment: Boolean = true,
    bevelRaised: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    enabled: Boolean = true,
    backdropColor: Color? = null,
    allowTacticalFrame: Boolean = true,
    showTacticalChevronNotches: Boolean = false,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val parentTonalTier = LocalTonalContainerTier.current
    val parentHostBackdrop = LocalThemedSurfaceBackdropColor.current
    val effectiveParentHostBackdrop = backdropColor
        ?.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
        ?: parentHostBackdrop
    val effectiveSurfaceTreatment = applySurfaceTreatment && allowSurfaceTreatment
    val (style, surfacePolicy) = resolveThemedSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        role = role,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = effectiveSurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
        allowTacticalFrame = allowTacticalFrame,
    )
    val childTonalTier = resolveThemedSurfaceChildTonalTier(
        look = look,
        colorScheme = cs,
        role = role,
        containerColor = containerColor,
        resolvedContainerColor = style.containerColor,
        parentTonalTier = parentTonalTier,
    )
    val cornerGeometry = resolveThemedSurfaceCornerGeometry(
        shape = style.shape,
        role = role,
        layout = layout,
    )
    val asymmetricCornerRadii = cornerGeometry.asymmetricCornerRadii
    val effectiveCornerRadius = cornerGeometry.effectiveCornerRadius
    val effectiveBottomCornerRadius = cornerGeometry.effectiveBottomCornerRadius
    val ruleStyle = resolveThemedSurfaceRuleStyle(
        look = look,
        role = role,
        useDefaultBorder = useDefaultBorder,
        border = border,
        borderColor = borderColor,
        containerColor = style.containerColor,
        colorScheme = cs,
        allowRuleBorderRouting = allowRuleBorderRouting,
        hostBackdropColor = effectiveParentHostBackdrop,
    )
    val ruleDecorationModifier = if (ruleStyle.topRuleWidth > 0.dp || ruleStyle.bottomRuleWidth > 0.dp) {
        Modifier.drawWithContent {
            drawContent()
            if (ruleStyle.topRuleWidth > 0.dp) {
                val rulePx = ruleStyle.topRuleWidth.toPx()
                drawRect(
                    color = ruleStyle.ruleColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, rulePx),
                )
            }
            if (ruleStyle.bottomRuleWidth > 0.dp) {
                val rulePx = ruleStyle.bottomRuleWidth.toPx()
                drawRect(
                    color = ruleStyle.ruleColor,
                    topLeft = Offset(0f, size.height - rulePx),
                    size = Size(size.width, rulePx),
                )
            }
        }
    } else {
        Modifier
    }

    val becomesFrostedHost = effectiveSurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val nestedInAeroGlossHost = inAeroGlossHost &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
    val effectiveContentColor = if (contentColor == null && (becomesFrostedHost || nestedInFrostedHost)) {
        look.liquidGlassForeground
    } else {
        style.contentColor
    }
    val highContrast = LocalHighContrastEnabled.current
    val resolvedTreatmentContainer = resolveThemedClickableSurfaceColors(
        enabled = enabled,
        color = style.containerColor,
        contentColor = effectiveContentColor,
        border = null,
        highContrast = highContrast,
        surfaceColor = cs.surface,
    ).containerColor
    val becomesAeroGlossHost = effectiveSurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !nestedInAeroGlossHost &&
        resolvedTreatmentContainer != Color.Transparent
    val frostedSurfaceSpec = if (
        becomesFrostedHost &&
        resolvedTreatmentContainer != Color.Transparent
    ) {
        resolveFrostedSurfaceTreatment(
            resolvedContainer = resolvedTreatmentContainer,
            isLight = lp.isLight,
            colorScheme = cs,
            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
            rawContentColor = effectiveContentColor,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
            minTextContrast = look.textFloor,
            minChromeContrast = look.chromeFloor,
        )
    } else {
        null
    }
    val glossedSurfaceSpec = if (
        effectiveSurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        resolvedTreatmentContainer != Color.Transparent
    ) {
        val glossBase = resolveFrutigerAeroGlossBase(resolvedTreatmentContainer, glassEnabled)
        resolveGlossedSurfaceTreatment(
            resolvedContainer = glossBase,
            colorScheme = cs,
            specularHighlight = ColorContrast.specularHighlightFor(cs, lp),
            rawContentColor = effectiveContentColor,
            containerAlpha = glossBase.alpha,
            minTextContrast = look.textFloor,
        )
    } else {
        null
    }
    val resolvedSurfaceColors = resolveThemedSurfaceColorsForBackdrop(
        enabled = enabled,
        surfaceColor = surfacePolicy.surfaceColor,
        contentColor = frostedSurfaceSpec?.contentColor ?: glossedSurfaceSpec?.contentColor ?: effectiveContentColor,
        border = surfacePolicy.surfaceBorder,
        highContrast = highContrast,
        resolvedTreatmentContainer = resolvedTreatmentContainer,
        fallbackSurface = cs.surface,
    )
    val containerContrastColor = resolveThemedContainerContrastColor(
        containerColor = style.containerColor,
        colorScheme = cs,
    )

    val surfaceModifier = modifier.themedViewportOverlayTacticalFrame(
        look = look,
        layout = layout,
        role = role,
        allowTacticalFrame = allowTacticalFrame,
        showTacticalChevronNotches = showTacticalChevronNotches,
        containerColor = resolvedTreatmentContainer,
        colorScheme = cs,
        cornerGeometry = cornerGeometry,
        highContrast = highContrast,
    )

    Surface(
        modifier = surfaceModifier,
        shape = style.shape,
        color = resolvedSurfaceColors.containerColor,
        contentColor = resolvedSurfaceColors.contentColor,
        tonalElevation = surfacePolicy.tonalElevation,
        shadowElevation = surfacePolicy.shadowElevation,
        border = resolvedSurfaceColors.border,
    ) {
        val treatmentModifier = if (effectiveSurfaceTreatment && !nestedInFrostedHost && !nestedInAeroGlossHost) {
            Modifier.themedSurfaceTreatment(
                surfaceTreatment = look.surfaceTreatment,
                resolvedContainer = resolvedTreatmentContainer,
                isLight = lp.isLight,
                colorScheme = cs,
                cornerRadius = effectiveCornerRadius,
                bevelThickness = bevelThicknessFor(look, layout),
                glassEnabled = glassEnabled,
                useShaderBackdrop = surfacePolicy.useShaderBackdrop,
                frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
                frostedRimBorderWidth = surfacePolicy.frostedRimBorderWidth,
                glossRimBorderColor = surfacePolicy.glossRimBorderColor,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
                isSharpBevel = LookResolver.isSharpBevel(layout),
                bottomCornerRadius = effectiveBottomCornerRadius,
                drawRim = resolvedSurfaceColors.border == null,
                cornerRadii = asymmetricCornerRadii,
                doubleBevel = look.retroControlBevel.doubleBevel,
                bevelRaised = bevelRaised,
                enabled = enabled,
                minChromeContrast = look.chromeFloor,
            )
        } else {
            Modifier
        }
        Box(
            modifier = treatmentModifier
                .then(ruleDecorationModifier)
                .padding(contentPadding),
            propagateMinConstraints = true,
        ) {
            FrostedSurfaceContentTheme(frostedSpec = frostedSurfaceSpec, colorScheme = cs) {
                GlossedSurfaceContentTheme(glossedSpec = glossedSurfaceSpec, colorScheme = cs) {
                    val containerBackgroundColor = if (containerContrastColor != null) style.containerColor else null
                    val effectiveHostBackdrop = resolveEffectiveHostBackdropColor(
                        containerColor = resolvedTreatmentContainer,
                        parentBackdropColor = effectiveParentHostBackdrop,
                        fallbackSurface = cs.surface,
                    )
                    when {
                        becomesFrostedHost -> {
                            CompositionLocalProvider(
                                LocalFrostedBackdropHost provides true,
                                LocalContentColor provides resolvedSurfaceColors.contentColor,
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }

                        becomesAeroGlossHost -> {
                            CompositionLocalProvider(
                                LocalAeroGlossHost provides true,
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }

                        else -> {
                            CompositionLocalProvider(
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Clickable overload of [ThemedSurface] delegating to [ThemedClickableSurface] so interactive
 * surfaces automatically apply [resolveThemedClickableSurfaceColors] disabled dimming, focus rings,
 * and >= 48.dp touch targets.
 */
@Composable
fun ThemedSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: ThemedSurfaceRole = ThemedSurfaceRole.TILE,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    allowBorderlessInBrutalist: Boolean = false,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    applySurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    allowTacticalFrame: Boolean = true,
    showTacticalChevronNotches: Boolean = false,
    content: @Composable () -> Unit,
) {
    ThemedClickableSurface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        role = role,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        playInteractionSound = playInteractionSound,
        applySurfaceTreatment = applySurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        allowTacticalFrame = allowTacticalFrame,
        showTacticalChevronNotches = showTacticalChevronNotches,
        content = content,
    )
}

/**
 * Applies [Modifier.frutigerAeroGloss] (backed by [ThemedFrutigerAeroGlossElement]) to a themed
 * interactive control, extracting symmetric or asymmetric corner radii from [shape] with
 * [defaultCornerRadius] fallback, clipping to [shape] when [clipToShape] is `true`, and
 * coordinating outer rim rendering via [drawRim].
 */
fun Modifier.themedAeroGlossControl(
    tint: Color,
    shape: Shape,
    defaultCornerRadius: Dp = FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS,
    drawRim: Boolean = true,
    clipToShape: Boolean = true,
): Modifier {
    if (tint == Color.Transparent || tint.alpha <= 0f) return this
    val asymmetricCornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val uniformCornerRadius = resolveThemedSurfaceUniformCornerRadius(shape) ?: defaultCornerRadius
    val topCornerRadius = asymmetricCornerRadii?.let { maxOf(it.topStart, it.topEnd) }
        ?: uniformCornerRadius
    val bottomCornerRadius = asymmetricCornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
        ?: uniformCornerRadius
    val clipped = if (clipToShape && shape != RectangleShape) this.clip(shape) else this
    return clipped.frutigerAeroGloss(
        cornerRadius = topCornerRadius,
        tint = tint,
        bottomCornerRadius = bottomCornerRadius,
        drawRim = drawRim,
        cornerRadii = asymmetricCornerRadii,
    )
}

@Immutable
data class ThemedBorderSpec(
    val width: Dp,
    val color: Color,
    val shape: Shape,
)

fun resolveThemedBorderShape(
    look: ResolvedLook,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
): Shape = when (role) {
    ThemedSurfaceRole.CARD -> look.cardShape
    ThemedSurfaceRole.TILE -> look.tileShape
    ThemedSurfaceRole.BADGE -> look.badgeShape
    ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.panelShape
}

fun resolveThemedBorderSpec(
    look: ResolvedLook,
    color: Color? = null,
    width: Dp? = null,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
    enforceMinWidth: Boolean = true,
): ThemedBorderSpec {
    val suppressForRetroBevel = !allowOnRetroBevel && look.usesRetroBevelChrome()
    val resolvedColor = when {
        color != null -> look.resolveInteractiveBorderColor(
            color = color,
            enforceContrast = enforceContrast,
            containerColor = containerColor,
        )

        containerColor != null -> look.resolveInteractiveBorderColor(
            color = look.controlBorder,
            enforceContrast = enforceContrast,
            containerColor = containerColor,
            clampOpaque = true,
        )

        else -> look.controlBorder
    }
    val rawWidth = width ?: look.controlBorderWidth
    val resolvedWidth = when {
        suppressForRetroBevel -> 0.dp

        enforceMinWidth && rawWidth > 0.dp && resolvedColor != Color.Transparent ->
            rawWidth.coerceAtLeast(look.controlBorderWidth)

        else -> rawWidth
    }
    return ThemedBorderSpec(
        width = resolvedWidth,
        color = resolvedColor,
        shape = shape ?: resolveThemedBorderShape(look, role),
    )
}

fun resolveThemedBorderStroke(
    look: ResolvedLook,
    border: BorderStroke,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
    enforceMinWidth: Boolean = true,
): BorderStroke? {
    if (!allowOnRetroBevel && look.usesRetroBevelChrome() && border.brush is SolidColor) {
        return null
    }
    val solidColor = (border.brush as? SolidColor)?.value
    val resolvedColor = if (enforceContrast && solidColor != null) {
        look.resolveInteractiveBorderColor(
            color = solidColor,
            containerColor = containerColor,
        )
    } else {
        solidColor
    }
    val isTransparentSolid = resolvedColor == Color.Transparent
    val resolvedWidth = if (enforceMinWidth && border.width > 0.dp && !isTransparentSolid) {
        border.width.coerceAtLeast(look.controlBorderWidth)
    } else {
        border.width
    }
    if (resolvedWidth <= 0.dp) {
        return null
    }
    val brush = if (resolvedColor != null && resolvedColor != solidColor) {
        SolidColor(resolvedColor)
    } else {
        border.brush
    }
    return if (resolvedWidth != border.width || brush !== border.brush) {
        BorderStroke(width = resolvedWidth, brush = brush)
    } else {
        border
    }
}

/**
 * Draws a look-driven border reading [LocalLinkpointLook.current] border width
 * ([ResolvedLook.controlBorderWidth]), border color ([ResolvedLook.controlBorder]),
 * and semantic shape ([ThemedSurfaceRole]) unless explicitly overridden.
 * Positive non-[Color.Transparent] widths are clamped to at least
 * [ResolvedLook.controlBorderWidth] when [enforceMinWidth] is `true`.
 * Active border colors are clamped to at least `3.0:1` against the look's default surfaces
 * and optional [containerColor] unless [enforceContrast] is `false` (for WCAG-exempt disabled
 * states).
 *
 * When [ResolvedLook.usesRetroBevelChrome] is true (Win95 Classic / Winamp Classic),
 * flat solid strokes are suppressed so 3D bevel frames remain unobstructed unless
 * [allowOnRetroBevel] is explicitly set to `true` for standalone non-beveled frames.
 */
@Composable
fun Modifier.themedBorder(
    color: Color? = null,
    width: Dp? = null,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
    enforceMinWidth: Boolean = true,
): Modifier {
    val spec = resolveThemedBorderSpec(
        look = LocalLinkpointLook.current,
        color = color,
        width = width,
        shape = shape,
        role = role,
        enforceContrast = enforceContrast,
        allowOnRetroBevel = allowOnRetroBevel,
        containerColor = containerColor,
        enforceMinWidth = enforceMinWidth,
    )
    return if (spec.width > 0.dp) {
        this.border(width = spec.width, color = spec.color, shape = spec.shape)
    } else {
        this
    }
}

/**
 * Draws a look-driven border using an explicit [BorderStroke] (for example from
 * [ResolvedLook.borderStroke] or [ResolvedLook.cardBorder]) and semantic shape
 * ([ThemedSurfaceRole]) unless [shape] is explicitly provided.
 * Positive non-[Color.Transparent] widths are clamped to at least
 * [ResolvedLook.controlBorderWidth] when [enforceMinWidth] is `true`.
 * Active border colors are clamped to at least `3.0:1` against the look's default surfaces
 * and optional [containerColor] unless [enforceContrast] is `false` (for WCAG-exempt disabled
 * states).
 *
 * When [ResolvedLook.usesRetroBevelChrome] is true, flat solid strokes are suppressed
 * unless [allowOnRetroBevel] is `true` or [border] uses a non-solid brush.
 */
@Composable
fun Modifier.themedBorder(
    border: BorderStroke,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
    enforceMinWidth: Boolean = true,
): Modifier {
    val look = LocalLinkpointLook.current
    val resolvedBorder = resolveThemedBorderStroke(
        look = look,
        border = border,
        enforceContrast = enforceContrast,
        allowOnRetroBevel = allowOnRetroBevel,
        containerColor = containerColor,
        enforceMinWidth = enforceMinWidth,
    ) ?: return this
    val resolvedShape = shape ?: resolveThemedBorderShape(look, role)
    return this.border(border = resolvedBorder, shape = resolvedShape)
}

/**
 * Semantic look-driven card surface reading [LocalLinkpointLook] for shape, surface color,
 * WCAG-verified content color, border, elevation, start accent bar (`CAP` / `FLAT` / accented `SOFT`),
 * top hairline rule (`RULE`), and bottom hairline rule (`QUIET`).
 *
 * When [onClick] is supplied, guarantees >= 48dp touch target height and `Role.Button`
 * TalkBack semantics.
 */
@Composable
fun ThemedCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    accentBarColor: Color? = null,
    contentPadding: PaddingValues? = null,
    playInteractionSound: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val parentTonalTier = LocalTonalContainerTier.current
    val parentHostBackdrop = LocalThemedSurfaceBackdropColor.current
    val resolvedShape = shape ?: look.cardShape
    val resolvedContainer = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
    )
    val childTonalTier = resolveThemedSurfaceChildTonalTier(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
        resolvedContainerColor = resolvedContainer,
        parentTonalTier = parentTonalTier,
    )
    val resolvedContentPadding = resolveThemedCardContentPadding(look, contentPadding, resolvedContainer)
    val surfacePolicy = resolveThemedCardSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        containerColor = containerColor,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowRuleBorderRouting = allowRuleBorderRouting,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
    )
    val becomesFrostedHost = look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val nestedInAeroGlossHost = inAeroGlossHost &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
    val becomesAeroGlossHost = look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !nestedInAeroGlossHost &&
        resolvedContainer != Color.Transparent
    val resolvedContent = contentColor ?: if (becomesFrostedHost || nestedInFrostedHost) {
        look.liquidGlassForeground
    } else if ((containerColor == null || resolvedContainer != containerColor) && resolvedContainer != look.cardSurface && resolvedContainer != Color.Transparent) {
        val contrastBg = if (resolvedContainer.alpha < 1f) {
            resolvedContainer.compositeOver(cs.surface)
        } else {
            resolvedContainer
        }
        ColorContrast.ensureMinContrast(
            fg = look.cardContentColor,
            bg = contrastBg,
            minRatio = look.textFloor,
        )
    } else {
        look.cardContentColor
    }
    val accentWidth = look.cardAccentBarWidth
    val resolvedAccentColor = resolveThemedCardAccentBarColor(
        look = look,
        accentBarColor = accentBarColor,
        useDefaultBorder = useDefaultBorder,
        border = border,
        borderColor = borderColor,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    val accentOutlineWidth = look.cardAccentOutlineWidth
    val resolvedAccentOutlineColor = when {
        accentOutlineWidth <= 0.dp || accentBarColor == null || accentBarColor == Color.Transparent -> Color.Transparent
        accentBarColor == Color.Unspecified -> look.cardAccentOutlineColor
        else -> accentBarColor
    }
    val ruleStyle = resolveThemedCardRuleStyle(
        look = look,
        accentBarColor = accentBarColor,
        containerColor = resolvedContainer,
        colorScheme = cs,
        useDefaultBorder = useDefaultBorder,
        border = border,
        borderColor = borderColor,
        allowRuleBorderRouting = allowRuleBorderRouting,
        hostBackdropColor = parentHostBackdrop,
    )
    val topRuleWidth = ruleStyle.topRuleWidth
    val bottomRuleWidth = ruleStyle.bottomRuleWidth
    val ruleColor = ruleStyle.ruleColor

    val asymmetricCornerRadii = resolveThemedSurfaceCornerRadii(resolvedShape)
    val uniformCornerRadius = resolveThemedSurfaceUniformCornerRadius(resolvedShape) ?: layout.cornerMedium
    val effectiveCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.topStart, asymmetricCornerRadii.topEnd)
    } else {
        uniformCornerRadius
    }
    val effectiveBottomCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.bottomStart, asymmetricCornerRadii.bottomEnd)
    } else {
        uniformCornerRadius
    }

    val frostedCardSpec = if (
        becomesFrostedHost &&
        resolvedContainer != Color.Transparent
    ) {
        resolveFrostedSurfaceTreatment(
            resolvedContainer = resolvedContainer,
            isLight = lp.isLight,
            colorScheme = cs,
            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
            rawContentColor = resolvedContent,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
            minTextContrast = look.textFloor,
            minChromeContrast = look.chromeFloor,
        )
    } else {
        null
    }
    val glossedCardSpec = if (
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        resolvedContainer != Color.Transparent
    ) {
        val glossBase = resolveFrutigerAeroGlossBase(resolvedContainer, glassEnabled)
        resolveGlossedSurfaceTreatment(
            resolvedContainer = glossBase,
            colorScheme = cs,
            specularHighlight = ColorContrast.specularHighlightFor(cs, lp),
            rawContentColor = resolvedContent,
            containerAlpha = glossBase.alpha,
            minTextContrast = look.textFloor,
        )
    } else {
        null
    }
    val effectiveCardContent = frostedCardSpec?.contentColor ?: glossedCardSpec?.contentColor ?: resolvedContent
    val clickInteractionSource = if (onClick != null) {
        remember { MutableInteractionSource() }
    } else {
        null
    }
    val isPressed = if (
        clickInteractionSource != null &&
        (look.usesRetroBevelChrome() || look.usesSkeuomorphTactileBevel())
    ) {
        clickInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val cardTreatmentModifier = if (!nestedInFrostedHost && !nestedInAeroGlossHost) {
        Modifier.themedSurfaceTreatment(
            surfaceTreatment = look.surfaceTreatment,
            resolvedContainer = resolvedContainer,
            isLight = lp.isLight,
            colorScheme = cs,
            cornerRadius = effectiveCornerRadius,
            bevelThickness = bevelThicknessFor(look, layout),
            glassEnabled = glassEnabled,
            useShaderBackdrop = surfacePolicy.useShaderBackdrop,
            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
            frostedRimBorderWidth = surfacePolicy.frostedRimBorderWidth,
            glossRimBorderColor = surfacePolicy.glossRimBorderColor,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
            isSharpBevel = LookResolver.isSharpBevel(layout),
            bottomCornerRadius = effectiveBottomCornerRadius,
            drawRim = surfacePolicy.surfaceBorder == null,
            doubleBevel = look.retroControlBevel.doubleBevel,
            bevelRaised = !isPressed,
            cornerRadii = asymmetricCornerRadii,
            minChromeContrast = look.chromeFloor,
        )
    } else {
        Modifier
    }

    val containerContrastColor = resolveThemedContainerContrastColor(
        containerColor = resolvedContainer,
        colorScheme = cs,
    )
    val containerBackgroundColor = if (containerContrastColor != null) resolvedContainer else null
    val effectiveHostBackdrop = resolveEffectiveHostBackdropColor(
        containerColor = resolvedContainer,
        parentBackdropColor = parentHostBackdrop,
        fallbackSurface = cs.surface,
    )
    val drawnAccentColor = resolveThemedCardAccentBarDrawColor(
        accentColor = resolvedAccentColor,
        look = look,
        containerColor = resolvedContainer,
        colorScheme = cs,
        hostBackdropColor = parentHostBackdrop,
        frostedCardSpec = frostedCardSpec,
    )
    val effectiveAccentWidth = if (accentWidth > 0.dp && drawnAccentColor != Color.Transparent) {
        accentWidth
    } else {
        0.dp
    }
    val decorationModifier = Modifier.drawWithContent {
        drawContent()
        if (effectiveAccentWidth > 0.dp && drawnAccentColor != Color.Transparent) {
            val barPx = effectiveAccentWidth.toPx()
            val xOffset = if (layoutDirection == LayoutDirection.Rtl) size.width - barPx else 0f
            drawRect(
                color = drawnAccentColor,
                topLeft = Offset(xOffset, 0f),
                size = Size(barPx, size.height),
            )
        }
        if (accentOutlineWidth > 0.dp && resolvedAccentOutlineColor != Color.Transparent) {
            val strokePx = accentOutlineWidth.toPx()
            val halfStroke = strokePx / 2f
            val insetWidth = (size.width - strokePx).coerceAtLeast(0f)
            val insetHeight = (size.height - strokePx).coerceAtLeast(0f)
            if (insetWidth > 0f && insetHeight > 0f) {
                val radiusPx = (layout.cornerMedium.toPx() - halfStroke).coerceAtLeast(0f)
                drawRoundRect(
                    color = resolvedAccentOutlineColor,
                    topLeft = Offset(halfStroke, halfStroke),
                    size = Size(insetWidth, insetHeight),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = strokePx),
                )
            }
        }
        if (topRuleWidth > 0.dp) {
            val rulePx = topRuleWidth.toPx()
            drawRect(
                color = ruleColor,
                topLeft = Offset.Zero,
                size = Size(size.width, rulePx),
            )
        }
        if (bottomRuleWidth > 0.dp) {
            val rulePx = bottomRuleWidth.toPx()
            drawRect(
                color = ruleColor,
                topLeft = Offset(0f, size.height - rulePx),
                size = Size(size.width, rulePx),
            )
        }
    }

    val body: @Composable () -> Unit = {
        FrostedSurfaceContentTheme(frostedSpec = frostedCardSpec, colorScheme = cs) {
            GlossedSurfaceContentTheme(glossedSpec = glossedCardSpec, colorScheme = cs) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(cardTreatmentModifier)
                        .then(decorationModifier)
                        .padding(start = effectiveAccentWidth)
                        .padding(resolvedContentPadding),
                ) {
                    when {
                        becomesFrostedHost -> {
                            CompositionLocalProvider(
                                LocalFrostedBackdropHost provides true,
                                LocalContentColor provides effectiveCardContent,
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }

                        becomesAeroGlossHost -> {
                            CompositionLocalProvider(
                                LocalAeroGlossHost provides true,
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }

                        else -> {
                            CompositionLocalProvider(
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }
                    }
                }
            }
        }
    }

    if (onClick != null && clickInteractionSource != null) {
        val performUiAudio = rememberUiAudioPerformer()
        CompositionLocalProvider(LocalFocusRingShape provides resolvedShape) {
            // ui-audio-primitive: ThemedClickableSurface wraps clickable Surface with UI audio
            Surface(
                onClick = {
                    if (playInteractionSound) {
                        performUiAudio(UiInteractionSound.BUTTON_TAP)
                    }
                    onClick()
                },
                modifier = modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedInteractiveState(interactionSource = clickInteractionSource, shape = resolvedShape)
                    .linkpointFocusRingIndicator(clickInteractionSource)
                    .semantics { role = Role.Button },
                shape = resolvedShape,
                color = surfacePolicy.surfaceColor,
                contentColor = effectiveCardContent,
                tonalElevation = surfacePolicy.tonalElevation,
                shadowElevation = surfacePolicy.shadowElevation,
                border = surfacePolicy.surfaceBorder,
                interactionSource = clickInteractionSource,
                content = {
                    CompositionLocalProvider(LocalFocusRingShape provides look.tileShape) {
                        body()
                    }
                },
            )
        }
    } else {
        Surface(
            modifier = modifier,
            shape = resolvedShape,
            color = surfacePolicy.surfaceColor,
            contentColor = effectiveCardContent,
            tonalElevation = surfacePolicy.tonalElevation,
            shadowElevation = surfacePolicy.shadowElevation,
            border = surfacePolicy.surfaceBorder,
            content = body,
        )
    }
}

/**
 * Focus-ring-aware, look-driven wrapper around Material 3 clickable [Surface].
 *
 * Resolves shape, container/content colors, border, elevation, and backdrop policy through
 * [resolveThemedSurfacePolicy] (defaulting to [ThemedSurfaceRole.TILE]) and applies
 * [Modifier.themedSurfaceTreatment] for `BEVEL`, `GLOSS`, and `FROSTED` layout packs.
 * Wires a shared [MutableInteractionSource] into both clickable [Surface] and
 * [Modifier.linkpointFocusRingIndicator] while preserving disabled-state dimming,
 * >= 48.dp touch targets, and [LocalFocusRingShape] scoping (WCAG 2.2 SC 2.4.7, 1.4.11, 2.4.13).
 */
@Composable
fun ThemedClickableSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: ThemedSurfaceRole = ThemedSurfaceRole.TILE,
    shape: Shape? = null,
    color: Color? = null,
    contentColor: Color? = null,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    allowBorderlessInBrutalist: Boolean = false,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    applySurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    allowTacticalFrame: Boolean = true,
    showTacticalChevronNotches: Boolean = false,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val parentTonalTier = LocalTonalContainerTier.current
    val parentHostBackdrop = LocalThemedSurfaceBackdropColor.current
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isPressed = if (look.usesSkeuomorphTactileBevel() || look.usesRetroBevelChrome()) {
        resolvedInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val (style, surfacePolicy) = resolveThemedSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        role = role,
        shape = shape,
        containerColor = color,
        contentColor = contentColor,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = applySurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
        allowTacticalFrame = allowTacticalFrame,
    )
    val childTonalTier = resolveThemedSurfaceChildTonalTier(
        look = look,
        colorScheme = cs,
        role = role,
        containerColor = color,
        resolvedContainerColor = style.containerColor,
        parentTonalTier = parentTonalTier,
    )
    val ruleStyle = resolveThemedSurfaceRuleStyle(
        look = look,
        role = role,
        useDefaultBorder = useDefaultBorder,
        border = border,
        borderColor = borderColor,
        containerColor = style.containerColor,
        colorScheme = cs,
        allowRuleBorderRouting = allowRuleBorderRouting,
        hostBackdropColor = parentHostBackdrop,
    )
    val ruleDecorationModifier = Modifier.themedSurfaceRuleDecoration(ruleStyle)
    val becomesFrostedHost = applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val nestedInAeroGlossHost = inAeroGlossHost &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
    val effectiveContentColor = if (contentColor == null && (becomesFrostedHost || nestedInFrostedHost)) {
        look.liquidGlassForeground
    } else {
        style.contentColor
    }
    val resolvedTreatmentContainer = resolveThemedClickableSurfaceColors(
        enabled = enabled,
        color = style.containerColor,
        contentColor = effectiveContentColor,
        border = null,
        highContrast = highContrast,
        surfaceColor = cs.surface,
    ).containerColor
    val becomesAeroGlossHost = applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !nestedInAeroGlossHost &&
        resolvedTreatmentContainer != Color.Transparent
    val frostedClickableSpec = if (
        !nestedInFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled &&
        resolvedTreatmentContainer != Color.Transparent &&
        (becomesFrostedHost || !applySurfaceTreatment)
    ) {
        resolveFrostedSurfaceTreatment(
            resolvedContainer = resolvedTreatmentContainer,
            isLight = lp.isLight,
            colorScheme = cs,
            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
            rawContentColor = effectiveContentColor,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
            minTextContrast = look.textFloor,
            minChromeContrast = look.chromeFloor,
        )
    } else {
        null
    }
    val glossedClickableSpec = if (
        applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        resolvedTreatmentContainer != Color.Transparent
    ) {
        val glossBase = resolveFrutigerAeroGlossBase(resolvedTreatmentContainer, glassEnabled)
        resolveGlossedSurfaceTreatment(
            resolvedContainer = glossBase,
            colorScheme = cs,
            specularHighlight = ColorContrast.specularHighlightFor(cs, lp),
            rawContentColor = effectiveContentColor,
            containerAlpha = glossBase.alpha,
            minTextContrast = look.textFloor,
        )
    } else {
        null
    }
    val resolvedSurfaceColors = resolveThemedSurfaceColorsForBackdrop(
        enabled = enabled,
        surfaceColor = surfacePolicy.surfaceColor,
        contentColor = frostedClickableSpec?.contentColor ?: glossedClickableSpec?.contentColor ?: effectiveContentColor,
        border = surfacePolicy.surfaceBorder,
        highContrast = highContrast,
        resolvedTreatmentContainer = resolvedTreatmentContainer,
        fallbackSurface = cs.surface,
    )
    val cornerGeometry = resolveThemedSurfaceCornerGeometry(
        shape = style.shape,
        role = role,
        layout = layout,
    )
    val containerContrastColor = resolveThemedContainerContrastColor(
        containerColor = style.containerColor,
        colorScheme = cs,
    )
    val containerBackgroundColor = if (containerContrastColor != null) style.containerColor else null
    val sizedModifier = modifier
        .themedClickableSurfaceInteractiveModifier(
            look = look,
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = style.shape,
            stateTokens = stateTokens,
        )
        .themedViewportOverlayTacticalFrame(
            look = look,
            layout = layout,
            role = role,
            allowTacticalFrame = allowTacticalFrame,
            showTacticalChevronNotches = showTacticalChevronNotches,
            containerColor = resolvedTreatmentContainer,
            colorScheme = cs,
            cornerGeometry = cornerGeometry,
            highContrast = highContrast,
        )

    CompositionLocalProvider(LocalFocusRingShape provides style.shape) {
        // ui-audio-primitive: ThemedClickableCard wraps clickable Surface with UI audio
        Surface(
            onClick = {
                if (playInteractionSound) {
                    performUiAudio(UiInteractionSound.BUTTON_TAP)
                }
                onClick()
            },
            modifier = sizedModifier,
            enabled = enabled,
            shape = style.shape,
            color = resolvedSurfaceColors.containerColor,
            contentColor = resolvedSurfaceColors.contentColor,
            tonalElevation = surfacePolicy.tonalElevation,
            shadowElevation = surfacePolicy.shadowElevation,
            border = resolvedSurfaceColors.border,
            interactionSource = resolvedInteractionSource,
            content = {
                val treatmentModifier = if (applySurfaceTreatment && !nestedInFrostedHost && !nestedInAeroGlossHost) {
                    Modifier.themedSurfaceTreatment(
                        surfaceTreatment = look.surfaceTreatment,
                        resolvedContainer = resolvedTreatmentContainer,
                        isLight = lp.isLight,
                        colorScheme = cs,
                        cornerRadius = cornerGeometry.effectiveCornerRadius,
                        bevelThickness = bevelThicknessFor(look, layout),
                        glassEnabled = glassEnabled,
                        useShaderBackdrop = surfacePolicy.useShaderBackdrop,
                        frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
                        frostedRimBorderWidth = surfacePolicy.frostedRimBorderWidth,
                        glossRimBorderColor = surfacePolicy.glossRimBorderColor,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        isSharpBevel = LookResolver.isSharpBevel(layout),
                        bottomCornerRadius = cornerGeometry.effectiveBottomCornerRadius,
                        drawRim = resolvedSurfaceColors.border == null,
                        cornerRadii = cornerGeometry.asymmetricCornerRadii,
                        doubleBevel = look.retroControlBevel.doubleBevel,
                        bevelRaised = !isPressed,
                        enabled = enabled,
                        minChromeContrast = look.chromeFloor,
                    )
                } else {
                    Modifier
                }
                Box(
                    modifier = treatmentModifier
                        .then(ruleDecorationModifier)
                        .then(if (contentPadding != null) Modifier.padding(contentPadding) else Modifier),
                    propagateMinConstraints = true,
                ) {
                    FrostedSurfaceContentTheme(frostedSpec = frostedClickableSpec, colorScheme = cs) {
                        GlossedSurfaceContentTheme(glossedSpec = glossedClickableSpec, colorScheme = cs) {
                            val effectiveHostBackdrop = resolveEffectiveHostBackdropColor(
                                containerColor = resolvedTreatmentContainer,
                                parentBackdropColor = parentHostBackdrop,
                                fallbackSurface = cs.surface,
                            )
                            when {
                                becomesFrostedHost -> {
                                    CompositionLocalProvider(
                                        LocalFrostedBackdropHost provides true,
                                        LocalContentColor provides resolvedSurfaceColors.contentColor,
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }

                                becomesAeroGlossHost -> {
                                    CompositionLocalProvider(
                                        LocalAeroGlossHost provides true,
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }

                                else -> {
                                    CompositionLocalProvider(
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}
