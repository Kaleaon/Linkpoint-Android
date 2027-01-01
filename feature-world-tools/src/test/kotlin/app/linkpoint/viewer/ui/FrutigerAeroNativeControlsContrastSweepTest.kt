package app.linkpoint.viewer.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroCheckboxColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroControlCornerRadius
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroRadioColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroSwitchColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Pure-JVM 64-palette WCAG 2.1 contrast sweep for Frutiger Aero (`AERO_GLOSS`) native controls
 * (`resolveFrutigerAeroSwitchColors`, `resolveFrutigerAeroCheckboxColors`, and
 * `resolveFrutigerAeroRadioColors`) loaded from `app/src/main/design-tokens/canonical-tokens.json`
 * across normal glossed, non-glass (`glassEnabled = false`), and high-contrast (`highContrast = true`)
 * modes.
 */
class FrutigerAeroNativeControlsContrastSweepTest {

    private companion object {
        const val CONTRAST_EPSILON = 0.01
    }

    private fun resolveCanonicalTokensFile(): File {
        val direct = File("src/main/design-tokens/canonical-tokens.json")
        if (direct.isFile) return direct
        val nested = File("app/src/main/design-tokens/canonical-tokens.json")
        if (nested.isFile) return nested
        val sibling = File("../app/src/main/design-tokens/canonical-tokens.json")
        if (sibling.isFile) return sibling
        error("Could not locate canonical-tokens.json from ${File(".").absolutePath}")
    }

    private fun loadCanonicalPaletteKeys(): List<String> {
        val file = resolveCanonicalTokensFile()
        val root = Json.parseToJsonElement(Files.readString(file.toPath(), Charsets.UTF_8)).jsonObject
        return root.getValue("palettes").jsonArray.map { elem ->
            elem.jsonObject.getValue("androidKey").jsonPrimitive.content
        }
    }

    private fun assertContrastFloor(
        label: String,
        fg: Color,
        backgrounds: List<Color>,
        minRatio: Double,
    ) {
        assertTrue("$label backgrounds must not be empty", backgrounds.isNotEmpty())
        backgrounds.forEachIndexed { idx, bg ->
            val ratio = ColorContrast.contrastRatio(fg, bg)
            assertTrue(
                "$label[$idx] contrast ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1",
                ratio >= minRatio - CONTRAST_EPSILON,
            )
        }
    }

    @Test
    fun glossedFrutigerAeroControls_meetWcagAaAcrossAll64CanonicalPalettes() {
        val canonicalKeys = loadCanonicalPaletteKeys()
        assertEquals("Expected 64 canonical palettes in canonical-tokens.json", 64, canonicalKeys.size)
        assertEquals("Palettes.ALL must match canonical-tokens.json count", 64, Palettes.ALL.size)

        for (paletteKey in canonicalKeys) {
            val palette = Palettes.byKey(paletteKey)
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO)
            val look = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, scheme, extra, highContrast = false)
            assertEquals(SurfaceTreatment.GLOSS, look.surfaceTreatment)

