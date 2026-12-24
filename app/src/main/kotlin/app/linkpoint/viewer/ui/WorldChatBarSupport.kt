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
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.NearbyChatToastBorderPolicy
import app.linkpoint.viewer.theme.NearbyChatToastSurfacePolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.MacAquaGelStyle
import app.linkpoint.viewer.ui.components.macAquaGelColorStops
import app.linkpoint.viewer.ui.components.macAquaGelSpecularPeak
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle

/**
 * Pure visibility gate for the auto-fading nearby chat overlay strip.
 * Hides immediately when the mini-feed is open, a command error banner is visible, or no toasts remain.
 */
internal fun shouldShowNearbyChatOverlay(
    showFeed: Boolean,
    commandError: String?,
    activeToasts: List<NearbyChatToastItem>,
): Boolean = !showFeed && commandError == null && activeToasts.isNotEmpty()

internal fun resolveNearbyChatOverlayEnterTransition(reducedMotion: Boolean): EnterTransition = if (reducedMotion) EnterTransition.None else fadeIn() + expandVertically(expandFrom = Alignment.Bottom)

internal fun resolveNearbyChatOverlayExitTransition(reducedMotion: Boolean): ExitTransition = if (reducedMotion) ExitTransition.None else fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)

internal data class WorldChatBarSurfaceConfig(
    val shape: Shape,
    val containerColor: Color,
    val border: BorderStroke?,
    val applySurfaceTreatment: Boolean,
    val contentColor: Color?,
    val liquidGlassBorderColor: Color?,
)

