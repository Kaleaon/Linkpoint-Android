package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Scene-safe backdrop alpha for translucent 3D World HUD overlays (`surfaceContainer` fill).
 * Verified across all 128 canonical palette modes (64 palettes × standard/void) over worst-case
 * `#000000` and `#FFFFFF` 3D scenes to maintain >= 4.5:1 WCAG 2.1 AA text contrast for
 * [ColorScheme.onSurface], [ColorScheme.onSurfaceVariant], and [ColorScheme.primary].
 */
const val HUD_OVERLAY_SURFACE_ALPHA: Float = 0.95f

/**
 * Returns a look-aware, scene-safe HUD backdrop fill ([ColorScheme.surfaceContainerHigh] for
 * [CardStyle.TONAL] and [ColorScheme.surfaceContainer] for all other card styles) using
 * [ResolvedLook.hudOverlaySurfaceAlpha] with a minimum [HUD_OVERLAY_SURFACE_ALPHA] floor.
 * Resolves to opaque `1.0f` in Brutalist mode while preserving >= 4.5:1 WCAG 2.1 AA text
 * contrast over arbitrary 3D viewports across all 128 canonical palette modes.
 */
@JvmOverloads
fun ColorScheme.hudOverlaySurface(
    look: ResolvedLook,
    glassEnabled: Boolean = true,
): Color {
    if (!glassEnabled) {
        return if (look.look.card == CardStyle.TONAL) {
            surfaceContainerHigh.copy(alpha = 1f)
        } else {
            surfaceContainer.copy(alpha = 1f)
        }
    }
    val baseAlpha = look.hudOverlaySurfaceAlpha.coerceAtLeast(HUD_OVERLAY_SURFACE_ALPHA)
    if (look.look.card != CardStyle.TONAL) {
        return surfaceContainer.copy(alpha = baseAlpha)
    }
    val textFloor = look.textFloor
    var alpha = baseAlpha
    while (alpha < 1f) {
        val candidate = surfaceContainerHigh.copy(alpha = alpha)
        val overBlack = ColorContrast.compositeOver(candidate, Color.Black)
        val overWhite = ColorContrast.compositeOver(candidate, Color.White)
        val meetsContrast = ColorContrast.contrastRatio(onSurface, overBlack) >= textFloor &&
            ColorContrast.contrastRatio(onSurface, overWhite) >= textFloor &&
            ColorContrast.contrastRatio(onSurfaceVariant, overBlack) >= textFloor &&
            ColorContrast.contrastRatio(onSurfaceVariant, overWhite) >= textFloor &&
            ColorContrast.contrastRatio(primary, overBlack) >= textFloor &&
            ColorContrast.contrastRatio(primary, overWhite) >= textFloor
        if (meetsContrast) return candidate
        alpha = (alpha + 0.01f).coerceAtMost(1f)
    }
    return surfaceContainerHigh.copy(alpha = 1f)
}

/**
 * Returns a look-aware, scene-safe HUD backdrop fill using [baseColor] and
 * [ResolvedLook.hudOverlaySurfaceAlpha] with a minimum [HUD_OVERLAY_SURFACE_ALPHA] floor,
 * collapsing to opaque `1.0f` when [glassEnabled] is `false`.
 */
@JvmOverloads
fun ColorScheme.hudOverlaySurface(
    look: ResolvedLook,
    baseColor: Color,
    glassEnabled: Boolean = true,
): Color = baseColor.copy(
    alpha = if (!glassEnabled) {
        1f
    } else {
        look.hudOverlaySurfaceAlpha.coerceAtLeast(HUD_OVERLAY_SURFACE_ALPHA)
    },
)

/**
 * Returns a look-aware, scene-safe HUD backdrop fill for disabled floating 3D HUD controls
 * (defaults to [ColorScheme.surfaceContainerLow]), enforcing at least [HUD_OVERLAY_SURFACE_ALPHA]
 * (`0.95f`, or `1.0f` in Brutalist mode) so bright 3D viewports cannot wash out disabled labels
 * or icons while tonal surface step and muted border/foreground tokens convey the disabled state.
 */
fun ColorScheme.hudDisabledOverlaySurface(
    look: ResolvedLook,
    baseColor: Color = surfaceContainerLow,
    glassEnabled: Boolean = true,
): Color = hudOverlaySurface(look = look, baseColor = baseColor, glassEnabled = glassEnabled)

