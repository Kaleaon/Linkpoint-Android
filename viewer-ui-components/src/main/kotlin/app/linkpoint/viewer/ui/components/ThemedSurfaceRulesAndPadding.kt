package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook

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
    suppressTopRule: Boolean = false,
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
    val topWidth = if (suppressTopRule) 0.dp else look.cardTopRuleWidth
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

fun Modifier.drawStartAccentBar(
    width: Dp,
    color: Color,
): Modifier = if (width > 0.dp && color != Color.Transparent && color != Color.Unspecified && color.alpha > 0f) {
    drawWithContent {
        drawContent()
        val barPx = width.toPx()
        if (barPx > 0f) {
            val xOffset = if (layoutDirection == LayoutDirection.Rtl) size.width - barPx else 0f
            drawRect(
                color = color,
                topLeft = Offset(xOffset, 0f),
                size = Size(barPx, size.height),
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
