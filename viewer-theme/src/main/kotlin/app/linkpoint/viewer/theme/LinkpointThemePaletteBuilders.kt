package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

internal fun PaletteDef.color(k: String) = Color(c.getValue(k))

internal fun PaletteDef.optionalColor(k: String): Color? = c[k]?.let(::Color)

private fun resolveRawPrimary(
    palette: PaletteDef,
    forceVoid: Boolean,
    rawInk: Color,
): Color {
    val palettePri = palette.color("pri")
    if (!forceVoid || !palette.light) return palettePri
    val chroma = maxOf(palettePri.red, palettePri.green, palettePri.blue) -
        minOf(palettePri.red, palettePri.green, palettePri.blue)
    return if (chroma < 0.02f) rawInk else palettePri
}

internal data class ResolvedThemeSurfaces(
    val forceVoid: Boolean,
    val effectiveLight: Boolean,
    val bg: Color,
    val surf: Color,
    val surf2: Color,
    val rawInk: Color,
    val rawInk2: Color,
    val surfLowest: Color,
    val surfLow: Color,
    val surfDefault: Color,
    val surfHigh: Color,
    val surfHighest: Color,
    val surfDim: Color,
    val surfBright: Color,
    val surfVariant: Color,
    val panelSurfaces: List<Color>,
    val textSurfaces: List<Color>,
    val borderSurfaces: List<Color>,
    val mutedSurfaces: List<Color>,
)

