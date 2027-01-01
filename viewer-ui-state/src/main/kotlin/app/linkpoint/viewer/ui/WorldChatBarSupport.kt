package app.linkpoint.viewer.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.NearbyChatToastBorderPolicy
import app.linkpoint.viewer.theme.NearbyChatToastChromeStyle
import app.linkpoint.viewer.theme.NearbyChatToastSurfacePolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ResolvedMotionTokens
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.WorldChatBarChromeStyle
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.hudRecessedOverlayContentColor
import app.linkpoint.viewer.ui.components.MacAquaGelStyle
import app.linkpoint.viewer.ui.components.macAquaGelColorStops
import app.linkpoint.viewer.ui.components.macAquaGelSpecularPeak
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle

/**
 * A single auto-fading nearby local chat line queued for the collapsed `WorldChatBar` overlay.
 */
data class NearbyChatToastItem(
    val entry: ChatEntry,
    val expiresAtMs: Long,
)

/**
 * Pure visibility gate for the auto-fading nearby chat overlay strip.
 * Hides immediately when the mini-feed is open, a command error banner is visible, or no toasts remain.
 */
fun shouldShowNearbyChatOverlay(
    showFeed: Boolean,
    commandError: String?,
    activeToasts: List<NearbyChatToastItem>,
): Boolean = !showFeed && commandError == null && activeToasts.isNotEmpty()

fun resolveNearbyChatOverlayEnterTransition(reducedMotion: Boolean): EnterTransition = if (reducedMotion) EnterTransition.None else fadeIn() + expandVertically(expandFrom = Alignment.Bottom)

fun resolveNearbyChatOverlayExitTransition(reducedMotion: Boolean): ExitTransition = if (reducedMotion) ExitTransition.None else fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)

fun resolveNearbyChatOverlayEnterTransition(motion: ResolvedMotionTokens): EnterTransition = if (motion.isMotionCollapsed) {
    EnterTransition.None
} else {
    fadeIn(animationSpec = motion.fadeInSpec()) + expandVertically(
        animationSpec = motion.reflowSpec(),
        expandFrom = Alignment.Bottom,
    )
}

fun resolveNearbyChatOverlayExitTransition(motion: ResolvedMotionTokens): ExitTransition = if (motion.isMotionCollapsed) {
    ExitTransition.None
} else {
    fadeOut(animationSpec = motion.fadeOutSpec()) + shrinkVertically(
        animationSpec = motion.toggleSlideSpec(),
        shrinkTowards = Alignment.Bottom,
    )
}

data class WorldChatBarSurfaceConfig(
    val shape: Shape,
    val containerColor: Color,
    val border: BorderStroke?,
    val applySurfaceTreatment: Boolean,
    val contentColor: Color?,
    val liquidGlassBorderColor: Color?,
)

fun resolveWorldChatBarSurfaceConfig(
    navChrome: NavChrome,
    look: ResolvedLook,
    inputFocused: Boolean,
    glassEnabled: Boolean,
    colorScheme: ColorScheme? = null,
    recessed: Boolean = false,
    extra: LinkpointColors? = null,
    highContrast: Boolean = false,
): WorldChatBarSurfaceConfig {
    if (recessed && colorScheme != null) {
        val recessedColors = colorScheme.hudRecessedOverlayColors(
            look = look,
            glassEnabled = glassEnabled,
        )
        val shape = when {
            worldChatBarUsesTopPivotChrome(navChrome) -> RectangleShape
            navChrome == NavChrome.FRUTIGER_AERO -> look.panelShape
            else -> look.inputShape
        }
        return WorldChatBarSurfaceConfig(
            shape = shape,
            containerColor = recessedColors.surface,
            border = look.borderStroke(
                color = recessedColors.border,
                width = look.hudOverlayBorderWidth,
            ),
            applySurfaceTreatment = false,
            contentColor = recessedColors.content,
            liquidGlassBorderColor = null,
        )
    }
    val defaultBorder = if (
        navChrome == NavChrome.WINAMP_CLASSIC || navChrome == NavChrome.WIN95_CLASSIC
    ) {
        look.borderStroke(Color.Transparent, width = 0.5.dp)
    } else {
        look.borderStroke(
            color = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
        )
    }
    val isFrostedGlassChrome = navChrome == NavChrome.LIQUID_GLASS ||
        navChrome == NavChrome.ORBITAL_HUD ||
        navChrome == NavChrome.BOTTOM_DOCK ||
        navChrome == NavChrome.PSP_XMB
    val effectiveHighContrast = highContrast || look.highContrast
    val isFrostedGlassBarActive = isFrostedGlassChrome && glassEnabled && !effectiveHighContrast
    val shape = when {
        worldChatBarUsesTopPivotChrome(navChrome) -> RectangleShape
        isFrostedGlassBarActive && navChrome != NavChrome.PSP_XMB -> CircleShape
        navChrome == NavChrome.FRUTIGER_AERO -> look.panelShape
        else -> look.inputShape
    }
    val rawContainerColor = when {
        isFrostedGlassBarActive -> Color.Transparent

        navChrome == NavChrome.M3_EXPRESSIVE -> look.panelSurface.copy(alpha = 1f)

        (
            isFrostedGlassChrome ||
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                look.surfaceTreatment == SurfaceTreatment.GLOSS
            ) && !glassEnabled ->
            look.panelSurface.copy(alpha = 1f)

        isFrostedGlassChrome && effectiveHighContrast ->
            look.panelSurface.copy(alpha = 1f)

        else -> look.panelSurface
    }
    val containerColor = if (
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        highContrast &&
        colorScheme != null
    ) {
        resolveWorldChatBarGlossSurfaceColor(
            base = rawContainerColor,
            colorScheme = colorScheme,
            extra = extra,
            highContrast = true,
        )
    } else {
        rawContainerColor
    }
    val border = when {
        isFrostedGlassBarActive -> null

        navChrome == NavChrome.STARGATE_COMMAND || navChrome == NavChrome.LEFT_RAIL -> null

        navChrome == NavChrome.FRUTIGER_AERO &&
            glassEnabled &&
            !inputFocused &&
            !effectiveHighContrast &&
            look.surfaceTreatment == SurfaceTreatment.GLOSS -> null

        navChrome == NavChrome.M3_EXPRESSIVE && !inputFocused && !highContrast && !look.highContrast -> null

        navChrome == NavChrome.SKEUOMORPH -> look.borderStroke(
            color = if (inputFocused) look.inputFocusedBorder else look.controlBorder,
            width = look.controlBorderWidth.coerceAtLeast(1.dp),
        )

        else -> defaultBorder
    }
    val applySurfaceTreatment = !isFrostedGlassBarActive &&
        navChrome != NavChrome.SKEUOMORPH
    val contentColor = if (isFrostedGlassBarActive) look.liquidGlassForeground else null
    val liquidGlassBorderColor = if (isFrostedGlassBarActive && inputFocused) {
        look.inputFocusedBorder
    } else {
        null
    }
    return WorldChatBarSurfaceConfig(
        shape = shape,
        containerColor = containerColor,
        border = border,
        applySurfaceTreatment = applySurfaceTreatment,
        contentColor = contentColor,
        liquidGlassBorderColor = liquidGlassBorderColor,
    )
}

