package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopAccentBand

@Immutable
internal data class LcarsDesktopSweepColors(
    val capColor: Color,
    val primarySweepColor: Color,
    val secondarySweepColor: Color,
    val tertiarySweepColor: Color,
)

/**
 * Resolves WCAG 2.2 AA contrast-verified LCARS cap and three-segment sweep bar colors
 * for desktop bars and floating camera HUD chrome, respecting [accentBand] and [highContrast].
 */
internal fun resolveLcarsDesktopSweepColors(
    colorScheme: ColorScheme,
    surfaceBackground: Color,
    accentBand: DesktopAccentBand,
    highContrast: Boolean = false,
): LcarsDesktopSweepColors {
    val chromeColors = resolveLcarsChromeColors(
        colorScheme = colorScheme,
        highContrast = highContrast,
    )
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueSurface = surfaceBackground.copy(alpha = 1f)
    val primaryBand = chromeColors.inactivePrimaryBlocks[0].background
    val secondaryBand = chromeColors.inactivePrimaryBlocks[1].background
    val tertiaryBand = chromeColors.inactivePrimaryBlocks[2].background
    val rawPrimary = when (accentBand) {
        DesktopAccentBand.PRIMARY -> primaryBand
        DesktopAccentBand.SECONDARY -> secondaryBand
    }
    val rawSecondary = when (accentBand) {
        DesktopAccentBand.PRIMARY -> secondaryBand
        DesktopAccentBand.SECONDARY -> primaryBand
    }
    val resolvedPrimary = ColorContrast.ensureMinContrast(
        fg = rawPrimary,
        bg = opaqueSurface,
        minRatio = chromeFloor,
    )
    val resolvedSecondary = ColorContrast.ensureMinContrast(
        fg = rawSecondary,
        bg = opaqueSurface,
        minRatio = chromeFloor,
    )
    val resolvedTertiary = ColorContrast.ensureMinContrast(
        fg = tertiaryBand,
        bg = opaqueSurface,
        minRatio = chromeFloor,
    )
    return LcarsDesktopSweepColors(
        capColor = resolvedPrimary,
        primarySweepColor = resolvedPrimary,
        secondarySweepColor = resolvedSecondary,
        tertiarySweepColor = resolvedTertiary,
    )
}

@Immutable
internal data class LcarsRailBlockColors(
    val background: Color,
    val foreground: Color,
    val codeColor: Color,
    val badgeBackground: Color = foreground,
    val badgeForeground: Color = background,
    val borderColor: Color = Color.Unspecified,
    val borderSeparatorColor: Color = Color.Unspecified,
)

@Immutable
internal data class LcarsChromeColors(
    val activePrimaryBlock: LcarsRailBlockColors,
    val inactivePrimaryBlocks: List<LcarsRailBlockColors>,
    val activeSubViewBlock: LcarsRailBlockColors,
    val inactiveSubViewBlock: LcarsRailBlockColors,
    val lowerSpineBackground: Color,
    val lowerSpineForeground: Color,
) {
    fun primaryBlockFor(index: Int, active: Boolean): LcarsRailBlockColors = if (active) {
        activePrimaryBlock
    } else {
        inactivePrimaryBlocks[index.mod(inactivePrimaryBlocks.size)]
    }

    fun subViewBlockFor(active: Boolean): LcarsRailBlockColors = if (active) activeSubViewBlock else inactiveSubViewBlock
}

