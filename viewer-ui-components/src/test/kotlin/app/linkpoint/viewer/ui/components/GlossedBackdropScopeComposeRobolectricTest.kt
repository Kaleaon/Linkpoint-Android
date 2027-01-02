package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalAeroGlossHost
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
        var cardBase = Color.Unspecified
        var tileBase = Color.Unspecified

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
                cardBase = look.cardSurface
                tileBase = look.tileSurface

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
            base = cardBase,
            highlight = highlight,
            alpha = 1f,
        )
        val tileEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
            base = tileBase,
            highlight = highlight,
            alpha = 1f,
        )
        for ((scheme, envelope) in listOf(card to cardEnvelope, clickable to tileEnvelope)) {
            for (fg in listOf(scheme.onSurface, scheme.onSurfaceVariant, scheme.primary, scheme.secondary, scheme.tertiary, scheme.error)) {
                for (bg in envelope) {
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

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun toolPanelAndDropdownMenusCalibrateColorSchemeAndProvideAeroGlossHostOnCobalt() {
        val cobalt = Palettes.ALL.first { it.key == "cobalt" }
        var panelScheme: ColorScheme? = null
        var panelAeroHost = false
        var dropdownScheme: ColorScheme? = null
        var dropdownAeroHost = false
        var exposedScheme: ColorScheme? = null
        var exposedAeroHost = false
        var highlight = Color.Unspecified
        var surfaceHigh = Color.Unspecified
        var dropdownContainer = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = cobalt,
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                highlight = ColorContrast.specularHighlightFor(cs, lp)
                surfaceHigh = cs.surfaceContainerHigh
                dropdownContainer = resolveThemedDropdownContainerStyle(look).containerColor

                ThemedToolPanel(title = "Tools") {
                    panelScheme = MaterialTheme.colorScheme
                    panelAeroHost = LocalAeroGlossHost.current
                    Text("Panel body")
                }
                ThemedDropdownMenu(
                    expanded = true,
                    onDismissRequest = {},
                ) {
                    dropdownScheme = MaterialTheme.colorScheme
                    dropdownAeroHost = LocalAeroGlossHost.current
                    Text("Menu item")
                }
                ExposedDropdownMenuBox(
                    expanded = true,
                    onExpandedChange = {},
                ) {
                    Text(
                        text = "Anchor",
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    )
                    ThemedExposedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                    ) {
                        exposedScheme = MaterialTheme.colorScheme
                        exposedAeroHost = LocalAeroGlossHost.current
                        Text("Exposed item")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue("ThemedToolPanel must provide LocalAeroGlossHost=true in Frutiger Aero", panelAeroHost)
        assertTrue("ThemedDropdownMenu must provide LocalAeroGlossHost=true in Frutiger Aero", dropdownAeroHost)
        assertTrue("ThemedExposedDropdownMenu must provide LocalAeroGlossHost=true in Frutiger Aero", exposedAeroHost)

        val panelEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
            base = surfaceHigh,
            highlight = highlight,
            alpha = 1f,
        )
        val dropdownEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
            base = dropdownContainer,
            highlight = highlight,
            alpha = dropdownContainer.alpha,
        )
        for ((hostName, scheme, envelope) in listOf(
            Triple("ThemedToolPanel", requireNotNull(panelScheme), panelEnvelope),
            Triple("ThemedDropdownMenu", requireNotNull(dropdownScheme), dropdownEnvelope),
            Triple("ThemedExposedDropdownMenu", requireNotNull(exposedScheme), dropdownEnvelope),
        )) {
            for (fg in listOf(
                scheme.onSurface,
                scheme.onSurfaceVariant,
                scheme.primary,
                scheme.secondary,
                scheme.tertiary,
                scheme.error,
            )) {
                for (bg in envelope) {
                    val ratio = ColorContrast.contrastRatio(fg, bg)
                    assertTrue(
                        "$hostName expected >= 4.5:1 on cobalt gloss container, got $ratio",
                        ratio >= ColorContrast.WCAG_AA_TEXT - 0.01,
                    )
                }
            }
        }
    }
}
