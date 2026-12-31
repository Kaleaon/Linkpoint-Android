package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class TerminalSettingsBorderTokenTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun terminalSettingsSwatchesAndDeckInheritPrimaryBorderSpec() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)
        val extra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra)

        val deckSpec = resolveThemedBorderSpec(look = look, shape = look.cardShape)
        val swatchSpec = resolveThemedBorderSpec(look = look, shape = look.swatchShape)

        assertEquals(Color(0xFF6CFF9A), deckSpec.color)
        assertEquals(Color(0xFF6CFF9A), swatchSpec.color)
        assertNotEquals(cs.outlineVariant, deckSpec.color)
        assertNotEquals(cs.outlineVariant, swatchSpec.color)
    }
}