internal fun resolveLcarsChromeColors(
    colorScheme: ColorScheme,
    highContrast: Boolean = false,
): LcarsChromeColors {
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val railBackdrop = colorScheme.background.copy(alpha = 1f)
    val primaryBackdrops = listOf(
        railBackdrop,
        colorScheme.surface.copy(alpha = 1f),
    )

    val activePrimaryBg = ensureHighContrastLcarsContainer(
        candidate = colorScheme.onBackground.copy(alpha = 1f),
        backgrounds = primaryBackdrops,
        chromeFloor = chromeFloor,
        textFloor = textFloor,
        highContrast = highContrast,
    )
    val activePrimaryFg = ColorContrast.ensureMinContrast(
        colorScheme.background,
        activePrimaryBg,
        textFloor,
    )
    val activePrimaryBorderSeparatorColor: Color
    val activePrimaryBorderColor: Color
    if (highContrast) {
        activePrimaryBorderSeparatorColor = ColorContrast.ensureMinContrast(
            fg = railBackdrop,
            bg = activePrimaryBg,
            minRatio = chromeFloor,
        )
        activePrimaryBorderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary.copy(alpha = 1f),
            backgrounds = primaryBackdrops + activePrimaryBorderSeparatorColor,
            minRatio = chromeFloor,
        )
    } else {
        val singleBandBorder = resolveLcarsContrastBandColor(
            seed = colorScheme.primary.copy(alpha = 1f),
            backgrounds = primaryBackdrops + activePrimaryBg,
            minRatio = chromeFloor,
        )
        val singleBandPasses = (primaryBackdrops + activePrimaryBg).all {
            ColorContrast.contrastRatio(singleBandBorder, it) >= chromeFloor
        }
        if (singleBandPasses) {
            activePrimaryBorderSeparatorColor = Color.Unspecified
            activePrimaryBorderColor = singleBandBorder
        } else {
            activePrimaryBorderSeparatorColor = ColorContrast.ensureMinContrast(
                fg = railBackdrop,
                bg = activePrimaryBg,
                minRatio = chromeFloor,
            )
            activePrimaryBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.primary.copy(alpha = 1f),
                backgrounds = primaryBackdrops + activePrimaryBorderSeparatorColor,
                minRatio = chromeFloor,
            )
        }
    }
    val activePrimaryBlock = LcarsRailBlockColors(
        background = activePrimaryBg,
        foreground = activePrimaryFg,
        codeColor = resolveDimmedLcarsForeground(
            activePrimaryFg,
            activePrimaryBg,
            alpha = 0.8f,
            highContrast = highContrast,
        ),
        borderColor = activePrimaryBorderColor,
        borderSeparatorColor = activePrimaryBorderSeparatorColor,
    )

    val inactivePrimaryPairs = listOf(
        colorScheme.primary to colorScheme.onPrimary,
        colorScheme.secondary to colorScheme.onSecondary,
        colorScheme.tertiary to colorScheme.onTertiary,
        colorScheme.primaryContainer to colorScheme.onPrimaryContainer,
        colorScheme.secondary to colorScheme.onSecondary,
        colorScheme.tertiary to colorScheme.onTertiary,
    )
    val inactivePrimaryBlocks = inactivePrimaryPairs.mapIndexed { idx, (rawBg, rawFg) ->
        val bg = if (idx == 3) {
            resolveLcarsSlot3Background(
                seed = rawBg.copy(alpha = 1f),
                primaryBackdrops = primaryBackdrops,
                activePrimaryBg = activePrimaryBg,
                chromeFloor = chromeFloor,
                textFloor = textFloor,
                highContrast = highContrast,
            )
        } else {
            val contrastedBg = ColorContrast.ensureMinContrastAgainstAll(
                fg = rawBg.copy(alpha = 1f),
                backgrounds = primaryBackdrops,
                minRatio = chromeFloor,
            )
            ensureHighContrastLcarsContainer(
                candidate = contrastedBg,
                backgrounds = primaryBackdrops,
                chromeFloor = chromeFloor,
                textFloor = textFloor,
                highContrast = highContrast,
            )
        }
        val fg = ColorContrast.bestOnColor(
            container = bg,
            preferred = rawFg,
            alternate = colorScheme.scrim,
            minRatio = textFloor,
        )
        val needsSlot3HighContrastSeparator = highContrast &&
            idx == 3 &&
            ColorContrast.contrastRatio(bg, activePrimaryBg) < chromeFloor
        val slotBorderSeparatorColor = if (needsSlot3HighContrastSeparator) {
            ColorContrast.ensureMinContrast(
                fg = railBackdrop,
                bg = bg,
                minRatio = chromeFloor,
            )
        } else {
            Color.Unspecified
        }
        val slotBorderColor = if (needsSlot3HighContrastSeparator) {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.primary.copy(alpha = 1f),
                backgrounds = primaryBackdrops + slotBorderSeparatorColor,
                minRatio = chromeFloor,
            )
        } else {
            Color.Unspecified
        }
        LcarsRailBlockColors(
            background = bg,
            foreground = fg,
            codeColor = resolveDimmedLcarsForeground(fg, bg, alpha = 0.8f, highContrast = highContrast),
            borderColor = slotBorderColor,
            borderSeparatorColor = slotBorderSeparatorColor,
        )
    }

    val inactiveSubBg = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val inactiveSubBorderColor = ColorContrast.resolveInteractiveBorderColor(
        borderColor = colorScheme.outline.copy(alpha = 1f),
        backgrounds = listOf(railBackdrop),
        minRatio = chromeFloor,
        clampOpaque = true,
    )

    val subBackdrops = listOf(railBackdrop, inactiveSubBg)
    val contrastedActiveSubBg = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primaryContainer.copy(alpha = 1f),
        backgrounds = subBackdrops,
        minRatio = chromeFloor,
    )
    val activeSubBg = ensureHighContrastLcarsContainer(
        candidate = contrastedActiveSubBg,
        backgrounds = subBackdrops,
        chromeFloor = chromeFloor,
        textFloor = textFloor,
        highContrast = highContrast,
    )
    val activeSubFg = ColorContrast.bestOnColor(
        container = activeSubBg,
        preferred = colorScheme.onPrimaryContainer,
        alternate = colorScheme.scrim,
        minRatio = textFloor,
    )
    val activeSubBadgeBg = resolveLcarsHostCheckedContainer(
        candidate = colorScheme.primary.copy(alpha = 1f),
        backgrounds = listOf(activeSubBg),
        chromeFloor = chromeFloor,
        textFloor = textFloor,
    )
    val activeSubBadgeFg = ColorContrast.bestOnColor(
        container = activeSubBadgeBg,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.scrim,
        minRatio = textFloor,
    )
    val activeSubViewBlock = LcarsRailBlockColors(
        background = activeSubBg,
        foreground = activeSubFg,
        codeColor = resolveDimmedLcarsForeground(
            activeSubFg,
            activeSubBg,
            alpha = 0.75f,
            highContrast = highContrast,
        ),
        badgeBackground = activeSubBadgeBg,
        badgeForeground = activeSubBadgeFg,
    )

    val inactiveSubFg = ColorContrast.ensureMinContrast(
        colorScheme.onSurfaceVariant,
        inactiveSubBg,
        textFloor,
    )
    val inactiveSubBadgeBg = activeSubBg
    val inactiveSubBadgeFg = ColorContrast.bestOnColor(
        container = inactiveSubBadgeBg,
        preferred = colorScheme.onPrimaryContainer,
        alternate = colorScheme.scrim,
        minRatio = textFloor,
    )
    val inactiveSubViewBlock = LcarsRailBlockColors(
        background = inactiveSubBg,
        foreground = inactiveSubFg,
        codeColor = resolveDimmedLcarsForeground(
            inactiveSubFg,
            inactiveSubBg,
            alpha = 0.75f,
            highContrast = highContrast,
        ),
        badgeBackground = inactiveSubBadgeBg,
        badgeForeground = inactiveSubBadgeFg,
        borderColor = inactiveSubBorderColor,
    )

    val rawLowerSpineBackground = ColorContrast.blend(a = colorScheme.background, b = colorScheme.tertiary, fraction = 0.72f)
    val lowerSpineBackground = ensureHighContrastLcarsContainer(
        candidate = rawLowerSpineBackground,
        backgrounds = listOf(railBackdrop),
        chromeFloor = chromeFloor,
        textFloor = textFloor,
        highContrast = highContrast,
    )
    val lowerSpineForeground = ColorContrast.ensureMinContrast(
        colorScheme.onTertiary,
        lowerSpineBackground,
        textFloor,
    )

    return LcarsChromeColors(
        activePrimaryBlock = activePrimaryBlock,
        inactivePrimaryBlocks = inactivePrimaryBlocks,
        activeSubViewBlock = activeSubViewBlock,
        inactiveSubViewBlock = inactiveSubViewBlock,
        lowerSpineBackground = lowerSpineBackground,
        lowerSpineForeground = lowerSpineForeground,
    )
}

