package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TimedUnitTest
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral unit tests verifying [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME] propagation and
 * contrast-checked `cornerFrameAccentColor` resolution for [resolveProjectedWorldLabelFrameStyle]
 * and [resolveProjectedLookAtFrameStyle] across standard, High Contrast, and non-Art-Deco packs.
 */
class ProjectedOverlaysArtDecoSteppedFrameTest : TimedUnitTest() {

    private val representativePalettes = listOf(
        Palettes.ALL.first(),
        Palettes.byKey("vaporwave"),
        Palettes.byKey("daylight"),
        Palettes.byKey("midnight"),
    ).distinctBy { it.key }

    @Test
    fun ruleRailResolvesArtDecoSteppedFrameAndContrastCheckedAccentForProjectedLabelsAndLookAt() {
        val pack = LayoutPacks.RULE_RAIL
        val failures = mutableListOf<String>()

        for (palette in representativePalettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)

                for (glassEnabled in listOf(true, false)) {
                    val tag = "${pack.key}/${palette.key}(hc=$highContrast,glass=$glassEnabled)"

                    val labelStyle = resolveProjectedWorldLabelFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    assertEquals("$tag label cornerStyle", HudOverlayCornerStyle.SHARP, labelStyle.cornerStyle)
                    assertEquals(
                        "$tag label surfaceCornerFrame",
                        SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
                        labelStyle.surfaceCornerFrame,
                    )
                    assertTrue("$tag label ownsOuterBorder", labelStyle.surfaceCornerFrame.ownsOuterBorder)
                    assertNotEquals("$tag label cornerFrameAccentColor", Color.Unspecified, labelStyle.cornerFrameAccentColor)

                    val labelBackdrops = resolveProjectedOverlayBackdropEnvelope(labelStyle.nameplateFill) +
                        resolveProjectedOverlayBackdropEnvelope(labelStyle.hoverFill)
                    for (bg in labelBackdrops) {
                        val ratio = ColorContrast.compositedContrastRatio(labelStyle.cornerFrameAccentColor, bg)
                        if (ratio < look.chromeFloor - 0.01) {
                            failures += "$tag label accent contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                        }
                    }

                    val lookAtStyle = resolveProjectedLookAtFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    assertEquals("$tag lookAt cornerStyle", HudOverlayCornerStyle.SHARP, lookAtStyle.cornerStyle)
                    assertEquals(
                        "$tag lookAt surfaceCornerFrame",
                        SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
                        lookAtStyle.surfaceCornerFrame,
                    )
                    assertTrue("$tag lookAt ownsOuterBorder", lookAtStyle.surfaceCornerFrame.ownsOuterBorder)
                    assertNotEquals("$tag lookAt cornerFrameAccentColor", Color.Unspecified, lookAtStyle.cornerFrameAccentColor)

                    val lookAtBackdrops = resolveProjectedOverlayBackdropEnvelope(lookAtStyle.fillColor)
                    for (bg in lookAtBackdrops) {
                        val ratio = ColorContrast.compositedContrastRatio(lookAtStyle.cornerFrameAccentColor, bg)
                        if (ratio < look.chromeFloor - 0.01) {
                            failures += "$tag lookAt accent contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Art Deco stepped frame accent contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun nonArtDecoPacksKeepSurfaceCornerFrameNoneForProjectedLabelsAndLookAt() {
        val palette = Palettes.byKey("vaporwave")
        val nonArtDecoPacks = CanonicalLayoutPacks.ALL.filter { it.key != LayoutPacks.RULE_RAIL.key }
        assertEquals(20, nonArtDecoPacks.size)

        for (pack in nonArtDecoPacks) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)

                val labelStyle = resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra)
                assertEquals(
                    "${pack.key}(hc=$highContrast) label surfaceCornerFrame must be NONE",
                    SurfaceCornerFrame.NONE,
                    labelStyle.surfaceCornerFrame,
                )
                assertEquals(
                    "${pack.key}(hc=$highContrast) label cornerFrameAccentColor must be Unspecified",
                    Color.Unspecified,
                    labelStyle.cornerFrameAccentColor,
                )

                val lookAtStyle = resolveProjectedLookAtFrameStyle(pack, look, cs, extra)
                assertEquals(
                    "${pack.key}(hc=$highContrast) lookAt surfaceCornerFrame must be NONE",
                    SurfaceCornerFrame.NONE,
                    lookAtStyle.surfaceCornerFrame,
                )
                assertEquals(
                    "${pack.key}(hc=$highContrast) lookAt cornerFrameAccentColor must be Unspecified",
                    Color.Unspecified,
                    lookAtStyle.cornerFrameAccentColor,
                )
            }
        }
    }

    @Test
    fun ruleRailPreservesSharpBorderAlphaClampingAndFadeScale() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.RULE_RAIL
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
        val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = true)
        val look = LookResolver.resolve(pack, cs, extra, highContrast = true)
        val frameStyle = resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra, glassEnabled = true)

        assertEquals(SurfaceCornerFrame.ART_DECO_STEPPED_FRAME, frameStyle.surfaceCornerFrame)
        assertEquals(1f, frameStyle.borderColor.alpha, 1e-5f)

        val clamped = resolveSharpProjectedLabelBorderColor(
            frameStyle = frameStyle,
            borderColor = cs.primary.copy(alpha = 0.35f),
            alphaScale = 1f,
        )
        assertEquals(1f, clamped.alpha, 1e-5f)

        val faded = resolveSharpProjectedLabelBorderColor(
            frameStyle = frameStyle,
            borderColor = cs.primary.copy(alpha = 0.2f),
            alphaScale = 0.5f,
        )
        assertEquals(0.5f, faded.alpha, 0.005f)
    }
}
