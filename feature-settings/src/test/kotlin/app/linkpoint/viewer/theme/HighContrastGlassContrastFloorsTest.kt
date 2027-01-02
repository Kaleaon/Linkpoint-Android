package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.LiquidGlassDrawCache
import app.linkpoint.viewer.ui.components.chromeSurfaceUsesShaderBackdrop
import app.linkpoint.viewer.ui.components.hudChipBackgroundColor
import app.linkpoint.viewer.ui.components.hudChipBorderColor
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.hudChipUsesShaderBackdrop
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.resolveHudChipBorderPolicy
import app.linkpoint.viewer.ui.components.resolveHudSurfaceBorderPolicy
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.ui.previewCardBorder
import app.linkpoint.viewer.ui.previewCardContainerColor
import app.linkpoint.viewer.ui.previewCardUsesShaderBackdrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette verification of High-Contrast mode (`>= 7.0:1` text, `>= 4.5:1` chrome,
 * opaque glass/gloss collapse, and `>= 2.dp` borders) across Liquid Glass and Frutiger Aero
 * chrome resolvers, modals, HUD surfaces, HUD chips, snackbars, canvas tokens, and preview cards.
 */
class HighContrastGlassContrastFloorsTest {

    private companion object {
        const val HC_TEXT_FLOOR = 7.0
        const val HC_CHROME_FLOOR = 4.5
        const val EPSILON = 0.05
        val FROSTED_AND_GLOSS_PACKS: List<LayoutPack> = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.FRUTIGER_AERO,
        )
    }

    private fun assertContrast(
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg.copy(alpha = 1f), bg.copy(alpha = 1f))
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 is below ${"%.2f".format(minRatio)}:1",
            ratio + EPSILON >= minRatio,
        )
    }

    @Test
    fun effectiveSurfaceTreatmentDowngradesFrostedAndGlossInHighContrastOnly() {
        for (pack in LayoutPacks.ALL) {
            val raw = LookResolver.surfaceTreatmentFor(pack)
            assertEquals(
                "${pack.key} standard mode must preserve raw treatment",
                raw,
                LookResolver.effectiveSurfaceTreatment(pack, highContrast = false),
            )
            val hc = LookResolver.effectiveSurfaceTreatment(pack, highContrast = true)
            if (raw == SurfaceTreatment.FROSTED ||
                raw == SurfaceTreatment.GLOSS ||
                raw == SurfaceTreatment.AQUA_PORCELAIN
            ) {
                assertEquals("${pack.key} high-contrast must downgrade to STANDARD", SurfaceTreatment.STANDARD, hc)
                assertEquals(
                    "${pack.key} decoration kind in high-contrast must downgrade to STANDARD",
                    ChromeSurfaceDecorationKind.STANDARD,
                    resolveChromeSurfaceDecorationKind(pack, glassEnabled = true, highContrast = true),
                )
                assertFalse(
                    "${pack.key} must not use shader backdrop in high-contrast",
                    chromeSurfaceUsesShaderBackdrop(pack, glassEnabled = true, highContrast = true),
                )
            } else {
                assertEquals("${pack.key} non-frosted/non-gloss/non-aqua treatment must remain unchanged", raw, hc)
            }
        }
    }

    @Test
    fun all64CanonicalPalettesMeetHighContrastFloorsAcrossGlassModalsHudChipsSnackbarAndCanvas() {
        assertEquals(64, Palettes.ALL.size)
        val typography = Typography()

        for (palette in Palettes.ALL) {
            for (pack in FROSTED_AND_GLOSS_PACKS) {
                val id = "${palette.key}×${pack.key}"
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette = palette, layout = pack, scheme = cs, highContrast = true)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = true)

                assertEquals("$id surfaceTreatment must be STANDARD", SurfaceTreatment.STANDARD, look.surfaceTreatment)
                assertEquals("$id textFloor must be 7.0", HC_TEXT_FLOOR, look.textFloor, 0.001)
                assertEquals("$id chromeFloor must be 4.5", HC_CHROME_FLOOR, look.chromeFloor, 0.001)
                assertTrue("$id controlBorderWidth must be >= 2.dp", look.controlBorderWidth >= 2.dp)

                // 1. LookResolver Liquid Glass tokens
                val opaqueChromeBg = cs.surfaceContainerHigh.copy(alpha = 1f)
                assertContrast("$id liquidGlassForeground", look.liquidGlassForeground, opaqueChromeBg, HC_TEXT_FLOOR)
                assertContrast(
                    "$id liquidGlassSecondaryForeground",
                    look.liquidGlassSecondaryForeground,
                    opaqueChromeBg,
                    HC_TEXT_FLOOR,
                )
                assertContrast("$id liquidGlassAccentForeground", look.liquidGlassAccentForeground, opaqueChromeBg, HC_TEXT_FLOOR)
                assertContrast("$id liquidGlassRimBorder", look.liquidGlassRimBorder, opaqueChromeBg, HC_CHROME_FLOOR)
                assertContrast(
                    "$id liquidGlassActivePillBorder",
                    look.liquidGlassActivePillBorder,
                    cs.primaryContainer.copy(alpha = 1f),
                    HC_CHROME_FLOOR,
                )

                // 2. modalChromeTokens (even if glassEnabled = true is passed)
                val modal = modalChromeTokens(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                )
                assertEquals("$id modal surfaceColor must be opaque", 1f, modal.surfaceColor.alpha, 0.001f)
                assertContrast("$id modal contentColor", modal.contentColor, modal.opaqueSurfaceRef, HC_TEXT_FLOOR)
                assertContrast("$id modal titleColor", modal.panelStyle.titleColor, modal.opaqueSurfaceRef, HC_TEXT_FLOOR)
                assertContrast("$id modal subtitleColor", modal.panelStyle.subtitleColor, modal.opaqueSurfaceRef, HC_TEXT_FLOOR)
                assertContrast("$id modal dismissContent", modal.dismissContent, modal.opaqueSurfaceRef, HC_TEXT_FLOOR)
                assertContrast("$id modal borderColor", modal.borderColor, modal.opaqueSurfaceRef, HC_CHROME_FLOOR)
                assertContrast("$id modal dragHandleColor", modal.dragHandleColor, modal.opaqueSurfaceRef, HC_CHROME_FLOOR)
                val modalBorder = modal.border
                assertNotNull("$id modal border must be non-null in high contrast", modalBorder)
                assertTrue("$id modal border width must be >= 2.dp", modalBorder!!.width >= 2.dp)

                // 3. hudSurfaceColors & border policy
                val (hudFg, hudBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                )
                assertEquals("$id hudBg must be opaque", 1f, hudBg.alpha, 0.001f)
                assertContrast("$id hudSurfaceColors fg", hudFg, hudBg, HC_TEXT_FLOOR)
                val hudContainerColor = resolveChromeSurfaceContainerColor(
                    pack = pack,
                    fallbackContainerColor = look.viewportOverlaySurface,
                    glassEnabled = true,
                    highContrast = true,
                )
                assertEquals("$id hud container color must be opaque", 1f, hudContainerColor.alpha, 0.001f)
                val hudBorderPolicy = resolveHudSurfaceBorderPolicy(
                    pack = pack,
                    styleBorder = null,
                    fallbackBorder = look.panelBorder,
                    glassEnabled = true,
                    highContrast = true,
                )
                assertNull("$id hud rimBorderColor must be null in high contrast", hudBorderPolicy.rimBorderColor)
                assertNotNull("$id hud surfaceBorder must be non-null in high contrast", hudBorderPolicy.surfaceBorder)
                assertTrue(
                    "$id hud surfaceBorder width must be >= 2.dp",
                    hudBorderPolicy.surfaceBorder!!.width >= 2.dp,
                )

                // 4. ThemedHudChip resolvers (active & inactive)
                for (active in listOf(false, true)) {
                    assertFalse(
                        "$id hudChipUsesShaderBackdrop(active=$active) must be false in high contrast",
                        hudChipUsesShaderBackdrop(pack = pack, isActive = active, glassEnabled = true, highContrast = true),
                    )
                    val (chipFg, chipBg) = hudChipColors(
                        active = active,
                        accent = cs.primary,
                        navChrome = pack.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        glassEnabled = true,
                        highContrast = true,
                    )
                    assertContrast("$id hudChipColors(active=$active)", chipFg, chipBg, HC_TEXT_FLOOR)
                    val chipBorderColor = hudChipBorderColor(
                        active = active,
                        accent = cs.primary,
                        navChrome = pack.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        glassEnabled = true,
                        highContrast = true,
                    )
                    assertContrast("$id hudChipBorderColor(active=$active)", chipBorderColor, chipBg, HC_CHROME_FLOOR)
                    val chipStroke = look.borderStroke(color = chipBorderColor, width = look.controlBorderWidth)
                    val chipPolicy = resolveHudChipBorderPolicy(
                        pack = pack,
                        isActive = active,
                        effectiveBorder = chipStroke,
                        glassEnabled = true,
                        highContrast = true,
                    )
                    assertNull("$id chip rimBorderColor must be null in high contrast", chipPolicy.rimBorderColor)
                    assertEquals("$id chip modifierBorder must preserve high-contrast border", chipStroke, chipPolicy.modifierBorder)
                    val chipContainer = hudChipBackgroundColor(
                        pack = pack,
                        isActive = active,
                        enabled = true,
                        activeBaseBg = chipBg,
                        resolvedLook = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        highContrast = true,
                    )
                    assertTrue("$id chip container must not be transparent", chipContainer != Color.Transparent)
                }

                // 5. UndoSnackbar
                val snackStyle = resolveLinkpointSnackbarStyle(look = look, colorScheme = cs, pack = pack)
                assertEquals("$id snackbar container must be opaque", 1f, snackStyle.containerColor.alpha, 0.001f)
                assertContrast("$id snackbar contentColor", snackStyle.contentColor, snackStyle.containerColor, HC_TEXT_FLOOR)
                assertContrast(
                    "$id snackbar actionContentColor",
                    snackStyle.actionContentColor,
                    snackStyle.containerColor,
                    HC_TEXT_FLOOR,
                )
                val snackBorder = snackStyle.border
                assertNotNull("$id snackbar border must be non-null", snackBorder)
                assertTrue("$id snackbar border width must be >= 2.dp", snackBorder!!.width >= 2.dp)
                val snackBorderColor = (snackBorder.brush as SolidColor).value
                assertContrast("$id snackbar border", snackBorderColor, snackStyle.containerColor, HC_CHROME_FLOOR)

                // 6. resolveLiquidGlassCanvasTokens (collapses to opaque even when glassEnabled = true)
                val canvasTokens = resolveLiquidGlassCanvasTokens(
                    baseTint = cs.surfaceContainerHigh,
                    look = look,
                    colorScheme = cs,
                    extraColors = extra,
                    glassEnabled = true,
                )
                assertFalse("$id canvasTokens.glassEnabled must be false in high contrast", canvasTokens.glassEnabled)
                assertEquals("$id canvasTokens.fillTint must be opaque", 1f, canvasTokens.fillTint.alpha, 0.001f)
                assertContrast("$id canvasTokens.rimBorderColor", canvasTokens.rimBorderColor, canvasTokens.fillTint, HC_CHROME_FLOOR)

                // 7. LiquidGlassDrawCache opaque fallback border contrast
                val cache = LiquidGlassDrawCache()
                val fallbackBorder = cache.resolvedBorderColor(
                    explicitBorderColor = null,
                    outlineVariant = cs.outlineVariant,
                    surfaceContainerHigh = opaqueChromeBg,
                    minChromeContrast = look.chromeFloor,
                )
                assertContrast("$id LiquidGlassDrawCache fallback border", fallbackBorder, opaqueChromeBg, HC_CHROME_FLOOR)
                val lowContrastExplicitBorder = opaqueChromeBg.copy(alpha = 0.35f)
                val explicitFallbackBorder = cache.resolvedBorderColor(
                    explicitBorderColor = lowContrastExplicitBorder,
                    outlineVariant = cs.outlineVariant,
                    surfaceContainerHigh = opaqueChromeBg,
                    minChromeContrast = look.chromeFloor,
                )
                assertEquals("$id LiquidGlassDrawCache explicit fallback border must be opaque", 1f, explicitFallbackBorder.alpha, 0.001f)
                assertContrast("$id LiquidGlassDrawCache explicit fallback border", explicitFallbackBorder, opaqueChromeBg, HC_CHROME_FLOOR)

                // 8. Chrome surface border restoration in high contrast
                val restoredBorder = resolveChromeSurfaceBorder(
                    pack = pack,
                    border = look.panelBorder,
                    glassEnabled = true,
                    highContrast = true,
                )
                assertEquals("$id resolveChromeSurfaceBorder must restore border in high contrast", look.panelBorder, restoredBorder)
            }
        }
    }

    @Test
    fun previewCardHelpersCollapseLiquidGlassAndFrutigerAeroInHighContrast() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS, highContrast = true)
        val extra = buildLinkpointExtraColors(palette = palette, layout = LayoutPacks.LIQUID_GLASS, scheme = cs, highContrast = true)

        for (pack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.FRUTIGER_AERO)) {
            val look = LookResolver.resolve(pack, cs, extra, highContrast = true)
            assertFalse(
                "${pack.key} preview card must not use shader backdrop in high contrast",
                previewCardUsesShaderBackdrop(look.previewCardChrome, glassEnabled = true, highContrast = true),
            )
            val container = previewCardContainerColor(
                previewCardChrome = look.previewCardChrome,
                cardSurface = look.cardSurface.copy(alpha = 0.7f),
                glassEnabled = true,
                highContrast = true,
            )
            assertEquals("${pack.key} preview card container must be opaque", 1f, container.alpha, 0.001f)
            val border = previewCardBorder(
                previewLook = look,
                colorScheme = cs,
                activeLayout = pack,
                glassEnabled = true,
            )
            assertNotNull("${pack.key} preview card border must be non-null in high contrast", border)
            assertTrue("${pack.key} preview card border width must be >= 2.dp", border!!.width >= 2.dp)
        }
    }
}
