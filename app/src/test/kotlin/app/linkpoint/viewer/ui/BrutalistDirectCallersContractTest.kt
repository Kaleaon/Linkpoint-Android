package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM contract tests verifying that direct non-[ThemedSurface] callers
 * ([NotificationCenterUi] Mark All Read button and [WorldMapTileBadges] status pill)
 * render opaque flat fills with WCAG 2.1 AA (4.5:1) / AAA high-contrast (7.0:1) contrast
 * across all 64 palettes in Brutalist mode while preserving translucent fills in non-Brutalist packs.
 */
class BrutalistDirectCallersContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun notificationCenterMarkAllReadButtonColorsAreOpaqueAndContrastSafeInBrutalistMode() {
        assertEquals(64, Palettes.ALL.size)
        for (highContrast in listOf(false, true)) {
            val expectedFloor = ColorContrast.textFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra, highContrast = highContrast)
                val colors = resolveNotificationMarkAllReadButtonColors(colorScheme = cs, look = look)

                assertEquals(
                    "Brutalist Mark All Read container must be opaque for ${palette.key} (hc=$highContrast)",
                    1f,
                    colors.containerColor.alpha,
                    0.0001f,
                )
                val ratio = ColorContrast.contrastRatio(colors.contentColor, colors.containerColor)
                assertTrue(
                    "Brutalist Mark All Read contrast $ratio < $expectedFloor for ${palette.key} (hc=$highContrast)",
                    ratio >= expectedFloor - 0.01,
                )
            }
        }

        val defaultPalette = Palettes.ALL.first()
        val stdCs = buildLinkpointColorScheme(defaultPalette, LayoutPacks.DEFAULT, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(defaultPalette, LayoutPacks.DEFAULT, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.DEFAULT, stdCs, stdExtra, highContrast = false)
        val stdColors = resolveNotificationMarkAllReadButtonColors(colorScheme = stdCs, look = stdLook)
        assertTrue(
            "Non-Brutalist Mark All Read container must remain translucent (got alpha=${stdColors.containerColor.alpha})",
            stdColors.containerColor.alpha > 0f && stdColors.containerColor.alpha < 1f,
        )
        assertEquals(stdCs.primary, stdColors.contentColor)
    }

    @Test
    fun worldMapTileStatusPillColorsAreOpaqueAndContrastSafeInBrutalistMode() {
        assertEquals(64, Palettes.ALL.size)
        for (highContrast in listOf(false, true)) {
            val expectedFloor = ColorContrast.textFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra, highContrast = highContrast)
                for (isOnline in listOf(true, false)) {
                    val colors = resolveWorldMapTileStatusPillColors(
                        isOnline = isOnline,
                        colorScheme = cs,
                        look = look,
                    )
                    assertEquals(
                        "Brutalist map tile status pill fill must be opaque for ${palette.key} (online=$isOnline, hc=$highContrast)",
                        1f,
                        colors.fill.alpha,
                        0.0001f,
                    )
                    val ratio = ColorContrast.contrastRatio(colors.contentColor, colors.fill)
                    assertTrue(
                        "Brutalist map tile status pill contrast $ratio < $expectedFloor for ${palette.key} (online=$isOnline, hc=$highContrast)",
                        ratio >= expectedFloor - 0.01,
                    )
                }
            }
        }

        val defaultPalette = Palettes.ALL.first()
        val stdCs = buildLinkpointColorScheme(defaultPalette, LayoutPacks.DEFAULT, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(defaultPalette, LayoutPacks.DEFAULT, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.DEFAULT, stdCs, stdExtra, highContrast = false)
        for (isOnline in listOf(true, false)) {
            val stdColors = resolveWorldMapTileStatusPillColors(
                isOnline = isOnline,
                colorScheme = stdCs,
                look = stdLook,
            )
            assertTrue(
                "Non-Brutalist map tile status pill must remain translucent (online=$isOnline, alpha=${stdColors.fill.alpha})",
                stdColors.fill.alpha > 0f && stdColors.fill.alpha < 1f,
            )
            assertEquals(if (isOnline) stdCs.primary else stdCs.error, stdColors.contentColor)
        }
    }
}
