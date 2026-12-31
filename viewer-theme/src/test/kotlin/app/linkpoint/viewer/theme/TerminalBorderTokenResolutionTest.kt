package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TerminalBorderTokenResolutionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun terminalInkPaletteResolvesControlBorderAndOutlinedButtonBorderToPrimary() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = false)

        val expectedPrimary = Color(0xFF6CFF9A)

        assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
        assertEquals(expectedPrimary, cs.primary)
        assertNotEquals(expectedPrimary, cs.outlineVariant)
        assertEquals(expectedPrimary, look.controlBorder)
        assertEquals(expectedPrimary, look.outlinedButtonBorder)
        assertNotEquals(cs.outlineVariant, look.controlBorder)
        assertNotEquals(cs.outlineVariant, look.outlinedButtonBorder)
        assertTrue(
            "Terminal controlBorder must meet WCAG 2.2 AA 3.0:1 non-text contrast",
            ColorContrast.contrastRatio(look.controlBorder, cs.surfaceContainer) >= 3.0,
        )
        assertTrue(
            "Terminal outlinedButtonBorder must meet WCAG 2.2 AA 3.0:1 non-text contrast",
            ColorContrast.contrastRatio(look.outlinedButtonBorder, cs.surfaceContainer) >= 3.0,
        )
    }

    @Test
    fun terminalHighContrastPreservesPrimaryHueAndHighContrastFloor() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = true)

        assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
        assertNotEquals(cs.outlineVariant, look.controlBorder)
        assertNotEquals(cs.outlineVariant, look.outlinedButtonBorder)
        assertTrue(
            "Terminal HC controlBorder must meet >= 4.5:1 contrast",
            ColorContrast.contrastRatio(look.controlBorder, cs.surfaceContainer) >= 4.5,
        )
        assertTrue(
            "Terminal HC outlinedButtonBorder must meet >= 4.5:1 contrast",
            ColorContrast.contrastRatio(look.outlinedButtonBorder, cs.surfaceContainer) >= 4.5,
        )
    }

    @Test
    fun nonTerminalPacksKeepOutlineForControlAndOutlinedButtonBorders() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.POLISHED)) {
            val cs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(ink, pack, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)

            assertNotEquals(
                "${pack.key} should not resolve controlBorder to primary",
                cs.primary,
                look.controlBorder,
            )
            assertNotEquals(
                "${pack.key} should not resolve outlinedButtonBorder to primary",
                cs.primary,
                look.outlinedButtonBorder,
            )
        }
    }
}