/**
 * Returns `true` when [barChromeStyle] delegates its primary surface chrome to
 * `ThemedSurface(applySurfaceTreatment = true)` instead of stacking an outer chrome modifier.
 */
fun worldChatBarChromeDelegatesToSurfaceTreatment(
    barChromeStyle: WorldChatBarChromeStyle,
): Boolean = when (barChromeStyle) {
    WorldChatBarChromeStyle.FRUTIGER_AERO_GLOSS,
    WorldChatBarChromeStyle.BEVEL_3D,
    WorldChatBarChromeStyle.STANDARD,
    -> true

    WorldChatBarChromeStyle.FROSTED_GLASS,
    WorldChatBarChromeStyle.PSP_XMB_FROSTED,
    WorldChatBarChromeStyle.TOP_PIVOT_ACCENT,
    WorldChatBarChromeStyle.SKEUOMORPH_BEVEL,
    WorldChatBarChromeStyle.PIP_BOY_BRACKETS,
    WorldChatBarChromeStyle.STARGATE_FRAME,
    WorldChatBarChromeStyle.CYBERPUNK_TICKS,
    WorldChatBarChromeStyle.ART_DECO_STEPPED,
    -> false
}

/**
 * Returns `true` when [toastChromeStyle] delegates its primary surface chrome to
 * `ThemedSurface(applySurfaceTreatment = true)` instead of stacking an outer chrome modifier.
 */
fun nearbyChatToastChromeDelegatesToSurfaceTreatment(
    toastChromeStyle: NearbyChatToastChromeStyle,
): Boolean = when (toastChromeStyle) {
    NearbyChatToastChromeStyle.FRUTIGER_AERO_GLOSS,
    NearbyChatToastChromeStyle.BEVEL_3D,
    NearbyChatToastChromeStyle.STANDARD,
    -> true

    NearbyChatToastChromeStyle.SKEUOMORPH_BEVEL,
    NearbyChatToastChromeStyle.PSP_XMB_FROSTED,
    NearbyChatToastChromeStyle.MAC_AQUA_GEL,
    NearbyChatToastChromeStyle.PIP_BOY_BRACKETS,
    NearbyChatToastChromeStyle.STARGATE_FRAME,
    NearbyChatToastChromeStyle.CYBERPUNK_TICKS,
    NearbyChatToastChromeStyle.ART_DECO_STEPPED,
    -> false
}

/** Returns whether [NearbyChatOverlayStrip] delegates surface treatment to `ThemedSurface`. */
fun resolveNearbyChatToastApplySurfaceTreatment(
    navChrome: NavChrome,
    toastChromeStyle: NearbyChatToastChromeStyle = LookResolver.worldChatChromeFor(navChrome).toastChromeStyle,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): Boolean = navChrome != NavChrome.SKEUOMORPH &&
    toastChromeStyle != NearbyChatToastChromeStyle.MAC_AQUA_GEL &&
    !(toastChromeStyle == NearbyChatToastChromeStyle.PSP_XMB_FROSTED && glassEnabled && !highContrast)

/**
 * Returns the contrast-verified opaque fill for the nested chat channel badge inside [WorldChatBar]
 * so [ColorScheme.onSurfaceVariant] maintains >= 4.5:1 WCAG 2.1 AA contrast over worst-case scenes.
 */
fun resolveWorldChatChannelBadgeContainerColor(colorScheme: ColorScheme): Color = colorScheme.surfaceContainerHighest

/** Omits duplicate frosted Surface borders for active [NavChrome.LIQUID_GLASS], [NavChrome.ORBITAL_HUD], [NavChrome.BOTTOM_DOCK], and [NavChrome.PSP_XMB]. */
fun worldChatBarSurfaceBorder(
    navChrome: NavChrome,
    glassEnabled: Boolean,
    border: BorderStroke,
    highContrast: Boolean = false,
): BorderStroke? = if (
    glassEnabled && !highContrast && (
        navChrome == NavChrome.LIQUID_GLASS ||
            navChrome == NavChrome.ORBITAL_HUD ||
            navChrome == NavChrome.BOTTOM_DOCK ||
            navChrome == NavChrome.PSP_XMB
        )
) {
    null
} else {
    border
}

