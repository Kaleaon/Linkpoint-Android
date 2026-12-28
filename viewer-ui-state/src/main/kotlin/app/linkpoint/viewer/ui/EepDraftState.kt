package app.linkpoint.viewer.ui

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water

/**
 * Unified mutable draft state for all 26 Sky/Water sliders and Day Cycle controls in the EEP
 * editor, initialized from (and cleanly resettable to) the active [RegionEnvironment].
 */
data class EepDraftState(
    val baseSky: Sky,
    val baseWater: Water,
    // Sky parameters (17)
    val sunAzimuth: Float,
    val sunElevation: Float,
    val sunlightR: Float,
    val sunlightG: Float,
    val sunlightB: Float,
    val ambientLevel: Float,
    val blueHorizonR: Float,
    val blueHorizonG: Float,
    val blueHorizonB: Float,
    val hazeHorizon: Float,
    val hazeDensity: Float,
    val cloudShadow: Float,
    val cloudScale: Float,
    val starBrightness: Float,
    val moonBrightness: Float,
    val gamma: Float,
    val probeAmbiance: Float,
    // Water parameters (9)
    val fogR: Float,
    val fogG: Float,
    val fogB: Float,
    val waterFogDensity: Float,
    val underwaterFogMod: Float,
    val fresnelScale: Float,
    val fresnelOffset: Float,
    val blurMultiplier: Float,
    val waveSpeed: Float,
    // Day cycle parameters
    val useFourPhaseCycle: Boolean = false,
    val dayLengthHours: Float = 4f,
    val timeOfDayFraction: Float = 0.5f,
) {
    fun buildSky(): Sky {
        val base = baseSky
        val sunQ = Env.convertAzimuthAltitudeToQuat(
            Math.toRadians(sunAzimuth.toDouble()),
            Math.toRadians(sunElevation.toDouble()),
        )
        val moonQ = Env.convertAzimuthAltitudeToQuat(
            Math.toRadians(sunAzimuth.toDouble() + 180.0),
            Math.toRadians(-sunElevation.toDouble()),
        )
        return Sky(
            sunlightColor = doubleArrayOf(sunlightR.toDouble(), sunlightG.toDouble(), sunlightB.toDouble()),
            ambient = doubleArrayOf(ambientLevel.toDouble(), ambientLevel.toDouble(), ambientLevel.toDouble()),
            blueHorizon = doubleArrayOf(blueHorizonR.toDouble(), blueHorizonG.toDouble(), blueHorizonB.toDouble()),
            blueDensity = base.blueDensity,
            hazeHorizon = hazeHorizon.toDouble(),
            hazeDensity = hazeDensity.toDouble(),
            densityMultiplier = base.densityMultiplier,
            distanceMultiplier = base.distanceMultiplier,
            maxY = base.maxY,
            glow = base.glow,
            cloudShadow = cloudShadow.toDouble(),
            gamma = gamma.toDouble(),
            sunRotation = sunQ,
            moonRotation = moonQ,
            moonBrightness = moonBrightness.toDouble(),
            starBrightness = starBrightness.toDouble(),
            sunScale = base.sunScale,
            moonScale = base.moonScale,
            cloudColor = base.cloudColor,
            cloudPosDensity1 = base.cloudPosDensity1,
            cloudPosDensity2 = base.cloudPosDensity2,
            cloudScale = cloudScale.toDouble(),
            cloudScrollRate = base.cloudScrollRate,
            cloudVariance = base.cloudVariance,
            cloudId = base.cloudId,
            bloomId = base.bloomId,
            sunId = base.sunId,
            moonId = base.moonId,
            moistureLevel = base.moistureLevel,
            dropletRadius = base.dropletRadius,
            iceLevel = base.iceLevel,
            rainbowId = base.rainbowId,
            haloId = base.haloId,
            reflectionProbeAmbiance = probeAmbiance.toDouble(),
            skyVersion = base.skyVersion,
            ambientSkySaturation = base.ambientSkySaturation,
            sunBrightness = base.sunBrightness,
            hdrTonemapper = base.hdrTonemapper,
            hdrTonemapperAmount = base.hdrTonemapperAmount,
            hdrMin = base.hdrMin,
            hdrMax = base.hdrMax,
            hdrOffset = base.hdrOffset,
        )
    }

    fun buildWater(): Water {
        val base = baseWater
        return Water(
            fogColor = doubleArrayOf(fogR.toDouble(), fogG.toDouble(), fogB.toDouble()),
            fogDensity = waterFogDensity.toDouble(),
            fogMod = underwaterFogMod.toDouble(),
            fresnelOffset = fresnelOffset.toDouble(),
            fresnelScale = fresnelScale.toDouble(),
            blurMultiplier = blurMultiplier.toDouble(),
            normalScale = base.normalScale,
            scaleAbove = base.scaleAbove,
            scaleBelow = base.scaleBelow,
            wave1Direction = doubleArrayOf(waveSpeed.toDouble(), base.wave1Direction[1]),
            wave2Direction = doubleArrayOf(waveSpeed.toDouble() * 1.05, base.wave2Direction[1]),
            normalMap = base.normalMap,
            transparentTexture = base.transparentTexture,
        )
    }

    companion object {
        fun fromEnvironment(
            env: RegionEnvironment,
            nowSeconds: Double = System.currentTimeMillis() / 1000.0,
        ): EepDraftState {
            val sample = env.sample(nowSeconds)
            val initSun = EnvironmentSerializer.quatToAzimuthAltitudeDeg(sample.sky.sunRotation)
            val rawDayHours = (env.dayLength / 3600.0).toFloat()
            val dayHours = if (rawDayHours.isFinite() && rawDayHours > 0f) {
                rawDayHours.coerceIn(1f, 24f)
            } else {
                4f
            }
            return EepDraftState(
                baseSky = sample.sky,
                baseWater = sample.water,
                sunAzimuth = initSun.first,
                sunElevation = initSun.second,
                sunlightR = sample.sky.sunlightColor[0].toFloat().coerceIn(0f, 1.5f),
                sunlightG = sample.sky.sunlightColor[1].toFloat().coerceIn(0f, 1.5f),
                sunlightB = sample.sky.sunlightColor[2].toFloat().coerceIn(0f, 1.5f),
                ambientLevel = sample.sky.ambient[0].toFloat().coerceIn(0f, 1f),
                blueHorizonR = sample.sky.blueHorizon[0].toFloat().coerceIn(0f, 1.2f),
                blueHorizonG = sample.sky.blueHorizon[1].toFloat().coerceIn(0f, 1.2f),
                blueHorizonB = sample.sky.blueHorizon[2].toFloat().coerceIn(0f, 1.2f),
                hazeHorizon = sample.sky.hazeHorizon.toFloat().coerceIn(0f, 2f),
                hazeDensity = sample.sky.hazeDensity.toFloat().coerceIn(0f, 3f),
                cloudShadow = sample.sky.cloudShadow.toFloat().coerceIn(0f, 1f),
                cloudScale = sample.sky.cloudScale.toFloat().coerceIn(0.1f, 3f),
                starBrightness = sample.sky.starBrightness.toFloat().coerceIn(0f, 500f),
                moonBrightness = sample.sky.moonBrightness.toFloat().coerceIn(0f, 2f),
                gamma = sample.sky.gamma.toFloat().coerceIn(0.4f, 3f),
                probeAmbiance = sample.sky.reflectionProbeAmbiance.toFloat().coerceIn(0f, 2f),
                fogR = sample.water.fogColor[0].toFloat().coerceIn(0f, 1f),
                fogG = sample.water.fogColor[1].toFloat().coerceIn(0f, 1f),
                fogB = sample.water.fogColor[2].toFloat().coerceIn(0f, 1f),
                waterFogDensity = sample.water.fogDensity.toFloat().coerceIn(0f, 10f),
                underwaterFogMod = sample.water.fogMod.toFloat().coerceIn(0.05f, 2f),
                fresnelScale = sample.water.fresnelScale.toFloat().coerceIn(0f, 1f),
                fresnelOffset = sample.water.fresnelOffset.toFloat().coerceIn(0f, 1f),
                blurMultiplier = sample.water.blurMultiplier.toFloat().coerceIn(0f, 0.25f),
                waveSpeed = sample.water.wave1Direction[0].toFloat().coerceIn(-3f, 3f),
                useFourPhaseCycle = false,
                dayLengthHours = dayHours,
                timeOfDayFraction = 0.5f,
            )
        }

        fun fromParsedSettings(
            parsed: ParsedEnvironmentSettings,
            fallbackEnv: RegionEnvironment,
            nowSeconds: Double = System.currentTimeMillis() / 1000.0,
        ): EepDraftState {
            val fallbackSample = fallbackEnv.sample(nowSeconds)
            val resolvedEnv = when (parsed) {
                is ParsedEnvironmentSettings.SkySettings -> RegionEnvironment.fixed(parsed.sky, fallbackSample.water)

                is ParsedEnvironmentSettings.WaterSettings -> RegionEnvironment.fixed(fallbackSample.sky, parsed.water)

                is ParsedEnvironmentSettings.DayCycleSettings -> RegionEnvironment(
                    cycle = parsed.dayCycle,
                    dayLength = parsed.dayLength,
                    dayOffset = parsed.dayOffset,
                )
            }
            return fromEnvironment(resolvedEnv, nowSeconds).copy(
                useFourPhaseCycle = parsed is ParsedEnvironmentSettings.DayCycleSettings,
            )
        }
    }
}
