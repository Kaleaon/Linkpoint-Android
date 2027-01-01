package app.linkpoint.viewer.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Pure JVM unit tests for [resolveFloaterTitleTextStyle] and [resolveFloaterDisplayTitle].
 */
class FloaterWindowChromeHelpersTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveFloaterTitleTextStyleAppliesLightWeightForMetroAndPreservesEditorialAndMonospace() {
        val palette = Palettes.ALL.first()
        val baseStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)

        val metroCs = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
        val metroExtra = buildLinkpointExtraColors(palette, LayoutPacks.METRO, metroCs)
        val metroLook = LookResolver.resolve(LayoutPacks.METRO, metroCs, metroExtra)
        val metroChrome = metroLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val metroTitleStyle = resolveFloaterTitleTextStyle(metroChrome, metroLook, baseStyle)
        assertEquals(FontWeight.Light, metroTitleStyle.fontWeight)
        assertEquals(metroChrome.titleLetterSpacingEm.em, metroTitleStyle.letterSpacing)

        val pressCs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS, pressCs)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, pressCs, pressExtra)
        val pressChrome = pressLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val pressTitleStyle = resolveFloaterTitleTextStyle(pressChrome, pressLook, baseStyle)
        assertEquals(pressLook.bodyFontFamily, pressTitleStyle.fontFamily)
        assertEquals(FontWeight.SemiBold, pressTitleStyle.fontWeight)
        assertEquals((-0.25f).sp, pressTitleStyle.letterSpacing)

        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, terminalCs)
        val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra)
        val terminalChrome = terminalLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val terminalTitleStyle = resolveFloaterTitleTextStyle(terminalChrome, terminalLook, baseStyle)
        assertEquals(terminalLook.monoFontFamily, terminalTitleStyle.fontFamily)
        assertEquals(FontWeight.SemiBold, terminalTitleStyle.fontWeight)

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistCs)
        val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
        val brutalistChrome = brutalistLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val brutalistTitleStyle = resolveFloaterTitleTextStyle(brutalistChrome, brutalistLook, baseStyle)
        assertEquals(FontWeight.SemiBold, brutalistTitleStyle.fontWeight)
    }

    @Test
    fun resolveFloaterDisplayTitleAppliesResolvedCasingWhilePreservingTerminalBar() {
        val palette = Palettes.ALL.first()

        val metroCs = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
        val metroChrome = LookResolver.resolve(
            LayoutPacks.METRO,
            metroCs,
            buildLinkpointExtraColors(palette, LayoutPacks.METRO, metroCs),
        ).resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals("inventory", resolveFloaterDisplayTitle("Inventory", metroChrome))

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistChrome = LookResolver.resolve(
            LayoutPacks.BRUTALIST,
            brutalistCs,
            buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistCs),
        ).resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals("INVENTORY", resolveFloaterDisplayTitle("Inventory", brutalistChrome))

        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalChrome = LookResolver.resolve(
            LayoutPacks.TERMINAL,
            terminalCs,
            buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, terminalCs),
        ).resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals("RADAR", resolveFloaterDisplayTitle("Radar", terminalChrome))

        val polishedCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedChrome = LookResolver.resolve(
            LayoutPacks.POLISHED,
            polishedCs,
            buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, polishedCs),
        ).resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals("Inventory", resolveFloaterDisplayTitle("Inventory", polishedChrome))
    }
}