            for (checked in listOf(true, false)) {
                val sw = resolveFrutigerAeroSwitchColors(
                    resolved = look,
                    colorScheme = scheme,
                    specularHighlight = extra.specularHighlight,
                    checked = checked,
                    glassEnabled = true,
                )
                assertTrue("$paletteKey glossed switch(checked=$checked) must enable gloss", sw.useGloss)
                val opaqueTrack = if (checked) scheme.primary.copy(alpha = 1f) else scheme.surfaceContainerHighest.copy(alpha = 1f)
                val glossedTrack = ColorContrast.aeroGlossCompositedSurface(opaqueTrack, extra.specularHighlight)
                val trackBgs = listOf(opaqueTrack, glossedTrack)
                assertContrastFloor("$paletteKey glossed switch(checked=$checked) thumbTop", sw.thumbTopFill, trackBgs, ColorContrast.WCAG_AA_CHROME)
                assertContrastFloor("$paletteKey glossed switch(checked=$checked) thumbBottom", sw.thumbBottomFill, trackBgs, ColorContrast.WCAG_AA_CHROME)
                assertContrastFloor("$paletteKey glossed switch(checked=$checked) thumbBorder", sw.thumbBorder, trackBgs, ColorContrast.WCAG_AA_CHROME)

                val cb = resolveFrutigerAeroCheckboxColors(
                    resolved = look,
                    colorScheme = scheme,
                    specularHighlight = extra.specularHighlight,
                    checked = checked,
                    glassEnabled = true,
                )
                assertTrue("$paletteKey glossed checkbox(checked=$checked) must enable gloss", cb.useGloss)
                if (checked) {
                    val opaqueBox = scheme.primary.copy(alpha = 1f)
                    val glossedBox = ColorContrast.aeroGlossCompositedSurface(opaqueBox, extra.specularHighlight)
                    assertContrastFloor("$paletteKey glossed checkbox checkTint", cb.checkTint, listOf(opaqueBox, glossedBox), ColorContrast.WCAG_AA_TEXT)
                }

                val radio = resolveFrutigerAeroRadioColors(
                    resolved = look,
                    colorScheme = scheme,
                    specularHighlight = extra.specularHighlight,
                    selected = checked,
                    glassEnabled = true,
                )
                assertTrue("$paletteKey glossed radio(selected=$checked) must enable gloss", radio.useGloss)
                if (checked) {
                    val opaqueRing = scheme.primary.copy(alpha = 1f)
                    val glossedRing = ColorContrast.aeroGlossCompositedSurface(opaqueRing, extra.specularHighlight)
                    assertContrastFloor("$paletteKey glossed radio dotColor", radio.dotColor, listOf(opaqueRing, glossedRing), ColorContrast.WCAG_AA_TEXT)
                }
            }
        }
    }

    @Test
    fun nonGlassFrutigerAeroControls_useOpaqueFillsAndMeetWcagAaAcrossAll64CanonicalPalettes() {
        val canonicalKeys = loadCanonicalPaletteKeys()
        assertEquals(64, canonicalKeys.size)

        for (paletteKey in canonicalKeys) {
            val palette = Palettes.byKey(paletteKey)
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO)
            val look = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, scheme, extra, highContrast = false)

            for (checked in listOf(true, false)) {
                val sw = resolveFrutigerAeroSwitchColors(
                    resolved = look,
                    colorScheme = scheme,
                    specularHighlight = extra.specularHighlight,
                    checked = checked,
                    glassEnabled = false,
                )
                assertFalse("$paletteKey non-glass switch(checked=$checked) must disable gloss", sw.useGloss)
                assertEquals(1f, sw.trackTint.alpha, 0.0001f)
                assertEquals(sw.thumbTopFill, sw.thumbBottomFill)
                val borderBgs = if (checked) listOf(sw.trackTint) else listOf(sw.trackTint, scheme.surface)
                assertContrastFloor("$paletteKey non-glass switch(checked=$checked) trackBorder", sw.trackBorder, borderBgs, ColorContrast.WCAG_AA_CHROME)
                assertContrastFloor("$paletteKey non-glass switch(checked=$checked) thumbTop", sw.thumbTopFill, listOf(sw.trackTint), ColorContrast.WCAG_AA_CHROME)
                assertContrastFloor("$paletteKey non-glass switch(checked=$checked) thumbBorder", sw.thumbBorder, listOf(sw.trackTint), ColorContrast.WCAG_AA_CHROME)

                val cb = resolveFrutigerAeroCheckboxColors(
                    resolved = look,
                    colorScheme = scheme,
                    specularHighlight = extra.specularHighlight,
                    checked = checked,
                    glassEnabled = false,
                )
                assertFalse("$paletteKey non-glass checkbox(checked=$checked) must disable gloss", cb.useGloss)
                assertEquals(1f, cb.boxTint.alpha, 0.0001f)
                val cbBorderBgs = if (checked) listOf(cb.boxTint) else listOf(cb.boxTint, scheme.surface)
                assertContrastFloor("$paletteKey non-glass checkbox(checked=$checked) boxBorder", cb.boxBorder, cbBorderBgs, ColorContrast.WCAG_AA_CHROME)
                if (checked) {
                    assertContrastFloor("$paletteKey non-glass checkbox checkTint", cb.checkTint, listOf(cb.boxTint), ColorContrast.WCAG_AA_TEXT)
                }

                val radio = resolveFrutigerAeroRadioColors(
                    resolved = look,
                    colorScheme = scheme,
                    specularHighlight = extra.specularHighlight,
                    selected = checked,
                    glassEnabled = false,
                )
                assertFalse("$paletteKey non-glass radio(selected=$checked) must disable gloss", radio.useGloss)
                assertEquals(1f, radio.ringTint.alpha, 0.0001f)
                val radioBorderBgs = if (checked) listOf(radio.ringTint) else listOf(radio.ringTint, scheme.surface)
                assertContrastFloor("$paletteKey non-glass radio(selected=$checked) ringBorder", radio.ringBorder, radioBorderBgs, ColorContrast.WCAG_AA_CHROME)
                if (checked) {
                    assertContrastFloor("$paletteKey non-glass radio dotColor", radio.dotColor, listOf(radio.ringTint), ColorContrast.WCAG_AA_TEXT)
                }
            }
        }
    }

    @Test
    fun highContrastFrutigerAeroControls_disableGlossEvenWhenGlassEnabledAndMeetHighContrastFloorsAcrossAll64Palettes() {
        val canonicalKeys = loadCanonicalPaletteKeys()
        assertEquals(64, canonicalKeys.size)

        for (paletteKey in canonicalKeys) {
            val palette = Palettes.byKey(paletteKey)
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO, highContrast = true)
            val look = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, scheme, extra, highContrast = true)
            assertEquals(SurfaceTreatment.STANDARD, look.surfaceTreatment)
            assertEquals(2.dp, look.controlBorderWidth)

            // Also verify defensive gating if a caller supplies a ResolvedLook with highContrast=true and GLOSS.
            val glossOverrideLook = look.copy(surfaceTreatment = SurfaceTreatment.GLOSS)

            for (activeLook in listOf(look, glossOverrideLook)) {
                for (glassEnabled in listOf(true, false)) {
                    for (checked in listOf(true, false)) {
                        val sw = resolveFrutigerAeroSwitchColors(
                            resolved = activeLook,
                            colorScheme = scheme,
                            specularHighlight = extra.specularHighlight,
                            checked = checked,
                            glassEnabled = glassEnabled,
                        )
                        assertFalse("$paletteKey HC switch(glass=$glassEnabled, checked=$checked) must disable gloss", sw.useGloss)
                        assertEquals(1f, sw.trackTint.alpha, 0.0001f)
                        assertEquals(sw.thumbTopFill, sw.thumbBottomFill)
                        val borderBgs = if (checked) listOf(sw.trackTint) else listOf(sw.trackTint, scheme.surface)
                        assertContrastFloor("$paletteKey HC switch(checked=$checked) trackBorder", sw.trackBorder, borderBgs, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                        assertContrastFloor("$paletteKey HC switch(checked=$checked) thumbTop", sw.thumbTopFill, listOf(sw.trackTint), ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                        assertContrastFloor("$paletteKey HC switch(checked=$checked) thumbBorder", sw.thumbBorder, listOf(sw.trackTint), ColorContrast.WCAG_HIGH_CONTRAST_CHROME)

                        val cb = resolveFrutigerAeroCheckboxColors(
                            resolved = activeLook,
                            colorScheme = scheme,
                            specularHighlight = extra.specularHighlight,
                            checked = checked,
                            glassEnabled = glassEnabled,
                        )
                        assertFalse("$paletteKey HC checkbox(glass=$glassEnabled, checked=$checked) must disable gloss", cb.useGloss)
                        assertEquals(1f, cb.boxTint.alpha, 0.0001f)
                        val cbBorderBgs = if (checked) listOf(cb.boxTint) else listOf(cb.boxTint, scheme.surface)
                        assertContrastFloor("$paletteKey HC checkbox(checked=$checked) boxBorder", cb.boxBorder, cbBorderBgs, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                        if (checked) {
                            assertContrastFloor("$paletteKey HC checkbox checkTint", cb.checkTint, listOf(cb.boxTint), ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                        }

                        val radio = resolveFrutigerAeroRadioColors(
                            resolved = activeLook,
                            colorScheme = scheme,
                            specularHighlight = extra.specularHighlight,
                            selected = checked,
                            glassEnabled = glassEnabled,
                        )
                        assertFalse("$paletteKey HC radio(glass=$glassEnabled, selected=$checked) must disable gloss", radio.useGloss)
                        assertEquals(1f, radio.ringTint.alpha, 0.0001f)
                        val radioBorderBgs = if (checked) listOf(radio.ringTint) else listOf(radio.ringTint, scheme.surface)
                        assertContrastFloor("$paletteKey HC radio(selected=$checked) ringBorder", radio.ringBorder, radioBorderBgs, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                        if (checked) {
                            assertContrastFloor("$paletteKey HC radio dotColor", radio.dotColor, listOf(radio.ringTint), ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun resolveFrutigerAeroControlCornerRadius_derivesRadiiFromControlShapes() {
        val palette = Palettes.byKey("aero")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO)
        val look = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, scheme, extra)

        assertEquals(
            13.dp,
            resolveFrutigerAeroControlCornerRadius(look.controlTrackShape, width = 48.dp, height = 26.dp, fallback = 12.dp),
        )
        assertEquals(
            6.dp,
            resolveFrutigerAeroControlCornerRadius(look.checkboxShape, width = 21.dp, height = 21.dp, fallback = 4.dp),
        )
        assertEquals(
            10.dp,
            resolveFrutigerAeroControlCornerRadius(look.radioShape, width = 20.dp, height = 20.dp, fallback = 8.dp),
        )
        assertEquals(
            0.dp,
            resolveFrutigerAeroControlCornerRadius(RectangleShape, width = 21.dp, height = 21.dp, fallback = 6.dp),
        )
        assertEquals(
            10.dp,
            resolveFrutigerAeroControlCornerRadius(CircleShape, width = 20.dp, height = 20.dp, fallback = 4.dp),
        )
        assertEquals(
            4.dp,
            resolveFrutigerAeroControlCornerRadius(RoundedCornerShape(4.dp), width = 21.dp, height = 21.dp, fallback = 6.dp),
        )
    }
}