private fun resolveLcarsHostCheckedContainer(
    candidate: Color,
    backgrounds: List<Color>,
    chromeFloor: Double,
    textFloor: Double,
): Color {
    val opaque = candidate.copy(alpha = 1f)
    val opaqueBgs = backgrounds.map { it.copy(alpha = 1f) }
    fun supportsText(color: Color): Boolean = maxOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, color),
        ColorContrast.contrastRatio(ColorContrast.BLACK, color),
    ) >= textFloor
    fun passesAll(color: Color): Boolean = supportsText(color) &&
        opaqueBgs.all { ColorContrast.contrastRatio(color, it) >= chromeFloor }

    if (passesAll(opaque)) return opaque

    val avgBgLum = if (opaqueBgs.isEmpty()) {
        ColorContrast.relativeLuminance(opaque)
    } else {
        opaqueBgs.sumOf { ColorContrast.relativeLuminance(it) } / opaqueBgs.size.toDouble()
    }
    val targets = if (avgBgLum < 0.35) {
        listOf(ColorContrast.WHITE, ColorContrast.BLACK)
    } else {
        listOf(ColorContrast.BLACK, ColorContrast.WHITE)
    }
    for (target in targets) {
        for (step in 1..64) {
            val blended = ColorContrast.blend(opaque, target, step / 64f)
            if (passesAll(blended)) return blended
        }
    }
    val whitePasses = passesAll(ColorContrast.WHITE)
    val blackPasses = passesAll(ColorContrast.BLACK)
    return when {
        whitePasses && blackPasses -> if (avgBgLum < 0.35) ColorContrast.WHITE else ColorContrast.BLACK

        whitePasses -> ColorContrast.WHITE

        blackPasses -> ColorContrast.BLACK

        else -> {
            val whiteMin = opaqueBgs.minOfOrNull { ColorContrast.contrastRatio(ColorContrast.WHITE, it) } ?: 1.0
            val blackMin = opaqueBgs.minOfOrNull { ColorContrast.contrastRatio(ColorContrast.BLACK, it) } ?: 1.0
            if (whiteMin >= blackMin) ColorContrast.WHITE else ColorContrast.BLACK
        }
    }
}