fun resolveWorldChatBarBorder(
    pack: LayoutPack,
    look: ResolvedLook,
    inputFocused: Boolean,
): BorderStroke? = when {
    pack.navChrome == NavChrome.WINAMP_CLASSIC || pack.navChrome == NavChrome.WIN95_CLASSIC ->
        look.borderStroke(Color.Transparent, width = 0.5.dp)

    pack.navChrome == NavChrome.STARGATE_COMMAND || pack.navChrome == NavChrome.LEFT_RAIL -> null

    pack.navChrome == NavChrome.M3_EXPRESSIVE && !inputFocused && !look.highContrast -> null

    else -> look.borderStroke(
        color = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
    )
}

fun resolveWorldChatBarTonalElevation(
    pack: LayoutPack,
    look: ResolvedLook,
): Dp = if (
    pack.navChrome == NavChrome.BOTTOM_DOCK ||
    pack.navChrome == NavChrome.M3_EXPRESSIVE ||
    pack.navChrome == NavChrome.SKEUOMORPH
) {
    look.cardTonalElevation
} else {
    0.dp
}

fun resolveNearbyChatToastSpacing(
    pack: LayoutPack,
    look: ResolvedLook,
): Dp = if (pack.navChrome == NavChrome.BRUTALIST) {
    look.densityTokens.listSpacing
} else {
    look.densityTokens.compactSpacing
}

fun resolveNearbyChatToastSurfaceAlpha(
    pack: LayoutPack,
    look: ResolvedLook,
    ageFromNewest: Int,
    highContrast: Boolean = false,
): Float {
    if (pack.navChrome == NavChrome.PSP_XMB && (highContrast || look.highContrast)) {
        return 1f
    }
    val baseAlpha = when (ageFromNewest) {
        0 -> 0.88f
        1 -> 0.80f
        else -> 0.72f
    }
    return when (LookResolver.worldChatChromeFor(pack.navChrome).toastSurfacePolicy) {
        NearbyChatToastSurfacePolicy.HUD_OVERLAY_ALPHA -> look.hudOverlaySurfaceAlpha

        NearbyChatToastSurfacePolicy.CYBERPUNK_HIGH_OPACITY -> when (ageFromNewest) {
            0 -> 0.98f
            1 -> 0.96f
            else -> HUD_OVERLAY_SURFACE_ALPHA
        }

        NearbyChatToastSurfacePolicy.ELEVATED_TACTILE -> (baseAlpha + 0.08f).coerceAtMost(0.96f)

        NearbyChatToastSurfacePolicy.STANDARD -> baseAlpha
    }
}

fun resolveNearbyChatToastBorder(
    pack: LayoutPack,
    look: ResolvedLook,
    borderAlpha: Float,
    surfaceBackground: Color = look.panelSurface.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA),
): BorderStroke? = when (LookResolver.worldChatChromeFor(pack.navChrome).toastBorderPolicy) {
    NearbyChatToastBorderPolicy.NONE -> if (pack.navChrome == NavChrome.M3_EXPRESSIVE && look.highContrast) {
        look.panelBorder ?: look.borderStroke(color = look.inputUnfocusedBorder)
    } else {
        null
    }

    NearbyChatToastBorderPolicy.BRUTALIST_HUD ->
        look.borderStroke(
            color = look.controlBorder.copy(alpha = look.hudOverlayBorderAlpha),
            width = look.controlBorderWidth,
        )

    NearbyChatToastBorderPolicy.WIREFRAME_HUD ->
        look.borderStroke(
            color = look.controlBorder.copy(alpha = look.hudOverlayBorderAlpha),
            width = look.hudOverlayBorderWidth,
        )

    NearbyChatToastBorderPolicy.CYBERPUNK_CONTRAST_CLAMPED -> {
        val backgrounds = if (surfaceBackground.alpha >= 1f) {
            listOf(surfaceBackground.copy(alpha = 1f))
        } else {
            listOf(
                ColorContrast.compositeOver(surfaceBackground, ColorContrast.BLACK),
                ColorContrast.compositeOver(surfaceBackground, ColorContrast.WHITE),
            )
        }
        val clampedColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = look.inputUnfocusedBorder,
            backgrounds = backgrounds,
            minRatio = look.chromeFloor,
        )
        look.borderStroke(
            color = clampedColor.copy(alpha = look.hudOverlayBorderAlpha),
            width = look.controlBorderWidth,
        )
    }

    NearbyChatToastBorderPolicy.BEVEL_TRANSPARENT ->
        look.borderStroke(Color.Transparent, width = 0.5.dp)

    NearbyChatToastBorderPolicy.SKEUOMORPH_CONTROL ->
        look.borderStroke(
            color = look.controlBorder.copy(alpha = (borderAlpha + 0.25f).coerceAtMost(1f)),
            width = look.controlBorderWidth.coerceAtLeast(1.dp),
        )

    NearbyChatToastBorderPolicy.STANDARD_UNFOCUSED ->
        look.borderStroke(
            color = if (look.chromeProfile == ChromeProfile.BRUTALIST) {
                look.controlBorder.copy(alpha = 1f)
            } else {
                look.inputUnfocusedBorder.copy(alpha = borderAlpha)
            },
        )
}

/**
 * Resolves a contrast-verified Cyberpunk corner tick accent color for [WorldChatBar] and its
 * nearby chat toast pills, maintaining >= 3.0:1 WCAG 2.1 AA non-text contrast against
 * [surfaceBackground]. Uses [colorScheme.primary] when [inputFocused] and
 * [colorScheme.secondary] when unfocused.
 */
