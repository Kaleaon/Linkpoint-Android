package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG 2.2 AA contrast verification for PSP XMB frosted card tokens
 * (`textButtonContent`, `chipInactiveContent`, and `PSP_XMB_FROSTED` profile avatar border)
 * across all 64 canonical palettes in both frosted (`glassEnabled = true`) and opaque
 * (`glassEnabled = false`) modes.
 */
class PspXmbFrostedContrastTest {

    private companion object {
        const val CONTRAST_EPSILON = 0.01
    }

    private fun pspXmbFrostedCardEnvelope(
        cardSurface: Color,
        highlight: Color,
        isLight: Boolean,
    ): List<Color> {
        val tint = ColorContrast.resolveLiquidGlassTint(
            baseTint = cardSurface,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        )
        return ColorContrast.liquidGlassCompositeEnvelope(
            tint = tint,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        )
    }

    private fun assertMinContrast(
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1",
            ratio >= minRatio - CONTRAST_EPSILON,
        )
    }

    @Test
    fun pspXmbTextButtonAndInactiveChipContent_meetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("noir", "emerald")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
            val look = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra)
            assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

            val envelope = pspXmbFrostedCardEnvelope(
                cardSurface = look.cardSurface,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            assertEquals(4, envelope.size)

            // textButtonContent >= 4.5:1 against opaque cardSurface and frostedCardEnvelope
            assertMinContrast(
                "${palette.key} PSP_XMB textButtonContent vs opaque cardSurface",
                look.textButtonContent,
                look.cardSurface,
                ColorContrast.WCAG_AA_TEXT,
            )
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} PSP_XMB textButtonContent vs frostedCardEnvelope[$idx]",
                    look.textButtonContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // chipInactiveContent >= 4.5:1 against chipInactiveContainer, opaque cardSurface, and frostedCardEnvelope
            assertMinContrast(
                "${palette.key} PSP_XMB chipInactiveContent vs chipInactiveContainer",
                look.chipInactiveContent,
                look.chipInactiveContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} PSP_XMB chipInactiveContent vs opaque cardSurface",
                look.chipInactiveContent,
                look.cardSurface,
                ColorContrast.WCAG_AA_TEXT,
            )
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} PSP_XMB chipInactiveContent vs frostedCardEnvelope[$idx]",
                    look.chipInactiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun pspXmbProfileAvatarBorder_meetsWcagAaChromeContrastInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("cyber_ice", "noir", "emerald")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
            val look = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra)
            assertEquals(PreviewCardChrome.PSP_XMB_FROSTED, look.previewCardChrome)

            val avatarBorder = resolveMoreProfileAvatarBorder(look = look, colorScheme = scheme)
            assertNotNull("${palette.key} PSP_XMB_FROSTED avatarBorder must not be null", avatarBorder)
            assertEquals(
                "${palette.key} PSP_XMB_FROSTED avatarBorder must reuse look.cardBorder",
                look.cardBorder,
                avatarBorder,
            )

            val borderColor = (avatarBorder!!.brush as SolidColor).value
            val opaqueChrome = resolveMoreHubChromeConfig(
                layout = LayoutPacks.PSP_XMB,
                look = look,
                glassEnabled = false,
            )
            assertMinContrast(
                "${palette.key} PSP_XMB_FROSTED avatarBorder vs opaque profileSurfaceColor",
                borderColor,
                opaqueChrome.profileSurfaceColor,
                ColorContrast.WCAG_AA_CHROME,
            )

            val frostedEnvelope = pspXmbFrostedCardEnvelope(
                cardSurface = look.cardSurface,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            frostedEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} PSP_XMB_FROSTED avatarBorder vs frostedCardEnvelope[$idx]",
                    borderColor,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun resolveMoreProfileAvatarBorder_fallsBackToLiquidGlassRimBorderAndPreservesNonFrostedLayouts() {
        val palette = Palettes.ALL.first()
        val pspScheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
        val pspExtra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
        val pspLookWithoutCardBorder = LookResolver.resolve(LayoutPacks.PSP_XMB, pspScheme, pspExtra)
            .copy(cardBorder = null)
        assertEquals(
            BorderStroke(1.dp, pspLookWithoutCardBorder.liquidGlassRimBorder),
            resolveMoreProfileAvatarBorder(look = pspLookWithoutCardBorder, colorScheme = pspScheme),
        )

        val aquaScheme = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
        val aquaExtra = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA)
        val aquaLook = LookResolver.resolve(LayoutPacks.MAC_AQUA, aquaScheme, aquaExtra)
        assertEquals(PreviewCardChrome.MAC_AQUA_PINSTRIPE, aquaLook.previewCardChrome)
        assertEquals(
            BorderStroke(1.dp, aquaScheme.outlineVariant),
            resolveMoreProfileAvatarBorder(look = aquaLook, colorScheme = aquaScheme),
        )

        val skeuoScheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
        val skeuoLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, skeuoScheme, skeuoExtra)
        assertEquals(PreviewCardChrome.SKEUOMORPH_TACTILE, skeuoLook.previewCardChrome)
        assertEquals(
            BorderStroke(1.dp, skeuoScheme.outlineVariant),
            resolveMoreProfileAvatarBorder(look = skeuoLook, colorScheme = skeuoScheme),
        )
    }
}