internal fun clampHighContrastSurface(
    surface: Color,
    effectiveLight: Boolean,
    highContrast: Boolean,
): Color {
    if (!highContrast) return surface
    val anchor = if (effectiveLight) Color.Black else Color.White
    return if (ColorContrast.contrastRatio(anchor, surface) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
        surface
    } else {
        ColorContrast.ensureMinContrast(surface, anchor, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
    }
}

/**
 * Shared OLED Void surface and light-palette ink override constants applied when a layout pack
 * enables [LayoutPack.useVoidBackground] (such as LCARS and Metro). Used by both
 * [resolveThemeSurfaces] / [resolveDynamicThemeSurfaces] and
 * [CustomThemeCodec.auditCustomThemeContrast] so contrast auditing and Theme Studio indicators
 * match rendered colors.
 */
object OledVoidTokens {
    val BG = Color(0xFF000000)
    val SURF_LOW = Color(0xFF101016)
    val SURF = Color(0xFF16161F)
    val SURF2 = Color(0xFF1E1E2A)
    val LIGHT_INK = Color(0xFFF4F6FA)
    val LIGHT_INK2 = Color(0xFFC2C9D6)

    const val BG_HEX = "#000000"
    const val SURF_LOW_HEX = "#101016"
    const val SURF_HEX = "#16161F"
    const val SURF2_HEX = "#1E1E2A"
    const val LIGHT_INK_HEX = "#F4F6FA"
    const val LIGHT_INK2_HEX = "#C2C9D6"

    fun overrideHexForToken(tokenKey: String, isLightPalette: Boolean): String? = when (tokenKey) {
        "bg" -> BG_HEX
        "surf" -> SURF_HEX
        "surf2" -> SURF2_HEX
        "ink" -> if (isLightPalette) LIGHT_INK_HEX else null
        "ink2" -> if (isLightPalette) LIGHT_INK2_HEX else null
        else -> null
    }

    fun overrideColorForToken(tokenKey: String, isLightPalette: Boolean): Color? = when (tokenKey) {
        "bg" -> BG
        "surf" -> SURF
        "surf2" -> SURF2
        "ink" -> if (isLightPalette) LIGHT_INK else null
        "ink2" -> if (isLightPalette) LIGHT_INK2 else null
        else -> null
    }
}

private fun resolveThemeSurfaces(
    palette: PaletteDef,
    layout: LayoutPack,
    highContrast: Boolean = false,
): ResolvedThemeSurfaces {
    val forceVoid = layout.useVoidBackground
    val effectiveLight = palette.light && !forceVoid

    val bg = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.BG else palette.color("bg"),
        effectiveLight,
        highContrast,
    )
    val surf = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF else palette.color("surf"),
        effectiveLight,
        highContrast,
    )
    val surf2 = clampHighContrastSurface(
        if (forceVoid) {
            OledVoidTokens.SURF2
        } else {
            palette.surfaceContainerHigh?.let(::Color) ?: palette.color("surf2")
        },
        effectiveLight,
        highContrast,
    )

    val rawInk = if (forceVoid && palette.light) OledVoidTokens.LIGHT_INK else palette.color("ink")
    val rawInk2 = if (forceVoid && palette.light) OledVoidTokens.LIGHT_INK2 else palette.color("ink2")

    val panelSurfaces = listOf(bg, surf, surf2)
    val baseInk = ColorContrast.ensureMinContrastAgainstAll(rawInk, panelSurfaces, ColorContrast.WCAG_AA_TEXT)

    val surfLowest = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerLowest != null) {
            Color(palette.surfaceContainerLowest)
        } else if (effectiveLight) {
            Color.White
        } else {
            bg
        },
        effectiveLight,
        highContrast,
    )
    val surfLow = clampHighContrastSurface(
        when {
            forceVoid -> OledVoidTokens.SURF_LOW
            palette.surfaceContainerLow != null -> Color(palette.surfaceContainerLow)
            else -> ColorContrast.blend(bg, surf, 0.55f)
        },
        effectiveLight,
        highContrast,
    )
    val surfDefault = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainer != null) {
            Color(palette.surfaceContainer)
        } else {
            surf
        },
        effectiveLight,
        highContrast,
    )
    val surfHigh = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerHigh != null) {
            Color(palette.surfaceContainerHigh)
        } else {
            surf2
        },
        effectiveLight,
        highContrast,
    )
    val rawSurfHighest = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerHighest != null) {
            Color(palette.surfaceContainerHighest)
        } else if (effectiveLight) {
            ColorContrast.blend(surf2, baseInk, 0.08f)
        } else {
            ColorContrast.blend(surf2, baseInk, 0.10f)
        },
        effectiveLight,
        highContrast,
    )
    val surfHighest = if (rawSurfHighest == surfHigh) {
        clampHighContrastSurface(
            ColorContrast.blend(surfHigh, baseInk, 0.03f),
            effectiveLight,
            highContrast,
        )
    } else {
        rawSurfHighest
    }
    val surfDim = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceDim != null) {
            Color(palette.surfaceDim)
        } else if (effectiveLight) {
            ColorContrast.blend(bg, baseInk, 0.06f)
        } else {
            bg
        },
        effectiveLight,
        highContrast,
    )
    val surfBright = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceBright != null) {
            Color(palette.surfaceBright)
        } else if (effectiveLight) {
            Color.White
        } else {
            surfHighest
        },
        effectiveLight,
        highContrast,
    )
    val colorSchemeOverrides = if (!forceVoid) palette.colorScheme else null
    // Decoupled from surfaceContainerHigh (surfHigh) so recessed track/chip surfaces
    // never collapse to 1.00:1 against elevated panels.
    val synthesizedSurfVariant = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.45f)
    } else {
        ColorContrast.blend(bg, surf, 0.45f)
    }
    val surfVariant = colorSchemeOverrides?.surfaceVariant
        ?.let { clampHighContrastSurface(Color(it), effectiveLight, highContrast) }
        ?.takeUnless { it == surfHigh }
        ?: synthesizedSurfVariant

    val textSurfaces = listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)
    val borderSurfaces = if (highContrast) {
        listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)
    } else {
        listOf(bg, surf, surf2, surfHighest, surfBright, surfDim, surfVariant)
    }
    val mutedSurfaces = listOf(bg, surf, surfLowest, surfLow, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)

    return ResolvedThemeSurfaces(
        forceVoid = forceVoid,
        effectiveLight = effectiveLight,
        bg = bg,
        surf = surf,
        surf2 = surf2,
        rawInk = rawInk,
        rawInk2 = rawInk2,
        surfLowest = surfLowest,
        surfLow = surfLow,
        surfDefault = surfDefault,
        surfHigh = surfHigh,
        surfHighest = surfHighest,
        surfDim = surfDim,
        surfBright = surfBright,
        surfVariant = surfVariant,
        panelSurfaces = panelSurfaces,
        textSurfaces = textSurfaces,
        borderSurfaces = borderSurfaces,
        mutedSurfaces = mutedSurfaces,
    )
}

