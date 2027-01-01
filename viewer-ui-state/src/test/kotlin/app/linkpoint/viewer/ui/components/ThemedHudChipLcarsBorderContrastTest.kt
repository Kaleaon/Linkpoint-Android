package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests verifying active LCARS [hudChipBorderColors] and [hudChipBorder]
 * contrast against dark (`#000000`) and bright (`#FFFFFF`) 3D viewports across all 64 palettes
 * and 7 accents in both AA and high-contrast modes.
 */
class ThemedHudChipLcarsBorderContrastTest {

    @Test
    fun activeLcarsHudChipBorderColorsMeetDualViewportContrastAcrossAll64PalettesAnd7Accents() {
        assertEquals(64, Palettes.ALL.size)
        val lcarsLayout = LayoutPacks.LCARS
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "hc" else "normal"
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, lcarsLayout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcarsLayout, highContrast = highContrast)
                val look = LookResolver.resolve(lcarsLayout, cs, extra, highContrast = highContrast)
                val accents = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "error" to cs.error,
                    "info" to extra.info,
                )
                for ((accentName, accent) in accents) {
                    val (_, activeRefBg) = hudChipColors(
                        active = true,
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val borderColors = hudChipBorderColors(
                        active = true,
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val borderColor = borderColors.borderColor
                    val separator = borderColors.separatorColor

                    if (separator != null) {
                        val sepVsRefBg = ColorContrast.contrastRatio(separator, activeRefBg)
                        val outerVsBackdrop = ColorContrast.contrastRatio(borderColor, cs.background)
                        val outerVsWhite = ColorContrast.contrastRatio(borderColor, Color.White)
                        val outerVsSep = ColorContrast.contrastRatio(borderColor, separator)
                        if (sepVsRefBg < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) separator vs activeRefBg ${"%.2f".format(sepVsRefBg)}:1 < $chromeFloor"
                        }
                        if (outerVsBackdrop < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) outer vs background ${"%.2f".format(outerVsBackdrop)}:1 < $chromeFloor"
                        }
                        if (outerVsWhite < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) outer vs white ${"%.2f".format(outerVsWhite)}:1 < $chromeFloor"
                        }
                        if (outerVsSep < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) outer vs separator ${"%.2f".format(outerVsSep)}:1 < $chromeFloor"
                        }
                    } else {
                        val vsRefBg = ColorContrast.contrastRatio(borderColor, activeRefBg)
                        val vsBackdrop = ColorContrast.contrastRatio(borderColor, cs.background)
                        val vsWhite = ColorContrast.contrastRatio(borderColor, Color.White)
                        if (vsRefBg < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) single-ring vs activeRefBg ${"%.2f".format(vsRefBg)}:1 < $chromeFloor"
                        }
                        if (vsBackdrop < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) single-ring vs background ${"%.2f".format(vsBackdrop)}:1 < $chromeFloor"
                        }
                        if (vsWhite < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) single-ring vs white ${"%.2f".format(vsWhite)}:1 < $chromeFloor"
                        }
                    }

                    val activeCueColor = hudChipActiveBorderColor(
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val statefulStroke = hudChipBorder(
                        showStatefulActiveCue = true,
                        navChrome = lcarsLayout.navChrome,
                        resolvedLook = look,
                        chipBorderColor = borderColor,
                        activeCueColor = activeCueColor,
                    )
                    if (statefulStroke == null) {
                        failures += "${palette.key}($mode/$accentName) stateful LCARS stroke must not be null"
                        continue
                    }
                    if (statefulStroke.width != look.hudChipActiveBorderWidth) {
                        failures += "${palette.key}($mode/$accentName) stateful width ${statefulStroke.width} != ${look.hudChipActiveBorderWidth}"
                    }
                    val renderedColor = (statefulStroke.brush as SolidColor).value
                    if (renderedColor != borderColor) {
                        failures += "${palette.key}($mode/$accentName) stateful color $renderedColor != $borderColor"
                    }
                    val renderedVsBackdrop = ColorContrast.contrastRatio(renderedColor, cs.background)
                    val renderedVsWhite = ColorContrast.contrastRatio(renderedColor, Color.White)
                    if (renderedVsBackdrop < chromeFloor) {
                        failures += "${palette.key}($mode/$accentName) stateful vs background ${"%.2f".format(renderedVsBackdrop)}:1 < $chromeFloor"
                    }
                    if (renderedVsWhite < chromeFloor) {
                        failures += "${palette.key}($mode/$accentName) stateful vs white ${"%.2f".format(renderedVsWhite)}:1 < $chromeFloor"
                    }

                    val nonStatefulStroke = hudChipBorder(
                        showStatefulActiveCue = false,
                        navChrome = lcarsLayout.navChrome,
                        resolvedLook = look,
                        chipBorderColor = borderColor,
                        activeCueColor = activeCueColor,
                    )
                    if (nonStatefulStroke == null) {
                        failures += "${palette.key}($mode/$accentName) non-stateful active LCARS stroke must not be null"
                    } else {
                        val nonStatefulColor = (nonStatefulStroke.brush as SolidColor).value
                        val nsVsBackdrop = ColorContrast.contrastRatio(nonStatefulColor, cs.background)
                        val nsVsWhite = ColorContrast.contrastRatio(nonStatefulColor, Color.White)
                        if (nsVsBackdrop < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) non-stateful vs background ${"%.2f".format(nsVsBackdrop)}:1 < $chromeFloor"
                        }
                        if (nsVsWhite < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) non-stateful vs white ${"%.2f".format(nsVsWhite)}:1 < $chromeFloor"
                        }
                    }

                    val inactiveBorderColors = hudChipBorderColors(
                        active = false,
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    assertNull(
                        "${palette.key}($mode/$accentName) inactive LCARS chip must keep single-ring border",
                        inactiveBorderColors.separatorColor,
                    )
                }
            }
        }

        assertTrue(
            "Active LCARS HUD chip dual-viewport border contrast failures (${failures.size}):\n${failures.take(25).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun hudChipBorderPreservesNonLcarsStatefulCueBehavior() {
        val palette = Palettes.ALL.first()
        for (chrome in NavChrome.entries.filter { it != NavChrome.LCARS_SPLIT_FRAME }) {
            val pack = LayoutPacks.ALL.first { it.navChrome == chrome }
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val chipBorderColor = hudChipBorderColor(
                active = true,
                accent = cs.primary,
                navChrome = chrome,
                colorScheme = cs,
                extra = extra,
            )
            val activeCueColor = hudChipActiveBorderColor(
                accent = cs.primary,
                navChrome = chrome,
                colorScheme = cs,
                extra = extra,
            )
            val stroke = hudChipBorder(
                showStatefulActiveCue = true,
                navChrome = chrome,
                resolvedLook = look,
                chipBorderColor = chipBorderColor,
                activeCueColor = activeCueColor,
            )
            when {
                look.retroControlBevel.enabled ||
                    chrome == NavChrome.WINAMP_CLASSIC ||
                    chrome == NavChrome.WIN95_CLASSIC -> assertNull(stroke)

                chrome == NavChrome.TOP_PIVOT -> assertEquals(
                    look.borderStroke(color = chipBorderColor, width = 1.dp),
                    stroke,
                )

                else -> assertEquals(
                    look.borderStroke(color = activeCueColor, width = look.hudChipActiveBorderWidth),
                    stroke,
                )
            }
        }
    }

    @Test
    fun hudChipDualRingSeparatorBorderHandlesActiveLcarsAndEdgeCases() {
        val palette = Palettes.ALL.first()
        val lcarsPack = LayoutPacks.LCARS
        val cs = buildLinkpointColorScheme(palette, lcarsPack, highContrast = true)
        val extra = buildLinkpointExtraColors(palette, lcarsPack, highContrast = true)
        val look = LookResolver.resolve(lcarsPack, cs, extra, highContrast = true)
        val borderColors = hudChipBorderColors(
            active = true,
            accent = cs.primary,
            navChrome = lcarsPack.navChrome,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )
        val activeCueColor = hudChipActiveBorderColor(
            accent = cs.primary,
            navChrome = lcarsPack.navChrome,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )
        val effectiveBorder = hudChipBorder(
            showStatefulActiveCue = true,
            navChrome = lcarsPack.navChrome,
            resolvedLook = look,
            chipBorderColor = borderColors.borderColor,
            activeCueColor = activeCueColor,
        )

        val separatorStroke = hudChipDualRingSeparatorBorder(
            enabled = true,
            showStatefulActiveCue = true,
            navChrome = lcarsPack.navChrome,
            resolvedLook = look,
            effectiveBorder = effectiveBorder,
            separatorColor = borderColors.separatorColor,
        )
        assertTrue("Active HC LCARS chip must produce a separator stroke", separatorStroke != null)
        assertEquals(
            effectiveBorder!!.width + HUD_CHIP_DUAL_RING_SEPARATOR_WIDTH,
            separatorStroke!!.width,
        )
        assertEquals(borderColors.separatorColor, (separatorStroke.brush as SolidColor).value)

        assertNull(
            "Disabled chip must skip separator border",
            hudChipDualRingSeparatorBorder(
                enabled = false,
                showStatefulActiveCue = true,
                navChrome = lcarsPack.navChrome,
                resolvedLook = look,
                effectiveBorder = effectiveBorder,
                separatorColor = borderColors.separatorColor,
            ),
        )
        assertNull(
            "Null effectiveBorder must skip separator border",
            hudChipDualRingSeparatorBorder(
                enabled = true,
                showStatefulActiveCue = true,
                navChrome = lcarsPack.navChrome,
                resolvedLook = look,
                effectiveBorder = null,
                separatorColor = borderColors.separatorColor,
            ),
        )
        assertNull(
            "Null separatorColor must skip separator border",
            hudChipDualRingSeparatorBorder(
                enabled = true,
                showStatefulActiveCue = true,
                navChrome = lcarsPack.navChrome,
                resolvedLook = look,
                effectiveBorder = effectiveBorder,
                separatorColor = null,
            ),
        )
        assertNull(
            "Non-LCARS stateful active cue must skip separator border",
            hudChipDualRingSeparatorBorder(
                enabled = true,
                showStatefulActiveCue = true,
                navChrome = NavChrome.BOTTOM_DOCK,
                resolvedLook = look,
                effectiveBorder = effectiveBorder,
                separatorColor = borderColors.separatorColor,
            ),
        )
    }
}
