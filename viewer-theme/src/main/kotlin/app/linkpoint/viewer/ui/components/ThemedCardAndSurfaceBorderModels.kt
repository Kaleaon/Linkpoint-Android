package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.TonalSurfaceTier
import app.linkpoint.viewer.theme.isContrastExemptBorder
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier

fun resolveThemedSurfaceContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    role: ThemedSurfaceRole,
    containerColor: Color?,
    allowNeutralCardFillNormalization: Boolean = true,
    parentTonalTier: TonalSurfaceTier = TonalSurfaceTier.BASE,
): Color {
    val defaultContainer = when (role) {
        ThemedSurfaceRole.CARD -> if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            resolveSteppedTonalCardContainerColor(look, colorScheme, parentTonalTier)
        } else {
            look.cardSurface
        }

        ThemedSurfaceRole.TILE -> if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            resolveSteppedTonalTileContainerColor(look, colorScheme, parentTonalTier)
        } else {
            look.tileSurface
        }

        ThemedSurfaceRole.BADGE -> if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            resolveSteppedTonalBadgeContainerColor(look, colorScheme, parentTonalTier)
        } else {
            look.sectionSurface
        }

        ThemedSurfaceRole.PANEL -> look.panelSurface

        ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.viewportOverlaySurface
    }
    if (containerColor == null) return defaultContainer
    if (
        allowNeutralCardFillNormalization &&
        (role == ThemedSurfaceRole.CARD || role == ThemedSurfaceRole.TILE || role == ThemedSurfaceRole.BADGE) &&
        containerColor.alpha == 1f &&
        isNeutralSurfaceRoleColor(containerColor, colorScheme) &&
        !isSemanticContainerRoleColor(containerColor, colorScheme)
    ) {
        val isEligibleRuleOrQuietRole = when (look.look.card) {
            CardStyle.RULE -> role == ThemedSurfaceRole.CARD || role == ThemedSurfaceRole.TILE
            CardStyle.QUIET -> role == ThemedSurfaceRole.CARD || (!look.highContrast && role == ThemedSurfaceRole.TILE)
            else -> false
        }
        val isRuleOrQuietDefaultContainer = defaultContainer == Color.Transparent ||
            (look.highContrast && defaultContainer == colorScheme.surface.copy(alpha = 1f))
        if (isEligibleRuleOrQuietRole && isRuleOrQuietDefaultContainer) {
            return defaultContainer
        }
        if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            val nonMatchingFallback = if (parentTonalTier == TonalSurfaceTier.BASE) {
                TonalSurfaceTier.HIGHEST
            } else {
                TonalSurfaceTier.BASE
            }
            val callerTier = resolveTonalSurfaceTier(
                containerColor = containerColor,
                colorScheme = colorScheme,
                fallback = nonMatchingFallback,
            )
            if (callerTier == parentTonalTier) {
                return defaultContainer
            }
        }
    }
    if (
        look.usesWireframeChromePolicy &&
        containerColor != Color.Transparent &&
        containerColor != Color.Unspecified &&
        containerColor.alpha > 0f &&
        containerColor.alpha < 1f
    ) {
        val opaqueBackdrop = if (
            defaultContainer != Color.Transparent &&
            defaultContainer != Color.Unspecified &&
            defaultContainer.alpha > 0f
        ) {
            defaultContainer.copy(alpha = 1f)
        } else {
            colorScheme.surface.copy(alpha = 1f)
        }
        return ColorContrast.compositeOver(containerColor, opaqueBackdrop).copy(alpha = 1f)
    }
    return containerColor
}

fun shouldRouteExplicitCardBorderToRule(
    look: ResolvedLook,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
): Boolean = useDefaultBorder &&
    allowRuleBorderRouting &&
    (look.cardTopRuleWidth > 0.dp || look.cardBottomRuleWidth > 0.dp) &&
    border?.brush is SolidColor

fun shouldRouteCardBorderColorToRule(
    look: ResolvedLook,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
): Boolean {
    if (!useDefaultBorder || !allowRuleBorderRouting) return false
    if (shouldRouteExplicitCardBorderToRule(look, useDefaultBorder, border, allowRuleBorderRouting)) {
        return true
    }
    return border == null && (look.cardTopRuleWidth > 0.dp || look.cardBottomRuleWidth > 0.dp)
}

fun shouldSuppressFlatSurfaceBorder(
    look: ResolvedLook,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
): Boolean = useDefaultBorder &&
    allowRuleBorderRouting &&
    look.look.card == CardStyle.FLAT &&
    !look.highContrast &&
    (border == null || border.brush is SolidColor)

fun shouldSuppressTonalSurfaceBorder(
    look: ResolvedLook,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
): Boolean = useDefaultBorder &&
    allowRuleBorderRouting &&
    look.look.card == CardStyle.TONAL &&
    !look.highContrast &&
    (border == null || border.brush is SolidColor)