/**
 * Contrast-verified color tuple for recessed (secondary-focus) floating 3D HUD overlays
 * (e.g. camera/fly controls during expanded mini-chat, voice captions/chat bar during HUD
 * layout edit mode, or movement pad during active hardware input).
 *
 * Uses a lower tonal step ([ColorScheme.surfaceContainerLow]) at or above
 * [HUD_OVERLAY_SURFACE_ALPHA] (`0.95f`, or `1.0f` in Brutalist mode) paired with
 * WCAG 2.1 AA contrast-verified foreground (`>= 4.5:1`) and border (`>= 3.0:1`) tokens
 * over `#000000` and `#FFFFFF` 3D scenes instead of whole-container `Modifier.alpha` dimming.
 */
@Immutable
data class HudRecessedOverlayColors(
    val surface: Color,
    val content: Color,
    val secondaryContent: Color,
    val border: Color,
)

/**
 * Returns a look-aware, scene-safe HUD backdrop fill for recessed (secondary-focus) floating
 * 3D HUD overlays (defaults to [ColorScheme.surfaceContainerLow]), enforcing at least
 * [HUD_OVERLAY_SURFACE_ALPHA] (`0.95f`, or `1.0f` in Brutalist mode).
 */
fun ColorScheme.hudRecessedOverlaySurface(
    look: ResolvedLook,
    baseColor: Color = surfaceContainerLow,
    glassEnabled: Boolean = true,
): Color = hudOverlaySurface(look = look, baseColor = baseColor, glassEnabled = glassEnabled)

/**
 * Returns a contrast-verified foreground color (`>= 4.5:1` WCAG 2.1 AA, or `>= 7.0:1` when
 * [ResolvedLook.highContrast] is `true`) for recessed floating 3D HUD overlays over
 * [surfaceBackground] composited against `#000000` and `#FFFFFF` scenes.
 */
fun ColorScheme.hudRecessedOverlayContentColor(
    look: ResolvedLook,
    baseColor: Color = onSurfaceVariant,
    surfaceBackground: Color = hudRecessedOverlaySurface(look),
): Color {
    val backgrounds = if (surfaceBackground.alpha >= 1f) {
        listOf(surfaceBackground.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(surfaceBackground, Color.Black),
            ColorContrast.compositeOver(surfaceBackground, Color.White),
        )
    }
    val textFloor = if (look.highContrast) {
        ColorContrast.WCAG_HIGH_CONTRAST_TEXT
    } else {
        ColorContrast.WCAG_AA_TEXT
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = baseColor,
        backgrounds = backgrounds,
        minRatio = textFloor,
    )
}

private fun ColorScheme.resolveHudOverlayBorderBaseColor(
    look: ResolvedLook,
    baseColor: Color,
): Color {
    val resolvedBase = if (baseColor == Color.Unspecified) outlineVariant else baseColor
    return if (
        look.chromeProfile == ChromeProfile.TERMINAL_CRT &&
        (resolvedBase == outlineVariant || resolvedBase == outline)
    ) {
        look.wireframeInactiveBorderColor(this)
    } else {
        resolvedBase
    }
}

/**
 * Returns a look-aware, contrast-verified border color (`>= 3.0:1` WCAG 2.1 AA chrome contrast,
 * or `>= 4.5:1` when [ResolvedLook.highContrast] is `true`) for recessed floating 3D HUD overlays
 * over [surfaceBackground] composited against `#000000` and `#FFFFFF` scenes. Resolves to `1.0f`
 * alpha in Brutalist and high-contrast modes, upgrades neutral border inputs (`Color.Unspecified`,
 * [ColorScheme.outlineVariant], and [ColorScheme.outline]) via
 * [ResolvedLook.wireframeInactiveBorderColor] in [ChromeProfile.TERMINAL_CRT], and raises
 * translucent alpha only as needed to maintain composited contrast at or above the active floor.
 */