private fun ensureHighContrastLcarsContainer(
    candidate: Color,
    backgrounds: List<Color>,
    chromeFloor: Double,
    textFloor: Double,
    highContrast: Boolean,
): Color {
    val opaque = candidate.copy(alpha = 1f)
    if (!highContrast) return opaque
    val opaqueBgs = backgrounds.map { it.copy(alpha = 1f) }
    fun supportsText(color: Color): Boolean = maxOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, color),
        ColorContrast.contrastRatio(ColorContrast.BLACK, color),
    ) >= textFloor
    fun passesAll(color: Color): Boolean = supportsText(color) &&
        opaqueBgs.all { ColorContrast.contrastRatio(color, it) >= chromeFloor }
    if (passesAll(opaque)) return opaque
    val avgBgLum = if (opaqueBgs.isEmpty()) {
        ColorContrast.relativeLuminance(opaque)
    } else {
        opaqueBgs.sumOf { ColorContrast.relativeLuminance(it) } / opaqueBgs.size.toDouble()
    }
    val preferLight = avgBgLum < 0.35
    val lightCandidate = ColorContrast.ensureMinContrast(opaque, ColorContrast.BLACK, textFloor).let {
        if (opaqueBgs.isEmpty() || opaqueBgs.all { bg -> ColorContrast.contrastRatio(it, bg) >= chromeFloor }) {
            it
        } else {
            ColorContrast.ensureMinContrastAgainstAll(it, opaqueBgs, chromeFloor)
        }
    }
    val darkCandidate = ColorContrast.ensureMinContrast(opaque, ColorContrast.WHITE, textFloor).let {
        if (opaqueBgs.isEmpty() || opaqueBgs.all { bg -> ColorContrast.contrastRatio(it, bg) >= chromeFloor }) {
            it
        } else {
            ColorContrast.ensureMinContrastAgainstAll(it, opaqueBgs, chromeFloor)
        }
    }
    val primary = if (preferLight) lightCandidate else darkCandidate
    val fallback = if (preferLight) darkCandidate else lightCandidate
    return when {
        passesAll(primary) -> primary
        passesAll(fallback) -> fallback
        preferLight -> ColorContrast.WHITE
        else -> ColorContrast.BLACK
    }
}