fun resolveWorldChatBarCyberpunkTickColor(
    colorScheme: ColorScheme,
    surfaceBackground: Color,
    inputFocused: Boolean,
    highContrast: Boolean = false,
): Color = ColorContrast.ensureMinContrast(
    fg = if (inputFocused) colorScheme.primary else colorScheme.secondary,
    bg = surfaceBackground.copy(alpha = 1f),
    minRatio = ColorContrast.chromeFloor(highContrast),
)

private const val WORLD_CHAT_BAR_GLASS_ALPHA = 0.80f
private const val WORLD_CHAT_BAR_GLASS_REFRACTION = 0.9f
private const val WORLD_CHAT_DISABLED_SEND_ALPHA = 0.45f
const val WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT = false

@Immutable
data class WorldChatBarContentColors(
    val inputText: Color,
    val placeholder: Color,
    val cursor: Color,
    val activeIcon: Color,
    val inactiveIcon: Color,
    val listeningIcon: Color,
    val disabledSendIcon: Color,
)

@Immutable
data class NearbyChatToastColors(
    val body: Color,
    val sender: Color,
)

private fun resolveWorldChatBarFrostedEnvelope(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
): List<Color> {
    val pillBaseTint = colorScheme.surfaceContainerHigh
    val pillTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = pillBaseTint,
        alpha = WORLD_CHAT_BAR_GLASS_ALPHA,
        highlight = extra.specularHighlight,
        isLight = extra.isLight,
        refractionStrength = WORLD_CHAT_BAR_GLASS_REFRACTION,
    )
    val cardHighlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, extra.isLight)
    val cardTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = look.panelSurface,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = cardHighlight,
        isLight = extra.isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    )
    return buildList {
        add(pillBaseTint.copy(alpha = 1f))
        add(look.panelSurface.copy(alpha = 1f))
        addAll(
            ColorContrast.liquidGlassCompositeEnvelope(
                tint = pillTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = WORLD_CHAT_BAR_GLASS_REFRACTION,
            ),
        )
        addAll(
            ColorContrast.liquidGlassCompositeEnvelope(
                tint = cardTint,
                highlight = cardHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            ),
        )
    }
}

/**
 * Shifts mid-luminance Frutiger Aero gloss fills in high-contrast mode by the smallest blend
 * required so a 7.0:1 text contrast ratio remains reachable against both the base fill and its
 * peak specular gloss surface. Returns [base] unchanged when [highContrast] is `false`.
 */
fun resolveWorldChatBarGlossSurfaceColor(
    base: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    highContrast: Boolean = false,
): Color {
    if (!highContrast) return base
    val highlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    return shiftHighContrastChatGlossFill(
        fill = base,
        highlight = highlight,
        highContrast = true,
    ).copy(alpha = base.alpha)
}

private fun shiftHighContrastChatGlossFill(
    fill: Color,
    highlight: Color,
    highContrast: Boolean,
): Color {
    if (!highContrast) return fill
    val opaque = fill.copy(alpha = 1f)
    val glossed = ColorContrast.aeroGlossCompositedSurface(base = opaque, highlight = highlight)
    val whiteMin = minOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, opaque),
        ColorContrast.contrastRatio(ColorContrast.WHITE, glossed),
    )
    val blackMin = minOf(
        ColorContrast.contrastRatio(ColorContrast.BLACK, opaque),
        ColorContrast.contrastRatio(ColorContrast.BLACK, glossed),
    )
    if (maxOf(whiteMin, blackMin) >= 7.0) return opaque
    val endpoint = if (whiteMin >= blackMin) ColorContrast.WHITE else ColorContrast.BLACK
    val away = if (endpoint == ColorContrast.WHITE) ColorContrast.BLACK else ColorContrast.WHITE
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) / 2f
        val candidate = ColorContrast.blend(opaque, away, mid)
        val candidateGlossed = ColorContrast.aeroGlossCompositedSurface(base = candidate, highlight = highlight)
        val minRatio = minOf(
            ColorContrast.contrastRatio(endpoint, candidate),
            ColorContrast.contrastRatio(endpoint, candidateGlossed),
        )
        if (minRatio >= 7.0) hi = mid else lo = mid
    }
    return ColorContrast.blend(opaque, away, hi)
}

private fun resolveWorldChatBarGlossEnvelope(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
    highContrast: Boolean = false,
): List<Color> {
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val pillBase = shiftHighContrastChatGlossFill(
        fill = colorScheme.surfaceContainerHigh.copy(alpha = 1f),
        highlight = glossHighlight,
        highContrast = highContrast,
    )
    val panelBase = shiftHighContrastChatGlossFill(
        fill = look.panelSurface.copy(alpha = 1f),
        highlight = glossHighlight,
        highContrast = highContrast,
    )
    return listOf(
        pillBase,
        panelBase,
        ColorContrast.aeroGlossCompositedSurface(base = pillBase, highlight = glossHighlight),
        ColorContrast.aeroGlossCompositedSurface(base = panelBase, highlight = glossHighlight),
    )
}

/**
 * Resolves foreground colors for text, placeholder, cursor, and action icons inside [WorldChatBar].
 * When frosted glass is active (`glassEnabled` with [SurfaceTreatment.FROSTED]), routes text and
 * inactive icons through [ResolvedLook.liquidGlassForeground] / [ResolvedLook.liquidGlassSecondaryForeground]
 * and enforces WCAG 2.2 AA contrast for accent/error icons and the text cursor against the frosted
 * composite envelope. Under [SurfaceTreatment.GLOSS], calibrates foregrounds against the raw and
 * peak-glossed [ColorScheme.surfaceContainerHigh] and [ResolvedLook.panelSurface] backgrounds
 * regardless of `glassEnabled` (raising floors to 7.0:1 text and 4.5:1 chrome when [highContrast]
 * is `true`). Non-frosted, non-gloss packs and frosted `glassEnabled = false` preserve theme
 * defaults unchanged.
 */