fun ColorScheme.hudRecessedOverlayBorderColor(
    look: ResolvedLook,
    baseColor: Color = outlineVariant,
    surfaceBackground: Color = hudRecessedOverlaySurface(look),
): Color {
    val effectiveBaseColor = resolveHudOverlayBorderBaseColor(look, baseColor)
    val backgrounds = if (surfaceBackground.alpha >= 1f) {
        listOf(surfaceBackground.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(surfaceBackground, Color.Black),
            ColorContrast.compositeOver(surfaceBackground, Color.White),
        )
    }
    val targetRatio = if (look.highContrast) {
        ColorContrast.WCAG_HIGH_CONTRAST_CHROME
    } else {
        ColorContrast.WCAG_AA_CHROME + 0.15
    }
    val clamped = ColorContrast.ensureMinContrastAgainstAll(
        fg = effectiveBaseColor,
        backgrounds = backgrounds,
        minRatio = targetRatio,
    )
    var alpha = if (look.highContrast) 1f else look.hudOverlayBorderAlpha.coerceIn(0f, 1f)
    while (alpha < 1f) {
        val candidate = clamped.copy(alpha = alpha)
        if (backgrounds.all { bg -> ColorContrast.compositedContrastRatio(candidate, bg) >= targetRatio }) {
            return candidate
        }
        alpha = (alpha + 0.05f).coerceAtMost(1f)
    }
    return clamped.copy(alpha = 1f)
}

/**
 * Resolves the full [HudRecessedOverlayColors] tuple (recessed tonal surface, contrast-verified
 * primary/secondary foregrounds, and contrast-verified border) for secondary-focus 3D HUD overlays.
 */
fun ColorScheme.hudRecessedOverlayColors(
    look: ResolvedLook,
    baseSurface: Color = surfaceContainerLow,
    baseContent: Color = onSurfaceVariant,
    baseBorder: Color = outlineVariant,
    glassEnabled: Boolean = true,
): HudRecessedOverlayColors {
    val surface = hudRecessedOverlaySurface(
        look = look,
        baseColor = baseSurface,
        glassEnabled = glassEnabled,
    )
    return HudRecessedOverlayColors(
        surface = surface,
        content = hudRecessedOverlayContentColor(
            look = look,
            baseColor = baseContent,
            surfaceBackground = surface,
        ),
        secondaryContent = hudRecessedOverlayContentColor(
            look = look,
            baseColor = onSurfaceVariant,
            surfaceBackground = surface,
        ),
        border = hudRecessedOverlayBorderColor(
            look = look,
            baseColor = baseBorder,
            surfaceBackground = surface,
        ),
    )
}

/**
 * Returns a look-aware, contrast-verified HUD overlay border color using
 * [ResolvedLook.hudOverlayBorderAlpha].
 *
 * Upgrades neutral border inputs (`Color.Unspecified`, [ColorScheme.outlineVariant], and
 * [ColorScheme.outline]) via [ResolvedLook.wireframeInactiveBorderColor] when
 * [ResolvedLook.chromeProfile] is [ChromeProfile.TERMINAL_CRT], while preserving explicit
 * semantic border hues. Clamps the resolved base color via
 * [ColorContrast.ensureMinContrastAgainstAll] against [surfaceBackground] composited over
 * worst-case `#000000` and `#FFFFFF` 3D viewport backdrops so the resolved border achieves at
 * least [ColorContrast.WCAG_AA_CHROME] (`3.0:1`, or `4.5:1` when [highContrast] or
 * [ResolvedLook.highContrast] is `true`) while preserving hue identity. Escalates translucent
 * alpha upward toward `1.0f` only when [ColorContrast.compositedContrastRatio] falls below the
 * active target floor. Resolves to crisp opaque `1.0f` borders in Brutalist, Cyberpunk, wireframe
 * HUD packs, when [glassEnabled] is `false`, and when [highContrast] or
 * [ResolvedLook.highContrast] is `true`.
 */
fun ColorScheme.hudOverlayBorderColor(
    look: ResolvedLook,
    baseColor: Color = outlineVariant,
    minAlpha: Float = look.hudOverlayBorderAlpha,
    surfaceBackground: Color = Color.Unspecified,
    glassEnabled: Boolean = true,
    highContrast: Boolean = look.highContrast,
): Color {
    val effectiveBaseColor = resolveHudOverlayBorderBaseColor(look, baseColor)
    val effectiveHighContrast = highContrast || look.highContrast
    val effectiveSurface = if (surfaceBackground == Color.Unspecified) {
        hudOverlaySurface(look, glassEnabled = glassEnabled)
    } else if (!glassEnabled) {
        surfaceBackground.copy(alpha = 1f)
    } else {
        surfaceBackground
    }
    val effectiveAlpha = if (!glassEnabled || effectiveHighContrast) {
        1f
    } else {
        look.hudOverlayBorderAlpha.coerceAtLeast(minAlpha).coerceIn(0f, 1f)
    }
    val backgrounds = if (effectiveSurface.alpha >= 1f) {
        listOf(effectiveSurface.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(effectiveSurface, Color.Black),
            ColorContrast.compositeOver(effectiveSurface, Color.White),
        )
    }
    val targetRatio = if (effectiveHighContrast) {
        ColorContrast.WCAG_HIGH_CONTRAST_CHROME
    } else {
        ColorContrast.WCAG_AA_CHROME
    }
    val clamped = ColorContrast.ensureMinContrastAgainstAll(
        fg = effectiveBaseColor,
        backgrounds = backgrounds,
        minRatio = targetRatio,
    )
    var alpha = effectiveAlpha
    while (alpha < 1f) {
        val candidate = clamped.copy(alpha = alpha)
        if (backgrounds.all { bg -> ColorContrast.compositedContrastRatio(candidate, bg) >= targetRatio }) {
            return candidate
        }
        alpha = (alpha + 0.05f).coerceAtMost(1f)
    }
    return clamped.copy(alpha = 1f)
}

