package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyChatToastItemTest {
    @Test
    fun passiveDisplayItemRetainsConstructorComponentsAndCopy() {
        val entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = null, fromName = "Fixture", text = "Sample", timestampMs = 10L)
        val item = NearbyChatToastItem(entry, expiresAtMs = 80L)
        val (storedEntry, expiry) = item
        assertSame(entry, storedEntry)
        assertEquals(80L, expiry)
        assertEquals(item, item.copy())
        assertSame(entry, item.copy(expiresAtMs = 90L).entry)
        assertEquals(90L, item.copy(expiresAtMs = 90L).expiresAtMs)
    }

    @Test
    fun equalDisplayItemsRetainStructuralEqualityAndHashCode() {
        val entry = ChatEntry(id = 2L, kind = ChatKind.LOCAL, fromId = null, fromName = "Fixture", text = "Sample", timestampMs = 20L)
        val item = NearbyChatToastItem(entry, expiresAtMs = Long.MAX_VALUE)
        val equivalent = NearbyChatToastItem(entry.copy(), expiresAtMs = Long.MAX_VALUE)
        assertEquals(item, equivalent)
        assertEquals(item.hashCode(), equivalent.hashCode())
        assertNotEquals(item, equivalent.copy(expiresAtMs = 0L))
        assertNotEquals(item, equivalent.copy(entry = entry.copy(id = 3L)))
    }

    @Test
    fun cyberpunkToastTickColorClampsAgainstPillContainerColorInStandardAndHighContrastModes() {
        val layout = LayoutPacks.CYBERPUNK
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            for (highContrast in listOf(false, true)) {
                val look = LookResolver.resolve(layout, cs, extra, highContrast = false)
                val expectedFloor = ColorContrast.chromeFloor(highContrast || look.highContrast)
                for (ageFromNewest in 0..2) {
                    val alpha = resolveNearbyChatToastSurfaceAlpha(
                        pack = layout,
                        look = look,
                        ageFromNewest = ageFromNewest,
                    )
                    val pillContainerColor = look.panelSurface.copy(alpha = alpha)
                    val tickColor = resolveWorldChatBarCyberpunkTickColor(
                        colorScheme = cs,
                        surfaceBackground = pillContainerColor,
                        inputFocused = false,
                        highContrast = highContrast || look.highContrast,
                    )
                    val ratio = ColorContrast.contrastRatio(tickColor, pillContainerColor.copy(alpha = 1f))
                    assertTrue(
                        "${palette.key} age=$ageFromNewest hc=$highContrast toast tick contrast $ratio < $expectedFloor",
                        ratio >= expectedFloor,
                    )
                }
            }
        }
    }
}
