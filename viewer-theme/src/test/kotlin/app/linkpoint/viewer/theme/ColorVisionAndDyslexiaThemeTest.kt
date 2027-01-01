package app.linkpoint.viewer.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.isSpecified
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class ColorVisionAndDyslexiaThemeTest {

    @Test
    fun colorVisionModeRoundTripsStorageKeysAndFallsBackToOff() {
        for (mode in ColorVisionMode.entries) {
            assertEquals(mode, ColorVisionMode.fromStorageKey(mode.storageKey))
        }
        assertEquals(ColorVisionMode.OFF, ColorVisionMode.fromStorageKey(null))
        assertEquals(ColorVisionMode.OFF, ColorVisionMode.fromStorageKey(""))
        assertEquals(ColorVisionMode.OFF, ColorVisionMode.fromStorageKey("unknown_mode"))
    }

    @Test
    fun staticCvdInfoAnchorsAreDistinctFromOkWarnAndErrorAnchors() {
        val cvdModes = listOf(
            ColorVisionMode.PROTANOPIA,
            ColorVisionMode.DEUTERANOPIA,
            ColorVisionMode.TRITANOPIA,
        )
        for (mode in cvdModes) {
            for (isLight in listOf(true, false)) {
                val label = "$mode/isLight=$isLight"
                val info = requireNotNull(ColorVisionPalette.infoAnchor(mode, isLight))
                val ok = requireNotNull(ColorVisionPalette.okAnchor(mode, isLight))
                val warn = requireNotNull(ColorVisionPalette.warnAnchor(mode, isLight))
                val error = requireNotNull(ColorVisionPalette.errorAnchor(mode, isLight))
                val simInfo = ColorVisionPalette.simulateCvd(info, mode)
                for ((otherName, otherColor) in listOf("ok" to ok, "warn" to warn, "error" to error)) {
                    val simOther = ColorVisionPalette.simulateCvd(otherColor, mode)
                    val dist = rgbDistance(simInfo, simOther)
                    assertTrue(
                        "Expected static infoAnchor vs ${otherName}Anchor simulated RGB distance >= 0.20 for $label, got $dist",
                        dist >= 0.20f,
                    )
                    assertTrue(
                        "Expected static infoAnchor vs ${otherName}Anchor distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(
                            a = info,
                            b = otherColor,
                            mode = mode,
                            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun cvdPalettesMaintainWcagContrastAndSimulatedSeparationAcrossLightAndDark() {
        assertEquals("Expected exhaustive 64-palette canonical sweep", 64, Palettes.ALL.size)
        val cvdModes = listOf(
            ColorVisionMode.PROTANOPIA,
            ColorVisionMode.DEUTERANOPIA,
            ColorVisionMode.TRITANOPIA,
        )
        val surfaceModes = listOf(
            Triple("standard", LayoutPacks.DEFAULT, false),
            Triple("highContrast", LayoutPacks.DEFAULT, true),
            Triple("oledVoid", LayoutPacks.LCARS, false),
            Triple("oledVoid+highContrast", LayoutPacks.LCARS, true),
        )

        for ((surfaceLabel, layout, highContrast) in surfaceModes) {
            for (palette in Palettes.ALL) {
                for (mode in cvdModes) {
                    val label = "${palette.key}/$mode/$surfaceLabel"
                    val cs = buildLinkpointColorScheme(
                        palette = palette,
                        layout = layout,
                        highContrast = highContrast,
                        colorVisionMode = mode,
                    )
                    val extra = buildLinkpointExtraColors(
                        palette = palette,
                        layout = layout,
                        scheme = cs,
                        highContrast = highContrast,
                        colorVisionMode = mode,
                    )

                    // WCAG text contrast for on-status pairs and semantic accents on primary surfaces.
                    assertTrue(
                        "Expected onErrorContainer/errorContainer >= 4.5 for $label",
                        ColorContrast.contrastRatio(cs.onErrorContainer, cs.errorContainer) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected onError/error >= 4.5 for $label",
                        ColorContrast.contrastRatio(cs.onError, cs.error) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected onOk/ok >= 4.5 for $label",
                        ColorContrast.contrastRatio(extra.onOk, extra.ok) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected onWarn/warn >= 4.5 for $label",
                        ColorContrast.contrastRatio(extra.onWarn, extra.warn) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected onInfo/info >= 4.5 for $label",
                        ColorContrast.contrastRatio(extra.onInfo, extra.info) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    for ((tokenName, tokenColor) in listOf(
                        "ok" to extra.ok,
                        "warn" to extra.warn,
                        "error" to cs.error,
                        "info" to extra.info,
                    )) {
                        for ((surfName, surfColor) in listOf(
                            "background" to cs.background,
                            "surface" to cs.surface,
                            "surfaceContainer" to cs.surfaceContainer,
                            "surfaceContainerHigh" to cs.surfaceContainerHigh,
                        )) {
                            val ratio = ColorContrast.contrastRatio(tokenColor, surfColor)
                            assertTrue(
                                "Expected $tokenName on $surfName >= 4.5 for $label, got $ratio",
                                ratio >= ColorContrast.WCAG_AA_TEXT,
                            )
                        }
                    }

                    // Under highContrast = true, never collapse status tokens to pure white/black.
                    if (highContrast) {
                        val neutralCollapsed = listOf(extra.ok, extra.warn, cs.error, extra.info)
                            .count { it == Color.White || it == Color.Black }
                        assertTrue(
                            "Expected no status tokens collapsed to #FFFFFF/#000000 for $label, got $neutralCollapsed",
                            neutralCollapsed == 0,
                        )
                    }

                    // Under CVD simulation, all status pairs (including info) must stay separated >= 0.20 and hue/lum distinct.
                    val simOk = ColorVisionPalette.simulateCvd(extra.ok, mode)
                    val simWarn = ColorVisionPalette.simulateCvd(extra.warn, mode)
                    val simError = ColorVisionPalette.simulateCvd(cs.error, mode)
                    val simInfo = ColorVisionPalette.simulateCvd(extra.info, mode)

                    val distOkError = rgbDistance(simOk, simError)
                    val distWarnError = rgbDistance(simWarn, simError)
                    val distOkWarn = rgbDistance(simOk, simWarn)
                    val distInfoOk = rgbDistance(simInfo, simOk)
                    val distInfoWarn = rgbDistance(simInfo, simWarn)
                    val distInfoError = rgbDistance(simInfo, simError)

                    assertTrue(
                        "Expected simulated ok vs error >= 0.20 for $label, got $distOkError",
                        distOkError >= 0.20f,
                    )
                    assertTrue(
                        "Expected simulated warn vs error >= 0.20 for $label, got $distWarnError",
                        distWarnError >= 0.20f,
                    )
                    assertTrue(
                        "Expected simulated ok vs warn >= 0.20 for $label, got $distOkWarn",
                        distOkWarn >= 0.20f,
                    )
                    assertTrue(
                        "Expected simulated info vs ok >= 0.20 for $label, got $distInfoOk",
                        distInfoOk >= 0.20f,
                    )
                    assertTrue(
                        "Expected simulated info vs warn >= 0.20 for $label, got $distInfoWarn",
                        distInfoWarn >= 0.20f,
                    )
                    assertTrue(
                        "Expected simulated info vs error >= 0.20 for $label, got $distInfoError",
                        distInfoError >= 0.20f,
                    )
                    assertTrue(
                        "Expected simulated ok vs error hue/lum distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(
                            a = extra.ok,
                            b = cs.error,
                            mode = mode,
                            minHueDeg = ColorContrast.STATUS_OK_ERR_MIN_HUE_DEG,
                        ),
                    )
                    assertTrue(
                        "Expected simulated warn vs error hue/lum distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(
                            a = extra.warn,
                            b = cs.error,
                            mode = mode,
                            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
                        ),
                    )
                    assertTrue(
                        "Expected simulated ok vs warn hue/lum distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(
                            a = extra.ok,
                            b = extra.warn,
                            mode = mode,
                            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
                        ),
                    )
                    assertTrue(
                        "Expected simulated info vs ok hue/lum distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(
                            a = extra.info,
                            b = extra.ok,
                            mode = mode,
                            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
                        ),
                    )
                    assertTrue(
                        "Expected simulated info vs warn hue/lum distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(
                            a = extra.info,
                            b = extra.warn,
                            mode = mode,
                            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
                        ),
                    )
                    assertTrue(
                        "Expected simulated info vs error hue/lum distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(
                            a = extra.info,
                            b = cs.error,
                            mode = mode,
                            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun dynamicSchemeCvdTriadMaintainsSeparationAndOnStatusContrast() {
        val dynamicCases = listOf(
            "dynamic_dark" to (false to darkColorScheme()),
            "dynamic_light" to (true to lightColorScheme()),
        )
        val cvdModes = listOf(
            ColorVisionMode.PROTANOPIA,
            ColorVisionMode.DEUTERANOPIA,
            ColorVisionMode.TRITANOPIA,
        )
        val surfaceModes = listOf(
            Triple("standard", LayoutPacks.DEFAULT, false),
            Triple("highContrast", LayoutPacks.DEFAULT, true),
            Triple("oledVoid", LayoutPacks.LCARS, false),
            Triple("oledVoid+highContrast", LayoutPacks.LCARS, true),
        )

        for ((name, pair) in dynamicCases) {
            val (isLight, rawScheme) = pair
            for ((surfaceLabel, layout, highContrast) in surfaceModes) {
                val offScheme = buildLinkpointColorScheme(
                    dynamicScheme = rawScheme,
                    isLight = isLight,
                    layout = layout,
                    highContrast = highContrast,
                    colorVisionMode = ColorVisionMode.OFF,
                )
                val offExtra = buildLinkpointExtraColors(
                    dynamicScheme = rawScheme,
                    isLight = isLight,
                    layout = layout,
                    scheme = offScheme,
                    highContrast = highContrast,
                    colorVisionMode = ColorVisionMode.OFF,
                )

                for (mode in cvdModes) {
                    val label = "$name/$mode/$surfaceLabel"
                    val cs = buildLinkpointColorScheme(
                        dynamicScheme = rawScheme,
                        isLight = isLight,
                        layout = layout,
                        highContrast = highContrast,
                        colorVisionMode = mode,
                    )
                    val extra = buildLinkpointExtraColors(
                        dynamicScheme = rawScheme,
                        isLight = isLight,
                        layout = layout,
                        scheme = cs,
                        highContrast = highContrast,
                        colorVisionMode = mode,
                    )

                    assertTrue(
                        "Expected dynamic onOk/ok >= 4.5 for $label",
                        ColorContrast.contrastRatio(extra.onOk, extra.ok) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected dynamic onWarn/warn >= 4.5 for $label",
                        ColorContrast.contrastRatio(extra.onWarn, extra.warn) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected dynamic onError/error >= 4.5 for $label",
                        ColorContrast.contrastRatio(cs.onError, cs.error) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected dynamic onInfo/info >= 4.5 for $label",
                        ColorContrast.contrastRatio(extra.onInfo, extra.info) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    if (highContrast) {
                        val neutralCollapsed = listOf(extra.ok, extra.warn, cs.error, extra.info)
                            .count { it == Color.White || it == Color.Black }
                        assertTrue(
                            "Expected no dynamic status tokens collapsed to #FFFFFF/#000000 for $label, got $neutralCollapsed",
                            neutralCollapsed == 0,
                        )
                    }

                    val simOk = ColorVisionPalette.simulateCvd(extra.ok, mode)
                    val simWarn = ColorVisionPalette.simulateCvd(extra.warn, mode)
                    val simError = ColorVisionPalette.simulateCvd(cs.error, mode)
                    val simInfo = ColorVisionPalette.simulateCvd(extra.info, mode)

                    assertTrue(
                        "Expected dynamic simulated info vs ok >= 0.20 for $label",
                        rgbDistance(simInfo, simOk) >= 0.20f,
                    )
                    assertTrue(
                        "Expected dynamic simulated info vs warn >= 0.20 for $label",
                        rgbDistance(simInfo, simWarn) >= 0.20f,
                    )
                    assertTrue(
                        "Expected dynamic simulated info vs error >= 0.20 for $label",
                        rgbDistance(simInfo, simError) >= 0.20f,
                    )
                    assertTrue(
                        "Expected dynamic ok vs error distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(extra.ok, cs.error, mode, ColorContrast.STATUS_OK_ERR_MIN_HUE_DEG),
                    )
                    assertTrue(
                        "Expected dynamic warn vs error distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(extra.warn, cs.error, mode, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG),
                    )
                    assertTrue(
                        "Expected dynamic ok vs warn distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(extra.ok, extra.warn, mode, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG),
                    )
                    assertTrue(
                        "Expected dynamic info vs ok distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(extra.info, extra.ok, mode, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG),
                    )
                    assertTrue(
                        "Expected dynamic info vs warn distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(extra.info, extra.warn, mode, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG),
                    )
                    assertTrue(
                        "Expected dynamic info vs error distinct for $label",
                        ColorContrast.isCvdStatusPairDistinct(extra.info, cs.error, mode, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG),
                    )
                    if (!highContrast) {
                        assertFalse(
                            "Expected active CVD dynamic scheme to remap at least one status token vs OFF for $label",
                            extra.ok == offExtra.ok && extra.warn == offExtra.warn && cs.error == offScheme.error && extra.info == offExtra.info,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun remapCustomColorLeavesOffUnchangedAndSeparatesConfusedHues() {
        val pureGreen = Color(0xFF00C853)
        val pureRed = Color(0xFFD50000)

        assertEquals(pureGreen, ColorVisionPalette.remapCustomColor(pureGreen, ColorVisionMode.OFF, isLight = false))
        assertEquals(pureRed, ColorVisionPalette.remapCustomColor(pureRed, ColorVisionMode.OFF, isLight = false))

        for (mode in listOf(ColorVisionMode.PROTANOPIA, ColorVisionMode.DEUTERANOPIA)) {
            val remappedGreen = ColorVisionPalette.remapCustomColor(pureGreen, mode, isLight = false)
            val remappedRed = ColorVisionPalette.remapCustomColor(pureRed, mode, isLight = false)
            assertNotEquals(pureGreen, remappedGreen)
            val simDist = rgbDistance(
                ColorVisionPalette.simulateCvd(remappedGreen, mode),
                ColorVisionPalette.simulateCvd(remappedRed, mode),
            )
            assertTrue("Expected remapped green/red separation >= 0.20 under $mode, got $simDist", simDist >= 0.20f)
        }
    }

    @Test
    fun dyslexiaReadingModeAppliesAtkinsonFontAndSpacingWithoutExpandingLabelSmall() {
        val baseline = LayoutPacks.typographyFor(
            pack = LayoutPacks.DEFAULT,
            largeTypeEnabled = false,
            dyslexiaReadingModeEnabled = false,
        )
        val dyslexia = LayoutPacks.typographyFor(
            pack = LayoutPacks.DEFAULT,
            largeTypeEnabled = false,
            dyslexiaReadingModeEnabled = true,
        )
        val dyslexiaLarge = LayoutPacks.typographyFor(
            pack = LayoutPacks.DEFAULT,
            largeTypeEnabled = true,
            dyslexiaReadingModeEnabled = true,
        )

        for (style in listOf(dyslexia.bodyLarge, dyslexia.bodyMedium, dyslexia.bodySmall)) {
            assertEquals(PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT, style.fontFamily)
            assertTrue("Expected letterSpacing to be specified", style.letterSpacing.isSpecified)
            val letterSpacingEm = style.letterSpacing.value / style.fontSize.value
            assertTrue("Expected letterSpacingEm in [0.08, 0.12], got $letterSpacingEm", letterSpacingEm in 0.08f..0.12f)
            assertTrue("Expected lineHeight to be specified", style.lineHeight.isSpecified)
            assertTrue(
                "Expected lineHeight >= 1.5x fontSize, got ${style.lineHeight.value / style.fontSize.value}",
                style.lineHeight.value >= style.fontSize.value * 1.5f,
            )
        }

        // Composes multiplicatively with Large Type while maintaining >= 1.5x line height.
        assertTrue(dyslexiaLarge.bodyMedium.fontSize.value > dyslexia.bodyMedium.fontSize.value)
        assertTrue(dyslexiaLarge.bodyMedium.lineHeight.value >= dyslexiaLarge.bodyMedium.fontSize.value * 1.5f)
        assertEquals(PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT, dyslexiaLarge.bodyMedium.fontFamily)

        // Compact badge/labelSmall stays capped at MAX_LABEL_SMALL_LETTER_SPACING.
        assertEquals(baseline.labelSmall.fontFamily, dyslexia.labelSmall.fontFamily)
        if (dyslexia.labelSmall.letterSpacing.isSpecified) {
            assertTrue(dyslexia.labelSmall.letterSpacing.value <= LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING)
        }
    }

    @Test
    fun bundledFontAssetsStayWithinOfflineSizeBudget() {
        val candidates = listOf(
            File("src/main/res/font"),
            File("viewer-theme/src/main/res/font"),
        )
        val fontDir = candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer-theme/src/main/res/font from ${File(".").absolutePath}")
        val totalBytes = fontDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        val maxBudgetBytes = 1_572_864L // 1.5 MiB
        assertTrue("Expected bundled fonts to include atkinson_hyperlegible_next.ttf", File(fontDir, "atkinson_hyperlegible_next.ttf").isFile)
        assertTrue("Expected total font size ($totalBytes B) <= 1.5 MiB ($maxBudgetBytes B)", totalBytes <= maxBudgetBytes)
    }

    private fun rgbDistance(a: Color, b: Color): Float {
        val dr = a.red - b.red
        val dg = a.green - b.green
        val db = a.blue - b.blue
        return sqrt(dr * dr + dg * dg + db * db)
    }
}