fun resolveWorldChatBarContentColors(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
    glassEnabled: Boolean,
    recessed: Boolean = false,
    highContrast: Boolean = false,
): WorldChatBarContentColors {
    if (recessed) {
        val recessedColors = colorScheme.hudRecessedOverlayColors(
            look = look,
            glassEnabled = glassEnabled,
        )
        val recessedPrimary = colorScheme.hudRecessedOverlayContentColor(
            look = look,
            baseColor = colorScheme.primary,
            surfaceBackground = recessedColors.surface,
        )
        val recessedError = colorScheme.hudRecessedOverlayContentColor(
            look = look,
            baseColor = colorScheme.error,
            surfaceBackground = recessedColors.surface,
        )
        return WorldChatBarContentColors(
            inputText = recessedColors.content,
            placeholder = recessedColors.secondaryContent,
            cursor = recessedPrimary,
            activeIcon = recessedPrimary,
            inactiveIcon = recessedColors.secondaryContent,
            listeningIcon = recessedError,
            disabledSendIcon = recessedColors.secondaryContent,
        )
    }
    if (look.surfaceTreatment == SurfaceTreatment.GLOSS || look.look.card == CardStyle.GLOSS) {
        val textFloor = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
        val chromeFloor = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
        val envelope = resolveWorldChatBarGlossEnvelope(
            colorScheme = colorScheme,
            look = look,
            extra = extra,
            highContrast = highContrast,
        )
        val resolvedInputText = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = textFloor,
        )
        val resolvedPlaceholder = ColorContrast.ensureMinContrastAgainstAll(
            fg = extra.mutedOnSurface,
            backgrounds = envelope,
            minRatio = textFloor,
        )
        val resolvedPrimary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = envelope,
            minRatio = chromeFloor,
        )
        val resolvedInactiveIcon = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = envelope,
            minRatio = chromeFloor,
        )
        val resolvedError = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.error,
            backgrounds = envelope,
            minRatio = chromeFloor,
        )
        return WorldChatBarContentColors(
            inputText = resolvedInputText,
            placeholder = resolvedPlaceholder,
            cursor = resolvedPrimary,
            activeIcon = resolvedPrimary,
            inactiveIcon = resolvedInactiveIcon,
            listeningIcon = resolvedError,
            disabledSendIcon = resolvedInactiveIcon.copy(alpha = WORLD_CHAT_DISABLED_SEND_ALPHA),
        )
    }
    if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        val textFloor = ColorContrast.textFloor(highContrast)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val pillBase = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
        val panelBase = look.panelSurface.copy(alpha = 1f)
        val pillIsLight = ColorContrast.isLightSurface(pillBase)
        val panelIsLight = ColorContrast.isLightSurface(panelBase)
        val envelope = (
            ColorContrast.aquaPorcelainCompositeEnvelope(
                base = pillBase,
                highlight = ColorContrast.aquaPorcelainHighlightFor(
                    colorScheme = colorScheme,
                    isLightBackdrop = pillIsLight,
                    specularHighlight = extra.specularHighlight,
                ),
                shadow = colorScheme.scrim,
                isLightBackdrop = pillIsLight,
            ) + ColorContrast.aquaPorcelainCompositeEnvelope(
                base = panelBase,
                highlight = ColorContrast.aquaPorcelainHighlightFor(
                    colorScheme = colorScheme,
                    isLightBackdrop = panelIsLight,
                    specularHighlight = extra.specularHighlight,
                ),
                shadow = colorScheme.scrim,
                isLightBackdrop = panelIsLight,
            )
            ).distinct()
        val resolvedInputText = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = textFloor,
        )
        val resolvedPlaceholder = ColorContrast.ensureMinContrastAgainstAll(
            fg = extra.mutedOnSurface,
            backgrounds = envelope,
            minRatio = textFloor,
        )
        val resolvedPrimary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = envelope,
            minRatio = chromeFloor,
        )
        val resolvedInactiveIcon = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = envelope,
            minRatio = chromeFloor,
        )
        val resolvedError = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.error,
            backgrounds = envelope,
            minRatio = chromeFloor,
        )
        return WorldChatBarContentColors(
            inputText = resolvedInputText,
            placeholder = resolvedPlaceholder,
            cursor = resolvedPrimary,
            activeIcon = resolvedPrimary,
            inactiveIcon = resolvedInactiveIcon,
            listeningIcon = resolvedError,
            disabledSendIcon = resolvedInactiveIcon.copy(alpha = WORLD_CHAT_DISABLED_SEND_ALPHA),
        )
    }
    val isFrostedActive = glassEnabled && look.surfaceTreatment == SurfaceTreatment.FROSTED
    if (!isFrostedActive) {
        return WorldChatBarContentColors(
            inputText = colorScheme.onSurface,
            placeholder = extra.mutedOnSurface,
            cursor = colorScheme.primary,
            activeIcon = colorScheme.primary,
            inactiveIcon = colorScheme.onSurfaceVariant,
            listeningIcon = colorScheme.error,
            disabledSendIcon = colorScheme.onSurfaceVariant.copy(alpha = WORLD_CHAT_DISABLED_SEND_ALPHA),
        )
    }
    val envelope = resolveWorldChatBarFrostedEnvelope(
        colorScheme = colorScheme,
        look = look,
        extra = extra,
    )
    val resolvedPrimary = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = envelope,
        minRatio = look.chromeFloor,
    )
    val resolvedError = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.error,
        backgrounds = envelope,
        minRatio = look.chromeFloor,
    )
    return WorldChatBarContentColors(
        inputText = look.liquidGlassForeground,
        placeholder = look.liquidGlassSecondaryForeground,
        cursor = resolvedPrimary,
        activeIcon = resolvedPrimary,
        inactiveIcon = look.liquidGlassSecondaryForeground,
        listeningIcon = resolvedError,
        disabledSendIcon = look.liquidGlassSecondaryForeground.copy(alpha = WORLD_CHAT_DISABLED_SEND_ALPHA),
    )
}