internal fun isSemanticSharpBevelBorderColor(
    color: Color?,
    colorScheme: ColorScheme?,
    look: ResolvedLook? = null,
): Boolean {
    if (color == null || color == Color.Transparent || color == Color.Unspecified || color.alpha <= 0f) {
        return false
    }
    val opaqueCandidate = color.copy(alpha = 1f)
    val outline = colorScheme?.outline ?: look?.neutralOutlineColor ?: Color.Unspecified
    val outlineVariant = colorScheme?.outlineVariant ?: look?.neutralOutlineVariantColor ?: Color.Unspecified
    val isNeutralOutline = (
        outline != Color.Unspecified &&
            outline.alpha > 0f &&
            opaqueCandidate == outline.copy(alpha = 1f)
        ) || (
        outlineVariant != Color.Unspecified &&
            outlineVariant.alpha > 0f &&
            opaqueCandidate == outlineVariant.copy(alpha = 1f)
        )
    return !isNeutralOutline
}

fun shouldSuppressSharpBevelSurfaceBorder(
    look: ResolvedLook,
    useDefaultBorder: Boolean = true,
    border: BorderStroke?,
    containerColor: Color,
    allowSurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    borderColor: Color? = null,
    colorScheme: ColorScheme? = null,
): Boolean {
    if (
        !useDefaultBorder ||
        !allowSurfaceTreatment ||
        !allowRuleBorderRouting ||
        !LookResolver.isSharpBevel(look) ||
        look.surfaceTreatment != SurfaceTreatment.BEVEL ||
        containerColor == Color.Transparent
    ) {
        return false
    }
    if (border != null) {
        val solidColor = (border.brush as? SolidColor)?.value ?: return false
        return !isSemanticSharpBevelBorderColor(
            color = solidColor,
            colorScheme = colorScheme,
            look = look,
        )
    }
    if (borderColor != null) {
        return !isSemanticSharpBevelBorderColor(
            color = borderColor,
            colorScheme = colorScheme,
            look = look,
        )
    }
    return true
}

fun shouldSuppressSurfaceRoleBorder(
    look: ResolvedLook,
    role: ThemedSurfaceRole,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
    containerColor: Color = Color.Unspecified,
    allowSurfaceTreatment: Boolean = true,
    borderColor: Color? = null,
    colorScheme: ColorScheme? = null,
): Boolean {
    if (shouldSuppressSharpBevelSurfaceBorder(
            look = look,
            useDefaultBorder = useDefaultBorder,
            border = border,
            containerColor = containerColor,
            allowSurfaceTreatment = allowSurfaceTreatment,
            allowRuleBorderRouting = allowRuleBorderRouting,
            borderColor = borderColor,
            colorScheme = colorScheme,
        )
    ) {
        return true
    }
    return when (role) {
        ThemedSurfaceRole.CARD ->
            shouldRouteCardBorderColorToRule(look, useDefaultBorder, border, allowRuleBorderRouting) ||
                shouldSuppressTonalSurfaceBorder(look, useDefaultBorder, border, allowRuleBorderRouting)

        ThemedSurfaceRole.TILE ->
            shouldRouteCardBorderColorToRule(look, useDefaultBorder, border, allowRuleBorderRouting) ||
                shouldSuppressTonalSurfaceBorder(look, useDefaultBorder, border, allowRuleBorderRouting)

        ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL ->
            shouldSuppressTonalSurfaceBorder(look, useDefaultBorder, border, allowRuleBorderRouting)

        ThemedSurfaceRole.VIEWPORT_OVERLAY -> false
    }
}

/**
 * Resolves an accent [BorderStroke] for a floating viewport overlay banner from [look], [color],
 * and [width]. Returns `null` for borderless [CardStyle.TONAL] packs when
 * [ResolvedLook.viewportOverlayBorder] is `null` (normal contrast), while preserving a
 * contrast-checked [ResolvedLook.borderStroke] in high contrast, explicit tonal overrides, and all
 * non-tonal packs.
 */
fun resolveViewportOverlayAccentBorder(
    look: ResolvedLook,
    color: Color,
    width: Dp = look.controlBorderWidth,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && look.viewportOverlayBorder == null) {
    null
} else {
    look.borderStroke(color = color, width = width)
}

