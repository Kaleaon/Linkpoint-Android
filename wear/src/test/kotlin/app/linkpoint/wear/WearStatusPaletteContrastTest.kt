package app.linkpoint.wear

import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearColorVisionMode
import app.linkpoint.wear.ui.GeneratedWearDesignTokens
import app.linkpoint.wear.ui.WearStatusPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class WearStatusPaletteContrastTest {
    private val wcagAaMinContrast = 4.5
    private val wcagUiComponentMinContrast = 3.0

    @Test
    fun `default palette resolves to dark Cobalt and distinguishes AWAY from BUSY`() {
        assertEquals(GeneratedWearDesignTokens.DEFAULT_PALETTE_KEY, WearStatusPalette.DEFAULT.paletteKey)
        assertEquals(GeneratedWearDesignTokens.OLED_BACKGROUND_ARGB, WearStatusPalette.TILE_BACKGROUND_ARGB)

        val online = WearStatusPalette.statusArgb(connected = true, PresenceStatus.ONLINE)
        val away = WearStatusPalette.statusArgb(connected = true, PresenceStatus.AWAY)
        val busy = WearStatusPalette.statusArgb(connected = true, PresenceStatus.BUSY)
        val offline = WearStatusPalette.statusArgb(connected = false, PresenceStatus.ONLINE)

        assertNotEquals("AWAY and BUSY must not collide on the same semantic color", away, busy)
        assertNotEquals("ONLINE and OFFLINE must be distinct", online, offline)
    }

    @Test
    fun `light phone palettes and unknown keys resolve to OLED-safe dark counterparts or Cobalt`() {
        assertEquals("material_design_dark", WearStatusPalette.resolve("material_design").paletteKey)
        assertEquals("liquid_glass_dark", WearStatusPalette.resolve("liquid_glass").paletteKey)
        assertEquals("pipboy_green", WearStatusPalette.resolve("pipboy_manual").paletteKey)
        assertEquals("aero_aurora", WearStatusPalette.resolve("aero").paletteKey)
        assertEquals("aurora", WearStatusPalette.resolve("liquid_sky").paletteKey)
        assertEquals("cobalt", WearStatusPalette.resolve("paper").paletteKey)
        assertEquals("cobalt", WearStatusPalette.resolve("").paletteKey)
        assertEquals("cobalt", WearStatusPalette.resolve("nonexistent_theme_key").paletteKey)

        for (canonicalKey in GeneratedWearDesignTokens.ALL_CANONICAL_KEYS) {
            val resolved = WearStatusPalette.resolve(canonicalKey)
            assertEquals(
                "All Wear palettes must keep pure OLED black tile background ($canonicalKey)",
                GeneratedWearDesignTokens.OLED_BACKGROUND_ARGB,
                resolved.tileBackgroundArgb,
            )
            assertTrue(
                "Card surface for '$canonicalKey' -> '${resolved.paletteKey}' must stay OLED-dark",
                relativeLuminance(resolved.cardSurfaceArgb) <= 0.05,
            )
        }
    }

    @Test
    fun `all 64 canonical palettes satisfy distinct AWAY vs BUSY and WCAG AA contrast for status and interactive controls`() {
        val keysToCheck = GeneratedWearDesignTokens.ALL_CANONICAL_KEYS + listOf("", "unknown_palette")
        for (rawKey in keysToCheck) {
            val palette = WearStatusPalette.resolve(rawKey)
            assertNotEquals(
                "Palette '$rawKey' (${palette.paletteKey}) must assign distinct AWAY and BUSY colors",
                palette.awayArgb,
                palette.busyArgb,
            )

            val foregrounds = listOf(
                "Primary" to palette.primaryArgb,
                "Secondary" to palette.secondaryArgb,
                "Online" to palette.onlineArgb,
                "Away" to palette.awayArgb,
                "Busy" to palette.busyArgb,
                "Offline" to palette.offlineArgb,
                "Error" to palette.errorArgb,
                "Positive" to palette.positiveArgb,
                "Confirm" to palette.confirmArgb,
                "Active" to palette.activeArgb,
                "VoiceLive" to palette.voiceLiveArgb,
                "Primary text" to palette.textPrimaryArgb,
                "Secondary text" to palette.textSecondaryArgb,
            )
            val backgrounds = listOf(
                "TitleCard surface" to palette.cardSurfaceArgb,
                "Chip surface" to palette.chipSurfaceArgb,
                "Tile background" to palette.tileBackgroundArgb,
            )

            for ((fgName, fgArgb) in foregrounds) {
                for ((bgName, bgArgb) in backgrounds) {
                    val ratio = contrastRatio(fgArgb, bgArgb)
                    assertTrue(
                        "[$rawKey -> ${palette.paletteKey}] $fgName (#${fgArgb.toUInt().toString(16)}) " +
                            "on $bgName (#${bgArgb.toUInt().toString(16)}) has contrast $ratio, expected >= $wcagAaMinContrast",
                        ratio >= wcagAaMinContrast,
                    )
                }
            }

            for ((bgName, bgArgb) in backgrounds) {
                val outlineRatio = contrastRatio(palette.outlineArgb, bgArgb)
                assertTrue(
                    "[$rawKey -> ${palette.paletteKey}] Outline (#${palette.outlineArgb.toUInt().toString(16)}) " +
                        "on $bgName (#${bgArgb.toUInt().toString(16)}) has contrast $outlineRatio, expected >= $wcagUiComponentMinContrast",
                    outlineRatio >= wcagUiComponentMinContrast,
                )
            }

            val interactivePairs = listOf(
                "Positive button" to (palette.onPositiveArgb to palette.positiveArgb),
                "Confirm button" to (palette.onConfirmArgb to palette.confirmArgb),
                "Active button" to (palette.onActiveArgb to palette.activeArgb),
                "VoiceLive button" to (palette.onVoiceLiveArgb to palette.voiceLiveArgb),
                "VoiceMuted button" to (palette.onVoiceMutedArgb to palette.voiceMutedArgb),
                "Away button" to (palette.onAwayArgb to palette.awayArgb),
                "Busy button" to (palette.onBusyArgb to palette.busyArgb),
                "Danger button" to (palette.onDangerArgb to palette.dangerArgb),
                "Primary button" to (palette.onPrimaryArgb to palette.primaryArgb),
                "PrimaryContainer button" to (palette.onPrimaryContainerArgb to palette.primaryContainerArgb),
                "Secondary button" to (palette.onSecondaryArgb to palette.secondaryArgb),
                "Chip surface" to (palette.textPrimaryArgb to palette.chipSurfaceArgb),
                "Disabled chip" to (palette.textSecondaryArgb to palette.chipDisabledArgb),
            )
            for ((pairName, pair) in interactivePairs) {
                val (fgArgb, bgArgb) = pair
                val ratio = contrastRatio(fgArgb, bgArgb)
                assertTrue(
                    "[$rawKey -> ${palette.paletteKey}] $pairName (#${fgArgb.toUInt().toString(16)} " +
                        "on #${bgArgb.toUInt().toString(16)}) has contrast $ratio, expected >= $wcagAaMinContrast",
                    ratio >= wcagAaMinContrast,
                )
            }

            val ambientTextRatio = contrastRatio(palette.ambientAod.textArgb, palette.tileBackgroundArgb)
            assertTrue(
                "[$rawKey -> ${palette.paletteKey}] Ambient AOD text has contrast $ambientTextRatio, expected >= ${palette.ambientAod.minTextContrastRatio}",
                ambientTextRatio >= max(wcagAaMinContrast, palette.ambientAod.minTextContrastRatio),
            )
            val ambientAccentRatio = contrastRatio(palette.ambientAod.accentArgb, palette.tileBackgroundArgb)
            assertTrue(
                "[$rawKey -> ${palette.paletteKey}] Ambient AOD accent has contrast $ambientAccentRatio, expected >= $wcagAaMinContrast",
                ambientAccentRatio >= wcagAaMinContrast,
            )
        }
    }

    @Test
    fun `all 64 canonical palettes satisfy High Contrast 7_0 text and 4_5 outline floors across all CVD modes`() {
        val hcTextMin = 7.0
        val hcOutlineMin = 4.5
        val keysToCheck = GeneratedWearDesignTokens.ALL_CANONICAL_KEYS + listOf("", "unknown_palette")

        for (rawKey in keysToCheck) {
            for (cvdMode in WearColorVisionMode.entries) {
                for (highContrast in listOf(false, true)) {
                    if (!highContrast && cvdMode == WearColorVisionMode.OFF) continue
                    val palette = WearStatusPalette.resolve(
                        paletteKey = rawKey,
                        highContrast = highContrast,
                        colorVisionMode = cvdMode,
                    )
                    assertEquals(highContrast, palette.highContrast)
                    assertEquals(cvdMode, palette.colorVisionMode)
                    assertNotEquals(
                        "[$rawKey hc=$highContrast cvd=$cvdMode] AWAY and BUSY must stay distinct",
                        palette.awayArgb,
                        palette.busyArgb,
                    )

                    val minText = if (highContrast) hcTextMin else wcagAaMinContrast
                    val minOutline = if (highContrast) hcOutlineMin else wcagUiComponentMinContrast

                    val foregrounds = listOf(
                        "Primary" to palette.primaryArgb,
                        "Secondary" to palette.secondaryArgb,
                        "Online" to palette.onlineArgb,
                        "Away" to palette.awayArgb,
                        "Busy" to palette.busyArgb,
                        "Offline" to palette.offlineArgb,
                        "Error" to palette.errorArgb,
                        "Positive" to palette.positiveArgb,
                        "Confirm" to palette.confirmArgb,
                        "Active" to palette.activeArgb,
                        "VoiceLive" to palette.voiceLiveArgb,
                        "Primary text" to palette.textPrimaryArgb,
                        "Secondary text" to palette.textSecondaryArgb,
                    )
                    val backgrounds = listOf(
                        "TitleCard surface" to palette.cardSurfaceArgb,
                        "Chip surface" to palette.chipSurfaceArgb,
                        "Tile background" to palette.tileBackgroundArgb,
                    )

                    for ((fgName, fgArgb) in foregrounds) {
                        for ((bgName, bgArgb) in backgrounds) {
                            val ratio = contrastRatio(fgArgb, bgArgb)
                            assertTrue(
                                "[$rawKey hc=$highContrast cvd=$cvdMode] $fgName on $bgName contrast $ratio < $minText",
                                ratio >= minText,
                            )
                        }
                    }

                    for ((bgName, bgArgb) in backgrounds) {
                        val outlineRatio = contrastRatio(palette.outlineArgb, bgArgb)
                        assertTrue(
                            "[$rawKey hc=$highContrast cvd=$cvdMode] Outline on $bgName contrast $outlineRatio < $minOutline",
                            outlineRatio >= minOutline,
                        )
                    }

                    val interactivePairs = listOf(
                        "Positive button" to (palette.onPositiveArgb to palette.positiveArgb),
                        "Confirm button" to (palette.onConfirmArgb to palette.confirmArgb),
                        "Active button" to (palette.onActiveArgb to palette.activeArgb),
                        "VoiceLive button" to (palette.onVoiceLiveArgb to palette.voiceLiveArgb),
                        "VoiceMuted button" to (palette.onVoiceMutedArgb to palette.voiceMutedArgb),
                        "Away button" to (palette.onAwayArgb to palette.awayArgb),
                        "Busy button" to (palette.onBusyArgb to palette.busyArgb),
                        "Danger button" to (palette.onDangerArgb to palette.dangerArgb),
                        "Primary button" to (palette.onPrimaryArgb to palette.primaryArgb),
                        "PrimaryContainer button" to (palette.onPrimaryContainerArgb to palette.primaryContainerArgb),
                        "Secondary button" to (palette.onSecondaryArgb to palette.secondaryArgb),
                        "Chip surface" to (palette.textPrimaryArgb to palette.chipSurfaceArgb),
                        "Disabled chip" to (palette.textSecondaryArgb to palette.chipDisabledArgb),
                    )
                    for ((pairName, pair) in interactivePairs) {
                        val (fgArgb, bgArgb) = pair
                        val ratio = contrastRatio(fgArgb, bgArgb)
                        assertTrue(
                            "[$rawKey hc=$highContrast cvd=$cvdMode] $pairName contrast $ratio < $minText",
                            ratio >= minText,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `deco emits canonical wearableAdaptation derivedDarkTokens, surfaceElevationBounds, and ambientAod`() {
        val canonical = GeneratedWearDesignTokens.resolve("deco")
        assertEquals(0xFF000000.toInt(), canonical.backgroundArgb)
        assertEquals(0xFF1B150D.toInt(), canonical.surfaceArgb)
        assertEquals(0xFFA89572.toInt(), canonical.outlineArgb)
        assertEquals(0.0, canonical.surfaceElevationBounds.minLuminance, 1e-6)
        assertEquals(0.06, canonical.surfaceElevationBounds.maxLuminance, 1e-6)
        assertEquals("#1B150D", canonical.surfaceElevationBounds.maxSurfaceHex)
        assertEquals(0xFF1B150D.toInt(), canonical.surfaceElevationBounds.maxSurfaceArgb)
        assertEquals(4, canonical.surfaceElevationBounds.maxElevationDp)
        assertEquals(4, canonical.ambientAod.lowBitColorBudget)
        assertEquals(0.15, canonical.ambientAod.maxOnPixelRatio, 1e-6)
        assertEquals(0.45, canonical.ambientAod.maxLuminance, 1e-6)
        assertEquals(0xFFB1A999.toInt(), canonical.ambientAod.textArgb)
        assertEquals(0xFFCBA531.toInt(), canonical.ambientAod.accentArgb)
        assertEquals(4.5, canonical.ambientAod.minTextContrastRatio, 1e-6)

        val resolved = WearStatusPalette.resolve("deco")
        assertEquals(0xFF000000.toInt(), resolved.tileBackgroundArgb)
        assertEquals(0xFF1B150D.toInt(), resolved.cardSurfaceArgb)
        assertEquals(0xFFA89572.toInt(), resolved.outlineArgb)
        assertEquals(canonical.surfaceElevationBounds, resolved.surfaceElevationBounds)
        assertEquals(4, resolved.ambientAod.lowBitColorBudget)
        assertEquals(0.15, resolved.ambientAod.maxOnPixelRatio, 1e-6)
        assertEquals(0xFFB1A999.toInt(), resolved.ambientAod.textArgb)
        assertEquals(0xFFCBA531.toInt(), resolved.ambientAod.accentArgb)
        assertTrue(
            "Deco ambient AOD text must meet >= 4.5:1 against #000000",
            contrastRatio(resolved.ambientAod.textArgb, resolved.tileBackgroundArgb) >= wcagAaMinContrast,
        )
        assertTrue(
            "Deco ambient AOD accent must meet >= 4.5:1 against #000000",
            contrastRatio(resolved.ambientAod.accentArgb, resolved.tileBackgroundArgb) >= wcagAaMinContrast,
        )
    }

    private fun contrastRatio(foregroundArgb: Int, backgroundArgb: Int): Double {
        val l1 = relativeLuminance(foregroundArgb)
        val l2 = relativeLuminance(backgroundArgb)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(argb: Int): Double {
        val r = linearizeChannel(((argb shr 16) and 0xFF) / 255.0)
        val g = linearizeChannel(((argb shr 8) and 0xFF) / 255.0)
        val b = linearizeChannel((argb and 0xFF) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearizeChannel(channel: Double): Double = if (channel <= 0.03928) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
}
