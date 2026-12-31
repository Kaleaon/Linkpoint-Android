package app.linkpoint.viewer.ui

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class EepEditorDraftTest {

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(File(relativePath), File("app/$relativePath"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File("").absolutePath}")
        return file.readText()
    }

    @Test
    fun fromEnvironmentInitializesAllSlidersAndDayLength() {
        val customSky = EnvironmentSerializer.withSunAngles(
            base = Env.DEFAULT_SKY,
            azimuthDeg = 214.0,
            elevationDeg = 28.0,
            sunlight = doubleArrayOf(1.15, 0.85, 0.55),
            ambient = doubleArrayOf(0.42, 0.42, 0.42),
            blueHorizon = doubleArrayOf(0.60, 0.50, 0.70),
            starBrightness = 120.0,
        )
        val cycle = EnvironmentSerializer.singleFrameDayCycle(customSky, Env.DEFAULT_WATER)
        val payload = EnvironmentSerializer.extEnvironmentPayload(cycle, dayLength = 21600.0, dayOffset = 0.0)
        val env = RegionEnvironment.fromLlsd(payload)!!

        val draft = EepDraftState.fromEnvironment(env, nowSeconds = 0.0)
        assertEquals(6f, draft.dayLengthHours, 1e-3f)
        assertEquals(214f, draft.sunAzimuth, 0.5f)
        assertEquals(28f, draft.sunElevation, 0.5f)
        assertEquals(1.15f, draft.sunlightR, 1e-3f)
        assertEquals(0.85f, draft.sunlightG, 1e-3f)
        assertEquals(0.55f, draft.sunlightB, 1e-3f)
        assertEquals(0.42f, draft.ambientLevel, 1e-3f)
        assertEquals(120f, draft.starBrightness, 1e-2f)
        assertFalse(draft.useFourPhaseCycle)
    }

    @Test
    fun revertRebuildsDraftFromRegionBaselineWithoutLeakingPreviousEdits() {
        val regionEnv = RegionEnvironment.FALLBACK
        val baseline = EepDraftState.fromEnvironment(regionEnv, nowSeconds = 0.0)

        // User drags sunlightR and fogDensity
        val edited = baseline.copy(sunlightR = 1.45f, waterFogDensity = 8.5f, useFourPhaseCycle = true)
        assertEquals(1.45, edited.buildSky().sunlightColor[0], 1e-3)
        assertEquals(8.5, edited.buildWater().fogDensity, 1e-3)

        // User taps Revert -> draft rebuilt from region baseline, then drags a different slider (starBrightness)
        val reverted = EepDraftState.fromEnvironment(regionEnv, nowSeconds = 0.0)
        val nextEdit = reverted.copy(starBrightness = 320f)

        assertEquals(baseline.sunlightR.toDouble(), nextEdit.buildSky().sunlightColor[0], 1e-3)
        assertEquals(baseline.waterFogDensity.toDouble(), nextEdit.buildWater().fogDensity, 1e-3)
        assertEquals(320.0, nextEdit.buildSky().starBrightness, 1e-3)
        assertFalse(nextEdit.useFourPhaseCycle)
    }

    @Test
    fun customTexturesIndependentMoonGlowAndWaterVectorsRoundTripViaEnvironmentAndParsedSettings() {
        val customSunId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val customMoonId = UUID.fromString("22222222-3333-4444-8555-666666666666")
        val customCloudId = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val customWaterNormalId = UUID.fromString("44444444-5555-4666-8777-888888888888")
        val baseSky = Env.DEFAULT_SKY
        val customSky = Sky(
            sunlightColor = baseSky.sunlightColor,
            ambient = baseSky.ambient,
            blueHorizon = baseSky.blueHorizon,
            blueDensity = baseSky.blueDensity,
            hazeHorizon = baseSky.hazeHorizon,
            hazeDensity = baseSky.hazeDensity,
            densityMultiplier = baseSky.densityMultiplier,
            distanceMultiplier = baseSky.distanceMultiplier,
            maxY = baseSky.maxY,
            glow = doubleArrayOf(12.5, 0.0042, -1.75),
            cloudShadow = 0.55,
            gamma = baseSky.gamma,
            sunRotation = Env.convertAzimuthAltitudeToQuat(Math.toRadians(120.0), Math.toRadians(35.0)),
            moonRotation = Env.convertAzimuthAltitudeToQuat(Math.toRadians(35.0), Math.toRadians(62.0)),
            moonBrightness = 1.4,
            starBrightness = 220.0,
            sunScale = 2.25,
            moonScale = 1.85,
            cloudColor = doubleArrayOf(0.85, 0.62, 0.48),
            cloudPosDensity1 = baseSky.cloudPosDensity1,
            cloudPosDensity2 = baseSky.cloudPosDensity2,
            cloudScale = 1.35,
            cloudScrollRate = doubleArrayOf(-2.5, 3.25),
            cloudVariance = 0.64,
            cloudId = customCloudId,
            bloomId = baseSky.bloomId,
            sunId = customSunId,
            moonId = customMoonId,
            moistureLevel = baseSky.moistureLevel,
            dropletRadius = baseSky.dropletRadius,
            iceLevel = baseSky.iceLevel,
            rainbowId = baseSky.rainbowId,
            haloId = baseSky.haloId,
            reflectionProbeAmbiance = baseSky.reflectionProbeAmbiance,
        )
        val customWater = Water(
            fogColor = doubleArrayOf(0.12, 0.34, 0.56),
            fogDensity = 3.5,
            fogMod = 0.45,
            fresnelOffset = 0.42,
            fresnelScale = 0.68,
            blurMultiplier = 0.09,
            normalScale = doubleArrayOf(2.4, 3.1, 1.8),
            scaleAbove = 0.18,
            scaleBelow = 0.72,
            wave1Direction = doubleArrayOf(2.75, -1.45),
            wave2Direction = doubleArrayOf(-3.25, 4.1),
            normalMap = customWaterNormalId,
            transparentTexture = Env.DEFAULT_WATER_TRANSPARENT,
        )

        val env = RegionEnvironment.fixed(customSky, customWater)
        val draft = EepDraftState.fromEnvironment(env, nowSeconds = 0.0)
        assertEquals(customSunId, draft.sunId)
        assertEquals(customMoonId, draft.moonId)
        assertEquals(customCloudId, draft.cloudId)
        assertEquals(customWaterNormalId, draft.waterNormalMap)
        assertEquals(120f, draft.sunAzimuth, 0.5f)
        assertEquals(35f, draft.sunElevation, 0.5f)
        assertEquals(35f, draft.moonAzimuth, 0.5f)
        assertEquals(62f, draft.moonElevation, 0.5f)
        assertEquals(2.25f, draft.sunScale, 1e-3f)
        assertEquals(1.85f, draft.moonScale, 1e-3f)
        assertEquals(12.5f, draft.glowSize, 1e-3f)
        assertEquals(-1.75f, draft.glowFocus, 1e-3f)
        assertEquals(0.85f, draft.cloudColorR, 1e-3f)
        assertEquals(0.62f, draft.cloudColorG, 1e-3f)
        assertEquals(0.48f, draft.cloudColorB, 1e-3f)
        assertEquals(-2.5f, draft.cloudScrollX, 1e-3f)
        assertEquals(3.25f, draft.cloudScrollY, 1e-3f)
        assertEquals(0.64f, draft.cloudVariance, 1e-3f)
        assertEquals(2.75f, draft.wave1DirectionX, 1e-3f)
        assertEquals(-1.45f, draft.wave1DirectionY, 1e-3f)
        assertEquals(-3.25f, draft.wave2DirectionX, 1e-3f)
        assertEquals(4.1f, draft.wave2DirectionY, 1e-3f)
        assertEquals(2.4f, draft.normalScaleX, 1e-3f)
        assertEquals(3.1f, draft.normalScaleY, 1e-3f)
        assertEquals(1.8f, draft.normalScaleZ, 1e-3f)
        assertEquals(0.18f, draft.scaleAbove, 1e-3f)
        assertEquals(0.72f, draft.scaleBelow, 1e-3f)

        val rebuiltSky = draft.buildSky()
        assertEquals(customSunId, rebuiltSky.sunId)
        assertEquals(customMoonId, rebuiltSky.moonId)
        assertEquals(customCloudId, rebuiltSky.cloudId)
        assertEquals(2.25, rebuiltSky.sunScale, 1e-3)
        assertEquals(1.85, rebuiltSky.moonScale, 1e-3)
        assertEquals(12.5, rebuiltSky.glow[0], 1e-3)
        assertEquals(0.0042, rebuiltSky.glow[1], 1e-6)
        assertEquals(-1.75, rebuiltSky.glow[2], 1e-3)
        assertEquals(0.85, rebuiltSky.cloudColor[0], 1e-3)
        assertEquals(0.62, rebuiltSky.cloudColor[1], 1e-3)
        assertEquals(0.48, rebuiltSky.cloudColor[2], 1e-3)
        assertEquals(-2.5, rebuiltSky.cloudScrollRate[0], 1e-3)
        assertEquals(3.25, rebuiltSky.cloudScrollRate[1], 1e-3)
        assertEquals(0.64, rebuiltSky.cloudVariance, 1e-3)
        val rebuiltMoonAngles = EnvironmentSerializer.quatToAzimuthAltitudeDeg(rebuiltSky.moonRotation)
        assertEquals(35f, rebuiltMoonAngles.first, 0.5f)
        assertEquals(62f, rebuiltMoonAngles.second, 0.5f)

        val rebuiltWater = draft.buildWater()
        assertEquals(customWaterNormalId, rebuiltWater.normalMap)
        assertEquals(2.75, rebuiltWater.wave1Direction[0], 1e-3)
        assertEquals(-1.45, rebuiltWater.wave1Direction[1], 1e-3)
        assertEquals(-3.25, rebuiltWater.wave2Direction[0], 1e-3)
        assertEquals(4.1, rebuiltWater.wave2Direction[1], 1e-3)
        assertEquals(2.4, rebuiltWater.normalScale[0], 1e-3)
        assertEquals(3.1, rebuiltWater.normalScale[1], 1e-3)
        assertEquals(1.8, rebuiltWater.normalScale[2], 1e-3)
        assertEquals(0.18, rebuiltWater.scaleAbove, 1e-3)
        assertEquals(0.72, rebuiltWater.scaleBelow, 1e-3)

        // Parsed sky/water settings preserve custom textures and fixed values.
        val parsedSkyDraft = EepDraftState.fromParsedSettings(
            ParsedEnvironmentSettings.SkySettings("Custom Sky", rebuiltSky),
            RegionEnvironment.FALLBACK,
            nowSeconds = 0.0,
        )
        assertEquals(customSunId, parsedSkyDraft.sunId)
        assertEquals(customMoonId, parsedSkyDraft.moonId)
        assertEquals(customCloudId, parsedSkyDraft.cloudId)
        assertEquals(35f, parsedSkyDraft.moonAzimuth, 0.5f)
        assertEquals(62f, parsedSkyDraft.moonElevation, 0.5f)

        val parsedWaterDraft = EepDraftState.fromParsedSettings(
            ParsedEnvironmentSettings.WaterSettings("Custom Water", rebuiltWater),
            RegionEnvironment.FALLBACK,
            nowSeconds = 0.0,
        )
        assertEquals(customWaterNormalId, parsedWaterDraft.waterNormalMap)
        assertEquals(2.75f, parsedWaterDraft.wave1DirectionX, 1e-3f)
        assertEquals(-1.45f, parsedWaterDraft.wave1DirectionY, 1e-3f)

        // Resetting textures restores nullable sunId = null and viewer defaults for moon, cloud, water normal.
        val resetDraft = draft.copy(
            sunId = null,
            moonId = Env.DEFAULT_MOON,
            cloudId = Env.DEFAULT_CLOUD_NOISE,
            waterNormalMap = Env.DEFAULT_WATER_NORMAL,
        )
        assertNull(resetDraft.buildSky().sunId)
        assertEquals(Env.DEFAULT_MOON, resetDraft.buildSky().moonId)
        assertEquals(Env.DEFAULT_CLOUD_NOISE, resetDraft.buildSky().cloudId)
        assertEquals(Env.DEFAULT_WATER_NORMAL, resetDraft.buildWater().normalMap)
    }

    @Test
    fun eepEditorUsesThemedToolPanelGuardedApplyAndWorldTextInputFocus() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/EepEditorDialog.kt")

        // Non-blocking ThemedToolPanel drawer instead of modal Dialog
        assertTrue(src.contains("ThemedToolPanel("))
        assertFalse(src.contains("androidx.compose.ui.window.Dialog"))
        assertFalse(Regex("""(?<![A-Za-z0-9_])Dialog\s*\(""").containsMatchIn(src))
        assertTrue(src.contains("eep_peek_toggle"))

        // World text input focus helper instead of raw onFocusChanged
        assertTrue(src.contains(".worldTextInputFocus(host.worldInput)"))
        assertFalse(src.contains(".onFocusChanged"))

        // Confirmation dialog for parcel/region grid apply
        assertTrue(src.contains("ThemedDialog("))
        assertTrue(src.contains("eep_confirm_apply"))
        assertTrue(src.contains("eep_confirm_cancel"))

        // All required test tags preserved
        val requiredTags = listOf(
            "eep_close_button",
            "eep_tab_\${tab.name.lowercase()}",
            "eep_revert_local",
            "eep_apply_parcel",
            "eep_apply_region",
            "eep_asset_name_input",
        )
        for (tag in requiredTags) {
            assertTrue("Missing required testTag '$tag'", src.contains(tag))
        }
    }
}