/**
 * Contrast-verified dual-tone stroke and halo pair for 3D and AR viewport overlays.
 *
 * Drawing [halo] behind [stroke] guarantees at least [ColorContrast.WCAG_AA_CHROME] (`3.0:1`,
 * or [ColorContrast.WCAG_HIGH_CONTRAST_CHROME] `4.5:1` in High-Contrast mode) between the
 * composited stroke and halo, and for the pair against both `#000000` and `#FFFFFF` scenes.
 */
@Immutable
data class ViewportDualToneStrokeColors(
    val stroke: Color,
    val halo: Color,
)

/**
 * Resolves a luminance-opposing dual-tone ([strokeColor], halo) pair for 3D and AR viewport
 * guides, dividers, reticles, and crop frames so the composited geometry meets at least
 * [ColorContrast.chromeFloor] (`3.0:1` standard, `4.5:1` High-Contrast) over both
 * [ColorContrast.BLACK] and [ColorContrast.WHITE] scenes.
 *
 * Preserves [preferredHalo] (or [alternateHalo]) when it already meets the active chrome floor
 * against opaque [strokeColor]; otherwise selects a contrasting luminance-opposing halo via
 * [ColorContrast.bestOnColor] or [ColorContrast.highestContrastAnchor]. Escalates translucent
 * halo/stroke alpha minimally toward `1.0f` only when composited contrast over `#000000` or
 * `#FFFFFF` falls below the active floor.
 */
fun resolveViewportDualToneStrokeColors(
    strokeColor: Color,
    preferredHalo: Color = Color.Unspecified,
    alternateHalo: Color? = null,
    highContrast: Boolean = false,
    preferredHaloAlpha: Float = 1f,
    preferredStrokeAlpha: Float = strokeColor.alpha,
): ViewportDualToneStrokeColors {
    if (strokeColor == Color.Unspecified || strokeColor == Color.Transparent) {
        return ViewportDualToneStrokeColors(stroke = strokeColor, halo = Color.Transparent)
    }
    val minRatio = ColorContrast.chromeFloor(highContrast)
    val opaqueStroke = strokeColor.copy(alpha = 1f)
    var opaqueHalo = if (preferredHalo != Color.Unspecified) {
        ColorContrast.bestOnColor(
            container = opaqueStroke,
            preferred = preferredHalo,
            alternate = alternateHalo,
            minRatio = minRatio,
        )
    } else {
        ColorContrast.highestContrastAnchor(opaqueStroke)
    }

    fun passesDualLayer(strokeCandidate: Color, haloCandidate: Color): Boolean {
        val blackHalo = ColorContrast.compositeOver(haloCandidate, ColorContrast.BLACK)
        val blackStroke = ColorContrast.compositeOver(strokeCandidate, blackHalo)
        val blackFgVsHalo = ColorContrast.contrastRatio(blackStroke, blackHalo)
        val blackBest = maxOf(
            ColorContrast.contrastRatio(blackStroke, ColorContrast.BLACK),
            ColorContrast.contrastRatio(blackHalo, ColorContrast.BLACK),
        )
        if (blackFgVsHalo < minRatio || blackBest < minRatio) return false

        val whiteHalo = ColorContrast.compositeOver(haloCandidate, ColorContrast.WHITE)
        val whiteStroke = ColorContrast.compositeOver(strokeCandidate, whiteHalo)
        val whiteFgVsHalo = ColorContrast.contrastRatio(whiteStroke, whiteHalo)
        val whiteBest = maxOf(
            ColorContrast.contrastRatio(whiteStroke, ColorContrast.WHITE),
            ColorContrast.contrastRatio(whiteHalo, ColorContrast.WHITE),
        )
        return whiteFgVsHalo >= minRatio && whiteBest >= minRatio
    }

    if (!passesDualLayer(opaqueStroke, opaqueHalo)) {
        opaqueHalo = ColorContrast.highestContrastAnchor(opaqueStroke)
    }

    val reqHaloAlpha = if (highContrast) 1f else preferredHaloAlpha.coerceIn(0f, 1f)
    val reqStrokeAlpha = if (highContrast) 1f else preferredStrokeAlpha.coerceIn(0f, 1f)
    val initialStroke = opaqueStroke.copy(alpha = reqStrokeAlpha)
    val initialHalo = opaqueHalo.copy(alpha = reqHaloAlpha)
    if (passesDualLayer(initialStroke, initialHalo)) {
        return ViewportDualToneStrokeColors(stroke = initialStroke, halo = initialHalo)
    }

    if (reqHaloAlpha < 1f && passesDualLayer(initialStroke, opaqueHalo)) {
        var lo = reqHaloAlpha
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            if (passesDualLayer(initialStroke, opaqueHalo.copy(alpha = mid))) hi = mid else lo = mid
        }
        return ViewportDualToneStrokeColors(
            stroke = initialStroke,
            halo = opaqueHalo.copy(alpha = hi),
        )
    }

    if (reqStrokeAlpha < 1f && passesDualLayer(opaqueStroke, opaqueHalo)) {
        var lo = reqStrokeAlpha
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            if (passesDualLayer(opaqueStroke.copy(alpha = mid), opaqueHalo)) hi = mid else lo = mid
        }
        return ViewportDualToneStrokeColors(
            stroke = opaqueStroke.copy(alpha = hi),
            halo = opaqueHalo,
        )
    }

    return ViewportDualToneStrokeColors(stroke = opaqueStroke, halo = opaqueHalo)
}

