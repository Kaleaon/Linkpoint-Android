package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlaySurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * Pure-JVM 64-palette WCAG 2.2 AA contrast contract tests for [ColorContrast.aeroGlossCompositeEnvelope]
 * and [resolveGlossedSurfaceTreatment] across opaque and 95% translucent Frutiger Aero glossed
 * containers, plus High Contrast mode downgrade verification.
 */
class GlossedSurfaceTreatmentContractTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private fun srgbOver(fg: Color, bg: Color, alpha: Float): Color = Color(
        red = bg.red + (fg.red - bg.red) * alpha,
        green = bg.green + (fg.green - bg.green) * alpha,
        blue = bg.blue + (fg.blue - bg.blue) * alpha,
        alpha = 1f,
    )

    @Test
    fun all64PalettesPassWcagAaOnOpaqueAndTranslucentGlossedContainers() {
        assertEquals(64, Palettes.ALL.size)
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val look = LookResolver.resolve(aeroPack, cs, extra)
            val highlight = ColorContrast.specularHighlightFor(cs, extra)
            val hudSurface = cs.hudOverlaySurface(look)

            val cases = listOf(
                Triple("surfaceContainerLow", cs.surfaceContainerLow, 1f),
                Triple("surfaceContainer", cs.surfaceContainer, 1f),
                Triple("surfaceContainerHigh", cs.surfaceContainerHigh, 1f),
                Triple("hudOverlaySurface(95%)", hudSurface, hudSurface.alpha),
            )

            for ((caseName, container, alpha) in cases) {
                val spec = resolveGlossedSurfaceTreatment(
                    resolvedContainer = container,
                    colorScheme = cs,
                    specularHighlight = highlight,
                    rawContentColor = cs.onSurface,
                    containerAlpha = alpha,
                    minTextContrast = look.textFloor,
                    linkpointColors = extra,
                )
                val calibratedLp = requireNotNull(spec.linkpointColors) {
                    "${palette.key}[$caseName] expected non-null calibrated linkpointColors"
                }
                val opaqueBase = container.copy(alpha = 1f)
                val agslPeak = ColorContrast.aeroGlossAgslCompositedSurface(opaqueBase, highlight)
                val oklabPeak = ColorContrast.aeroGlossCompositedSurface(opaqueBase, highlight)
                val backgrounds = buildList {
                    add("base" to opaqueBase)
                    add("agslPeak" to agslPeak)
                    add("oklabPeak" to oklabPeak)
                    if (alpha < 1f) {
                        add("agslPeakOverBlack(sRGB)" to srgbOver(agslPeak, ColorContrast.BLACK, alpha))
                        add("agslPeakOverWhite(sRGB)" to srgbOver(agslPeak, ColorContrast.WHITE, alpha))
                        add("oklabPeakOverBlack" to ColorContrast.compositeOver(oklabPeak.copy(alpha = alpha), ColorContrast.BLACK))
                        add("oklabPeakOverWhite" to ColorContrast.compositeOver(oklabPeak.copy(alpha = alpha), ColorContrast.WHITE))
                    }
                }
                val tokens = listOf(
                    "contentColor" to spec.contentColor,
                    "onSurface" to spec.onSurface,
                    "onSurfaceVariant" to spec.onSurfaceVariant,
                    "primary" to spec.primary,
                    "secondary" to spec.secondary,
                    "tertiary" to spec.tertiary,
                    "error" to spec.error,
                    "lp.ok" to calibratedLp.ok,
                    "lp.warn" to calibratedLp.warn,
                    "lp.info" to calibratedLp.info,
                    "lp.mutedOnSurface" to calibratedLp.mutedOnSurface,
                    "lp.mutedTabOnBackground" to calibratedLp.mutedTabOnBackground,
                )
                for ((tokenName, fg) in tokens) {
                    for ((bgName, bg) in backgrounds) {
                        val ratio = ColorContrast.contrastRatio(fg, bg)
                        if (ratio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                            failures += "${palette.key}[$caseName] $tokenName vs $bgName: ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }
                }
                for ((pairName, onFill, fill) in listOf(
                    Triple("onOk/ok", calibratedLp.onOk, calibratedLp.ok),
                    Triple("onWarn/warn", calibratedLp.onWarn, calibratedLp.warn),
                    Triple("onInfo/info", calibratedLp.onInfo, calibratedLp.info),
                )) {
                    val onRatio = ColorContrast.contrastRatio(onFill, fill)
                    if (onRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                        failures += "${palette.key}[$caseName] $pairName: ${"%.2f".format(onRatio)}:1 < 4.5:1"
                    }
                }
                val errHueDist = ColorContrast.hueDistance(
                    ColorContrast.toHsl(spec.error).h,
                    ColorContrast.toHsl(spec.primary).h,
                )
                val errLumDist = ColorContrast.contrastRatio(spec.error, spec.primary)
                if (
                    spec.error == spec.primary ||
                    (
                        errHueDist < ColorContrast.STATUS_ERR_PRIMARY_MIN_HUE_DEG &&
                            errLumDist < ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO
                        )
                ) {
                    failures += "${palette.key}[$caseName] error not distinct from primary (dHue=$errHueDist, lumRatio=${"%.2f".format(errLumDist)})"
                }
                val warnOkHueDist = ColorContrast.hueDistance(
                    ColorContrast.toHsl(calibratedLp.warn).h,
                    ColorContrast.toHsl(calibratedLp.ok).h,
                )
                val warnOkLumDist = ColorContrast.contrastRatio(calibratedLp.warn, calibratedLp.ok)
                if (
                    calibratedLp.warn == calibratedLp.ok ||
                    (
                        warnOkHueDist < ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG &&
                            warnOkLumDist < ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO
                        )
                ) {
                    failures += "${palette.key}[$caseName] warn not distinct from ok (dHue=$warnOkHueDist, lumRatio=${"%.2f".format(warnOkLumDist)})"
                }
            }
        }

        assertTrue(
            "GlossedSurfaceTreatmentSpec 64-palette failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun highContrastModeDowngradesGlossToStandardAndMaintains7To1AcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            if (hcLook.surfaceTreatment != SurfaceTreatment.STANDARD) {
                failures += "${palette.key} expected STANDARD, got ${hcLook.surfaceTreatment}"
            }
            if (hcLook.hudOverlaySurfaceAlpha < 1f - 0.0001f) {
                failures += "${palette.key} expected hudOverlaySurfaceAlpha == 1.0f, got ${hcLook.hudOverlaySurfaceAlpha}"
            }
            for ((bgName, bg) in listOf("surfaceContainer" to hcCs.surfaceContainer, "surfaceContainerHigh" to hcCs.surfaceContainerHigh)) {
                val hcTokens = listOf(
                    "onSurface" to hcCs.onSurface,
                    "onSurfaceVariant" to hcCs.onSurfaceVariant,
                    "primary" to hcCs.primary,
                    "secondary" to hcCs.secondary,
                    "tertiary" to hcCs.tertiary,
                    "error" to hcCs.error,
                )
                for ((tokenName, fg) in hcTokens) {
                    val ratio = ColorContrast.contrastRatio(fg, bg)
                    if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                        failures += "${palette.key}[hc,$bgName] $tokenName: ${"%.2f".format(ratio)}:1 < 7.0:1"
                    }
                }
            }
        }

        assertTrue(
            "High contrast Aero 64-palette failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