private val NEARBY_CHAT_TOAST_AQUA_ALPHAS: List<Float> = listOf(0.88f, 0.80f, 0.72f)
private val NEARBY_CHAT_TOAST_GLOSS_ALPHAS: List<Float> = listOf(0.88f, 0.80f, 0.72f)

private fun bestAnchorContrast(backgrounds: List<Color>): Double {
    val whiteMin = backgrounds.minOf { ColorContrast.contrastRatio(ColorContrast.WHITE, it) }
    val blackMin = backgrounds.minOf { ColorContrast.contrastRatio(ColorContrast.BLACK, it) }
    return maxOf(whiteMin, blackMin)
}

private fun nearbyChatToastGlossSurfaces(
    opaqueBase: Color,
    alpha: Float,
    glossHighlight: Color,
): List<Color> {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    val opaqueHighlight = glossHighlight.copy(alpha = 1f)
    val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(opaqueBase))
    val agslGlossedOpaque = ColorContrast.aeroGlossCompositedSurface(
        base = opaqueBase,
        highlight = opaqueHighlight,
    )
    return buildList {
        add(opaqueBase)
        add(agslGlossedOpaque)
        if (clampedAlpha < 1f) {
            val translucentBase = opaqueBase.copy(alpha = clampedAlpha)
            val baseOverBlack = ColorContrast.compositeOver(translucentBase, ColorContrast.BLACK)
            val baseOverWhite = ColorContrast.compositeOver(translucentBase, ColorContrast.WHITE)
            add(baseOverBlack)
            add(baseOverWhite)
            // AGSL path (FRUTIGER_AERO_GLOSS_AGSL): gloss blended onto opaque base, then premultiplied
            // by toast alpha and composited over the 3D scene backdrop.
            val agslGlossedTranslucent = agslGlossedOpaque.copy(alpha = clampedAlpha)
            add(ColorContrast.compositeOver(agslGlossedTranslucent, ColorContrast.BLACK))
            add(ColorContrast.compositeOver(agslGlossedTranslucent, ColorContrast.WHITE))
            // Canvas fallback path (drawFrutigerAeroGloss): translucent base composited over backdrop,
            // then upper specular gloss gradient drawn on top.
            val canvasGlossOverlay = opaqueHighlight.copy(alpha = upperPeak)
            add(ColorContrast.compositeOver(canvasGlossOverlay, baseOverBlack))
            add(ColorContrast.compositeOver(canvasGlossOverlay, baseOverWhite))
        }
    }
}

/**
 * Resolves the container color for [SurfaceTreatment.GLOSS] nearby chat toast pills.
 * Preserves the requested translucent fade alpha (`0.88`, `0.80`, `0.72`) whenever black or white
 * text can reach WCAG 2.1 AA (`4.5:1`) across unglossed, AGSL-glossed, and Canvas-fallback-glossed
 * surfaces over `#000000` and `#FFFFFF` backdrops, and minimally lifts alpha via binary search only
 * for mid-tone palettes that cannot mathematically reach `4.5:1` at the requested alpha.
 */
fun resolveNearbyChatToastGlossContainerColor(
    containerColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    highContrast: Boolean = false,
    brutalist: Boolean = false,
): Color {
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val opaqueBase = shiftHighContrastChatGlossFill(
        fill = containerColor.copy(alpha = 1f),
        highlight = glossHighlight,
        highContrast = highContrast,
    )
    val initialAlpha = containerColor.alpha.coerceIn(0f, 1f)
    if (brutalist || initialAlpha >= 1f) return opaqueBase
    val minRatio = (if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT) + 0.05
    val initialSurfaces = nearbyChatToastGlossSurfaces(
        opaqueBase = opaqueBase,
        alpha = initialAlpha,
        glossHighlight = glossHighlight,
    )
    val resolvedAlpha = if (bestAnchorContrast(initialSurfaces) < minRatio) {
        var lo = initialAlpha
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            val midSurfaces = nearbyChatToastGlossSurfaces(
                opaqueBase = opaqueBase,
                alpha = mid,
                glossHighlight = glossHighlight,
            )
            if (bestAnchorContrast(midSurfaces) >= minRatio) {
                hi = mid
            } else {
                lo = mid
            }
        }
        hi
    } else {
        initialAlpha
    }
    return if (!brutalist && resolvedAlpha < 1f) opaqueBase.copy(alpha = resolvedAlpha) else opaqueBase
}

/**
 * Computes the worst-case background surface envelope for [SurfaceTreatment.GLOSS] nearby chat
 * toast pills across all standard fade alphas (`0.88`, `0.80`, `0.72`), modeling opaque fallback
 * (`glassEnabled = false`), unglossed translucent bases, AGSL gloss compositing, and Canvas
 * fallback gloss compositing over `#000000` and `#FFFFFF` backdrops.
 */
fun resolveNearbyChatToastGlossEnvelope(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
    highContrast: Boolean = false,
): List<Color> {
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    return buildList {
        for (alpha in NEARBY_CHAT_TOAST_GLOSS_ALPHAS) {
            val resolvedContainer = resolveNearbyChatToastGlossContainerColor(
                containerColor = look.panelSurface.copy(alpha = alpha),
                colorScheme = colorScheme,
                extra = extra,
                highContrast = highContrast,
            )
            addAll(
                nearbyChatToastGlossSurfaces(
                    opaqueBase = resolvedContainer.copy(alpha = 1f),
                    alpha = resolvedContainer.alpha,
                    glossHighlight = glossHighlight,
                ),
            )
        }
    }
}