fun resolveThemedCardAccentBarColor(
    look: ResolvedLook,
    accentBarColor: Color? = null,
    useDefaultBorder: Boolean = true,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    allowRuleBorderRouting: Boolean = true,
): Color {
    if (accentBarColor != null) return accentBarColor
    if (shouldSuppressFlatSurfaceBorder(look, useDefaultBorder, border, allowRuleBorderRouting)) {
        val routedSolidBorderColor = (border?.brush as? SolidColor)?.value
            ?.takeIf { it != Color.Transparent && it != Color.Unspecified && it.alpha > 0f }
        val routedBorderColor = borderColor
            ?.takeIf { it != Color.Transparent && it != Color.Unspecified && it.alpha > 0f }
        val routedColor = routedSolidBorderColor ?: routedBorderColor
        if (routedColor != null) return routedColor
    }
    return look.cardAccentBarColor
}

private fun resolveContainerAwareCallerBorder(
    look: ResolvedLook,
    border: BorderStroke?,
    borderColor: Color?,
    resolvedContainerColor: Color,
    hasExplicitContainerColor: Boolean,
): BorderStroke? = when {
    // A prebuilt stroke expresses caller intent, including deliberate disabled-state contrast opt-outs.
    border != null -> border

    borderColor != null -> look.borderStroke(
        color = borderColor,
        containerColor = resolvedContainerColor,
        clampOpaque = hasExplicitContainerColor,
    )

    else -> null
}

fun resolveThemedCardSurfacePolicy(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    containerColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    allowRuleBorderRouting: Boolean = true,
    inFrostedHost: Boolean = false,
    inAeroGlossHost: Boolean = false,
    allowNeutralCardFillNormalization: Boolean = true,
    parentTonalTier: TonalSurfaceTier = TonalSurfaceTier.BASE,
): ThemedCardSurfacePolicy {
    val resolvedContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = colorScheme,
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
    )
    val hasExplicitContainerColor = containerColor != null && resolvedContainerColor == containerColor
    val isSharpBevel = LookResolver.isSharpBevel(look)
    val suppressCallerBorder = shouldRouteCardBorderColorToRule(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    ) || shouldSuppressFlatSurfaceBorder(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    ) || shouldSuppressTonalSurfaceBorder(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    ) || shouldSuppressSharpBevelSurfaceBorder(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        containerColor = resolvedContainerColor,
        allowSurfaceTreatment = true,
        allowRuleBorderRouting = allowRuleBorderRouting,
        borderColor = borderColor,
        colorScheme = colorScheme,
    )
    val rawCallerBorder = if (suppressCallerBorder) {
        null
    } else {
        val contrastContainer = when {
            resolvedContainerColor == Color.Transparent -> colorScheme.surface
            resolvedContainerColor.alpha < 1f -> ColorContrast.compositeOver(resolvedContainerColor, colorScheme.surface)
            else -> resolvedContainerColor
        }
        val clampSharpBevel = isSharpBevel &&
            look.surfaceTreatment == SurfaceTreatment.BEVEL &&
            resolvedContainerColor != Color.Transparent
        val resolved = resolveContainerAwareCallerBorder(
            look = look,
            border = border,
            borderColor = borderColor,
            resolvedContainerColor = if (clampSharpBevel) contrastContainer else resolvedContainerColor,
            hasExplicitContainerColor = hasExplicitContainerColor || clampSharpBevel,
        )
        if (clampSharpBevel && resolved != null && border != null && !isContrastExemptBorder(resolved)) {
            val solidColor = (resolved.brush as? SolidColor)?.value
            if (solidColor != null) {
                val clampedColor = look.resolveInteractiveBorderColor(
                    color = solidColor,
                    containerColor = contrastContainer,
                    clampOpaque = true,
                )
                if (clampedColor != solidColor || resolved.width < look.controlBorderWidth) {
                    look.borderStroke(
                        color = clampedColor,
                        width = resolved.width,
                        enforceContrast = false,
                    )
                } else {
                    resolved
                }
            } else {
                resolved
            }
        } else {
            resolved
        }
    }
    val callerBorder = rawCallerBorder
    return resolveThemedSurfaceBackdropPolicy(
        highContrast = look.highContrast,
        surfaceTreatment = look.surfaceTreatment,
        colorScheme = colorScheme,
        glassEnabled = glassEnabled,
        resolvedContainerColor = resolvedContainerColor,
        defaultBorder = look.cardBorder,
        callerBorder = callerBorder,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = resolveThemedSurfaceTonalElevation(
            look = look,
            styleElevation = look.cardTonalElevation,
            tonalElevation = tonalElevation,
            useShaderBackdrop = false,
        ),
        shadowElevation = resolveThemedSurfaceShadowElevation(
            look = look,
            styleElevation = look.cardShadowElevation,
            shadowElevation = shadowElevation,
            useShaderBackdrop = false,
        ),
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
        isSharpBevel = LookResolver.isSharpBevel(look),
        allowRuleBorderRouting = allowRuleBorderRouting,
        minTextContrast = look.textFloor,
        minChromeContrast = look.chromeFloor,
        chromeProfile = look.chromeProfile,
    )
}

