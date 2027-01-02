package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.resolveThemedChipAccentLook
import app.linkpoint.viewer.ui.resolveLcarsChromeColors
import app.linkpoint.viewer.ui.resolveRadarCardBorderStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LookTokenAndControlContractPart8Test : LookTokenAndControlContractTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun radarCardBorderStyleDelegatesUnselectedToCardBorderAndDifferentiatesHighContrastSelection() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            if (pack.look.card == CardStyle.QUIET || pack.look.card == CardStyle.FLAT) continue
            val cs = buildLinkpointColorScheme(palette, pack)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            val unselected = resolveRadarCardBorderStyle(look, cs, isSelected = false)
            assertEquals(
                "${pack.key}: unselected radar card must delegate border to look.cardBorder",
                look.cardBorder,
                unselected.border,
            )
            assertNull(unselected.borderColor)
            assertNull(unselected.accentBarColor)

            val selected = resolveRadarCardBorderStyle(look, cs, isSelected = true)
            assertNotNull("${pack.key}: selected radar card must produce a border", selected.border)
            assertEquals(
                "${pack.key}: selected radar card width must match look.emphasisBorderWidth()",
                look.emphasisBorderWidth(),
                selected.border!!.width,
            )

            val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcLp = buildLinkpointExtraColors(palette, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcLp, highContrast = true)

            val hcUnselected = resolveRadarCardBorderStyle(hcLook, hcCs, isSelected = false)
            val hcSelected = resolveRadarCardBorderStyle(hcLook, hcCs, isSelected = true)
            assertEquals(
                "${pack.key}: High Contrast unselected radar card must delegate to look.cardBorder",
                hcLook.cardBorder,
                hcUnselected.border,
            )
            val hcSelectedBorder = requireNotNull(hcSelected.border) {
                "${pack.key}: High Contrast selected radar card must produce a border"
            }
            assertEquals(
                "${pack.key}: High Contrast selected radar card width must step above controlBorderWidth",
                hcLook.controlBorderWidth + 1.dp,
                hcSelectedBorder.width,
            )
            hcUnselected.border?.let { unselectedBorder ->
                assertTrue(
                    "${pack.key}: High Contrast selected width (${hcSelectedBorder.width}) must exceed unselected width (${unselectedBorder.width})",
                    hcSelectedBorder.width > unselectedBorder.width,
                )
            }
            val selectedBrush = requireNotNull(hcSelectedBorder.brush as? androidx.compose.ui.graphics.SolidColor) {
                "${pack.key}: High Contrast selected border brush must be SolidColor"
            }
            assertMinContrast(
                "${pack.key} High Contrast selected radar border vs cardContrastSurface",
                selectedBrush.value,
                hcLook.cardContrastSurface,
                LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
        }
    }

    @Test
    fun resolveThemedChipAccentLookEnforcesLookTextFloorInStandardAndHighContrast() {
        val failures = mutableListOf<String>()
        val sampledPacks = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        for (palette in Palettes.ALL) {
            for (pack in sampledPacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                    val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else ColorContrast.WCAG_AA_TEXT
                    assertEquals(expectedFloor, look.textFloor, 0.001)

                    for ((accentName, accent) in listOf("secondary" to cs.secondary, "tertiary" to cs.tertiary)) {
                        val accentLook = resolveThemedChipAccentLook(
                            look = look,
                            colorScheme = cs,
                            accent = accent,
                        )
                        val opaqueAccent = accent.copy(alpha = 1f)
                        val maxPossible = maxOf(
                            ColorContrast.contrastRatio(Color.White, opaqueAccent),
                            ColorContrast.contrastRatio(Color.Black, opaqueAccent),
                        )
                        val actual = ColorContrast.contrastRatio(accentLook.chipActiveContent, opaqueAccent)
                        val targetFloor = minOf(look.textFloor, maxPossible - 0.01)
                        if (actual + 0.01 < targetFloor) {
                            failures += "${palette.key}/${pack.key}/hc=$highContrast/$accentName: " +
                                "ratio=${"%.2f".format(actual)} < target=${"%.2f".format(targetFloor)} " +
                                "(textFloor=${look.textFloor}, maxPossible=${"%.2f".format(maxPossible)})"
                        }
                    }
                }
            }
        }
        assertTrue(
            "resolveThemedChipAccentLook textFloor violations (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )

        // Direct regression check: mid-dark accent where a 5.0:1 preferred foreground passes 4.5:1
        // in standard mode but must be re-calibrated to >= 7.0:1 in High Contrast mode.
        val palette = Palettes.ALL.first { !it.light }
        val pack = LayoutPacks.TERMINAL
        val accent = Color(0xFF002B36)
        val mediumInk = Color(0xFF7D9BA3)
        val mediumRatio = ColorContrast.contrastRatio(mediumInk, accent)
        assertTrue(
            "Expected fixture ink to pass 4.5:1 and fail 7.0:1, got $mediumRatio",
            mediumRatio >= ColorContrast.WCAG_AA_TEXT && mediumRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )

        val stdCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, pack, stdCs, highContrast = false)
        val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, palette.effects, highContrast = false)
            .copy(chipActiveContent = mediumInk)
        val stdAccentLook = resolveThemedChipAccentLook(stdLook, stdCs, accent)
        assertEquals(
            "Standard mode (4.5:1 floor) should keep preferred foreground meeting 4.5:1",
            mediumInk,
            stdAccentLook.chipActiveContent,
        )

        val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, palette.effects, highContrast = true)
            .copy(chipActiveContent = mediumInk)
        val hcAccentLook = resolveThemedChipAccentLook(hcLook, hcCs, accent)
        val hcRatio = ColorContrast.contrastRatio(hcAccentLook.chipActiveContent, accent)
        assertTrue(
            "High Contrast mode (7.0:1 floor) must calibrate foreground to >= 7.0:1, got $hcRatio",
            hcRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
        )
    }

    @Test
    fun focusRingPairClearsLcarsRailBlocksInStandardAndHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val lcarsPack = LayoutPacks.LCARS
        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "highContrast" else "standard"
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val lcarsSurfaceFloor = if (highContrast) 6.89 else chromeFloor
            for (palette in Palettes.ALL) {
                val tag = "${palette.key} [$mode]"
                val scheme = buildLinkpointColorScheme(palette, lcarsPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcarsPack, scheme, highContrast = highContrast)
                val resolved = LookResolver.resolve(lcarsPack, scheme, extra, highContrast = highContrast)
                val lcars = resolveLcarsChromeColors(scheme, highContrast = highContrast)
                val cardBgRef = if (resolved.cardSurface == Color.Transparent) scheme.surface else resolved.cardSurface

                assertMinContrast("$tag focusRingColor vs cardSurface", resolved.focusRingColor, cardBgRef, chromeFloor)
                assertMinContrast("$tag focusRingHaloColor vs focusRingColor", resolved.focusRingHaloColor, resolved.focusRingColor, 9.0)

                val lcarsSurfaces = listOf(
                    "scheme.primary" to scheme.primary.copy(alpha = 1f),
                    "scheme.secondary" to scheme.secondary.copy(alpha = 1f),
                    "scheme.tertiary" to scheme.tertiary.copy(alpha = 1f),
                    "primary" to lcars.inactivePrimaryBlocks[0].background,
                    "secondary" to lcars.inactivePrimaryBlocks[1].background,
                    "tertiary" to lcars.inactivePrimaryBlocks[2].background,
                    "primaryContainer" to lcars.inactivePrimaryBlocks[3].background,
                    "activePrimaryBlock" to lcars.activePrimaryBlock.background,
                    "activeSubViewBlock" to lcars.activeSubViewBlock.background,
                    "inactiveSubViewBlock" to lcars.inactiveSubViewBlock.background,
                    "lowerSpineBg" to lcars.lowerSpineBackground,
                )
                for ((role, bg) in lcarsSurfaces) {
                    assertTwoColorFocusContrast(
                        "$tag focusRing pair vs LCARS $role",
                        resolved.focusRingColor,
                        resolved.focusRingHaloColor,
                        bg,
                        lcarsSurfaceFloor,
                    )
                }
            }
        }
    }
}
