package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.hudOverlaySurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GlossedBackdropScopeComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun glossedHostsCalibrateColorSchemeOnCobaltInFrutigerAero() {
        val cobalt = Palettes.ALL.first { it.key == "cobalt" }
        var outerScheme: ColorScheme? = null
        var surfaceScheme: ColorScheme? = null
        var surfaceLocalScheme: ColorScheme? = null
        var cardScheme: ColorScheme? = null
        var clickableScheme: ColorScheme? = null
        var hudScheme: ColorScheme? = null
        var highlight = Color.Unspecified
        var hudContainer = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = cobalt,
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                outerScheme = cs
                highlight = ColorContrast.specularHighlightFor(cs, lp)
                hudContainer = cs.hudOverlaySurface(look)

                ThemedSurface(containerColor = hudContainer) {
                    surfaceScheme = MaterialTheme.colorScheme
                    surfaceLocalScheme = LocalLinkpointColorScheme.current
                    Text("HUD Pill")
                }
                ThemedCard {
                    cardScheme = MaterialTheme.colorScheme
                    Text("Card")
                }
                ThemedClickableSurface(onClick = {}) {
                    clickableScheme = MaterialTheme.colorScheme
                    Text("Tile")
                }
                ThemedHudSurface(containerColorOverride = hudContainer) {
                    hudScheme = MaterialTheme.colorScheme
                    Text("HUD Panel")
                }
            }
        }
        composeRule.waitForIdle()

        val parent = requireNotNull(outerScheme)
        val surf = requireNotNull(surfaceScheme)
        val surfLocal = requireNotNull(surfaceLocalScheme)
        val card = requireNotNull(cardScheme)
        val clickable = requireNotNull(clickableScheme)
        val hud = requireNotNull(hudScheme)

        assertEquals(surf, surfLocal)
        assertNotNull(parent)

        val hudEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
            base = hudContainer,
            highlight = highlight,
            alpha = hudContainer.alpha,
        )
        for (scheme in listOf(surf, hud)) {
            for (fg in listOf(scheme.onSurface, scheme.onSurfaceVariant, scheme.primary, scheme.secondary, scheme.tertiary, scheme.error)) {
                for (bg in hudEnvelope) {
                    val ratio = ColorContrast.contrastRatio(fg, bg)
                    assertTrue("Expected >= 4.5:1 on translucent cobalt HUD gloss, got $ratio", ratio >= ColorContrast.WCAG_AA_TEXT - 0.01)
                }
            }
        }

        val cardEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
            base = parent.surfaceContainer,
            highlight = highlight,
            alpha = 1f,
        )
        for (scheme in listOf(card, clickable)) {
            for (fg in listOf(scheme.onSurface, scheme.onSurfaceVariant, scheme.primary, scheme.secondary, scheme.tertiary, scheme.error)) {
                for (bg in cardEnvelope) {
                    val ratio = ColorContrast.contrastRatio(fg, bg)
                    assertTrue("Expected >= 4.5:1 on opaque cobalt gloss card, got $ratio", ratio >= ColorContrast.WCAG_AA_TEXT - 0.01)
                }
            }
        }
    }

    @Test
    fun glossedBackdropScopeIsPassThroughInHighContrastAndNonGlossPacks() {
        val cobalt = Palettes.ALL.first { it.key == "cobalt" }
        var hcOuter: ColorScheme? = null
        var hcInner: ColorScheme? = null
        var stdOuter: ColorScheme? = null
        var stdInner: ColorScheme? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = cobalt,
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = true,
            ) {
                hcOuter = MaterialTheme.colorScheme
                GlossedBackdropScope(active = true) {
                    hcInner = MaterialTheme.colorScheme
                    Text("HC")
                }
            }
            LinkpointTheme(
                palette = cobalt,
                layout = LayoutPacks.RULE_RAIL,
                highContrastOverride = false,
            ) {
                stdOuter = MaterialTheme.colorScheme
                GlossedBackdropScope(active = true) {
                    stdInner = MaterialTheme.colorScheme
                    Text("Modern")
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("High Contrast must pass through parent ColorScheme unchanged", hcOuter, hcInner)
        assertEquals("Non-gloss pack must pass through parent ColorScheme unchanged", stdOuter, stdInner)
    }
}
