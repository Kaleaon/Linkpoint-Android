package app.linkpoint.viewer.ui

import app.linkpoint.core.env.DayCycleTracks
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    @Test
    fun fromParsedDayCyclePreservesAllFiveTracksDayOffsetAndTrackAltitudes() {
        val sky1 = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 120.0, 25.0, starBrightness = 25.0)
        val sky1Mid = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 180.0, 45.0, starBrightness = 50.0)
        val sky2 = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 140.0, 30.0, starBrightness = 125.0)
        val sky3 = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 160.0, 35.0, starBrightness = 225.0)
        val sky4 = EnvironmentSerializer.withSunAngles(Env.DEFAULT_SKY, 200.0, 40.0, starBrightness = 325.0)
        val water0 = Env.normalizeWater(
            EnvironmentSerializer.waterToLlsd(Env.DEFAULT_WATER) + ("water_fog_density" to 6.25),
        )

        val llsd = EnvironmentSerializer.dayCycleToLlsd(
            skyFrames = listOf(0.0 to sky1, 0.5 to sky1Mid),
            waterFrames = listOf(0.0 to water0),
            name = "Altitude Test",
            skyTrack2Frames = listOf(0.25 to sky2),
            skyTrack3Frames = listOf(0.5 to sky3),
            skyTrack4Frames = listOf(0.75 to sky4),
        )
        val parsed = ParsedEnvironmentSettings.DayCycleSettings(
            name = "Altitude Test",
            dayCycle = llsd,
            dayLength = 21600.0,
            dayOffset = 5400.0,
            trackAltitudes = listOf(1100.0, 2100.0, 3100.0),
        )

        val draft = EepDraftState.fromParsedSettings(parsed, RegionEnvironment.FALLBACK)
        assertEquals(6f, draft.dayLengthHours, 1e-3f)
        assertEquals(1.5f, draft.dayOffsetHours, 1e-3f)
        assertEquals(1100f, draft.trackAltitude2, 1e-3f)
        assertEquals(2100f, draft.trackAltitude3, 1e-3f)
        assertEquals(3100f, draft.trackAltitude4, 1e-3f)
        assertEquals(1, draft.waterTrack.size)
        assertEquals(2, draft.skyTrack1.size)
        assertEquals(1, draft.skyTrack2.size)
        assertEquals(1, draft.skyTrack3.size)
        assertEquals(1, draft.skyTrack4.size)

        val rebuiltTracks = EnvironmentSerializer.extractDayCycleTracks(draft.buildDayCycle("Rebuilt"))
        assertEquals(125.0, rebuiltTracks.skyTrack2.first().second.starBrightness, 1e-3)
        assertEquals(225.0, rebuiltTracks.skyTrack3.first().second.starBrightness, 1e-3)
        assertEquals(325.0, rebuiltTracks.skyTrack4.first().second.starBrightness, 1e-3)
        assertEquals(6.25, rebuiltTracks.waterTrack.first().second.fogDensity, 1e-3)
    }

    @Test
    fun independentMoonRotationAndSkyTexturesRoundTripThroughBuildSky() {
        val sunTex = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val moonTex = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val cloudTex = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val bloomTex = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val rainbowTex = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val haloTex = UUID.fromString("66666666-6666-4666-8666-666666666666")

        val edited = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0).copy(
            sunAzimuth = 90f,
            sunElevation = 40f,
            moonAzimuth = 215f,
            moonElevation = 62f,
            sunScale = 2.4f,
            moonScale = 3.1f,
            glowSize = 1.6f,
            glowFocus = 0.45f,
            cloudColorR = 0.9f,
            cloudColorG = 0.7f,
            cloudColorB = 0.5f,
            cloudScrollX = 0.35f,
            cloudScrollY = -0.25f,
            cloudVariance = 0.6f,
            sunId = sunTex,
            moonId = moonTex,
            cloudId = cloudTex,
            bloomId = bloomTex,
            rainbowId = rainbowTex,
            haloId = haloTex,
        )
        val built = edited.buildSky()
        val (sunAz, sunEl) = EnvironmentSerializer.quatToAzimuthAltitudeDeg(built.sunRotation)
        val (moonAz, moonEl) = EnvironmentSerializer.quatToAzimuthAltitudeDeg(built.moonRotation)

        assertEquals(90f, sunAz, 0.5f)
        assertEquals(40f, sunEl, 0.5f)
        assertEquals(215f, moonAz, 0.5f)
        assertEquals(62f, moonEl, 0.5f)
        assertNotEquals(built.sunRotation.toList(), built.moonRotation.toList())
        assertEquals(2.4, built.sunScale, 1e-4)
        assertEquals(3.1, built.moonScale, 1e-4)
        assertEquals(1.6, built.glow[0], 1e-4)
        assertEquals(0.45, built.glow[2], 1e-4)
        assertEquals(0.9, built.cloudColor[0], 1e-4)
        assertEquals(0.35, built.cloudScrollRate[0], 1e-4)
        assertEquals(-0.25, built.cloudScrollRate[1], 1e-4)
        assertEquals(0.6, built.cloudVariance, 1e-4)
        assertEquals(sunTex, built.sunId)
        assertEquals(moonTex, built.moonId)
        assertEquals(cloudTex, built.cloudId)
        assertEquals(bloomTex, built.bloomId)
        assertEquals(rainbowTex, built.rainbowId)
        assertEquals(haloTex, built.haloId)

        // Resetting texture slots restores defaults in built Sky.
        val reset = edited.copy(
            sunId = Env.DEFAULT_SKY.sunId,
            moonId = Env.DEFAULT_SKY.moonId,
            cloudId = Env.DEFAULT_SKY.cloudId,
        )
        assertNull(reset.buildSky().sunId)
        assertEquals(Env.DEFAULT_SKY.moonId, reset.buildSky().moonId)
        assertEquals(Env.DEFAULT_SKY.cloudId, reset.buildSky().cloudId)
    }

    @Test
    fun waterNormalMapWaveletsAndRefractionRoundTripThroughBuildWater() {
        val normalTex = UUID.fromString("77777777-7777-4777-8777-777777777777")
        val edited = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0).copy(
            waterNormalMap = normalTex,
            normalScaleX = 2.5f,
            normalScaleY = 3.2f,
            normalScaleZ = 1.8f,
            wave1DirectionX = 1.4f,
            wave1DirectionY = -1.2f,
            wave2DirectionX = -0.8f,
            wave2DirectionY = 2.1f,
            scaleAbove = 0.12f,
            scaleBelow = 0.34f,
        )
        val water = edited.buildWater()
        assertEquals(normalTex, water.normalMap)
        assertEquals(2.5, water.normalScale[0], 1e-4)
        assertEquals(3.2, water.normalScale[1], 1e-4)
        assertEquals(1.8, water.normalScale[2], 1e-4)
        assertEquals(1.4, water.wave1Direction[0], 1e-4)
        assertEquals(-1.2, water.wave1Direction[1], 1e-4)
        assertEquals(-0.8, water.wave2Direction[0], 1e-4)
        assertEquals(2.1, water.wave2Direction[1], 1e-4)
        assertEquals(0.12, water.scaleAbove, 1e-4)
        assertEquals(0.34, water.scaleBelow, 1e-4)
    }

    @Test
    fun dayCycleTimelineOperationsRespectMaxKeyframesAndCloneClearTracks() {
        var draft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0)
            .selectTrack(1)

        // Add up to MAX_KEYFRAMES_PER_TRACK (20); further additions are ignored.
        for (i in 1..25) {
            draft = draft.addKeyframeAt((i / 26.0).coerceIn(0.0, 1.0))
        }
        assertEquals(DayCycleTracks.MAX_KEYFRAMES_PER_TRACK, draft.skyTrack1.size)

        // Move and delete selected keyframe.
        val moved = draft.moveKeyframe(1, draft.selectedKeyframeIndex, 0.625)
        assertEquals(0.625, moved.skyTrack1[moved.selectedKeyframeIndex].first, 1e-3)
        val afterDelete = moved.deleteSelectedKeyframe()
        assertEquals(DayCycleTracks.MAX_KEYFRAMES_PER_TRACK - 1, afterDelete.skyTrack1.size)

        // Clone Ground (track 1) into Sky 2 (track 2), then clear Sky 2 (altitude track clears to empty).
        val cloned = afterDelete.selectTrack(1).cloneTrack()
        assertEquals(2, cloned.selectedTrack)
        assertEquals(afterDelete.skyTrack1.size, cloned.skyTrack2.size)
        val clearedSky2 = cloned.selectTrack(2).clearSelectedTrack()
        assertTrue(clearedSky2.skyTrack2.isEmpty())

        // Ground (track 1) cannot be cleared to empty.
        assertFalse(clearedSky2.selectTrack(1).canClearSelectedTrack())
    }
}
