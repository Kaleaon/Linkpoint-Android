package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE
import app.linkpoint.viewer.ui.components.resolveRoundedTactileBevelPalette
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

class CanonicalTokenAndContractComplianceTest {
    private fun resolveDesignTokensDir(): File {
        val candidates = listOf(
            File("../app/src/main/design-tokens"),
            File("app/src/main/design-tokens"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/design-tokens from ${File(".").absolutePath}")
    }

    private fun loadJson(fileName: String): JsonObject {
        val file = File(resolveDesignTokensDir(), fileName)
        assertTrue("Expected design-tokens snapshot at ${file.absolutePath}", file.isFile)
        return Json.parseToJsonElement(Files.readString(file.toPath(), Charsets.UTF_8)).jsonObject
    }

    @Test(timeout = 10_000L)
    fun generatedDensityTokensMatchCanonicalSchemaV7() {
        val bundle = loadJson("canonical-tokens.json")
        assertEquals(7, bundle.getValue("schemaVersion").jsonPrimitive.int)

        val density = bundle.getValue("densityTokens").jsonObject
        assertEquals(
            density.getValue("minTouchTarget").jsonPrimitive.int.dp,
            ResolvedDensityTokens.MIN_TOUCH_TARGET,
        )
        val tiers = density.getValue("tiers").jsonObject

        for (profile in DensityProfile.entries) {
            val expected = tiers.getValue(profile.name).jsonObject
            val actual = LookResolver.densityTokensFor(profile)
            assertEquals(expected.getValue("controlHorizontalPadding").jsonPrimitive.int.dp, actual.controlHorizontalPadding)
            assertEquals(expected.getValue("controlVerticalPadding").jsonPrimitive.int.dp, actual.controlVerticalPadding)
            assertEquals(expected.getValue("textButtonHorizontalPadding").jsonPrimitive.int.dp, actual.textButtonHorizontalPadding)
            assertEquals(expected.getValue("menuItemHorizontalPadding").jsonPrimitive.int.dp, actual.menuItemHorizontalPadding)
            assertEquals(expected.getValue("menuItemVerticalPadding").jsonPrimitive.int.dp, actual.menuItemVerticalPadding)
            assertEquals(expected.getValue("rowVerticalPadding").jsonPrimitive.int.dp, actual.rowVerticalPadding)
            assertEquals(expected.getValue("microSpacing").jsonPrimitive.int.dp, actual.microSpacing)
            assertEquals(expected.getValue("compactSpacing").jsonPrimitive.int.dp, actual.compactSpacing)
            assertEquals(expected.getValue("listSpacing").jsonPrimitive.int.dp, actual.listSpacing)
            assertEquals(expected.getValue("screenPadding").jsonPrimitive.int.dp, actual.screenPadding)
            assertEquals(expected.getValue("cardPadding").jsonPrimitive.int.dp, actual.cardPadding)
            assertEquals(expected.getValue("sectionSpacing").jsonPrimitive.int.dp, actual.sectionSpacing)
            assertEquals(expected.getValue("minTouchTarget").jsonPrimitive.int.dp, actual.minTouchTarget)
            assertEquals(expected.getValue("hudChipHorizontalPadding").jsonPrimitive.int.dp, actual.hudChipHorizontalPadding)
            assertEquals(expected.getValue("hudChipIconGap").jsonPrimitive.int.dp, actual.hudChipIconGap)
        }
    }

    private data class TactileBevelVariantCase(
        val polarityKey: String,
        val themeKey: String,
        val raised: Boolean,
        val isLight: Boolean,
        val topSheen: Float,
        val bottomSheen: Float,
        val topArc: Float,
        val bottomArc: Float,
    )

    private fun assertColorRgbMatches(
        label: String,
        expected: Color,
        actual: Color,
    ) {
        assertEquals("$label red", expected.red, actual.red, 1e-5f)
        assertEquals("$label green", expected.green, actual.green, 1e-5f)
        assertEquals("$label blue", expected.blue, actual.blue, 1e-5f)
    }

    @Test(timeout = 10_000L)
    fun generatedTactileBevelTokensMatchCanonicalSchemaV7() {
        val bundle = loadJson("canonical-tokens.json")
        val bevel = bundle.getValue("tactileBevel").jsonObject
        val generated = GeneratedCanonicalDensityAndBevelTokens.TactileBevel

        val expectedDisabledScale = bevel.getValue("disabledAlphaScale").jsonPrimitive.double.toFloat()
        val expectedHighContrastScale = bevel.getValue("highContrastAlphaScale").jsonPrimitive.double.toFloat()
        val expectedNormalRimWidth = bevel.getValue("normalRimWidth").jsonPrimitive.double.toFloat().dp
        val expectedHighContrastRimWidthFloor =
            bevel.getValue("highContrastRimWidthFloor").jsonPrimitive.double.toFloat().dp

        assertEquals(expectedDisabledScale, generated.DISABLED_ALPHA_SCALE, 1e-5f)
        assertEquals(expectedDisabledScale, ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE, 1e-5f)
        assertEquals(expectedHighContrastScale, generated.HIGH_CONTRAST_ALPHA_SCALE, 1e-5f)
        assertEquals(0f, expectedHighContrastScale, 1e-5f)
        assertEquals(expectedNormalRimWidth, generated.NORMAL_RIM_WIDTH)
        assertEquals(expectedHighContrastRimWidthFloor, generated.HIGH_CONTRAST_RIM_WIDTH_FLOOR)

        val variants = listOf(
            TactileBevelVariantCase(
                polarityKey = "raised",
                themeKey = "light",
                raised = true,
                isLight = true,
                topSheen = generated.RAISED_LIGHT_TOP_SHEEN,
                bottomSheen = generated.RAISED_LIGHT_BOTTOM_SHEEN,
                topArc = generated.RAISED_LIGHT_TOP_ARC,
                bottomArc = generated.RAISED_LIGHT_BOTTOM_ARC,
            ),
            TactileBevelVariantCase(
                polarityKey = "raised",
                themeKey = "dark",
                raised = true,
                isLight = false,
                topSheen = generated.RAISED_DARK_TOP_SHEEN,
                bottomSheen = generated.RAISED_DARK_BOTTOM_SHEEN,
                topArc = generated.RAISED_DARK_TOP_ARC,
                bottomArc = generated.RAISED_DARK_BOTTOM_ARC,
            ),
            TactileBevelVariantCase(
                polarityKey = "sunken",
                themeKey = "light",
                raised = false,
                isLight = true,
                topSheen = generated.SUNKEN_LIGHT_TOP_SHEEN,
                bottomSheen = generated.SUNKEN_LIGHT_BOTTOM_SHEEN,
                topArc = generated.SUNKEN_LIGHT_TOP_ARC,
                bottomArc = generated.SUNKEN_LIGHT_BOTTOM_ARC,
            ),
            TactileBevelVariantCase(
                polarityKey = "sunken",
                themeKey = "dark",
                raised = false,
                isLight = false,
                topSheen = generated.SUNKEN_DARK_TOP_SHEEN,
                bottomSheen = generated.SUNKEN_DARK_BOTTOM_SHEEN,
                topArc = generated.SUNKEN_DARK_TOP_ARC,
                bottomArc = generated.SUNKEN_DARK_BOTTOM_ARC,
            ),
        )

        val highlight = Color(0xFFF0F4FF)
        val shadow = Color(0xFF101820)
        val stateCombinations = listOf(
            Triple(true, false, 1f),
            Triple(false, false, expectedDisabledScale),
            Triple(true, true, expectedHighContrastScale),
            Triple(false, true, expectedHighContrastScale),
        )

        for (variant in variants) {
            val label = "${variant.polarityKey}.${variant.themeKey}"
            val jsonVariant = bevel.getValue(variant.polarityKey).jsonObject
                .getValue(variant.themeKey).jsonObject
            val expectedTopSheen = jsonVariant.getValue("topSheen").jsonPrimitive.double.toFloat()
            val expectedBottomSheen = jsonVariant.getValue("bottomSheen").jsonPrimitive.double.toFloat()
            val expectedTopArc = jsonVariant.getValue("topArc").jsonPrimitive.double.toFloat()
            val expectedBottomArc = jsonVariant.getValue("bottomArc").jsonPrimitive.double.toFloat()

            assertEquals("$label topSheen", expectedTopSheen, variant.topSheen, 1e-5f)
            assertEquals("$label bottomSheen", expectedBottomSheen, variant.bottomSheen, 1e-5f)
            assertEquals("$label topArc", expectedTopArc, variant.topArc, 1e-5f)
            assertEquals("$label bottomArc", expectedBottomArc, variant.bottomArc, 1e-5f)

            val expectedTopRgb = if (variant.raised) highlight else shadow
            val expectedBottomRgb = if (variant.raised) shadow else highlight

            for ((enabled, highContrast, expectedScale) in stateCombinations) {
                val stateLabel = "$label[enabled=$enabled, highContrast=$highContrast]"
                val resolved = resolveRoundedTactileBevelPalette(
                    isLight = variant.isLight,
                    highlight = highlight,
                    shadow = shadow,
                    raised = variant.raised,
                    enabled = enabled,
                    highContrast = highContrast,
                )
                val alphaTolerance = if (highContrast) 1e-5f else 0.005f

                assertEquals("$stateLabel topSheen.alpha", expectedTopSheen * expectedScale, resolved.topSheen.alpha, alphaTolerance)
                assertEquals("$stateLabel bottomSheen.alpha", expectedBottomSheen * expectedScale, resolved.bottomSheen.alpha, alphaTolerance)
                assertEquals("$stateLabel topArc.alpha", expectedTopArc * expectedScale, resolved.topArc.alpha, alphaTolerance)
                assertEquals("$stateLabel bottomArc.alpha", expectedBottomArc * expectedScale, resolved.bottomArc.alpha, alphaTolerance)

                assertColorRgbMatches("$stateLabel topSheen", expectedTopRgb, resolved.topSheen)
                assertColorRgbMatches("$stateLabel bottomSheen", expectedBottomRgb, resolved.bottomSheen)
                assertColorRgbMatches("$stateLabel topArc", expectedTopRgb, resolved.topArc)
                assertColorRgbMatches("$stateLabel bottomArc", expectedBottomRgb, resolved.bottomArc)
            }
        }
    }

    @Test(timeout = 10_000L)
    fun skinContractsV2InvariantsHoldAcrossBannersBevelContrastSemanticsAndLayouts() {
        val tokens = loadJson("canonical-tokens.json")
        val v2 = loadJson("skin-contracts.v2.json")

        assertEquals(2, v2.getValue("schemaVersion").jsonPrimitive.int)
        assertEquals(
            tokens.getValue("sourceCommit").jsonPrimitive.content,
            v2.getValue("sourceCommit").jsonPrimitive.content,
        )

        val banner = v2.getValue("inlineStatusBanner").jsonObject
        assertEquals(
            setOf("ERROR", "WARNING", "POSITIVE", "PRIMARY", "NEUTRAL"),
            banner.getValue("tones").jsonObject.keys,
        )
        assertTrue(banner.getValue("tonalBorderSuppression").jsonObject.getValue("restoredInHighContrast").jsonPrimitive.boolean)
        assertEquals("ASSERTIVE", banner.getValue("liveRegion").jsonObject.getValue("errorPriority").jsonPrimitive.content)

        val canonicalBevel = tokens.getValue("tactileBevel").jsonObject
        val bevelSurfaces = v2.getValue("tactileBevelSurfaces").jsonObject
        assertEquals(5, bevelSurfaces.getValue("forwardingSurfaces").jsonArray.size)
        assertFalse(bevelSurfaces.getValue("disabledConveyedByBevelAlphaAlone").jsonPrimitive.boolean)
        assertEquals(
            canonicalBevel.getValue("disabledAlphaScale").jsonPrimitive.double,
            bevelSurfaces.getValue("disabledAlphaScale").jsonPrimitive.double,
            1e-5,
        )
        assertEquals(
            canonicalBevel.getValue("highContrastAlphaScale").jsonPrimitive.double,
            bevelSurfaces.getValue("highContrastAlphaScale").jsonPrimitive.double,
            1e-5,
        )
        assertEquals(
            canonicalBevel.getValue("normalRimWidth").jsonPrimitive.double.toFloat().dp,
            bevelSurfaces.getValue("normalRimWidth").jsonPrimitive.double.toFloat().dp,
        )
        assertEquals(
            canonicalBevel.getValue("highContrastRimWidthFloor").jsonPrimitive.double.toFloat().dp,
            bevelSurfaces.getValue("highContrastRimWidthFloor").jsonPrimitive.double.toFloat().dp,
        )

        val macAqua = v2.getValue("themeContrastPolicies").jsonObject.getValue("macAqua").jsonObject
        assertEquals(7.0, macAqua.getValue("highContrastTextFloor").jsonPrimitive.double, 1e-5)
        assertEquals(4.5, macAqua.getValue("highContrastChromeFloor").jsonPrimitive.double, 1e-5)
        assertEquals(ColorContrast.textFloor(highContrast = true), macAqua.getValue("highContrastTextFloor").jsonPrimitive.double, 1e-5)
        assertEquals(ColorContrast.chromeFloor(highContrast = true), macAqua.getValue("highContrastChromeFloor").jsonPrimitive.double, 1e-5)

        val buttonSemantics = v2.getValue("controlSemantics").jsonObject.getValue("themedButtonStateSemantics").jsonObject
        assertTrue(buttonSemantics.getValue("checkedAndSelectedMutuallyExclusive").jsonPrimitive.boolean)
        assertFalse(buttonSemantics.getValue("stateConveyedByColorAlone").jsonPrimitive.boolean)

        val textFieldError = v2.getValue("controlSemantics").jsonObject.getValue("themedTextFieldErrorPolicy").jsonObject
        assertFalse(textFieldError.getValue("errorIsColorOnly").jsonPrimitive.boolean)
        assertTrue(textFieldError.getValue("requiresNonColorAffordance").jsonPrimitive.boolean)

        val splitCockpit = v2.getValue("adaptiveLayouts").jsonObject.getValue("adaptiveSplitCockpit").jsonObject
        val wideLayoutMinWidth = splitCockpit.getValue("wideLayoutMinWidth").jsonPrimitive.int
        val minPaneWidth = splitCockpit.getValue("minPaneWidth").jsonPrimitive.int
        val maxPaneWidth = splitCockpit.getValue("maxPaneWidth").jsonPrimitive.int
        val preferredPaneFraction = splitCockpit.getValue("preferredPaneFraction").jsonPrimitive.double.toFloat()
        val maxViewportFraction = splitCockpit.getValue("maxViewportFraction").jsonPrimitive.double.toFloat()
        assertEquals(840, wideLayoutMinWidth)
        assertEquals(320, minPaneWidth)
        assertEquals(420, maxPaneWidth)
        assertEquals(0.36f, preferredPaneFraction, 1e-5f)
        assertEquals(0.50f, maxViewportFraction, 1e-5f)
        assertEquals(wideLayoutMinWidth.toFloat(), AdaptiveSplitCockpitTokens.WIDE_LAYOUT_MIN_WIDTH_DP, 1e-5f)
        assertEquals(minPaneWidth.toFloat(), AdaptiveSplitCockpitTokens.MIN_PANE_WIDTH_DP, 1e-5f)
        assertEquals(maxPaneWidth.toFloat(), AdaptiveSplitCockpitTokens.MAX_PANE_WIDTH_DP, 1e-5f)
        assertEquals(preferredPaneFraction, AdaptiveSplitCockpitTokens.PREFERRED_PANE_FRACTION, 1e-5f)
        assertEquals(maxViewportFraction, AdaptiveSplitCockpitTokens.MAX_VIEWPORT_FRACTION, 1e-5f)
    }

    @Test(timeout = 10_000L)
    fun lcarsConsumesCanonicalDesktopAdaptationAndAlignsPaletteBorderTokens() {
        assertEquals(
            "LayoutPacks.LCARS must consume CanonicalLayoutPacks.LCARS directly",
            CanonicalLayoutPacks.LCARS,
            LayoutPacks.LCARS,
        )
        assertEquals(0.dp, LayoutPacks.LCARS.borderWidth)
        assertEquals(0.dp, LayoutPacks.LCARS.desktopAdaptation.windowChrome.borderWidth)

        val bundle = loadJson("canonical-tokens.json")
        val lcarsLayout = bundle.getValue("layouts").jsonArray
            .map { it.jsonObject }
            .firstOrNull { it.getValue("androidKey").jsonPrimitive.content == "lcars" }
            ?: error("Missing lcars layout in canonical-tokens.json")
        assertEquals(0, lcarsLayout.getValue("borderWidthDp").jsonPrimitive.int)
        assertEquals(
            0,
            lcarsLayout.getValue("desktopAdaptation").jsonObject
                .getValue("windowChrome").jsonObject
                .getValue("borderWidthDp").jsonPrimitive.int,
        )

        val lcarsPaletteKeys = listOf("lcars", "lcars_blue", "lcars_tng", "lcars_picard")
        val palettesByKey = bundle.getValue("palettes").jsonArray
            .map { it.jsonObject }
            .associateBy { it.getValue("androidKey").jsonPrimitive.content }

        for (paletteKey in lcarsPaletteKeys) {
            val paletteJson = palettesByKey[paletteKey]
                ?: error("Missing $paletteKey palette in canonical-tokens.json")
            val jsonBorderWidthDp = paletteJson.getValue("desktopAdaptation").jsonObject
                .getValue("windowChrome").jsonObject
                .getValue("borderWidthDp").jsonPrimitive.int
            assertEquals(
                "Palette $paletteKey in canonical-tokens.json must align desktopAdaptation.windowChrome.borderWidthDp to 0",
                0,
                jsonBorderWidthDp,
            )
            val paletteDesktopAdaptation = requireNotNull(Palettes.byKey(paletteKey).desktopAdaptation) {
                "Generated palette $paletteKey must declare desktopAdaptation"
            }
            assertEquals(
                "Generated palette $paletteKey must align desktopAdaptation.windowChrome.borderWidth to 0.dp",
                0.dp,
                paletteDesktopAdaptation.windowChrome.borderWidth,
            )
        }
    }

    @Test(timeout = 10_000L)
    fun allCanonicalPalettesAndTokensMeetStrictWcagAaContrastOnPrimarySurfaces() {
        val foregroundKeys = listOf("ink", "ink2", "muted", "ok", "info", "err", "warn")
        val surfaceKeys = listOf("bg", "surf", "surf2")
        val allCheckedKeys = surfaceKeys + foregroundKeys
        val minRatio = ColorContrast.WCAG_AA_TEXT

        val bundle = loadJson("canonical-tokens.json")
        val jsonPalettes = bundle.getValue("palettes").jsonArray.map { it.jsonObject }
        assertEquals(
            "CanonicalPalettes.ALL and canonical-tokens.json must contain the same number of palettes",
            jsonPalettes.size,
            CanonicalPalettes.ALL.size,
        )
        assertTrue("Expected at least 64 canonical palettes", CanonicalPalettes.ALL.size >= 64)

        val generatedByKey = CanonicalPalettes.ALL.associateBy { it.key }
        val jsonByKey = jsonPalettes.associateBy { it.getValue("androidKey").jsonPrimitive.content }
        assertEquals(
            "CanonicalPalettes.ALL keys must match canonical-tokens.json androidKey entries",
            jsonByKey.keys,
            generatedByKey.keys,
        )

        val violations = mutableListOf<String>()

        for (palette in CanonicalPalettes.ALL) {
            val jsonColors = jsonByKey.getValue(palette.key).getValue("colors").jsonObject

            for (tokenKey in allCheckedKeys) {
                val generatedArgb = requireNotNull(palette.c[tokenKey]) {
                    "Generated palette '${palette.key}' is missing required color token '$tokenKey'"
                }
                val generatedHex = CustomThemeCodec.argbLongToHex(generatedArgb)
                val jsonHex = jsonColors.getValue(tokenKey).jsonPrimitive.content.uppercase(Locale.US)
                assertEquals(
                    "Palette '${palette.key}' token '$tokenKey' must match between CanonicalPalettes.ALL and canonical-tokens.json",
                    jsonHex,
                    generatedHex,
                )
            }

            for (surfaceKey in surfaceKeys) {
                val generatedSurface = Color(palette.c.getValue(surfaceKey))
                val generatedSurfaceHex = CustomThemeCodec.argbLongToHex(palette.c.getValue(surfaceKey))
                val jsonSurfaceHex = jsonColors.getValue(surfaceKey).jsonPrimitive.content.uppercase(Locale.US)
                val jsonSurface = requireNotNull(CustomThemeCodec.parseHexToColor(jsonSurfaceHex)) {
                    "Invalid hex '$jsonSurfaceHex' for ${palette.key}.$surfaceKey in canonical-tokens.json"
                }

                for (fgKey in foregroundKeys) {
                    val generatedFg = Color(palette.c.getValue(fgKey))
                    val generatedFgHex = CustomThemeCodec.argbLongToHex(palette.c.getValue(fgKey))
                    val generatedRatio = ColorContrast.contrastRatio(generatedFg, generatedSurface)
                    if (generatedRatio < minRatio) {
                        violations += String.format(
                            Locale.US,
                            "CanonicalPalettes.ALL[%s]: %s (%s) on %s (%s) = %.2f:1 < %.1f:1",
                            palette.key,
                            fgKey,
                            generatedFgHex,
                            surfaceKey,
                            generatedSurfaceHex,
                            generatedRatio,
                            minRatio,
                        )
                    }

                    val jsonFgHex = jsonColors.getValue(fgKey).jsonPrimitive.content.uppercase(Locale.US)
                    val jsonFg = requireNotNull(CustomThemeCodec.parseHexToColor(jsonFgHex)) {
                        "Invalid hex '$jsonFgHex' for ${palette.key}.$fgKey in canonical-tokens.json"
                    }
                    val jsonRatio = ColorContrast.contrastRatio(jsonFg, jsonSurface)
                    if (jsonRatio < minRatio) {
                        violations += String.format(
                            Locale.US,
                            "canonical-tokens.json[%s]: %s (%s) on %s (%s) = %.2f:1 < %.1f:1",
                            palette.key,
                            fgKey,
                            jsonFgHex,
                            surfaceKey,
                            jsonSurfaceHex,
                            jsonRatio,
                            minRatio,
                        )
                    }
                }
            }
        }

        // Verify synced D1392 metro_cyan fix is reflected in both canonical-tokens.json and generated palettes.
        val metroCyan = generatedByKey.getValue("metro_cyan")
        assertEquals("#7E9BAE", CustomThemeCodec.argbLongToHex(metroCyan.c.getValue("muted")))
        assertEquals("#F46975", CustomThemeCodec.argbLongToHex(metroCyan.c.getValue("err")))

        assertTrue(
            "All canonical palettes must satisfy strict zero-waiver WCAG 2.1 AA 4.5:1 contrast on bg/surf/surf2. " +
                "Found ${violations.size} violation(s):\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test(timeout = 10_000L)
    fun themeStudioFallbackColorsAgreeWithUnmodifiedCanonicalPalettesAndPassRuntimeFloor() {
        val foregroundKeys = listOf("ink", "ink2", "muted", "ok", "info", "err", "warn")
        val surfaceKeys = listOf("bg", "surf", "surf2")
        val editableCheckedKeys = listOf("bg", "surf", "surf2", "ink", "ink2", "muted", "ok", "warn", "err")

        for (palette in CanonicalPalettes.ALL) {
            val fallback = CustomThemeCodec.fallbackColorsForPalette(palette)
            for (key in editableCheckedKeys) {
                val expectedHex = CustomThemeCodec.argbLongToHex(palette.c.getValue(key))
                assertEquals(
                    "Theme Studio fallbackColorsForPalette('${palette.key}')['$key'] must match raw canonical token",
                    expectedHex,
                    fallback[key],
                )
            }

            val surfaces = surfaceKeys.map { Color(palette.c.getValue(it)) }
            for (fgKey in foregroundKeys) {
                val rawFg = Color(palette.c.getValue(fgKey))
                val clampedFg = ColorContrast.ensureMinContrastAgainstAll(
                    fg = rawFg,
                    backgrounds = surfaces,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                assertEquals(
                    "Unmodified canonical palette '${palette.key}' token '$fgKey' must pass 4.5:1 runtime clamping without alteration",
                    CustomThemeCodec.colorToHex(rawFg),
                    CustomThemeCodec.colorToHex(clampedFg),
                )
            }
        }
    }
}
