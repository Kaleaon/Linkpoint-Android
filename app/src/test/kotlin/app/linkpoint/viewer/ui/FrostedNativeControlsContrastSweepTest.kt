package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.components.FROSTED_NATIVE_CHECKBOX_CHECKED_ALPHA
import app.linkpoint.viewer.ui.components.FROSTED_NATIVE_CHECKBOX_UNCHECKED_ALPHA
import app.linkpoint.viewer.ui.components.FROSTED_NATIVE_CONTROL_REFRACTION
import app.linkpoint.viewer.ui.components.FROSTED_NATIVE_RADIO_SELECTED_ALPHA
import app.linkpoint.viewer.ui.components.FROSTED_NATIVE_RADIO_UNSELECTED_ALPHA
import app.linkpoint.viewer.ui.components.FROSTED_NATIVE_SLIDER_THUMB_ALPHA
import app.linkpoint.viewer.ui.components.FROSTED_NATIVE_SWITCH_CHECKED_ALPHA
import app.linkpoint.viewer.ui.components.FROSTED_NATIVE_SWITCH_UNCHECKED_ALPHA
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveFrostedNativeCheckboxColors
import app.linkpoint.viewer.ui.components.resolveFrostedNativeRadioColors
import app.linkpoint.viewer.ui.components.resolveFrostedNativeSliderThumbColors
import app.linkpoint.viewer.ui.components.resolveFrostedNativeSwitchColors
import app.linkpoint.viewer.ui.components.resolveSegmentedSubViewBarContainerBorder
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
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
 * Pure-JVM 64-palette WCAG 2.2 AA contrast sweep for all four `FROSTED_GLASS` native controls
 * (`FrostedGlassSwitchIndicator`, `CheckboxControlStyle.FROSTED_GLASS`,
 * `RadioControlStyle.FROSTED_GLASS`, and `SliderThumbStyle.FROSTED_GLASS`) loaded directly from
 * `app/src/main/design-tokens/canonical-tokens.json` across standalone, nested
 * `LocalFrostedBackdropHost`, and solid fallback modes.
 */
class FrostedNativeControlsContrastSweepTest {

    private companion object {
        const val CONTRAST_EPSILON = 0.01
    }

    private fun resolveCanonicalTokensFile(): File {
        val direct = File("src/main/design-tokens/canonical-tokens.json")
        if (direct.isFile) return direct
        val nested = File("app/src/main/design-tokens/canonical-tokens.json")
        if (nested.isFile) return nested
        error("Could not locate canonical-tokens.json from ${File(".").absolutePath}")
    }

    private fun loadCanonicalPaletteKeys(): List<String> {
        val file = resolveCanonicalTokensFile()
        val root = Json.parseToJsonElement(Files.readString(file.toPath(), Charsets.UTF_8)).jsonObject
        return root.getValue("palettes").jsonArray.map { elem ->
            elem.jsonObject.getValue("androidKey").jsonPrimitive.content
        }
    }

    private fun assertEnvelopeContrast(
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
    fun standaloneFrostedNativeControls_meetWcagAaAcrossAll64CanonicalPalettes() {
        val canonicalKeys = loadCanonicalPaletteKeys()
        assertEquals("Expected 64 canonical palettes in canonical-tokens.json", 64, canonicalKeys.size)
        assertEquals("Palettes.ALL must match canonical-tokens.json count", 64, Palettes.ALL.size)

        for (paletteKey in canonicalKeys) {
            val palette = Palettes.byKey(paletteKey)
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val look = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, scheme, extra)
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            // 1. Switch (checked & unchecked)
            for (checked in listOf(true, false)) {
                val sw = resolveFrostedNativeSwitchColors(
                    look = look,
                    colorScheme = scheme,
                    highlight = extra.specularHighlight,
                    themeIsLight = extra.isLight,
                    checked = checked,
                    glassEnabled = true,
                    inFrostedHost = false,
                )
                assertTrue("$paletteKey switch(checked=$checked) must use liquidGlassSurface standalone", sw.useLiquidGlassSurface)
                val baseTrack = if (checked) look.controlTrackOn else look.controlTrackOff
                assertEquals(ColorContrast.isLightSurface(baseTrack), sw.trackIsLight)
                assertEquals(overlayColor, sw.overlayColor)
                assertEquals(overlayOpacity, sw.overlayOpacity, 0.0001f)
                assertEquals(overlayBlendMode, sw.overlayBlendMode)

                val expectedEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = baseTrack,
                    alpha = if (checked) FROSTED_NATIVE_SWITCH_CHECKED_ALPHA else FROSTED_NATIVE_SWITCH_UNCHECKED_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = sw.trackIsLight,
                    refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                )
                val renderedTint = ColorContrast.applyLiquidGlassOverlayTint(
                    tint = sw.trackTint,
                    overlayColor = sw.overlayColor,
                    overlayOpacity = sw.overlayOpacity,
                    overlayBlendMode = sw.overlayBlendMode,
                )
                val renderedEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = renderedTint,
                    highlight = extra.specularHighlight,
                    isLight = sw.trackIsLight,
                    refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                )
                val allBgs = expectedEnvelope + renderedEnvelope
                assertEnvelopeContrast("$paletteKey standalone switch(checked=$checked) trackBorder", sw.trackBorderColor, allBgs, ColorContrast.WCAG_AA_CHROME)
                assertEnvelopeContrast("$paletteKey standalone switch(checked=$checked) thumbFill", sw.thumbFillColor, allBgs, ColorContrast.WCAG_AA_CHROME)
                assertEnvelopeContrast("$paletteKey standalone switch(checked=$checked) thumbBorder", sw.thumbBorderColor, allBgs, ColorContrast.WCAG_AA_CHROME)
            }