/** Actual shader stops composited over opaque bounds, including the reduced-effects flat fill. */
internal fun nearbyChatToastAquaRenderedEnvelope(base: Color, highlight: Color): List<Color> {
    fun composite(foreground: Color, background: Color): Color {
        val alpha = foreground.alpha
        return Color(
            red = background.red + (foreground.red - background.red) * alpha,
            green = background.green + (foreground.green - background.green) * alpha,
            blue = background.blue + (foreground.blue - background.blue) * alpha,
            alpha = 1f,
        )
    }

    val palette = macAquaGelColorStops(base, highlight, glassEnabled = true)
    val backgrounds = buildList {
        for (viewport in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
            add(composite(base, viewport))
            for ((_, bodyStop) in palette.bodyStops) {
                val body = composite(bodyStop, viewport)
                add(body)
                for (overlay in palette.specularStops + palette.bottomBounceStops) {
                    add(composite(overlay, body))
                }
            }
        }
    }
    // All RGB components of the interpolated and composited interior are bounded by
    // these channel extrema; include both even if no individual pixel reaches them.
    return listOf(
        Color(backgrounds.minOf { it.red }, backgrounds.minOf { it.green }, backgrounds.minOf { it.blue }),
        Color(backgrounds.maxOf { it.red }, backgrounds.maxOf { it.green }, backgrounds.maxOf { it.blue }),
    )
}

/**
 * Calibrates the gel against actual body/peak/bounce stops. Keep a single foreground anchor
 * across every fade age; if opacity alone is insufficient, move the opaque base minimally
 * toward a contrasting tone before calibrating alpha and highlight.
 */
fun resolveNearbyChatToastAquaGelStyle(
    containerColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    policy: MacAquaAccessibilityPolicy,
    cornerRadius: Dp = 12.dp,
): MacAquaGelStyle {
    val effectiveContainer = if (policy.forceOpaqueContainer && containerColor != Color.Transparent) {
        containerColor.copy(alpha = 1f)
    } else {
        containerColor
    }
    val initial = resolveMacAquaGelStyle(
        containerColor = effectiveContainer,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = ColorContrast.specularHighlightFor(colorScheme, extra),
        minContrastRatio = policy.textFloor,
        cornerRadius = cornerRadius,
        allowSpecular = policy.allowGelSpecular,
    )
    val opaqueBase = initial.base.copy(alpha = 1f)
    val initialAlpha = if (policy.forceOpaqueContainer) 1f else initial.base.alpha.coerceIn(0f, 1f)
    val minRatio = maxOf(policy.textFloor + 0.05, ColorContrast.WCAG_AA_TEXT + 0.15)
    val opaqueEnvelope = nearbyChatToastAquaRenderedEnvelope(
        opaqueBase,
        initial.highlight.copy(alpha = 0f),
    )
    val whiteMin = opaqueEnvelope.minOf { ColorContrast.contrastRatio(ColorContrast.WHITE, it) }
    val blackMin = opaqueEnvelope.minOf { ColorContrast.contrastRatio(ColorContrast.BLACK, it) }
    val anchor = if (whiteMin >= blackMin) ColorContrast.WHITE else ColorContrast.BLACK
    val contrastingTone = if (anchor == ColorContrast.WHITE) ColorContrast.BLACK else ColorContrast.WHITE

    fun passes(base: Color, highlightAlpha: Float): Boolean = nearbyChatToastAquaRenderedEnvelope(
        base,
        initial.highlight.copy(alpha = highlightAlpha),
    ).all { ColorContrast.contrastRatio(anchor, it) >= minRatio }

    val calibratedTone = if (!passes(opaqueBase, 0f)) {
        var lo = 0f
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            if (passes(ColorContrast.blend(opaqueBase, contrastingTone, mid), 0f)) {
                hi = mid
            } else {
                lo = mid
            }
        }
        val candidate = ColorContrast.blend(opaqueBase, contrastingTone, hi)
        if (passes(candidate, 0f)) candidate else contrastingTone
    } else {
        opaqueBase
    }

    val resolvedAlpha = if (!passes(calibratedTone.copy(alpha = initialAlpha), 0f)) {
        var lo = initialAlpha
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            if (passes(calibratedTone.copy(alpha = mid), 0f)) {
                hi = mid
            } else {
                lo = mid
            }
        }
        hi
    } else {
        initialAlpha
    }
    val candidateBase = calibratedTone.copy(alpha = resolvedAlpha)
    val resolvedBase = if (passes(candidateBase, 0f)) candidateBase else calibratedTone
    val initialHighlightAlpha = if (policy.allowGelSpecular) initial.highlight.alpha.coerceIn(0f, 1f) else 0f
    val resolvedHighlightAlpha = if (policy.allowGelSpecular && !passes(resolvedBase, initialHighlightAlpha)) {
        var lo = 0f
        var hi = initialHighlightAlpha
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            if (passes(resolvedBase, mid)) {
                lo = mid
            } else {
                hi = mid
            }
        }
        lo
    } else {
        initialHighlightAlpha
    }
    val resolvedHighlight = initial.highlight.copy(
        alpha = if (passes(resolvedBase, resolvedHighlightAlpha)) resolvedHighlightAlpha else 0f,
    )
    val resolvedPeak = macAquaGelSpecularPeak(
        base = resolvedBase,
        highlight = resolvedHighlight,
        glassEnabled = policy.allowGelSpecular,
    )
    return initial.copy(
        base = resolvedBase,
        highlight = resolvedHighlight,
        specularPeakSurface = resolvedPeak,
    )
}