/**
 * Returns `true` when [SurfaceCornerFrame.STARGATE_TACTICAL_FRAME] owns the outer border of a
 * [ThemedSurfaceRole.VIEWPORT_OVERLAY] surface so callers suppress the flat outer `Surface` stroke
 * and draw chamfered Stargate tactical brackets instead.
 */
fun shouldUseStargateViewportOverlayTacticalFrame(
    look: ResolvedLook,
    role: ThemedSurfaceRole,
    allowTacticalFrame: Boolean = true,
    containerColor: Color = Color.Unspecified,
): Boolean = allowTacticalFrame &&
    role == ThemedSurfaceRole.VIEWPORT_OVERLAY &&
    containerColor != Color.Transparent &&
    look.toolPanelChrome.frameOwnsOuterBorder &&
    look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME

/**
 * Returns `true` when [SurfaceCornerFrame.PIP_BOY_BRACKETS] should draw CRT corner brackets
 * on a [ThemedSurfaceRole.VIEWPORT_OVERLAY] surface while retaining its flat outer border.
 */
fun shouldUsePipBoyViewportOverlayBrackets(
    look: ResolvedLook,
    role: ThemedSurfaceRole,
    allowTacticalFrame: Boolean = true,
    containerColor: Color = Color.Unspecified,
): Boolean = allowTacticalFrame &&
    role == ThemedSurfaceRole.VIEWPORT_OVERLAY &&
    containerColor != Color.Transparent &&
    look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.PIP_BOY_BRACKETS

fun resolveThemedSurfacePolicy(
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
    allowBorderlessInBrutalist: Boolean = false,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    allowSurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    inFrostedHost: Boolean = false,
    inAeroGlossHost: Boolean = false,
    allowNeutralCardFillNormalization: Boolean = true,
    parentTonalTier: TonalSurfaceTier = TonalSurfaceTier.BASE,
    allowTacticalFrame: Boolean = true,
): Pair<ThemedSurfaceStyle, ThemedSurfaceBackdropPolicy> {
    val resolvedContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = colorScheme,
        role = role,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
    )
    val hasExplicitContainerColor = containerColor != null && resolvedContainerColor == containerColor
    val suppressCallerBorder = shouldSuppressSurfaceRoleBorder(
        look = look,
        role = role,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
        containerColor = resolvedContainerColor,
        allowSurfaceTreatment = allowSurfaceTreatment,
        borderColor = borderColor,
        colorScheme = colorScheme,
    )
    val effectiveBorder = if (suppressCallerBorder) {
        null
    } else {
        resolveContainerAwareCallerBorder(
            look = look,
            border = border,
            borderColor = borderColor,
            resolvedContainerColor = resolvedContainerColor,
            hasExplicitContainerColor = hasExplicitContainerColor,
        )
    }
    val style = resolveThemedSurfaceStyle(
        look = look,
        colorScheme = colorScheme,
        role = role,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = effectiveBorder,
        useDefaultBorder = useDefaultBorder,
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = allowSurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
    )
    val defaultBorder = when (role) {
        ThemedSurfaceRole.PANEL -> look.panelBorder
        ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.viewportOverlayBorder
        ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> look.cardBorder
    }
    val resolvedTonalElevation = resolveThemedSurfaceTonalElevation(
        look = look,
        styleElevation = style.tonalElevation,
        tonalElevation = tonalElevation,
        useShaderBackdrop = false,
    )
    val resolvedShadowElevation = resolveThemedSurfaceShadowElevation(
        look = look,
        styleElevation = style.shadowElevation,
        shadowElevation = shadowElevation,
        useShaderBackdrop = false,
    )
    val policy = resolveThemedSurfaceBackdropPolicy(
        highContrast = look.highContrast,
        surfaceTreatment = if (allowSurfaceTreatment) look.surfaceTreatment else SurfaceTreatment.STANDARD,
        colorScheme = colorScheme,
        glassEnabled = glassEnabled,
        resolvedContainerColor = style.containerColor,
        defaultBorder = defaultBorder,
        callerBorder = if (effectiveBorder != null) style.border else null,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = resolvedTonalElevation,
        shadowElevation = resolvedShadowElevation,
        minBackdropAlpha = 0.7f,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
        isSharpBevel = LookResolver.isSharpBevel(look),
        allowRuleBorderRouting = allowRuleBorderRouting,
        minTextContrast = look.textFloor,
        minChromeContrast = look.chromeFloor,
        chromeProfile = look.chromeProfile,
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
    )
    val effectivePolicy = if (
        shouldUseStargateViewportOverlayTacticalFrame(
            look = look,
            role = role,
            allowTacticalFrame = allowTacticalFrame,
            containerColor = style.containerColor,
        )
    ) {
        policy.copy(surfaceBorder = null)
    } else {
        policy
    }
    return style to effectivePolicy
}