/**
 * Pure, unit-testable Material 3 [ColorScheme] builder for any [PaletteDef] × [LayoutPack] pair.
 *
 * Maps every M3 tonal & semantic slot (preventing default M3 purple/gray bleed) and enforces
 * WCAG 2.1 contrast automatically via [ColorContrast] (design §7).
 */
fun buildLinkpointColorScheme(
    palette: PaletteDef,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
): ColorScheme {
    val surfaces = resolveThemeSurfaces(palette, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val rawBg = surfaces.bg
    val rawSurf = surfaces.surf
    val rawSurf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveRawPrimary(palette, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val onPri = ColorContrast.bestOnColor(pri, palette.color("onpri"), ink, textFloor)

    val rawPriC = clampHighContrastSurface(
        if (forceVoid && palette.light) ColorContrast.blend(pri, rawBg, 0.72f) else palette.color("priC"),
        effectiveLight,
        highContrast,
    )
    val onPriC = ColorContrast.bestOnColor(rawPriC, palette.color("onpriC"), ink, textFloor)

    val colorSchemeOverrides = if (!forceVoid) palette.colorScheme else null

    val sec = ColorContrast.ensureMinContrastAgainstAll(palette.color("sec"), textSurfaces, textFloor)
    val onSec = ColorContrast.bestOnColor(sec, palette.color("onsec"), ink, textFloor)

    val rawSecContainer = colorSchemeOverrides?.secondaryContainer?.let(::Color) ?: if (effectiveLight) {
        ColorContrast.blend(sec, rawSurf, 0.76f)
    } else {
        ColorContrast.blend(sec, rawSurf2, 0.65f)
    }
    val guardedSecContainer = if (ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, rawSecContainer, 0.60f)) < textFloor) {
        var candidate = rawSecContainer
        var step = 0.05f
        while (step <= 1.0f && ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, candidate, 0.60f)) < textFloor) {
            candidate = ColorContrast.blend(rawSecContainer, rawSurf, step)
            step += 0.05f
        }
        candidate
    } else {
        rawSecContainer
    }
    val neutralSurfaces = setOf(
        surfaces.bg,
        surfaces.surf,
        surfaces.surfLowest,
        surfaces.surfLow,
        surfaces.surfDefault,
        surfaces.surfHigh,
        surfaces.surfHighest,
    )
    val baseSecContainer = clampHighContrastSurface(guardedSecContainer, effectiveLight, highContrast)
    val secContainer = if (baseSecContainer in neutralSurfaces) {
        val fallbackFactors = if (effectiveLight) {
            listOf(0.70f, 0.64f, 0.58f, 0.82f, 0.88f)
        } else {
            listOf(0.58f, 0.52f, 0.46f, 0.74f, 0.80f)
        }
        fallbackFactors.firstNotNullOfOrNull { factor ->
            val candidate = clampHighContrastSurface(
                ColorContrast.blend(sec, if (effectiveLight) rawSurf else rawSurf2, factor),
                effectiveLight,
                highContrast,
            )
            candidate.takeIf {
                it !in neutralSurfaces &&
                    ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, it, 0.60f)) >= textFloor
            }
        } ?: baseSecContainer
    } else {
        baseSecContainer
    }
    val onSecContainer = ColorContrast.bestOnColor(
        secContainer,
        colorSchemeOverrides?.onSecondaryContainer?.let(::Color) ?: ink,
        if (colorSchemeOverrides?.onSecondaryContainer != null) ink else rawBg,
        textFloor,
    )

    val tert = ColorContrast.ensureMinContrastAgainstAll(palette.color("sec2"), textSurfaces, textFloor)
    val onTert = ColorContrast.bestOnColor(
        tert,
        colorSchemeOverrides?.onTertiary?.let(::Color) ?: rawBg,
        ink,
        textFloor,
    )

    val rawTertContainer = colorSchemeOverrides?.tertiaryContainer?.let(::Color) ?: if (effectiveLight) {
        ColorContrast.blend(tert, rawSurf, 0.78f)
    } else {
        ColorContrast.blend(tert, rawSurf2, 0.68f)
    }
    val baseTertContainer = clampHighContrastSurface(
        rawTertContainer,
        effectiveLight,
        highContrast,
    )
    val tertContainer = if (baseTertContainer in neutralSurfaces) {
        val fallbackFactors = if (effectiveLight) {
            listOf(0.72f, 0.66f, 0.60f, 0.84f, 0.90f)
        } else {
            listOf(0.62f, 0.56f, 0.50f, 0.76f, 0.82f)
        }
        fallbackFactors.firstNotNullOfOrNull { factor ->
            val candidate = clampHighContrastSurface(
                ColorContrast.blend(tert, if (effectiveLight) rawSurf else rawSurf2, factor),
                effectiveLight,
                highContrast,
            )
            candidate.takeIf { it !in neutralSurfaces }
        } ?: baseTertContainer
    } else {
        baseTertContainer
    }
    val onTertContainer = ColorContrast.bestOnColor(
        tertContainer,
        colorSchemeOverrides?.onTertiaryContainer?.let(::Color) ?: ink,
        if (colorSchemeOverrides?.onTertiaryContainer != null) ink else rawBg,
        textFloor,
    )

    val err = if (colorVisionMode.isActive) {
        val rawOkAnchor = ColorVisionPalette.okAnchor(colorVisionMode, effectiveLight) ?: palette.color("ok")
        val rawWarnAnchor = ColorVisionPalette.warnAnchor(colorVisionMode, effectiveLight) ?: palette.color("warn")
        val rawErrAnchor = ColorVisionPalette.errorAnchor(colorVisionMode, effectiveLight) ?: palette.color("err")
        ColorContrast.solveCvdStatusTriad(
            rawOk = rawOkAnchor,
            rawWarn = rawWarnAnchor,
            rawError = rawErrAnchor,
            backgrounds = textSurfaces,
            minRatio = textFloor,
            mode = colorVisionMode,
            primary = pri,
        ).error
    } else {
        val rawErr = palette.color("err")
        val clampedErr = ColorContrast.ensureMinContrastAgainstAll(rawErr, textSurfaces, textFloor)
        ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedErr,
            anchor = pri,
            backgrounds = textSurfaces,
            minRatio = textFloor,
        )
    }
    val preferredOnErr = if (colorVisionMode.isActive) {
        if (effectiveLight) Color.White else rawBg
    } else {
        palette.optionalColor("onerr") ?: if (effectiveLight) Color.White else rawBg
    }
    val onErr = ColorContrast.bestOnColor(err, preferredOnErr, ink, textFloor)
    val rawErrContainer = if (!colorVisionMode.isActive && colorSchemeOverrides?.errorContainer != null) {
        Color(colorSchemeOverrides.errorContainer)
    } else if (effectiveLight) {
        ColorContrast.blend(err, Color.White, 0.84f)
    } else {
        ColorContrast.blend(err, rawBg, 0.72f)
    }
    val errContainer = clampHighContrastSurface(
        rawErrContainer,
        effectiveLight,
        highContrast,
    )
    val overrideOnErrContainer = if (!colorVisionMode.isActive) colorSchemeOverrides?.onErrorContainer else null
    val onErrContainer = ColorContrast.bestOnColor(
        errContainer,
        if (overrideOnErrContainer != null) Color(overrideOnErrContainer) else ink,
        if (overrideOnErrContainer != null) ink else err,
        textFloor,
    )

    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, rawSurf2, 0.55f)
    } else {
        palette.color("outv")
    }
    val outv = ColorContrast.ensureMinContrastAgainstAll(rawOutv, surfaces.borderSurfaces, panelChromeFloor)

    val outline = colorSchemeOverrides?.outline?.let { rawOutlineArgb ->
        val outlineFloor = ColorContrast.chromeFloor(highContrast)
        val outlineSurfaces = if (highContrast) {
            surfaces.borderSurfaces + surfaces.surfLow
        } else {
            surfaces.borderSurfaces
        }
        ColorContrast.ensureMinContrastAgainstAll(Color(rawOutlineArgb), outlineSurfaces, outlineFloor)
    } ?: ink2

    val surfVariant = surfaces.surfVariant

    val inverseSurface = colorSchemeOverrides?.inverseSurface?.let { rawInverseSurfaceArgb ->
        clampHighContrastSurface(
            Color(rawInverseSurfaceArgb).copy(alpha = 1f),
            effectiveLight = !effectiveLight,
            highContrast = highContrast,
        )
    } ?: ink
    val inverseOnSurface = ColorContrast.bestOnColor(
        inverseSurface,
        colorSchemeOverrides?.inverseOnSurface?.let(::Color) ?: rawBg,
        if (colorSchemeOverrides?.inverseOnSurface != null) rawBg else rawSurf,
        textFloor,
    )
    val inversePrimary = ColorContrast.ensureMinContrast(
        colorSchemeOverrides?.inversePrimary?.let { Color(it).copy(alpha = 1f) } ?: pri,
        inverseSurface,
        textFloor,
    )

    val base = if (effectiveLight) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = pri,
        onPrimary = onPri,
        primaryContainer = rawPriC,
        onPrimaryContainer = onPriC,
        inversePrimary = inversePrimary,
        secondary = sec,
        onSecondary = onSec,
        secondaryContainer = secContainer,
        onSecondaryContainer = onSecContainer,
        tertiary = tert,
        onTertiary = onTert,
        tertiaryContainer = tertContainer,
        onTertiaryContainer = onTertContainer,
        background = rawBg,
        onBackground = ink,
        surface = rawSurf,
        onSurface = ink,
        surfaceVariant = surfVariant,
        onSurfaceVariant = ink2,
        surfaceTint = pri,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = err,
        onError = onErr,
        errorContainer = errContainer,
        onErrorContainer = onErrContainer,
        outline = outline,
        outlineVariant = outv,
        scrim = Color.Black,
        surfaceBright = surfaces.surfBright,
        surfaceDim = surfaces.surfDim,
        surfaceContainerLowest = surfaces.surfLowest,
        surfaceContainerLow = surfaces.surfLow,
        surfaceContainer = surfaces.surfDefault,
        surfaceContainerHigh = surfaces.surfHigh,
        surfaceContainerHighest = surfaces.surfHighest,
    )
}