internal fun resolveWorldChatBarSurfaceConfig(
    navChrome: NavChrome,
    look: ResolvedLook,
    inputFocused: Boolean,
    glassEnabled: Boolean,
): WorldChatBarSurfaceConfig {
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
        navChrome == NavChrome.BOTTOM_DOCK
    val isFrostedGlassBarActive = isFrostedGlassChrome && glassEnabled
    val shape = when {
        worldChatBarUsesTopPivotChrome(navChrome) -> RectangleShape
        isFrostedGlassBarActive -> CircleShape
        navChrome == NavChrome.FRUTIGER_AERO -> look.panelShape
        else -> look.inputShape
    }
    val containerColor = when {
        isFrostedGlassBarActive -> Color.Transparent

        navChrome == NavChrome.M3_EXPRESSIVE -> look.panelSurface.copy(alpha = 1f)

        (
            isFrostedGlassChrome ||
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                look.surfaceTreatment == SurfaceTreatment.GLOSS
            ) && !glassEnabled ->
            look.panelSurface.copy(alpha = 1f)

        else -> look.panelSurface
    }
    val border = when {
        isFrostedGlassBarActive -> null

        navChrome == NavChrome.STARGATE_COMMAND || navChrome == NavChrome.LEFT_RAIL -> null

        navChrome == NavChrome.FRUTIGER_AERO && glassEnabled && !inputFocused -> null

        navChrome == NavChrome.M3_EXPRESSIVE && !inputFocused -> null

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
 * Returns the contrast-verified opaque fill for the nested chat channel badge inside [WorldChatBar]
 * so [ColorScheme.onSurfaceVariant] maintains >= 4.5:1 WCAG 2.1 AA contrast over worst-case scenes.
 */
internal fun resolveWorldChatChannelBadgeContainerColor(colorScheme: ColorScheme): Color = colorScheme.surfaceContainerHighest

/** Omits duplicate frosted Surface borders for active [NavChrome.LIQUID_GLASS], [NavChrome.ORBITAL_HUD], and [NavChrome.BOTTOM_DOCK]. */
internal fun worldChatBarSurfaceBorder(
    navChrome: NavChrome,
    glassEnabled: Boolean,
    border: BorderStroke,
): BorderStroke? = if (
    glassEnabled && (
        navChrome == NavChrome.LIQUID_GLASS ||
            navChrome == NavChrome.ORBITAL_HUD ||
            navChrome == NavChrome.BOTTOM_DOCK
        )
) {
    null
} else {
    border
}

internal fun resolveWorldChatBarBorder(
    pack: LayoutPack,
    look: ResolvedLook,
    inputFocused: Boolean,
): BorderStroke? = when {
    pack.navChrome == NavChrome.WINAMP_CLASSIC || pack.navChrome == NavChrome.WIN95_CLASSIC ->
        look.borderStroke(Color.Transparent, width = 0.5.dp)

    pack.navChrome == NavChrome.STARGATE_COMMAND -> null

    pack.navChrome == NavChrome.M3_EXPRESSIVE && !inputFocused -> null

    else -> look.borderStroke(
        color = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
    )
}

internal fun resolveWorldChatBarTonalElevation(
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

internal fun resolveNearbyChatToastSpacing(
    pack: LayoutPack,
    look: ResolvedLook,
): Dp = if (pack.navChrome == NavChrome.BRUTALIST) {
    look.densityTokens.listSpacing
} else {
    6.dp
}

internal fun resolveNearbyChatToastSurfaceAlpha(
    pack: LayoutPack,
    look: ResolvedLook,
    ageFromNewest: Int,
): Float {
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

internal fun resolveNearbyChatToastBorder(
    pack: LayoutPack,
    look: ResolvedLook,
    borderAlpha: Float,
    surfaceBackground: Color = look.panelSurface.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA),
): BorderStroke? = when (LookResolver.worldChatChromeFor(pack.navChrome).toastBorderPolicy) {
    NearbyChatToastBorderPolicy.NONE -> null

    NearbyChatToastBorderPolicy.BRUTALIST_HUD ->
        look.borderStroke(
            color = look.controlBorder.copy(alpha = look.hudOverlayBorderAlpha),
            width = look.controlBorderWidth,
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
            minRatio = ColorContrast.WCAG_AA_CHROME,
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
            color = look.inputUnfocusedBorder.copy(alpha = borderAlpha),
        )
}

/**
 * Resolves a contrast-verified Cyberpunk corner tick accent color for [WorldChatBar] and its
 * nearby chat toast pills, maintaining >= 3.0:1 WCAG 2.1 AA non-text contrast against
 * [surfaceBackground]. Uses [colorScheme.primary] when [inputFocused] and
 * [colorScheme.secondary] when unfocused.
 */
internal fun resolveWorldChatBarCyberpunkTickColor(
    colorScheme: ColorScheme,
    surfaceBackground: Color,
    inputFocused: Boolean,
): Color = ColorContrast.ensureMinContrast(
    fg = if (inputFocused) colorScheme.primary else colorScheme.secondary,
    bg = surfaceBackground.copy(alpha = 1f),
    minRatio = ColorContrast.WCAG_AA_CHROME,
)

private const val WORLD_CHAT_BAR_GLASS_ALPHA = 0.80f
private const val WORLD_CHAT_BAR_GLASS_REFRACTION = 0.9f
private const val WORLD_CHAT_DISABLED_SEND_ALPHA = 0.45f
internal const val WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT = false

@Immutable
internal data class WorldChatBarContentColors(
    val inputText: Color,
    val placeholder: Color,
    val cursor: Color,
    val activeIcon: Color,
    val inactiveIcon: Color,
    val listeningIcon: Color,
    val disabledSendIcon: Color,
)

@Immutable
internal data class NearbyChatToastColors(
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

private fun resolveWorldChatBarGlossEnvelope(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
): List<Color> {
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val pillBase = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val panelBase = look.panelSurface.copy(alpha = 1f)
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
 * regardless of `glassEnabled`. Non-frosted, non-gloss packs and frosted `glassEnabled = false`
 * preserve theme defaults unchanged.
 */
internal fun resolveWorldChatBarContentColors(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
    glassEnabled: Boolean,
): WorldChatBarContentColors {
    if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        val envelope = resolveWorldChatBarGlossEnvelope(
            colorScheme = colorScheme,
            look = look,
            extra = extra,
        )
        val resolvedInputText = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        val resolvedPlaceholder = ColorContrast.ensureMinContrastAgainstAll(
            fg = extra.mutedOnSurface,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        val resolvedPrimary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
        val resolvedInactiveIcon = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
        val resolvedError = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.error,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_CHROME,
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
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val resolvedError = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.error,
        backgrounds = envelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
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
internal fun resolveNearbyChatToastAquaGelStyle(
    containerColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    cornerRadius: Dp = 12.dp,
): MacAquaGelStyle {
    val initial = resolveMacAquaGelStyle(
        containerColor = containerColor,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = ColorContrast.specularHighlightFor(colorScheme, extra),
        cornerRadius = cornerRadius,
    )
    val opaqueBase = initial.base.copy(alpha = 1f)
    val initialAlpha = initial.base.alpha.coerceIn(0f, 1f)
    val minRatio = ColorContrast.WCAG_AA_TEXT + 0.15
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
    val initialHighlightAlpha = initial.highlight.alpha.coerceIn(0f, 1f)
    val resolvedHighlightAlpha = if (!passes(resolvedBase, initialHighlightAlpha)) {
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
    return initial.copy(
        base = resolvedBase,
        highlight = resolvedHighlight,
        specularPeakSurface = macAquaGelSpecularPeak(
            base = resolvedBase,
            highlight = resolvedHighlight,
        ),
    )
}

/** Bounds the actual gel draw stops over all supported fade ages, including flat fallback. */
internal fun resolveNearbyChatToastAquaGelEnvelope(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
): List<Color> = buildList {
    for (alpha in NEARBY_CHAT_TOAST_AQUA_ALPHAS) {
        val gel = resolveNearbyChatToastAquaGelStyle(
            containerColor = look.panelSurface.copy(alpha = alpha),
            colorScheme = colorScheme,
            extra = extra,
        )
        addAll(nearbyChatToastAquaRenderedEnvelope(gel.base, gel.highlight))
    }
}

/**
 * Resolves body and sender foreground colors for floating [NearbyChatOverlayStrip] toast pills.
 * When frosted glass is active (`glassEnabled` with [SurfaceTreatment.FROSTED]), routes body text
 * through [ResolvedLook.liquidGlassForeground] and enforces WCAG 2.2 AA text contrast (`4.5:1`) for
 * sender labels against the frosted composite envelope. Under [SurfaceTreatment.GLOSS], calibrates
 * body and sender text against the raw and peak-glossed [ColorScheme.surfaceContainerHigh] and
 * [ResolvedLook.panelSurface] backgrounds regardless of `glassEnabled`. Under
 * [SurfaceTreatment.AQUA_PORCELAIN], calibrates body and sender text against the grounded Aqua gel
 * base, specular peak, and translucent composite envelope across toast alphas (`0.88`, `0.80`,
 * `0.72`) regardless of `glassEnabled`. Other non-frosted packs and frosted `glassEnabled = false`
 * preserve theme defaults unchanged.
 */
internal fun resolveNearbyChatToastColors(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    extra: LinkpointColors,
    glassEnabled: Boolean,
): NearbyChatToastColors {
    if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        val envelope = resolveNearbyChatToastAquaGelEnvelope(
            colorScheme = colorScheme,
            look = look,
            extra = extra,
        )
        val resolvedBody = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        val resolvedSender = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        return NearbyChatToastColors(
            body = resolvedBody,
            sender = resolvedSender,
        )
    }
    if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        val envelope = resolveWorldChatBarGlossEnvelope(
            colorScheme = colorScheme,
            look = look,
            extra = extra,
        )
        val resolvedBody = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        val resolvedSender = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        return NearbyChatToastColors(
            body = resolvedBody,
            sender = resolvedSender,
        )
    }
    val isFrostedActive = glassEnabled && look.surfaceTreatment == SurfaceTreatment.FROSTED
    if (!isFrostedActive) {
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
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    return NearbyChatToastColors(
        body = look.liquidGlassForeground,
        sender = resolvedSender,
    )
}