/**
 * Convenience [ColorScheme] overload of [resolveViewportDualToneStrokeColors] that prefers
 * [LinkpointColors.reticleHalo] (falling back to [ColorScheme.onSurface]) and propagates
 * [ResolvedLook.highContrast].
 */
@JvmOverloads
fun ColorScheme.viewportDualToneStrokeColors(
    strokeColor: Color,
    look: ResolvedLook,
    extra: LinkpointColors? = null,
    preferredHaloAlpha: Float = 1f,
    preferredStrokeAlpha: Float = strokeColor.alpha,
): ViewportDualToneStrokeColors = resolveViewportDualToneStrokeColors(
    strokeColor = strokeColor,
    preferredHalo = extra?.reticleHalo ?: Color.Unspecified,
    alternateHalo = onSurface,
    highContrast = look.highContrast,
    preferredHaloAlpha = preferredHaloAlpha,
    preferredStrokeAlpha = preferredStrokeAlpha,
)

/**
 * Returns a contrast-verified foreground color (`>= 4.5:1` WCAG 2.1 AA, or `>= 7.0:1` when
 * [ResolvedLook.highContrast] is `true`) for floating 3D HUD overlay text, badges, and icons
 * over [surfaceBackground] composited against `#000000` and `#FFFFFF` scenes.
 *
 * Preserves [baseColor] untouched when it already satisfies [ColorContrast.textFloor] across the
 * full composited backdrop envelope; otherwise clamps lightness while preserving hue identity
 * (for example clamping `lp.warn` on `hudOverlaySurface`).
 */
@JvmOverloads
fun ColorScheme.hudOverlayContentColor(
    look: ResolvedLook,
    baseColor: Color = onSurface,
    surfaceBackground: Color = Color.Unspecified,
    glassEnabled: Boolean = true,
): Color {
    val effectiveSurface = if (surfaceBackground == Color.Unspecified) {
        hudOverlaySurface(look, glassEnabled = glassEnabled)
    } else if (!glassEnabled) {
        surfaceBackground.copy(alpha = 1f)
    } else {
        surfaceBackground
    }
    val backgrounds = if (effectiveSurface.alpha >= 1f) {
        listOf(effectiveSurface.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(effectiveSurface, ColorContrast.BLACK),
            ColorContrast.compositeOver(effectiveSurface, ColorContrast.WHITE),
        )
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = baseColor,
        backgrounds = backgrounds,
        minRatio = ColorContrast.textFloor(look.highContrast),
    )
}