            // 2. Checkbox (checked & unchecked)
            for (checked in listOf(true, false)) {
                val cb = resolveFrostedNativeCheckboxColors(
                    look = look,
                    colorScheme = scheme,
                    highlight = extra.specularHighlight,
                    themeIsLight = extra.isLight,
                    checked = checked,
                    glassEnabled = true,
                    inFrostedHost = false,
                )
                assertTrue("$paletteKey checkbox(checked=$checked) must use liquidGlassSurface standalone", cb.useLiquidGlassSurface)
                val baseFill = if (checked) look.controlTrackOn else look.controlTrackOff
                assertEquals(ColorContrast.isLightSurface(baseFill), cb.boxIsLight)

                val expectedEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = baseFill,
                    alpha = if (checked) FROSTED_NATIVE_CHECKBOX_CHECKED_ALPHA else FROSTED_NATIVE_CHECKBOX_UNCHECKED_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = cb.boxIsLight,
                    refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                )
                val renderedTint = ColorContrast.applyLiquidGlassOverlayTint(
                    tint = cb.boxTint,
                    overlayColor = cb.overlayColor,
                    overlayOpacity = cb.overlayOpacity,
                    overlayBlendMode = cb.overlayBlendMode,
                )
                val renderedEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = renderedTint,
                    highlight = extra.specularHighlight,
                    isLight = cb.boxIsLight,
                    refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                )
                val allBgs = expectedEnvelope + renderedEnvelope
                assertEnvelopeContrast("$paletteKey standalone checkbox(checked=$checked) border", cb.borderColor, allBgs, ColorContrast.WCAG_AA_CHROME)
                if (checked) {
                    assertEnvelopeContrast("$paletteKey standalone checkbox(checked=true) checkTint", cb.checkTint, allBgs, ColorContrast.WCAG_AA_TEXT)
                }
            }

            // 3. Radio (selected & unselected)
            for (selected in listOf(true, false)) {
                val radio = resolveFrostedNativeRadioColors(
                    look = look,
                    colorScheme = scheme,
                    highlight = extra.specularHighlight,
                    themeIsLight = extra.isLight,
                    selected = selected,
                    glassEnabled = true,
                    inFrostedHost = false,
                )
                assertTrue("$paletteKey radio(selected=$selected) must use liquidGlassSurface standalone", radio.useLiquidGlassSurface)
                val baseFill = if (selected) look.controlTrackOn else look.controlTrackOff
                assertEquals(ColorContrast.isLightSurface(baseFill), radio.ringIsLight)

                val expectedEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = baseFill,
                    alpha = if (selected) FROSTED_NATIVE_RADIO_SELECTED_ALPHA else FROSTED_NATIVE_RADIO_UNSELECTED_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = radio.ringIsLight,
                    refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                )
                val renderedTint = ColorContrast.applyLiquidGlassOverlayTint(
                    tint = radio.ringTint,
                    overlayColor = radio.overlayColor,
                    overlayOpacity = radio.overlayOpacity,
                    overlayBlendMode = radio.overlayBlendMode,
                )
                val renderedEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = renderedTint,
                    highlight = extra.specularHighlight,
                    isLight = radio.ringIsLight,
                    refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                )
                val allBgs = expectedEnvelope + renderedEnvelope
                assertEnvelopeContrast("$paletteKey standalone radio(selected=$selected) ringBorder", radio.ringBorder, allBgs, ColorContrast.WCAG_AA_CHROME)
                if (selected) {
                    assertEnvelopeContrast("$paletteKey standalone radio(selected=true) dotColor", radio.dotColor, allBgs, ColorContrast.WCAG_AA_CHROME)
                }
            }

            // 4. Slider thumb
            val thumb = resolveFrostedNativeSliderThumbColors(
                look = look,
                colorScheme = scheme,
                highlight = extra.specularHighlight,
                themeIsLight = extra.isLight,
                glassEnabled = true,
                inFrostedHost = false,
            )
            assertTrue("$paletteKey slider thumb must use liquidGlassSurface standalone", thumb.useLiquidGlassSurface)
            assertEquals(ColorContrast.isLightSurface(look.controlThumbOn), thumb.thumbIsLight)
            val expectedThumbEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.controlThumbOn,
                alpha = FROSTED_NATIVE_SLIDER_THUMB_ALPHA,
                highlight = extra.specularHighlight,
                isLight = thumb.thumbIsLight,
                refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            val renderedThumbTint = ColorContrast.applyLiquidGlassOverlayTint(
                tint = thumb.thumbTint,
                overlayColor = thumb.overlayColor,
                overlayOpacity = thumb.overlayOpacity,
                overlayBlendMode = thumb.overlayBlendMode,
            )
            val renderedThumbEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                tint = renderedThumbTint,
                highlight = extra.specularHighlight,
                isLight = thumb.thumbIsLight,
                refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
            )
            assertEnvelopeContrast(
                "$paletteKey standalone sliderThumb border",
                thumb.thumbBorder,
                expectedThumbEnvelope + renderedThumbEnvelope,
                ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun nestedFrostedHostNativeControls_skipSecondShaderAndMeetWcagAaAcrossAll64CanonicalPalettes() {
        val canonicalKeys = loadCanonicalPaletteKeys()
        assertEquals(64, canonicalKeys.size)

        for (paletteKey in canonicalKeys) {
            val palette = Palettes.byKey(paletteKey)
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val look = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, scheme, extra)
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )

            // 1. Switch (checked & unchecked)
            for (checked in listOf(true, false)) {
                val sw = resolveFrostedNativeSwitchColors(
                    look = look,
                    colorScheme = scheme,
                    highlight = extra.specularHighlight,
                    themeIsLight = extra.isLight,
                    checked = checked,
                    glassEnabled = true,
                    inFrostedHost = true,
                )
                assertFalse("$paletteKey nested switch(checked=$checked) must not stack liquidGlassSurface", sw.useLiquidGlassSurface)
                val insetEnvelope = hostEnvelope.map { ColorContrast.compositeOver(sw.trackTint, it) }
                val bgs = if (checked) insetEnvelope else hostEnvelope + insetEnvelope
                assertEnvelopeContrast("$paletteKey nested switch(checked=$checked) trackBorder", sw.trackBorderColor, bgs, ColorContrast.WCAG_AA_CHROME)
                assertEnvelopeContrast("$paletteKey nested switch(checked=$checked) thumbFill", sw.thumbFillColor, bgs, ColorContrast.WCAG_AA_CHROME)
                assertEnvelopeContrast("$paletteKey nested switch(checked=$checked) thumbBorder", sw.thumbBorderColor, bgs, ColorContrast.WCAG_AA_CHROME)
            }

            // 2. Checkbox (checked & unchecked)
            for (checked in listOf(true, false)) {
                val cb = resolveFrostedNativeCheckboxColors(
                    look = look,
                    colorScheme = scheme,
                    highlight = extra.specularHighlight,
                    themeIsLight = extra.isLight,
                    checked = checked,
                    glassEnabled = true,
                    inFrostedHost = true,
                )
                assertFalse("$paletteKey nested checkbox(checked=$checked) must not stack liquidGlassSurface", cb.useLiquidGlassSurface)
                val insetEnvelope = hostEnvelope.map { ColorContrast.compositeOver(cb.boxTint, it) }
                val bgs = if (checked) insetEnvelope else hostEnvelope + insetEnvelope
                assertEnvelopeContrast("$paletteKey nested checkbox(checked=$checked) border", cb.borderColor, bgs, ColorContrast.WCAG_AA_CHROME)
                if (checked) {
                    assertEnvelopeContrast("$paletteKey nested checkbox(checked=true) checkTint", cb.checkTint, bgs, ColorContrast.WCAG_AA_TEXT)
                }
            }

            // 3. Radio (selected & unselected)
            for (selected in listOf(true, false)) {
                val radio = resolveFrostedNativeRadioColors(
                    look = look,
                    colorScheme = scheme,
                    highlight = extra.specularHighlight,
                    themeIsLight = extra.isLight,
                    selected = selected,
                    glassEnabled = true,
                    inFrostedHost = true,
                )
                assertFalse("$paletteKey nested radio(selected=$selected) must not stack liquidGlassSurface", radio.useLiquidGlassSurface)
                val insetEnvelope = hostEnvelope.map { ColorContrast.compositeOver(radio.ringTint, it) }
                val bgs = if (selected) insetEnvelope else hostEnvelope + insetEnvelope
                assertEnvelopeContrast("$paletteKey nested radio(selected=$selected) ringBorder", radio.ringBorder, bgs, ColorContrast.WCAG_AA_CHROME)
                if (selected) {
                    assertEnvelopeContrast("$paletteKey nested radio(selected=true) dotColor", radio.dotColor, bgs, ColorContrast.WCAG_AA_CHROME)
                }
            }

            // 4. Slider thumb
            val thumb = resolveFrostedNativeSliderThumbColors(
                look = look,
                colorScheme = scheme,
                highlight = extra.specularHighlight,
                themeIsLight = extra.isLight,
                glassEnabled = true,
                inFrostedHost = true,
            )
            assertFalse("$paletteKey nested sliderThumb must not stack liquidGlassSurface", thumb.useLiquidGlassSurface)
            val thumbInsetEnvelope = hostEnvelope.map { ColorContrast.compositeOver(thumb.thumbTint, it) }
            assertEnvelopeContrast("$paletteKey nested sliderThumb border", thumb.thumbBorder, thumbInsetEnvelope, ColorContrast.WCAG_AA_CHROME)
        }
    }

    @Test
    fun solidFallbackNativeControls_useOpaqueFillsAndMeetWcagAaAcrossAll64CanonicalPalettes() {
        val canonicalKeys = loadCanonicalPaletteKeys()
        assertEquals(64, canonicalKeys.size)

        for (paletteKey in canonicalKeys) {
            val palette = Palettes.byKey(paletteKey)
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val look = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, scheme, extra)

            val sw = resolveFrostedNativeSwitchColors(
                look = look,
                colorScheme = scheme,
                highlight = extra.specularHighlight,
                themeIsLight = extra.isLight,
                checked = true,
                glassEnabled = false,
                inFrostedHost = false,
            )
            assertFalse(sw.useLiquidGlassSurface)
            assertEquals(1f, sw.trackTint.alpha, 0.0001f)
            assertEnvelopeContrast("$paletteKey solid switch trackBorder", sw.trackBorderColor, listOf(sw.trackTint), ColorContrast.WCAG_AA_CHROME)
            assertEnvelopeContrast("$paletteKey solid switch thumbFill", sw.thumbFillColor, listOf(sw.trackTint), ColorContrast.WCAG_AA_CHROME)
            assertEnvelopeContrast("$paletteKey solid switch thumbBorder", sw.thumbBorderColor, listOf(sw.trackTint), ColorContrast.WCAG_AA_CHROME)

            val cb = resolveFrostedNativeCheckboxColors(
                look = look,
                colorScheme = scheme,
                highlight = extra.specularHighlight,
                themeIsLight = extra.isLight,
                checked = true,
                glassEnabled = false,
                inFrostedHost = false,
            )
            assertFalse(cb.useLiquidGlassSurface)
            assertEquals(1f, cb.boxTint.alpha, 0.0001f)
            assertEnvelopeContrast("$paletteKey solid checkbox border", cb.borderColor, listOf(cb.boxTint), ColorContrast.WCAG_AA_CHROME)
            assertEnvelopeContrast("$paletteKey solid checkbox checkTint", cb.checkTint, listOf(cb.boxTint), ColorContrast.WCAG_AA_TEXT)

            val radio = resolveFrostedNativeRadioColors(
                look = look,
                colorScheme = scheme,
                highlight = extra.specularHighlight,
                themeIsLight = extra.isLight,
                selected = true,
                glassEnabled = false,
                inFrostedHost = false,
            )
            assertFalse(radio.useLiquidGlassSurface)
            assertEquals(1f, radio.ringTint.alpha, 0.0001f)
            assertEnvelopeContrast("$paletteKey solid radio ringBorder", radio.ringBorder, listOf(radio.ringTint), ColorContrast.WCAG_AA_CHROME)
            assertEnvelopeContrast("$paletteKey solid radio dotColor", radio.dotColor, listOf(radio.ringTint), ColorContrast.WCAG_AA_CHROME)

            val thumb = resolveFrostedNativeSliderThumbColors(
                look = look,
                colorScheme = scheme,
                highlight = extra.specularHighlight,
                themeIsLight = extra.isLight,
                glassEnabled = false,
                inFrostedHost = false,
            )
            assertFalse(thumb.useLiquidGlassSurface)
            assertEquals(1f, thumb.thumbTint.alpha, 0.0001f)
            assertEnvelopeContrast("$paletteKey solid sliderThumb border", thumb.thumbBorder, listOf(thumb.thumbTint), ColorContrast.WCAG_AA_CHROME)
        }
    }

    private fun assertCompositedEnvelopeContrast(
        label: String,
        fg: Color,
        backgrounds: List<Color>,
        minRatio: Double,
    ) {
        assertTrue("$label backgrounds must not be empty", backgrounds.isNotEmpty())
        backgrounds.forEachIndexed { idx, bg ->
            val ratio = ColorContrast.compositedContrastRatio(fg, bg)
            assertTrue(
                "$label[$idx] composited contrast ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1",
                ratio >= minRatio - CONTRAST_EPSILON,
            )
        }
    }

    @Test
    fun frostedControlStateTokensAndNestedInsetBorders_meetWcagAaAndHighContrastAcrossAll64CanonicalPalettes() {
        val canonicalKeys = loadCanonicalPaletteKeys()
        assertEquals(64, canonicalKeys.size)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (paletteKey in canonicalKeys) {
                val palette = Palettes.byKey(paletteKey)
                val scheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS, scheme = scheme, highContrast = highContrast)
                val look = LookResolver.resolve(
                    layout = LayoutPacks.LIQUID_GLASS,
                    colorScheme = scheme,
                    extra = extra,
                    effects = palette.effects,
                    highContrast = highContrast,
                )
                val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
                val ctx = "$paletteKey/hc=$highContrast"

                val frostedEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = look.cardContrastSurface,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                    minTextContrast = textFloor,
                )
                val tokens = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = scheme,
                    trackFill = extra.trackFill,
                    highContrast = highContrast,
                    frostedBackdrop = true,
                    isLight = extra.isLight,
                    specularHighlight = extra.specularHighlight,
                )

                assertEnvelopeContrast("$ctx switchUncheckedAccentBorderColor", tokens.switchUncheckedAccentBorderColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx switchUncheckedLedIndicatorColor", tokens.switchUncheckedLedIndicatorColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx switchUncheckedOutlineColor", tokens.switchUncheckedOutlineColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx switchUncheckedTrackColor", tokens.switchUncheckedTrackColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx radioUnselectedAccentBorderColor", tokens.radioUnselectedAccentBorderColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx sliderUnfilledSegmentBorderColor", tokens.sliderUnfilledSegmentBorderColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx hoveredBorderColor", tokens.hoveredBorderColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx pressedBorderColor", tokens.pressedBorderColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx draggedBorderColor", tokens.draggedBorderColor, frostedEnvelope, chromeFloor)
                assertEnvelopeContrast("$ctx dropdownUnselectedContentColor", tokens.dropdownUnselectedContentColor, frostedEnvelope, textFloor)

                val insetFill = resolveFrostedInsetContainerColor(colorScheme = scheme, isLight = look.isLight)
                val insetEnvelope = frostedEnvelope + frostedEnvelope.map { ColorContrast.compositeOver(insetFill, it) }

                val insetBorder = resolveFrostedInsetBorder(look = look, colorScheme = scheme)
                assertEquals("$ctx resolveFrostedInsetBorder width", 1.dp, insetBorder.width)
                assertCompositedEnvelopeContrast(
                    "$ctx resolveFrostedInsetBorder",
                    (insetBorder.brush as SolidColor).value,
                    insetEnvelope,
                    chromeFloor,
                )

                val segBorder = requireNotNull(
                    resolveSegmentedSubViewBarContainerBorder(
                        look = look,
                        colorScheme = scheme,
                        nestedInFrostedHost = true,
                    ),
                )
                assertEquals("$ctx segmentedBar inset border width", 1.dp, segBorder.width)
                assertCompositedEnvelopeContrast(
                    "$ctx segmentedBar inset border",
                    (segBorder.brush as SolidColor).value,
                    insetEnvelope,
                    chromeFloor,
                )

                val (_, nestedCardPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = true,
                    inFrostedHost = true,
                )
                val nestedCardBorder = requireNotNull(nestedCardPolicy.surfaceBorder)
                assertEquals("$ctx nestedCardPolicy inset border width", 1.dp, nestedCardBorder.width)
                assertCompositedEnvelopeContrast(
                    "$ctx nestedCardPolicy inset border",
                    (nestedCardBorder.brush as SolidColor).value,
                    insetEnvelope,
                    chromeFloor,
                )
            }
        }
    }
}
