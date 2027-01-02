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

    @Test(timeout = 10_000L)
    fun generatedTactileBevelTokensMatchCanonicalSchemaV7() {
        val bundle = loadJson("canonical-tokens.json")
        val bevel = bundle.getValue("tactileBevel").jsonObject

        val expectedDisabledScale = bevel.getValue("disabledAlphaScale").jsonPrimitive.double.toFloat()
        assertEquals(expectedDisabledScale, ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE, 1e-5f)

        val raisedLight = bevel.getValue("raised").jsonObject.getValue("light").jsonObject
        val expectedTopSheen = raisedLight.getValue("topSheen").jsonPrimitive.double.toFloat()
        val expectedBottomSheen = raisedLight.getValue("bottomSheen").jsonPrimitive.double.toFloat()
        val expectedTopArc = raisedLight.getValue("topArc").jsonPrimitive.double.toFloat()
        val expectedBottomArc = raisedLight.getValue("bottomArc").jsonPrimitive.double.toFloat()
        assertEquals(expectedTopSheen, GeneratedCanonicalDensityAndBevelTokens.TactileBevel.RAISED_LIGHT_TOP_SHEEN, 1e-5f)
        assertEquals(expectedBottomSheen, GeneratedCanonicalDensityAndBevelTokens.TactileBevel.RAISED_LIGHT_BOTTOM_SHEEN, 1e-5f)
        assertEquals(expectedTopArc, GeneratedCanonicalDensityAndBevelTokens.TactileBevel.RAISED_LIGHT_TOP_ARC, 1e-5f)
        assertEquals(expectedBottomArc, GeneratedCanonicalDensityAndBevelTokens.TactileBevel.RAISED_LIGHT_BOTTOM_ARC, 1e-5f)

        val resolvedRaisedLight = resolveRoundedTactileBevelPalette(
            isLight = true,
            highlight = Color.White,
            shadow = Color.Black,
            raised = true,
            enabled = true,
            highContrast = false,
        )
        assertEquals(expectedTopSheen, resolvedRaisedLight.topSheen.alpha, 0.005f)
        assertEquals(expectedBottomSheen, resolvedRaisedLight.bottomSheen.alpha, 0.005f)
        assertEquals(expectedTopArc, resolvedRaisedLight.topArc.alpha, 0.005f)
        assertEquals(expectedBottomArc, resolvedRaisedLight.bottomArc.alpha, 0.005f)

        val resolvedHc = resolveRoundedTactileBevelPalette(
            isLight = true,
            highlight = Color.White,
            shadow = Color.Black,
            raised = true,
            enabled = true,
            highContrast = true,
        )
        assertEquals(0f, resolvedHc.topSheen.alpha, 1e-5f)
        assertEquals(0f, resolvedHc.bottomArc.alpha, 1e-5f)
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

        val bevelSurfaces = v2.getValue("tactileBevelSurfaces").jsonObject
        assertEquals(5, bevelSurfaces.getValue("forwardingSurfaces").jsonArray.size)
        assertFalse(bevelSurfaces.getValue("disabledConveyedByBevelAlphaAlone").jsonPrimitive.boolean)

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
}
