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
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.hudOverlaySurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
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

    private fun assertLinkpointMeetsContrast(
        hostName: String,
        lp: LinkpointColors,
        envelope: List<Color>,
    ) {
        val tokens = listOf(
            "ok" to lp.ok,
            "warn" to lp.warn,
            "info" to lp.info,
            "mutedOnSurface" to lp.mutedOnSurface,
            "mutedTabOnBackground" to lp.mutedTabOnBackground,
        )
        for ((name, fg) in tokens) {
            for (bg in envelope) {
                val ratio = ColorContrast.contrastRatio(fg, bg)
                assertTrue(
                    "$hostName LocalLinkpoint.$name expected >= 4.5:1, got $ratio",
                    ratio >= ColorContrast.WCAG_AA_TEXT - 0.01,
                )
            }
        }
        for ((pairName, onFill, fill) in listOf(
            Triple("onOk/ok", lp.onOk, lp.ok),
            Triple("onWarn/warn", lp.onWarn, lp.warn),
            Triple("onInfo/info", lp.onInfo, lp.info),
        )) {
            val onRatio = ColorContrast.contrastRatio(onFill, fill)
            assertTrue(
                "$hostName LocalLinkpoint $pairName expected >= 4.5:1, got $onRatio",
                onRatio >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )
        }
    }

    @Test
    fun glossedHostsCalibrateColorSchemeAndLinkpointOnCobaltInFrutigerAero() {
        val cobalt = Palettes.ALL.first { it.key == "cobalt" }
        var outerScheme: ColorScheme? = null
        var surfaceScheme: ColorScheme? = null
        var surfaceLocalScheme: ColorScheme? = null
        var surfaceLp: LinkpointColors? = null
        var cardScheme: ColorScheme? = null
        var cardLp: LinkpointColors? = null
        var clickableScheme: ColorScheme? = null
        var clickableLp: LinkpointColors? = null
        var toggleableLp: LinkpointColors? = null
        var hudScheme: ColorScheme? = null
        var hudLp: LinkpointColors? = null
        var backdropLp: LinkpointColors? = null
        var highlight = Color.Unspecified
        var hudContainer = Color.Unspecified
        var cardContainer = Color.Unspecified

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
                cardContainer = look.cardSurface

                ThemedSurface(containerColor = hudContainer) {
                    surfaceScheme = MaterialTheme.colorScheme
                    surfaceLocalScheme = LocalLinkpointColorScheme.current
                    surfaceLp = LocalLinkpoint.current
                    Text("HUD Pill")
                }
                ThemedCard {
                    cardScheme = MaterialTheme.colorScheme
                    cardLp = LocalLinkpoint.current
                    Text("Card")
                }
                ThemedClickableSurface(onClick = {}) {
                    clickableScheme = MaterialTheme.colorScheme
                    clickableLp = LocalLinkpoint.current
                    Text("Tile")
                }
                ThemedToggleableSurface(checked = false, onCheckedChange = {}) {
                    toggleableLp = LocalLinkpoint.current
                    Text("Toggle")
                }
                ThemedHudSurface(containerColorOverride = hudContainer) {
                    hudScheme = MaterialTheme.colorScheme
                    hudLp = LocalLinkpoint.current
                    Text("HUD Panel")
                }
                GlossedBackdropScope(active = true, containerColor = hudContainer) {
                    backdropLp = LocalLinkpoint.current
                    Text("Backdrop")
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
        assertLinkpointMeetsContrast("ThemedSurface", requireNotNull(surfaceLp), hudEnvelope)
        assertLinkpointMeetsContrast("ThemedHudSurface", requireNotNull(hudLp), hudEnvelope)
        assertLinkpointMeetsContrast("GlossedBackdropScope", requireNotNull(backdropLp), hudEnvelope)

        val cardEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
            base = cardContainer,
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
        assertLinkpointMeetsContrast("ThemedCard", requireNotNull(cardLp), cardEnvelope)
        assertLinkpointMeetsContrast("ThemedClickableSurface", requireNotNull(clickableLp), cardEnvelope)
        assertLinkpointMeetsContrast("ThemedToggleableSurface", requireNotNull(toggleableLp), cardEnvelope)
    }

    @Test
    fun glossedSurfaceContentThemeProvidesCalibratedLocalLinkpointEvenWhenColorSchemeUnchanged() {
        val aero = Palettes.ALL.first { it.key == "aero" }
        var outerLp: LinkpointColors? = null
        var innerLp: LinkpointColors? = null
        var innerScheme: ColorScheme? = null
        var outerScheme: ColorScheme? = null
        var envelope: List<Color> = emptyList()

        composeRule.setContent {
            LinkpointTheme(
                palette = aero,
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = false,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val highlight = ColorContrast.specularHighlightFor(cs, lp)
                outerScheme = cs
                outerLp = lp
                envelope = ColorContrast.aeroGlossCompositeEnvelope(
                    base = cs.surfaceContainerHigh,
                    highlight = highlight,
                    alpha = 0.95f,
                )
                val unchangedSchemeSpec = GlossedSurfaceTreatmentSpec(
                    highlight = highlight,
                    compositeEnvelope = envelope,
                    contentColor = cs.onSurface,
                    onSurface = cs.onSurface,
                    onSurfaceVariant = cs.onSurfaceVariant,
                    primary = cs.primary,
                    secondary = cs.secondary,
                    tertiary = cs.tertiary,
                    error = cs.error,
                    linkpointColors = calibrateGlossedLinkpointColors(
                        linkpointColors = lp,
                        compositeEnvelope = envelope,
                        minTextContrast = ColorContrast.WCAG_AA_TEXT,
                    ),
                )
                GlossedSurfaceContentTheme(glossedSpec = unchangedSchemeSpec, colorScheme = cs) {
                    innerScheme = MaterialTheme.colorScheme
                    innerLp = LocalLinkpoint.current
                    Text("Unchanged ColorScheme")
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(outerScheme, innerScheme)
        assertNotNull(outerLp)
        assertLinkpointMeetsContrast("GlossedSurfaceContentTheme(unchanged ColorScheme)", requireNotNull(innerLp), envelope)
    }

    @Test
    fun glossedBackdropScopeIsPassThroughInHighContrastNonGlossPacksAndInactive() {
        val cobalt = Palettes.ALL.first { it.key == "cobalt" }
        var hcOuter: ColorScheme? = null
        var hcInner: ColorScheme? = null
        var hcOuterLp: LinkpointColors? = null
        var hcInnerLp: LinkpointColors? = null
        var stdOuter: ColorScheme? = null
        var stdInner: ColorScheme? = null
        var stdOuterLp: LinkpointColors? = null
        var stdInnerLp: LinkpointColors? = null
        var inactiveOuter: ColorScheme? = null
        var inactiveInner: ColorScheme? = null
        var inactiveOuterLp: LinkpointColors? = null
        var inactiveInnerLp: LinkpointColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = cobalt,
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = true,
            ) {
                hcOuter = MaterialTheme.colorScheme
                hcOuterLp = LocalLinkpoint.current
                GlossedBackdropScope(active = true) {
                    hcInner = MaterialTheme.colorScheme
                    hcInnerLp = LocalLinkpoint.current
                    Text("HC")
                }
            }
            LinkpointTheme(
                palette = cobalt,
                layout = LayoutPacks.RULE_RAIL,
                highContrastOverride = false,
            ) {
                stdOuter = MaterialTheme.colorScheme
                stdOuterLp = LocalLinkpoint.current
                GlossedBackdropScope(active = true) {
                    stdInner = MaterialTheme.colorScheme
                    stdInnerLp = LocalLinkpoint.current
                    Text("Modern")
                }
            }
            LinkpointTheme(
                palette = cobalt,
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = false,
            ) {
                inactiveOuter = MaterialTheme.colorScheme
                inactiveOuterLp = LocalLinkpoint.current
                GlossedBackdropScope(active = false) {
                    inactiveInner = MaterialTheme.colorScheme
                    inactiveInnerLp = LocalLinkpoint.current
                    Text("Inactive")
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("High Contrast must pass through parent ColorScheme unchanged", hcOuter, hcInner)
        assertSame("High Contrast must pass through parent LocalLinkpoint unchanged", hcOuterLp, hcInnerLp)
        assertEquals("Non-gloss pack must pass through parent ColorScheme unchanged", stdOuter, stdInner)
        assertSame("Non-gloss pack must pass through parent LocalLinkpoint unchanged", stdOuterLp, stdInnerLp)
        assertEquals("active=false must pass through parent ColorScheme unchanged", inactiveOuter, inactiveInner)
        assertSame("active=false must pass through parent LocalLinkpoint unchanged", inactiveOuterLp, inactiveInnerLp)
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