/**
 * Computes the worst-case background surface envelope for [NavChrome.MAC_AQUA] gel chat toasts
 * across all standard fade alphas (`0.88`, `0.80`, `0.72`), bounding the actual gel draw stops
 * (including flat fallback) plus grounded opaque bases, upper specular crescent peaks, and
 * translucent composites over black and white viewports.
 */
fun resolveNearbyChatToastAquaGelEnvelope(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
    policy: MacAquaAccessibilityPolicy = MacAquaAccessibilityPolicy.from(look),
): List<Color> = buildList {
    for (alpha in NEARBY_CHAT_TOAST_AQUA_ALPHAS) {
        val gel = resolveNearbyChatToastAquaGelStyle(
            containerColor = look.panelSurface.copy(alpha = alpha),
            colorScheme = colorScheme,
            extra = extra,
            policy = policy,
        )
        addAll(nearbyChatToastAquaRenderedEnvelope(gel.base, gel.highlight))
        val opaqueBase = gel.base.copy(alpha = 1f)
        val baseAlpha = gel.base.alpha.coerceIn(0f, 1f)
        val peakAlpha = (0.46f * baseAlpha * gel.highlight.alpha.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        val opaqueHighlight = gel.highlight.copy(alpha = 1f)
        add(opaqueBase)
        add(gel.specularPeakSurface)
        if (baseAlpha < 1f) {
            val baseOverBlack = ColorContrast.compositeOver(gel.base, ColorContrast.BLACK)
            val baseOverWhite = ColorContrast.compositeOver(gel.base, ColorContrast.WHITE)
            add(baseOverBlack)
            add(baseOverWhite)
            add(ColorContrast.blend(baseOverBlack, opaqueHighlight, peakAlpha))
            add(ColorContrast.blend(baseOverWhite, opaqueHighlight, peakAlpha))
        }
    }
}

/**
 * Resolves body and sender foreground colors for floating [NearbyChatOverlayStrip] toast pills.
 * When frosted glass is active (`glassEnabled` with [SurfaceTreatment.FROSTED]), routes body text
 * through [ResolvedLook.liquidGlassForeground] and enforces WCAG 2.2 AA text contrast (`4.5:1`) for
 * sender labels against the frosted composite envelope. Under [SurfaceTreatment.GLOSS], calibrates
 * body and sender text against the translucent gloss envelope ([resolveNearbyChatToastGlossEnvelope])
 * covering opaque fallback, unglossed translucent bases, AGSL gloss, and Canvas fallback gloss over
 * `#000000` and `#FFFFFF` backdrops across toast alphas (`0.88`, `0.80`, `0.72`) regardless of
 * `glassEnabled`. Under [SurfaceTreatment.AQUA_PORCELAIN], calibrates body and sender text against
 * the grounded Aqua gel base, specular peak, and translucent composite envelope across toast alphas
 * (`0.88`, `0.80`, `0.72`) regardless of `glassEnabled`. Other non-frosted packs and frosted
 * `glassEnabled = false` preserve theme defaults unchanged.
 */
fun resolveNearbyChatToastColors(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
    glassEnabled: Boolean,
    highContrast: Boolean = false,
): NearbyChatToastColors {
    if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN ||
        look.worldChatChrome.toastChromeStyle == NearbyChatToastChromeStyle.MAC_AQUA_GEL
    ) {
        val aquaPolicy = MacAquaAccessibilityPolicy.from(
            highContrast = highContrast || look.highContrast,
            glassEnabled = glassEnabled,
            textFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else look.textFloor,
            chromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else look.chromeFloor,
        )
        val envelope = resolveNearbyChatToastAquaGelEnvelope(
            colorScheme = colorScheme,
            look = look,
            extra = extra,
            policy = aquaPolicy,
        )
        val resolvedBody = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = aquaPolicy.textFloor,
        )
        val resolvedSender = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = aquaPolicy.textFloor,
        )
        return NearbyChatToastColors(
            body = resolvedBody,
            sender = resolvedSender,
        )
    }
    if (look.surfaceTreatment == SurfaceTreatment.GLOSS || look.look.card == CardStyle.GLOSS) {
        val textFloor = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
        val envelope = resolveNearbyChatToastGlossEnvelope(
            colorScheme = colorScheme,
            look = look,
            extra = extra,
            highContrast = highContrast,
        )
        val resolvedBody = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = textFloor,
        )
        val resolvedSender = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = textFloor,
        )
        return NearbyChatToastColors(
            body = resolvedBody,
            sender = resolvedSender,
        )
    }
    val effectiveHighContrast = highContrast || look.highContrast
    val isFrostedActive = glassEnabled && !effectiveHighContrast && look.surfaceTreatment == SurfaceTreatment.FROSTED
    if (!isFrostedActive) {
        if (effectiveHighContrast) {
            val opaqueSurface = look.panelSurface.copy(alpha = 1f)
            return NearbyChatToastColors(
                body = ColorContrast.ensureMinContrast(
                    fg = colorScheme.onSurface,
                    bg = opaqueSurface,
                    minRatio = ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                ),
                sender = ColorContrast.ensureMinContrast(
                    fg = colorScheme.secondary,
                    bg = opaqueSurface,
                    minRatio = ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                ),
            )
        }
        return NearbyChatToastColors(
            body = colorScheme.onSurface,
            sender = colorScheme.secondary,
        )
    }
    val envelope = resolveWorldChatBarFrostedEnvelope(
        colorScheme = colorScheme,
        look = look,
        extra = extra,
    )
    val resolvedSender = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.secondary,
        backgrounds = envelope,
        minRatio = look.textFloor,
    )
    return NearbyChatToastColors(
        body = look.liquidGlassForeground,
        sender = resolvedSender,
    )
}
