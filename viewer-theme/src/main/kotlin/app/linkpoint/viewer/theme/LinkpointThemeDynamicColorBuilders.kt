package app.linkpoint.viewer.theme

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Returns true when Android 12+ (API 31+) Material You dynamic color APIs are available. */
fun isDynamicColorSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

private fun resolveDynamicRawPrimary(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    forceVoid: Boolean,
    rawInk: Color,
): Color {
    val dynamicPri = dynamicScheme.primary.copy(alpha = 1f)
    if (!forceVoid || !isLight) return dynamicPri
    val chroma = maxOf(dynamicPri.red, dynamicPri.green, dynamicPri.blue) -
        minOf(dynamicPri.red, dynamicPri.green, dynamicPri.blue)
    return if (chroma < 0.02f) rawInk else dynamicPri
}

private fun resolveDynamicThemeSurfaces(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack,
    highContrast: Boolean = false,
): ResolvedThemeSurfaces {
    val forceVoid = layout.useVoidBackground
    val effectiveLight = isLight && !forceVoid

    val bg = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.BG else dynamicScheme.background.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surf = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF else dynamicScheme.surface.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surf2 = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF2 else dynamicScheme.surfaceContainerHigh.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )

    val rawInk = if (forceVoid && isLight) OledVoidTokens.LIGHT_INK else dynamicScheme.onSurface.copy(alpha = 1f)
    val rawInk2 = if (forceVoid && isLight) OledVoidTokens.LIGHT_INK2 else dynamicScheme.onSurfaceVariant.copy(alpha = 1f)

    val panelSurfaces = listOf(bg, surf, surf2)
    val baseInk = ColorContrast.ensureMinContrastAgainstAll(rawInk, panelSurfaces, ColorContrast.WCAG_AA_TEXT)

    val surfLowest = clampHighContrastSurface(
        if (forceVoid) bg else dynamicScheme.surfaceContainerLowest.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfLow = clampHighContrastSurface(
        if (forceVoid) ColorContrast.blend(bg, surf, 0.55f) else dynamicScheme.surfaceContainerLow.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfDefault = clampHighContrastSurface(
        if (forceVoid) surf else dynamicScheme.surfaceContainer.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfHigh = clampHighContrastSurface(
        if (forceVoid) surf2 else dynamicScheme.surfaceContainerHigh.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfHighest = clampHighContrastSurface(
        if (forceVoid) {
            ColorContrast.blend(surf2, baseInk, 0.10f)
        } else {
            dynamicScheme.surfaceContainerHighest.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val surfDim = clampHighContrastSurface(
        if (forceVoid) bg else dynamicScheme.surfaceDim.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfBright = clampHighContrastSurface(
        if (forceVoid) surfHighest else dynamicScheme.surfaceBright.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    // Decoupled from surfaceContainerHigh (surfHigh) so recessed track/chip surfaces
    // never collapse to 1.00:1 against elevated panels.
    val synthesizedSurfVariant = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.45f)
    } else {
        ColorContrast.blend(bg, surf, 0.45f)
    }
    val surfVariant = if (forceVoid) {
        synthesizedSurfVariant
    } else {
        clampHighContrastSurface(
            dynamicScheme.surfaceVariant.copy(alpha = 1f),
            effectiveLight,
            highContrast,
        ).takeUnless { it == surfHigh } ?: synthesizedSurfVariant
    }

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
 * Pure, JVM-testable Material 3 [ColorScheme] builder that adapts an Android 12+ dynamic
 * [ColorScheme] (from `dynamicDarkColorScheme` / `dynamicLightColorScheme`) into Linkpoint's
 * WCAG 2.1 AA contrast-guarded pipeline and layout pack void-background rules.
 */
fun buildLinkpointColorScheme(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
): ColorScheme {
    val surfaces = resolveDynamicThemeSurfaces(dynamicScheme, isLight, layout, highContrast)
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
        resolveDynamicRawPrimary(dynamicScheme, isLight, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val onPri = ColorContrast.bestOnColor(
        pri,
        dynamicScheme.onPrimary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val rawPriC = clampHighContrastSurface(
        if (forceVoid && isLight) {
            ColorContrast.blend(pri, rawBg, 0.72f)
        } else {
            dynamicScheme.primaryContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onPriC = ColorContrast.bestOnColor(
        rawPriC,
        dynamicScheme.onPrimaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val sec = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.secondary.copy(alpha = 1f),
        textSurfaces,
        textFloor,
    )
    val onSec = ColorContrast.bestOnColor(
        sec,
        dynamicScheme.onSecondary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val rawSecContainer = if (forceVoid && isLight) {
        ColorContrast.blend(sec, rawSurf2, 0.65f)
    } else {
        dynamicScheme.secondaryContainer.copy(alpha = 1f)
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
    val secContainer = clampHighContrastSurface(guardedSecContainer, effectiveLight, highContrast)
    val onSecContainer = ColorContrast.bestOnColor(
        secContainer,
        dynamicScheme.onSecondaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val tert = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.tertiary.copy(alpha = 1f),
        textSurfaces,
        textFloor,
    )
    val onTert = ColorContrast.bestOnColor(
        tert,
        dynamicScheme.onTertiary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val tertContainer = clampHighContrastSurface(
        if (forceVoid && isLight) {
            ColorContrast.blend(tert, rawSurf2, 0.68f)
        } else {
            dynamicScheme.tertiaryContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onTertContainer = ColorContrast.bestOnColor(
        tertContainer,
        dynamicScheme.onTertiaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val baseline = Palettes.dynamicFallbackFor(darkTheme = !effectiveLight)
    val err = if (colorVisionMode.isActive) {
        val rawDynamicOk = ColorVisionPalette.okAnchor(colorVisionMode, effectiveLight) ?: baseline.color("ok")
        val rawDynamicWarn = ColorVisionPalette.warnAnchor(colorVisionMode, effectiveLight) ?: baseline.color("warn")
        val rawDynamicErr = ColorVisionPalette.errorAnchor(colorVisionMode, effectiveLight)
            ?: dynamicScheme.error.copy(alpha = 1f)
        ColorContrast.solveCvdStatusTriad(
            rawOk = rawDynamicOk,
            rawWarn = rawDynamicWarn,
            rawError = rawDynamicErr,
            backgrounds = textSurfaces,
            minRatio = textFloor,
            mode = colorVisionMode,
            primary = pri,
        ).error
    } else {
        val rawDynamicErr = dynamicScheme.error.copy(alpha = 1f)
        val clampedErr = ColorContrast.ensureMinContrastAgainstAll(
            rawDynamicErr,
            textSurfaces,
            textFloor,
        )
        val shiftedErr = ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedErr,
            anchor = pri,
            backgrounds = textSurfaces,
            minRatio = textFloor,
        )
        if (
            ColorContrast.hueDistance(ColorContrast.toHsl(shiftedErr).h, ColorContrast.toHsl(pri).h) < ColorContrast.STATUS_ERR_PRIMARY_MIN_HUE_DEG &&
            ColorContrast.contrastRatio(shiftedErr, pri) < ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO
        ) {
            ColorContrast.ensureStatusDistinctFromAnchor(
                status = ColorContrast.ensureMinContrastAgainstAll(
                    baseline.color("err"),
                    textSurfaces,
                    textFloor,
                ),
                anchor = pri,
                backgrounds = textSurfaces,
                minRatio = textFloor,
            )
        } else {
            shiftedErr
        }
    }
    val onErr = ColorContrast.bestOnColor(
        err,
        if (colorVisionMode.isActive) {
            if (effectiveLight) Color.White else rawBg
        } else {
            dynamicScheme.onError.copy(alpha = 1f)
        },
        ink,
        textFloor,
    )
    val errContainer = clampHighContrastSurface(
        if (colorVisionMode.isActive) {
            if (effectiveLight) {
                ColorContrast.blend(err, Color.White, 0.84f)
            } else {
                ColorContrast.blend(err, rawBg, 0.72f)
            }
        } else if (forceVoid && isLight) {
            ColorContrast.blend(err, rawBg, 0.72f)
        } else {
            dynamicScheme.errorContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onErrContainer = ColorContrast.bestOnColor(
        errContainer,
        if (colorVisionMode.isActive) ink else dynamicScheme.onErrorContainer.copy(alpha = 1f),
        if (colorVisionMode.isActive) err else ink,
        textFloor,
    )

    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, rawSurf2, 0.55f)
    } else {
        dynamicScheme.outlineVariant.copy(alpha = 1f)
    }
    val outv = ColorContrast.ensureMinContrastAgainstAll(rawOutv, surfaces.borderSurfaces, panelChromeFloor)

    val outline = if (forceVoid) {
        ink2
    } else {
        val outlineFloor = ColorContrast.chromeFloor(highContrast)
        val outlineSurfaces = if (highContrast) {
            surfaces.borderSurfaces + surfaces.surfLow
        } else {
            surfaces.borderSurfaces
        }
        ColorContrast.ensureMinContrastAgainstAll(
            dynamicScheme.outline.copy(alpha = 1f),
            outlineSurfaces,
            outlineFloor,
        )
    }

    val surfVariant = surfaces.surfVariant

    val inverseSurface = if (forceVoid) {
        ink
    } else {
        clampHighContrastSurface(
            dynamicScheme.inverseSurface.copy(alpha = 1f),
            effectiveLight = !effectiveLight,
            highContrast = highContrast,
        )
    }
    val inverseOnSurface = if (forceVoid) {
        ColorContrast.bestOnColor(inverseSurface, rawBg, rawSurf, textFloor)
    } else {
        ColorContrast.bestOnColor(
            inverseSurface,
            dynamicScheme.inverseOnSurface.copy(alpha = 1f),
            rawBg,
            textFloor,
        )
    }
    val inversePrimary = if (forceVoid) {
        ColorContrast.ensureMinContrast(pri, inverseSurface, textFloor)
    } else {
        ColorContrast.ensureMinContrast(
            dynamicScheme.inversePrimary.copy(alpha = 1f),
            inverseSurface,
            textFloor,
        )
    }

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
 * Pure, JVM-testable extra Linkpoint semantic tokens builder for an Android 12+ dynamic
 * [ColorScheme], deriving positive, info, and backdrop tokens directly from [dynamicScheme]
 * with automatic WCAG 2.1 AA contrast and CVD anchor precedence.
 */
fun buildLinkpointExtraColors(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    scheme: ColorScheme? = null,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
): LinkpointColors {
    val resolvedScheme = scheme ?: buildLinkpointColorScheme(
        dynamicScheme = dynamicScheme,
        isLight = isLight,
        layout = layout,
        highContrast = highContrast,
        colorVisionMode = colorVisionMode,
    )
    val surfaces = resolveDynamicThemeSurfaces(dynamicScheme, isLight, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val baseline = Palettes.dynamicFallbackFor(darkTheme = !effectiveLight)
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

    val dynamicPrimary = dynamicScheme.primary.copy(alpha = 1f)
    val dynamicTertiary = dynamicScheme.tertiary.copy(alpha = 1f)
    val rawDynamicOk = ColorVisionPalette.okAnchor(colorVisionMode, effectiveLight)
        ?: ColorContrast.harmonizeSemanticGreen(
            primary = dynamicPrimary,
            isLight = effectiveLight,
        )
    val rawDynamicWarn = ColorVisionPalette.warnAnchor(colorVisionMode, effectiveLight) ?: baseline.color("warn")
    val rawDynamicInfo = ColorVisionPalette.infoAnchor(colorVisionMode, effectiveLight)
        ?: ColorContrast.blend(dynamicTertiary, dynamicPrimary, 0.18f)

    val ok: Color
    val warn: Color
    val info: Color
    if (colorVisionMode.isActive) {
        val rawDynamicErr = ColorVisionPalette.errorAnchor(colorVisionMode, effectiveLight)
            ?: dynamicScheme.error.copy(alpha = 1f)
        val resolved = ColorContrastCvdSolver.resolveCvdExtraStatusColors(
            rawOk = rawDynamicOk,
            rawWarn = rawDynamicWarn,
            rawErr = rawDynamicErr,
            rawInfo = rawDynamicInfo,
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
        val clampedOk = ColorContrast.ensureMinContrastAgainstAll(
            rawDynamicOk,
            textSurfaces,
            textFloor,
        )
        ok = ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedOk,
            anchor = resolvedScheme.error,
            backgrounds = textSurfaces,
            minHueDeg = ColorContrast.STATUS_OK_ERR_MIN_HUE_DEG,
            minRatio = textFloor,
        )
        val clampedWarn = ColorContrast.ensureMinContrastAgainstAll(
            rawDynamicWarn,
            textSurfaces,
            textFloor,
        )
        val warnAfterOk = ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedWarn,
            anchor = ok,
            backgrounds = textSurfaces,
            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
            minRatio = textFloor,
        )
        warn = ColorContrast.ensureStatusDistinctFromAnchor(
            status = warnAfterOk,
            anchor = resolvedScheme.error,
            backgrounds = textSurfaces,
            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
            minRatio = textFloor,
        )
        info = ColorContrast.ensureMinContrastAgainstAll(
            rawDynamicInfo,
            textSurfaces,
            textFloor,
        )
    }
    val badgeFloor = if (highContrast) textFloor else chromeFloor
    val badge = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.secondary.copy(alpha = 1f),
        textSurfaces,
        badgeFloor,
    )
    val onBadge = ColorContrast.bestOnColor(
        badge,
        dynamicScheme.onSecondary.copy(alpha = 1f),
        ink,
        textFloor,
    )
    val onOk = ColorContrast.bestOnColor(ok, bg, ink, textFloor)
    val onWarn = ColorContrast.bestOnColor(
        warn,
        if (colorVisionMode.isActive) bg else baseline.optionalColor("onwarn") ?: bg,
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
        resolveDynamicRawPrimary(dynamicScheme, isLight, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, surf2, 0.55f)
    } else {
        dynamicScheme.outlineVariant.copy(alpha = 1f)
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
        fg = ColorContrast.blend(ink2, surf, 0.20f),
        backgrounds = surfaces.mutedSurfaces + subtleTintedSurfaces,
        minRatio = textFloor,
    )

    return LinkpointColors(
        ok = ok,
        warn = warn,
        info = info,
        sky1 = dynamicScheme.primaryContainer.copy(alpha = 1f),
        sky2 = dynamicScheme.secondaryContainer.copy(alpha = 1f),
        ground = dynamicScheme.surfaceContainerLow.copy(alpha = 1f),
        ground2 = dynamicScheme.surfaceContainerHighest.copy(alpha = 1f),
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
        metallic = null,
    )
}