/**
 * Pure, unit-testable extra Linkpoint semantic tokens builder with automatic WCAG contrast.
 */
fun buildLinkpointExtraColors(
    palette: PaletteDef,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    scheme: ColorScheme? = null,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
): LinkpointColors {
    val resolvedScheme = scheme ?: buildLinkpointColorScheme(
        palette = palette,
        layout = layout,
        highContrast = highContrast,
        colorVisionMode = colorVisionMode,
    )
    val surfaces = resolveThemeSurfaces(palette, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val bg = surfaces.bg
    val surf = surfaces.surf
    val surf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val rawOk = ColorVisionPalette.okAnchor(colorVisionMode, effectiveLight) ?: palette.color("ok")
    val rawWarn = ColorVisionPalette.warnAnchor(colorVisionMode, effectiveLight) ?: palette.color("warn")
    val rawInfo = ColorVisionPalette.infoAnchor(colorVisionMode, effectiveLight) ?: palette.color("info")

    val ok: Color
    val warn: Color
    val info: Color
    if (colorVisionMode.isActive) {
        val rawErr = ColorVisionPalette.errorAnchor(colorVisionMode, effectiveLight) ?: palette.color("err")
        val resolved = ColorContrastCvdSolver.resolveCvdExtraStatusColors(
            rawOk = rawOk,
            rawWarn = rawWarn,
            rawErr = rawErr,
            rawInfo = rawInfo,
            resolvedPrimary = resolvedScheme.primary,
            resolvedError = resolvedScheme.error,
            backgrounds = textSurfaces,
            minRatio = textFloor,
            mode = colorVisionMode,
        )
        ok = resolved.first
        warn = resolved.second
        info = resolved.third
    } else {
        ok = ColorContrast.ensureMinContrastAgainstAll(rawOk, textSurfaces, textFloor)
        val clampedWarn = ColorContrast.ensureMinContrastAgainstAll(rawWarn, textSurfaces, textFloor)
        warn = ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedWarn,
            anchor = ok,
            backgrounds = textSurfaces,
            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
            minRatio = textFloor,
        )
        info = ColorContrast.ensureMinContrastAgainstAll(rawInfo, textSurfaces, textFloor)
    }
    val badgeFloor = if (highContrast) textFloor else chromeFloor
    val badge = ColorContrast.ensureMinContrastAgainstAll(palette.color("bdg"), textSurfaces, badgeFloor)
    val onBadge = ColorContrast.bestOnColor(badge, palette.color("onbdg"), ink, textFloor)
    val onOk = ColorContrast.bestOnColor(
        ok,
        if (colorVisionMode.isActive) bg else palette.optionalColor("onok") ?: bg,
        ink,
        textFloor,
    )
    val onWarn = ColorContrast.bestOnColor(
        warn,
        if (colorVisionMode.isActive) bg else palette.optionalColor("onwarn") ?: bg,
        ink,
        textFloor,
    )
    val onInfo = ColorContrast.bestOnColor(info, bg, ink, textFloor)
    val overlayScrim = if (effectiveLight) {
        ColorContrast.blend(ink, Color.Black, 0.65f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.55f)
    }
    val onOverlayScrim = ColorContrast.bestOnColor(
        overlayScrim,
        Color.White,
        ink,
        textFloor,
    )
    val specularHighlight = if (effectiveLight) {
        ColorContrast.blend(Color.White, ink, 0.18f)
    } else {
        ColorContrast.blend(ink, Color.White, 0.65f)
    }

    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15
    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveRawPrimary(palette, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, surf2, 0.55f)
    } else {
        palette.color("outv")
    }

    val trackFill = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.55f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.35f)
    }
    val hudScrim = if (effectiveLight) {
        ColorContrast.blend(bg, Color.White, 0.20f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.15f)
    }
    val trackOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawOutv,
        backgrounds = listOf(bg, surf, surf2, surfaces.surfHighest, trackFill, hudScrim),
        minRatio = panelChromeFloor,
    )
    val reticleHalo = ColorContrast.bestOnColor(
        container = pri,
        preferred = if (ColorContrast.relativeLuminance(pri) > 0.25) Color.Black else Color.White,
        alternate = ink,
        minRatio = textFloor,
    )

    val mutedTabOnBackground = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(ink, bg, 0.60f),
        backgrounds = listOf(bg, resolvedScheme.surfaceContainerLow),
        minRatio = textFloor,
    )
    val subtleTintedSurfaces = ContainerTone.entries.flatMap { tone ->
        val tint = resolvedScheme.subtleContainerTint(tone, highContrast = highContrast)
        listOf(
            ColorContrast.compositeOver(tint, resolvedScheme.surface),
            ColorContrast.compositeOver(tint, resolvedScheme.surfaceContainerHigh),
            ColorContrast.compositeOver(tint, resolvedScheme.surfaceContainerHighest),
        )
    }
    val mutedOnSurface = ColorContrast.ensureMinContrastAgainstAll(
        fg = palette.optionalColor("muted") ?: ColorContrast.blend(ink2, surf, 0.20f),
        backgrounds = surfaces.mutedSurfaces + subtleTintedSurfaces,
        minRatio = textFloor,
    )

    return LinkpointColors(
        ok = ok,
        warn = warn,
        info = info,
        sky1 = palette.color("sky1"),
        sky2 = palette.color("sky2"),
        ground = palette.color("gnd"),
        ground2 = palette.color("gnd2"),
        badge = badge,
        onBadge = onBadge,
        onOk = onOk,
        onWarn = onWarn,
        onInfo = onInfo,
        isLight = effectiveLight,
        overlayScrim = overlayScrim,
        onOverlayScrim = onOverlayScrim,
        specularHighlight = specularHighlight,
        trackFill = trackFill,
        trackOutline = trackOutline,
        hudScrim = hudScrim,
        reticleHalo = reticleHalo,
        mutedTabOnBackground = mutedTabOnBackground,
        mutedOnSurface = mutedOnSurface,
        metallic = palette.effects?.metallic?.takeIf { it.enabled },
        shadows = palette.effects?.shadows?.takeIf { it.enabled },
        shimmer = palette.effects?.shimmer?.takeIf { it.enabled },
    )
}
