package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM WCAG 2.1 contrast verification for shared viewport overlay dual-tone stroke/halo
 * helpers ([resolveViewportDualToneStrokeColors], [viewportDualToneStrokeColors]) and
 * contrast-clamped HUD overlay content tokens ([hudOverlayContentColor]) across all 64 canonical
 * palettes (17 Light + 47 Dark/OLED Void) in standard and High-Contrast modes over `#000000`
 * and `#FFFFFF` scenes.
 */
class ViewportOverlayContrastTokensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun assertDualLayerSceneContrast(
        label: String,
        pair: ViewportDualToneStrokeColors,
        minRatio: Double,
    ) {
        val backdrops = listOf(
            "black" to ColorContrast.BLACK,
            "white" to ColorContrast.WHITE,
        )
        for ((backdropName, backdrop) in backdrops) {
            val renderedHalo = ColorContrast.compositeOver(pair.halo, backdrop)
            val renderedStroke = ColorContrast.compositeOver(pair.stroke, renderedHalo)
            val fgVsHalo = ColorContrast.contrastRatio(renderedStroke, renderedHalo)
            assertTrue(
                "$label over $backdropName: stroke vs halo contrast ${"%.2f".format(fgVsHalo)}:1 < $minRatio:1",
                fgVsHalo >= minRatio,
            )
            val bestOverBackdrop = maxOf(
                ColorContrast.contrastRatio(renderedStroke, backdrop),
                ColorContrast.contrastRatio(renderedHalo, backdrop),
            )
            assertTrue(
                "$label over $backdropName: best pair contrast over $backdropName ${"%.2f".format(bestOverBackdrop)}:1 < $minRatio:1",
                bestOverBackdrop >= minRatio,
            )
        }
    }

    private fun assertOverlayContentContrast(
        label: String,
        content: Color,
        surface: Color,
        minRatio: Double,
    ) {
        val backdrops = listOf(
            "black" to ColorContrast.BLACK,
            "white" to ColorContrast.WHITE,
        )
        for ((backdropName, backdrop) in backdrops) {
            val renderedSurface = ColorContrast.compositeOver(surface, backdrop)
            val ratio = ColorContrast.contrastRatio(content, renderedSurface)
            assertTrue(
                "$label over $backdropName: text contrast ${"%.2f".format(ratio)}:1 < $minRatio:1",
                ratio >= minRatio,
            )
        }
    }

    private fun assertOverlayBorderContrast(
        label: String,
        border: Color,
        surface: Color,
        minRatio: Double,
    ) {
        val backdrops = listOf(
            "black" to ColorContrast.BLACK,
            "white" to ColorContrast.WHITE,
        )
        for ((backdropName, backdrop) in backdrops) {
            val renderedSurface = ColorContrast.compositeOver(surface, backdrop)
            val ratio = ColorContrast.compositedContrastRatio(border, renderedSurface)
            assertTrue(
                "$label over $backdropName: border contrast ${"%.2f".format(ratio)}:1 < $minRatio:1",
                ratio >= minRatio,
            )
        }
    }

    @Test
    fun all64PalettesIncludeExpectedLightAndDarkCounts() {
        assertEquals(64, Palettes.ALL.size)
        val lightCount = Palettes.ALL.count { it.light }
        val darkCount = Palettes.ALL.count { !it.light }
        assertEquals(17, lightCount)
        assertEquals(47, darkCount)
    }

    @Test
    fun dualToneViewportStrokesMeetChromeFloorAcrossAll64PalettesAndHighContrastModes() {
        val packs = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val highContrastModes = listOf(false, true)

        for (palette in Palettes.ALL) {
            for ((packName, pack) in packs) {
                for (highContrast in highContrastModes) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val floor = ColorContrast.chromeFloor(highContrast)
                    val tag = "${palette.key}/$packName/hc=$highContrast"

                    // WorldPhototoolsOverlay: aspect border & translucent guide lines (onSurface)
                    assertDualLayerSceneContrast(
                        "$tag phototools aspect border",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = cs.onSurface,
                            look = look,
                            extra = extra,
                            preferredHaloAlpha = 0.80f,
                        ),
                        floor,
                    )
                    assertDualLayerSceneContrast(
                        "$tag phototools guide lines",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = cs.onSurface,
                            look = look,
                            extra = extra,
                            preferredHaloAlpha = 0.80f,
                            preferredStrokeAlpha = 0.78f,
                        ),
                        floor,
                    )

                    // LookCompareOverlay: split-wipe vertical divider (inverseOnSurface)
                    assertDualLayerSceneContrast(
                        "$tag look compare split divider",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = cs.inverseOnSurface,
                            look = look,
                            extra = extra,
                            preferredHaloAlpha = 0.80f,
                            preferredStrokeAlpha = if (look.hudOverlaySurfaceAlpha >= 1f) 1f else 0.92f,
                        ),
                        floor,
                    )

                    // DofTapFocusReticleOverlay: primary amber reticle, ring, and Point B ring
                    assertDualLayerSceneContrast(
                        "$tag dof primary reticle",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = extra.warn,
                            look = look,
                            extra = extra,
                        ),
                        floor,
                    )
                    assertDualLayerSceneContrast(
                        "$tag dof primary ring",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = extra.warn,
                            look = look,
                            extra = extra,
                            preferredStrokeAlpha = 0.55f,
                        ),
                        floor,
                    )
                    assertDualLayerSceneContrast(
                        "$tag dof point B ring",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = cs.onSurfaceVariant,
                            look = look,
                            extra = extra,
                            preferredStrokeAlpha = 0.75f,
                        ),
                        floor,
                    )

                    // VisualLensCropOverlay: primary crop frame and 8 corner handles
                    assertDualLayerSceneContrast(
                        "$tag visual lens crop frame",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = cs.primary,
                            look = look,
                            extra = extra,
                        ),
                        floor,
                    )

                    // ArSpatialInspectorSheet: translucent primary AR placement oval
                    assertDualLayerSceneContrast(
                        "$tag ar placement oval",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = cs.primary,
                            look = look,
                            extra = extra,
                            preferredStrokeAlpha = 0.8f,
                        ),
                        floor,
                    )

                    // StylusHoverReticleOverlay: world primary & HUD tertiary reticles
                    assertDualLayerSceneContrast(
                        "$tag stylus world reticle",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = cs.primary,
                            look = look,
                            extra = extra,
                        ),
                        floor,
                    )
                    assertDualLayerSceneContrast(
                        "$tag stylus HUD reticle",
                        cs.viewportDualToneStrokeColors(
                            strokeColor = cs.tertiary,
                            look = look,
                            extra = extra,
                        ),
                        floor,
                    )
                }
            }
        }
    }

    @Test
    fun clampedHudOverlayChipAndBadgeTokensMeetTextAndBorderFloorsAcrossAll64Palettes() {
        val packs = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val highContrastModes = listOf(false, true)

        for (palette in Palettes.ALL) {
            for ((packName, pack) in packs) {
                for (highContrast in highContrastModes) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val tag = "${palette.key}/$packName/hc=$highContrast"

                    val surface = cs.hudOverlaySurface(look)
                    val warnContent = cs.hudOverlayContentColor(
                        look = look,
                        baseColor = extra.warn,
                        surfaceBackground = surface,
                    )
                    val secondaryContent = cs.hudOverlayContentColor(
                        look = look,
                        baseColor = cs.onSurfaceVariant,
                        surfaceBackground = surface,
                    )
                    val warnBorder = cs.hudOverlayBorderColor(
                        look = look,
                        baseColor = extra.warn,
                        surfaceBackground = surface,
                    )
                    val neutralBorder = cs.hudOverlayBorderColor(
                        look = look,
                        baseColor = cs.outlineVariant,
                        surfaceBackground = surface,
                    )

                    assertOverlayContentContrast("$tag dof warn badge/chip text", warnContent, surface, textFloor)
                    assertOverlayContentContrast("$tag dof secondary badge/chip text", secondaryContent, surface, textFloor)
                    assertOverlayBorderContrast("$tag dof warn badge/chip border", warnBorder, surface, chromeFloor)
                    assertOverlayBorderContrast("$tag dof neutral chip border", neutralBorder, surface, chromeFloor)
                }
            }
        }
    }

    @Test
    fun arbitraryPerAvatarLookAtColorsMeetChromeFloorInStandardAndHighContrastModes() {
        val avatarColors = listOf(
            Color(0xFF000000), // pure black
            Color(0xFFFFFFFF), // pure white
            Color(0xFF767676), // WCAG mid-grey boundary
            Color(0xFF808080), // 50% sRGB grey
            Color(0xFFFF0000), // saturated red
            Color(0xFF00FF00), // saturated green
            Color(0xFF0000FF), // saturated blue
            Color(0xFFFFFF00), // bright yellow
            Color(0xFF00FFFF), // bright cyan
            Color(0xFFFF00FF), // bright magenta
            Color(0xFF1A237E), // deep indigo
            Color(0xFFFFF59D), // pastel yellow
            Color(0xFF2E7D32), // forest green
            Color(0xFFE65100), // deep amber
        )
        val strokeAlphas = listOf(1f, 0.85f, 0.55f, 0.45f)
        val samplePalettes = listOf(
            Palettes.ALL.first { it.light },
            Palettes.ALL.first { !it.light },
        )

        for (palette in samplePalettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.DEFAULT, cs, extra, highContrast = highContrast)
                val floor = ColorContrast.chromeFloor(highContrast)
                for (avatarColor in avatarColors) {
                    for (alpha in strokeAlphas) {
                        val pair = cs.viewportDualToneStrokeColors(
                            strokeColor = avatarColor,
                            look = look,
                            extra = extra,
                            preferredStrokeAlpha = alpha,
                        )
                        assertDualLayerSceneContrast(
                            "${palette.key}/hc=$highContrast/avatar=${avatarColor.value.toString(16)}/alpha=$alpha",
                            pair,
                            floor,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun transparentAndUnspecifiedStrokeColorsPassThroughCleanly() {
        val transparent = resolveViewportDualToneStrokeColors(Color.Transparent)
        assertEquals(Color.Transparent, transparent.stroke)
        assertEquals(Color.Transparent, transparent.halo)

        val unspecified = resolveViewportDualToneStrokeColors(Color.Unspecified)
        assertEquals(Color.Unspecified, unspecified.stroke)
        assertEquals(Color.Transparent, unspecified.halo)
    }

    @Test
    fun hudOverlayBorderColorEnforcesOpaqueHighContrastWhenOverriddenOnStandardLook() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (pack in LayoutPacks.ALL) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
                val surface = cs.hudOverlaySurface(look)
                val tag = "${pack.key}/${palette.key}"

                val defaultBorder = cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.outlineVariant,
                    surfaceBackground = surface,
                )
                val explicitFalseBorder = cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.outlineVariant,
                    surfaceBackground = surface,
                    highContrast = false,
                )
                assertEquals("$tag default highContrast must match look.highContrast", defaultBorder, explicitFalseBorder)

                val overrideHcBorder = cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.outlineVariant,
                    surfaceBackground = surface,
                    highContrast = true,
                )
                assertEquals("$tag highContrast override must be opaque", 1f, overrideHcBorder.alpha, 0.0001f)
                assertOverlayBorderContrast(
                    "$tag hudOverlayBorderColor highContrast override",
                    overrideHcBorder,
                    surface,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
            }
        }
    }
}