private fun resolveDimmedLcarsForeground(
    foreground: Color,
    background: Color,
    alpha: Float,
    highContrast: Boolean = false,
): Color {
    val opaqueBg = background.copy(alpha = 1f)
    val dimmed = ColorContrast.compositeOver(foreground.copy(alpha = alpha), opaqueBg)
    return ColorContrast.ensureMinContrast(dimmed, opaqueBg, ColorContrast.textFloor(highContrast))
}

private fun resolveLcarsContrastBandColor(
    seed: Color,
    backgrounds: List<Color>,
    minRatio: Double,
): Color {
    val opaqueSeed = seed.copy(alpha = 1f)
    val bgs = backgrounds.map { it.copy(alpha = 1f) }
    if (bgs.all { ColorContrast.contrastRatio(opaqueSeed, it) >= minRatio }) return opaqueSeed
    var best = opaqueSeed
    var bestMin = bgs.minOf { ColorContrast.contrastRatio(opaqueSeed, it) }
    for (step in 1..64) {
        val t = step / 64f
        for (target in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
            val candidate = ColorContrast.blend(opaqueSeed, target, t)
            val ratio = bgs.minOf { ColorContrast.contrastRatio(candidate, it) }
            if (ratio >= minRatio) return candidate
            if (ratio > bestMin) {
                bestMin = ratio
                best = candidate
            }
        }
    }
    return best
}

private fun resolveLcarsSlot3Background(
    seed: Color,
    primaryBackdrops: List<Color>,
    activePrimaryBg: Color,
    chromeFloor: Double,
    textFloor: Double,
    highContrast: Boolean,
): Color {
    val opaqueSeed = seed.copy(alpha = 1f)
    val opaquePrimaryBgs = primaryBackdrops.map { it.copy(alpha = 1f) }
    val opaqueActiveBg = activePrimaryBg.copy(alpha = 1f)
    if (!highContrast) {
        return resolveLcarsContrastBandColor(
            seed = opaqueSeed,
            backgrounds = opaquePrimaryBgs + opaqueActiveBg,
            minRatio = chromeFloor,
        )
    }
    fun supportsText(color: Color): Boolean = maxOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, color),
        ColorContrast.contrastRatio(ColorContrast.BLACK, color),
    ) >= textFloor
    fun passesAll(color: Color): Boolean = supportsText(color) &&
        opaquePrimaryBgs.all { ColorContrast.contrastRatio(color, it) >= chromeFloor } &&
        ColorContrast.contrastRatio(color, opaqueActiveBg) >= chromeFloor

    if (passesAll(opaqueSeed)) return opaqueSeed
    for (step in 1..64) {
        val t = step / 64f
        for (target in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
            val candidate = ColorContrast.blend(opaqueSeed, target, t)
            if (passesAll(candidate)) return candidate
        }
    }
    return ensureHighContrastLcarsContainer(
        candidate = resolveLcarsContrastBandColor(
            seed = opaqueSeed,
            backgrounds = opaquePrimaryBgs + opaqueActiveBg,
            minRatio = chromeFloor,
        ),
        backgrounds = opaquePrimaryBgs,
        chromeFloor = chromeFloor,
        textFloor = textFloor,
        highContrast = true,
    )
}
