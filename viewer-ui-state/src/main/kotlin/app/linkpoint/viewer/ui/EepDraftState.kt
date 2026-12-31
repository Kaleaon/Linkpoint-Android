package app.linkpoint.viewer.ui

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import java.util.UUID

/**
 * Unified mutable draft state for all Sky/Water texture pickers, fixed parameters, and Day Cycle
 * controls in the EEP editor, initialized from (and cleanly resettable to) the active
 * [RegionEnvironment].
 */
data class EepDraftState(
    val baseSky: Sky,
    val baseWater: Water,
    // Sky texture slots
    val sunId: UUID?,
    val moonId: UUID,
    val cloudId: UUID,
    // Sky parameters
    val sunAzimuth: Float,
    val sunElevation: Float,
    val moonAzimuth: Float,
    val moonElevation: Float,
    val sunScale: Float,
    val moonScale: Float,
    val glowSize: Float,
    val glowFocus: Float,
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
    val cloudColorR: Float,
    val cloudColorG: Float,
    val cloudColorB: Float,
    val cloudScrollX: Float,
    val cloudScrollY: Float,
    val cloudVariance: Float,
    val starBrightness: Float,
    val moonBrightness: Float,
    val gamma: Float,
    val probeAmbiance: Float,
    // Water texture slot
    val waterNormalMap: UUID,
    // Water parameters
    val fogR: Float,
    val fogG: Float,
    val fogB: Float,
    val waterFogDensity: Float,
    val underwaterFogMod: Float,
    val fresnelScale: Float,
    val fresnelOffset: Float,
    val blurMultiplier: Float,
    val wave1DirectionX: Float,
    val wave1DirectionY: Float,
    val wave2DirectionX: Float,
    val wave2DirectionY: Float,
    val normalScaleX: Float,
    val normalScaleY: Float,
    val normalScaleZ: Float,
    val scaleAbove: Float,
    val scaleBelow: Float,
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
            Math.toRadians(moonAzimuth.toDouble()),
            Math.toRadians(moonElevation.toDouble()),
        )
        val glowY = base.glow.getOrElse(1) { Env.DEFAULT_SKY.glow[1] }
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
            glow = doubleArrayOf(glowSize.toDouble(), glowY, glowFocus.toDouble()),
            cloudShadow = cloudShadow.toDouble(),
            gamma = gamma.toDouble(),
            sunRotation = sunQ,
            moonRotation = moonQ,
            moonBrightness = moonBrightness.toDouble(),
            starBrightness = starBrightness.toDouble(),
            sunScale = sunScale.toDouble(),
            moonScale = moonScale.toDouble(),
            cloudColor = doubleArrayOf(cloudColorR.toDouble(), cloudColorG.toDouble(), cloudColorB.toDouble()),
            cloudPosDensity1 = base.cloudPosDensity1,
            cloudPosDensity2 = base.cloudPosDensity2,
            cloudScale = cloudScale.toDouble(),
            cloudScrollRate = doubleArrayOf(cloudScrollX.toDouble(), cloudScrollY.toDouble()),
            cloudVariance = cloudVariance.toDouble(),
            cloudId = cloudId,
            bloomId = base.bloomId,
            sunId = sunId,
            moonId = moonId,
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
            normalScale = doubleArrayOf(normalScaleX.toDouble(), normalScaleY.toDouble(), normalScaleZ.toDouble()),
            scaleAbove = scaleAbove.toDouble(),
            scaleBelow = scaleBelow.toDouble(),
            wave1Direction = doubleArrayOf(wave1DirectionX.toDouble(), wave1DirectionY.toDouble()),
            wave2Direction = doubleArrayOf(wave2DirectionX.toDouble(), wave2DirectionY.toDouble()),
            normalMap = waterNormalMap,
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
            val initMoon = EnvironmentSerializer.quatToAzimuthAltitudeDeg(sample.sky.moonRotation)
            val rawDayHours = (env.dayLength / 3600.0).toFloat()
            val dayHours = if (rawDayHours.isFinite() && rawDayHours > 0f) {
                rawDayHours.coerceIn(1f, 24f)
            } else {
                4f
            }
            return EepDraftState(
                baseSky = sample.sky,
                baseWater = sample.water,
                sunId = sample.sky.sunId,
                moonId = sample.sky.moonId,
                cloudId = sample.sky.cloudId,
                sunAzimuth = initSun.first,
                sunElevation = initSun.second,
                moonAzimuth = initMoon.first,
                moonElevation = initMoon.second,
                sunScale = sample.sky.sunScale.toFloat().coerceIn(0.2f, 10f),
                moonScale = sample.sky.moonScale.toFloat().coerceIn(0.2f, 10f),
                glowSize = sample.sky.glow.getOrElse(0) { Env.DEFAULT_SKY.glow[0] }.toFloat().coerceIn(0f, 40f),
                glowFocus = sample.sky.glow.getOrElse(2) { Env.DEFAULT_SKY.glow[2] }.toFloat().coerceIn(-10f, 0f),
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
                cloudColorR = sample.sky.cloudColor.getOrElse(0) { Env.DEFAULT_SKY.cloudColor[0] }.toFloat().coerceIn(0f, 1f),
                cloudColorG = sample.sky.cloudColor.getOrElse(1) { Env.DEFAULT_SKY.cloudColor[1] }.toFloat().coerceIn(0f, 1f),
                cloudColorB = sample.sky.cloudColor.getOrElse(2) { Env.DEFAULT_SKY.cloudColor[2] }.toFloat().coerceIn(0f, 1f),
                cloudScrollX = sample.sky.cloudScrollRate.getOrElse(0) { Env.DEFAULT_SKY.cloudScrollRate[0] }.toFloat().coerceIn(-10f, 10f),
                cloudScrollY = sample.sky.cloudScrollRate.getOrElse(1) { Env.DEFAULT_SKY.cloudScrollRate[1] }.toFloat().coerceIn(-10f, 10f),
                cloudVariance = sample.sky.cloudVariance.toFloat().coerceIn(0f, 1f),
                starBrightness = sample.sky.starBrightness.toFloat().coerceIn(0f, 500f),
                moonBrightness = sample.sky.moonBrightness.toFloat().coerceIn(0f, 2f),
                gamma = sample.sky.gamma.toFloat().coerceIn(0.4f, 3f),
                probeAmbiance = sample.sky.reflectionProbeAmbiance.toFloat().coerceIn(0f, 2f),
                waterNormalMap = sample.water.normalMap,
                fogR = sample.water.fogColor[0].toFloat().coerceIn(0f, 1f),
                fogG = sample.water.fogColor[1].toFloat().coerceIn(0f, 1f),
                fogB = sample.water.fogColor[2].toFloat().coerceIn(0f, 1f),
                waterFogDensity = sample.water.fogDensity.toFloat().coerceIn(0f, 10f),
                underwaterFogMod = sample.water.fogMod.toFloat().coerceIn(0.05f, 2f),
                fresnelScale = sample.water.fresnelScale.toFloat().coerceIn(0f, 1f),
                fresnelOffset = sample.water.fresnelOffset.toFloat().coerceIn(0f, 1f),
                blurMultiplier = sample.water.blurMultiplier.toFloat().coerceIn(0f, 0.25f),
                wave1DirectionX = sample.water.wave1Direction.getOrElse(0) { Env.DEFAULT_WATER.wave1Direction[0] }.toFloat().coerceIn(-10f, 10f),
                wave1DirectionY = sample.water.wave1Direction.getOrElse(1) { Env.DEFAULT_WATER.wave1Direction[1] }.toFloat().coerceIn(-10f, 10f),
                wave2DirectionX = sample.water.wave2Direction.getOrElse(0) { Env.DEFAULT_WATER.wave2Direction[0] }.toFloat().coerceIn(-10f, 10f),
                wave2DirectionY = sample.water.wave2Direction.getOrElse(1) { Env.DEFAULT_WATER.wave2Direction[1] }.toFloat().coerceIn(-10f, 10f),
                normalScaleX = sample.water.normalScale.getOrElse(0) { Env.DEFAULT_WATER.normalScale[0] }.toFloat().coerceIn(0f, 10f),
                normalScaleY = sample.water.normalScale.getOrElse(1) { Env.DEFAULT_WATER.normalScale[1] }.toFloat().coerceIn(0f, 10f),
                normalScaleZ = sample.water.normalScale.getOrElse(2) { Env.DEFAULT_WATER.normalScale[2] }.toFloat().coerceIn(0f, 10f),
                scaleAbove = sample.water.scaleAbove.toFloat().coerceIn(0f, 3f),
                scaleBelow = sample.water.scaleBelow.toFloat().coerceIn(0f, 3f),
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
