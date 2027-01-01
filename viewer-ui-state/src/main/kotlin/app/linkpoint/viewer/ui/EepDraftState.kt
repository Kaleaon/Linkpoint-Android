package app.linkpoint.viewer.ui

import app.linkpoint.core.env.DayCycleTracks
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import java.util.UUID

/**
 * Unified mutable draft state for Sky, Water, texture pickers, and 5-track Day Cycle controls in
 * the EEP Environment Studio, initialized from (and cleanly resettable to) the active
 * [RegionEnvironment] or a loaded [ParsedEnvironmentSettings] asset.
 */
data class EepDraftState(
    val baseSky: Sky,
    val baseWater: Water,
    // Sky texture slots
    val sunId: UUID? = null,
    val moonId: UUID = Env.DEFAULT_MOON,
    val cloudId: UUID = Env.DEFAULT_CLOUD_NOISE,
    val bloomId: UUID = Env.DEFAULT_BLOOM,
    val rainbowId: UUID = Env.DEFAULT_RAINBOW,
    val haloId: UUID = Env.DEFAULT_HALO,
    // Sky parameters
    val sunAzimuth: Float,
    val sunElevation: Float,
    val moonAzimuth: Float,
    val moonElevation: Float,
    val sunScale: Float = 1f,
    val moonScale: Float = 1f,
    val glowSize: Float = 5f,
    val glowFocus: Float = -0.48f,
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
    val cloudColorR: Float = 0.41f,
    val cloudColorG: Float = 0.41f,
    val cloudColorB: Float = 0.41f,
    val cloudScrollX: Float = 0.2f,
    val cloudScrollY: Float = 0.01f,
    val cloudVariance: Float = 0f,
    val starBrightness: Float,
    val moonBrightness: Float,
    val gamma: Float,
    val probeAmbiance: Float,
    // Water texture slot
    val waterNormalMap: UUID = Env.DEFAULT_WATER_NORMAL,
    // Water parameters
    val fogR: Float,
    val fogG: Float,
    val fogB: Float,
    val waterFogDensity: Float,
    val underwaterFogMod: Float,
    val fresnelScale: Float,
    val fresnelOffset: Float,
    val blurMultiplier: Float,
    val wave1DirectionX: Float = 1.05f,
    val wave1DirectionY: Float = -0.42f,
    val wave2DirectionX: Float = 1.11f,
    val wave2DirectionY: Float = -1.16f,
    val normalScaleX: Float = 1.75f,
    val normalScaleY: Float = 1.75f,
    val normalScaleZ: Float = 1.75f,
    val scaleAbove: Float = 0.03f,
    val scaleBelow: Float = 0.2f,
    // Day cycle parameters & 5 tracks (0 = Water, 1 = Ground, 2 = Sky 2, 3 = Sky 3, 4 = Sky 4)
    val useFourPhaseCycle: Boolean = false,
    val dayLengthHours: Float = 4f,
    val dayOffsetHours: Float = 16f,
    val timeOfDayFraction: Float = 0.5f,
    val selectedTrack: Int = 1,
    val selectedKeyframeIndex: Int = 0,
    val trackAltitude2: Float = 1000f,
    val trackAltitude3: Float = 2000f,
    val trackAltitude4: Float = 3000f,
    val waterTrack: List<Pair<Double, Water>> = emptyList(),
    val skyTrack1: List<Pair<Double, Sky>> = emptyList(),
    val skyTrack2: List<Pair<Double, Sky>> = emptyList(),
    val skyTrack3: List<Pair<Double, Sky>> = emptyList(),
    val skyTrack4: List<Pair<Double, Sky>> = emptyList(),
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
            bloomId = bloomId,
            sunId = sunId,
            moonId = moonId,
            moistureLevel = base.moistureLevel,
            dropletRadius = base.dropletRadius,
            iceLevel = base.iceLevel,
            rainbowId = rainbowId,
            haloId = haloId,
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

    fun dayOffsetSeconds(): Double = (dayOffsetHours.coerceIn(0f, 24f) * 3600f).toDouble()

    fun trackAltitudesMeters(): List<Double> = listOf(
        trackAltitude2.coerceIn(100f, 4000f).toDouble(),
        trackAltitude3.coerceIn(100f, 4000f).toDouble(),
        trackAltitude4.coerceIn(100f, 4000f).toDouble(),
    )

    fun hasMultiTrackOrMultiFrameCycle(): Boolean = useFourPhaseCycle ||
        waterTrack.size > 1 ||
        skyTrack1.size > 1 ||
        skyTrack2.isNotEmpty() ||
        skyTrack3.isNotEmpty() ||
        skyTrack4.isNotEmpty()

    fun trackKeyframeFractions(track: Int = selectedTrack): List<Float> = when (track) {
        0 -> waterTrack.map { it.first.toFloat() }
        1 -> skyTrack1.map { it.first.toFloat() }
        2 -> skyTrack2.map { it.first.toFloat() }
        3 -> skyTrack3.map { it.first.toFloat() }
        4 -> skyTrack4.map { it.first.toFloat() }
        else -> emptyList()
    }

    fun trackKeyframeCount(track: Int = selectedTrack): Int = when (track) {
        0 -> waterTrack.size
        1 -> skyTrack1.size
        2 -> skyTrack2.size
        3 -> skyTrack3.size
        4 -> skyTrack4.size
        else -> 0
    }

    fun canAddKeyframeOnSelectedTrack(): Boolean = trackKeyframeCount(selectedTrack) < DayCycleTracks.MAX_KEYFRAMES_PER_TRACK

    fun canDeleteSelectedKeyframe(): Boolean {
        val count = trackKeyframeCount(selectedTrack)
        if (selectedKeyframeIndex !in 0 until count) return false
        return if (selectedTrack == 0 || selectedTrack == 1) count > 1 else count > 0
    }

    fun canClearSelectedTrack(): Boolean = selectedTrack in 2..4 && trackKeyframeCount(selectedTrack) > 0

    fun canCloneSelectedTrack(): Boolean = selectedTrack in 1..4

    /** Serialize all 5 tracks (Water + Ground + Sky 2..4) into an LLSD day-cycle map. */
    fun buildDayCycle(name: String = "Linkpoint Day Cycle"): Map<String, Any?> {
        val effectiveWater = waterTrack.ifEmpty { listOf(0.0 to buildWater()) }
        val effectiveSky1 = skyTrack1.ifEmpty { listOf(0.0 to buildSky()) }
        return EnvironmentSerializer.dayCycleToLlsd(
            skyFrames = effectiveSky1,
            waterFrames = effectiveWater,
            name = name,
            skyTrack2Frames = skyTrack2,
            skyTrack3Frames = skyTrack3,
            skyTrack4Frames = skyTrack4,
        )
    }

    /** Switch active track (`0..4`) and load the first keyframe's Sky/Water into the editor sliders if present. */
    fun selectTrack(track: Int): EepDraftState {
        val target = track.coerceIn(0, 4)
        val count = trackKeyframeCount(target)
        val nextIndex = if (count > 0) 0 else -1
        val base = copy(selectedTrack = target, selectedKeyframeIndex = nextIndex)
        return if (nextIndex >= 0) base.loadSelectedKeyframeIntoSliders() else base
    }

    /** Select a keyframe on the active track, jump the scrubber to it, and load its Sky/Water into sliders. */
    fun selectKeyframe(index: Int): EepDraftState {
        val count = trackKeyframeCount(selectedTrack)
        if (index !in 0 until count) return this
        val fraction = trackKeyframeFractions(selectedTrack)[index]
        return copy(
            selectedKeyframeIndex = index,
            timeOfDayFraction = fraction,
        ).loadSelectedKeyframeIntoSliders()
    }

    /** Add a keyframe at [fraction] (`0.0..1.0`) on the active track (capped at 20 keyframes per track). */
    fun addKeyframeAt(fraction: Double = timeOfDayFraction.toDouble()): EepDraftState {
        if (!canAddKeyframeOnSelectedTrack()) return this
        val clamped = fraction.coerceIn(0.0, 1.0)
        return when (selectedTrack) {
            0 -> {
                val water = buildWater()
                val updated = (waterTrack + (clamped to water)).sortedBy { it.first }
                val newIdx = updated.indexOfLast { it.first == clamped && it.second === water }.coerceAtLeast(0)
                copy(
                    waterTrack = updated,
                    selectedKeyframeIndex = newIdx,
                    timeOfDayFraction = clamped.toFloat(),
                    useFourPhaseCycle = true,
                )
            }

            in 1..4 -> {
                val sky = buildSky()
                val current = skyTrackFor(selectedTrack)
                val updated = (current + (clamped to sky)).sortedBy { it.first }
                val newIdx = updated.indexOfLast { it.first == clamped && it.second === sky }.coerceAtLeast(0)
                withSkyTrack(selectedTrack, updated).copy(
                    selectedKeyframeIndex = newIdx,
                    timeOfDayFraction = clamped.toFloat(),
                    useFourPhaseCycle = true,
                )
            }

            else -> this
        }
    }

    /** Reposition keyframe [index] on [track] to [newFraction] (`0.0..1.0`) and keep track sorted. */
    fun moveKeyframe(track: Int, index: Int, newFraction: Double): EepDraftState {
        val clamped = newFraction.coerceIn(0.0, 1.0)
        return when (track) {
            0 -> {
                if (index !in waterTrack.indices) return this
                val targetItem = waterTrack[index].second
                val updated = waterTrack.toMutableList().apply {
                    this[index] = clamped to targetItem
                }.sortedBy { it.first }
                val newIdx = updated.indexOfFirst { it.second === targetItem && it.first == clamped }.coerceAtLeast(0)
                copy(
                    waterTrack = updated,
                    selectedTrack = 0,
                    selectedKeyframeIndex = newIdx,
                    timeOfDayFraction = clamped.toFloat(),
                    useFourPhaseCycle = true,
                )
            }

            in 1..4 -> {
                val list = skyTrackFor(track)
                if (index !in list.indices) return this
                val targetItem = list[index].second
                val updated = list.toMutableList().apply {
                    this[index] = clamped to targetItem
                }.sortedBy { it.first }
                val newIdx = updated.indexOfFirst { it.second === targetItem && it.first == clamped }.coerceAtLeast(0)
                withSkyTrack(track, updated).copy(
                    selectedTrack = track,
                    selectedKeyframeIndex = newIdx,
                    timeOfDayFraction = clamped.toFloat(),
                    useFourPhaseCycle = true,
                )
            }

            else -> this
        }
    }

    /** Delete the currently selected keyframe (preserving at least 1 frame on Water/Ground tracks). */
    fun deleteSelectedKeyframe(): EepDraftState {
        if (!canDeleteSelectedKeyframe()) return this
        return when (selectedTrack) {
            0 -> {
                val updated = waterTrack.filterIndexed { i, _ -> i != selectedKeyframeIndex }
                val nextIdx = selectedKeyframeIndex.coerceAtMost(updated.lastIndex)
                copy(waterTrack = updated, selectedKeyframeIndex = nextIdx).loadSelectedKeyframeIntoSliders()
            }

            in 1..4 -> {
                val updated = skyTrackFor(selectedTrack).filterIndexed { i, _ -> i != selectedKeyframeIndex }
                val nextIdx = if (updated.isEmpty()) -1 else selectedKeyframeIndex.coerceAtMost(updated.lastIndex)
                val next = withSkyTrack(selectedTrack, updated).copy(selectedKeyframeIndex = nextIdx)
                if (nextIdx >= 0) next.loadSelectedKeyframeIntoSliders() else next
            }

            else -> this
        }
    }

    /**
     * Load a parsed inventory Settings asset onto the selected keyframe of [selectedTrack]
     * (or add a keyframe at [timeOfDayFraction] if the track is empty). Returns `null` if the
     * asset type does not match the selected track (e.g., Sky asset on Water track).
     */
    fun applyAssetToSelectedKeyframe(parsed: ParsedEnvironmentSettings): EepDraftState? = when (selectedTrack) {
        0 -> {
            val water = when (parsed) {
                is ParsedEnvironmentSettings.WaterSettings -> parsed.water
                is ParsedEnvironmentSettings.DayCycleSettings -> Env.waterAt(parsed.dayCycle, timeOfDayFraction.toDouble())
                is ParsedEnvironmentSettings.SkySettings -> return null
            }
            val updated = if (selectedKeyframeIndex in waterTrack.indices) {
                waterTrack.toMutableList().apply {
                    this[selectedKeyframeIndex] = this[selectedKeyframeIndex].first to water
                }
            } else if (waterTrack.size < DayCycleTracks.MAX_KEYFRAMES_PER_TRACK) {
                (waterTrack + (timeOfDayFraction.toDouble() to water)).sortedBy { it.first }
            } else {
                return this
            }
            val nextIdx = if (selectedKeyframeIndex in updated.indices) selectedKeyframeIndex else updated.lastIndex
            copy(
                waterTrack = updated,
                selectedKeyframeIndex = nextIdx,
                useFourPhaseCycle = true,
            ).withWaterFields(water)
        }

        in 1..4 -> {
            val sky = when (parsed) {
                is ParsedEnvironmentSettings.SkySettings -> parsed.sky
                is ParsedEnvironmentSettings.DayCycleSettings -> Env.skyAt(parsed.dayCycle, timeOfDayFraction.toDouble())
                is ParsedEnvironmentSettings.WaterSettings -> return null
            }
            val current = skyTrackFor(selectedTrack)
            val updated = if (selectedKeyframeIndex in current.indices) {
                current.toMutableList().apply {
                    this[selectedKeyframeIndex] = this[selectedKeyframeIndex].first to sky
                }
            } else if (current.size < DayCycleTracks.MAX_KEYFRAMES_PER_TRACK) {
                (current + (timeOfDayFraction.toDouble() to sky)).sortedBy { it.first }
            } else {
                return this
            }
            val nextIdx = if (selectedKeyframeIndex in updated.indices) selectedKeyframeIndex else updated.lastIndex
            withSkyTrack(selectedTrack, updated).copy(
                selectedKeyframeIndex = nextIdx,
                useFourPhaseCycle = true,
            ).withSkyFields(sky)
        }

        else -> null
    }

    /**
     * Clone keyframes across compatible sky tracks:
     * - On altitude tracks (`2..4`): copies Ground Level (track 1) into the active altitude track.
     * - On Ground Level (`1`): copies Ground Level into the first empty altitude track (or Sky 2)
     *   and selects that track.
     */
    fun cloneTrack(): EepDraftState {
        val ground = skyTrack1.ifEmpty { listOf(0.0 to buildSky()) }
        return when (selectedTrack) {
            in 2..4 -> {
                withSkyTrack(selectedTrack, ground.toList()).copy(
                    selectedKeyframeIndex = 0,
                    useFourPhaseCycle = true,
                ).loadSelectedKeyframeIntoSliders()
            }

            1 -> {
                val targetTrack = when {
                    skyTrack2.isEmpty() -> 2
                    skyTrack3.isEmpty() -> 3
                    skyTrack4.isEmpty() -> 4
                    else -> 2
                }
                withSkyTrack(targetTrack, ground.toList()).copy(
                    selectedTrack = targetTrack,
                    selectedKeyframeIndex = 0,
                    useFourPhaseCycle = true,
                ).loadSelectedKeyframeIntoSliders()
            }

            else -> this
        }
    }

    /** Load an entire track from a parsed inventory Settings asset (`DayCycle`, `Sky`, or `Water`). */
    fun loadTrackFromParsed(parsed: ParsedEnvironmentSettings): EepDraftState? = when (selectedTrack) {
        0 -> when (parsed) {
            is ParsedEnvironmentSettings.WaterSettings -> {
                copy(
                    waterTrack = listOf(0.0 to parsed.water),
                    selectedKeyframeIndex = 0,
                    useFourPhaseCycle = true,
                ).withWaterFields(parsed.water)
            }

            is ParsedEnvironmentSettings.DayCycleSettings -> {
                val extracted = EnvironmentSerializer.extractDayCycleTracks(parsed.dayCycle)
                val frames = extracted.waterTrack.ifEmpty { listOf(0.0 to Env.waterAt(parsed.dayCycle, 0.0)) }
                copy(
                    waterTrack = frames,
                    selectedKeyframeIndex = 0,
                    useFourPhaseCycle = true,
                ).loadSelectedKeyframeIntoSliders()
            }

            is ParsedEnvironmentSettings.SkySettings -> null
        }

        in 1..4 -> when (parsed) {
            is ParsedEnvironmentSettings.SkySettings -> {
                withSkyTrack(selectedTrack, listOf(0.0 to parsed.sky)).copy(
                    selectedKeyframeIndex = 0,
                    useFourPhaseCycle = true,
                ).withSkyFields(parsed.sky)
            }

            is ParsedEnvironmentSettings.DayCycleSettings -> {
                val extracted = EnvironmentSerializer.extractDayCycleTracks(parsed.dayCycle)
                val sourceTrack = when (selectedTrack) {
                    2 -> extracted.skyTrack2.ifEmpty { extracted.skyTrack1 }
                    3 -> extracted.skyTrack3.ifEmpty { extracted.skyTrack1 }
                    4 -> extracted.skyTrack4.ifEmpty { extracted.skyTrack1 }
                    else -> extracted.skyTrack1
                }.ifEmpty { listOf(0.0 to Env.skyAt(parsed.dayCycle, 0.0)) }
                withSkyTrack(selectedTrack, sourceTrack).copy(
                    selectedKeyframeIndex = 0,
                    useFourPhaseCycle = true,
                ).loadSelectedKeyframeIntoSliders()
            }

            is ParsedEnvironmentSettings.WaterSettings -> null
        }

        else -> null
    }

    /** Clear all keyframes on altitude tracks `2..4` (base tracks `0..1` remain populated). */
    fun clearSelectedTrack(): EepDraftState {
        if (selectedTrack !in 2..4) return this
        return withSkyTrack(selectedTrack, emptyList()).copy(selectedKeyframeIndex = -1)
    }

    /** Sync the currently edited Sky sliders back into the selected keyframe on a sky track. */
    fun syncSkySliderEdit(): EepDraftState {
        if (selectedTrack !in 1..4) return this
        val track = skyTrackFor(selectedTrack)
        if (selectedKeyframeIndex !in track.indices) return this
        val updated = track.toMutableList().apply {
            this[selectedKeyframeIndex] = this[selectedKeyframeIndex].first to buildSky()
        }
        return withSkyTrack(selectedTrack, updated)
    }

    /** Sync the currently edited Water sliders back into the selected keyframe on the water track. */
    fun syncWaterSliderEdit(): EepDraftState {
        if (selectedTrack != 0 || selectedKeyframeIndex !in waterTrack.indices) return this
        val updated = waterTrack.toMutableList().apply {
            this[selectedKeyframeIndex] = this[selectedKeyframeIndex].first to buildWater()
        }
        return copy(waterTrack = updated)
    }

    private fun skyTrackFor(track: Int): List<Pair<Double, Sky>> = when (track) {
        1 -> skyTrack1
        2 -> skyTrack2
        3 -> skyTrack3
        4 -> skyTrack4
        else -> emptyList()
    }

    private fun withSkyTrack(track: Int, frames: List<Pair<Double, Sky>>): EepDraftState = when (track) {
        1 -> copy(skyTrack1 = frames)
        2 -> copy(skyTrack2 = frames)
        3 -> copy(skyTrack3 = frames)
        4 -> copy(skyTrack4 = frames)
        else -> this
    }

    private fun loadSelectedKeyframeIntoSliders(): EepDraftState = when (selectedTrack) {
        0 -> {
            val water = waterTrack.getOrNull(selectedKeyframeIndex)?.second ?: return this
            withWaterFields(water)
        }

        in 1..4 -> {
            val sky = skyTrackFor(selectedTrack).getOrNull(selectedKeyframeIndex)?.second ?: return this
            withSkyFields(sky)
        }

        else -> this
    }

    private fun withSkyFields(sky: Sky): EepDraftState {
        val sunAngles = EnvironmentSerializer.quatToAzimuthAltitudeDeg(sky.sunRotation)
        val moonAngles = EnvironmentSerializer.quatToAzimuthAltitudeDeg(sky.moonRotation)
        return copy(
            baseSky = sky,
            sunAzimuth = sunAngles.first,
            sunElevation = sunAngles.second,
            moonAzimuth = moonAngles.first,
            moonElevation = moonAngles.second,
            sunlightR = sky.sunlightColor[0].toFloat().coerceIn(0f, 1.5f),
            sunlightG = sky.sunlightColor[1].toFloat().coerceIn(0f, 1.5f),
            sunlightB = sky.sunlightColor[2].toFloat().coerceIn(0f, 1.5f),
            ambientLevel = sky.ambient[0].toFloat().coerceIn(0f, 1f),
            blueHorizonR = sky.blueHorizon[0].toFloat().coerceIn(0f, 1.2f),
            blueHorizonG = sky.blueHorizon[1].toFloat().coerceIn(0f, 1.2f),
            blueHorizonB = sky.blueHorizon[2].toFloat().coerceIn(0f, 1.2f),
            hazeHorizon = sky.hazeHorizon.toFloat().coerceIn(0f, 2f),
            hazeDensity = sky.hazeDensity.toFloat().coerceIn(0f, 3f),
            cloudShadow = sky.cloudShadow.toFloat().coerceIn(0f, 1f),
            cloudScale = sky.cloudScale.toFloat().coerceIn(0.1f, 3f),
            starBrightness = sky.starBrightness.toFloat().coerceIn(0f, 500f),
            moonBrightness = sky.moonBrightness.toFloat().coerceIn(0f, 2f),
            gamma = sky.gamma.toFloat().coerceIn(0.4f, 3f),
            probeAmbiance = sky.reflectionProbeAmbiance.toFloat().coerceIn(0f, 2f),
            sunScale = sky.sunScale.toFloat().coerceIn(0.2f, 10f),
            moonScale = sky.moonScale.toFloat().coerceIn(0.2f, 10f),
            glowSize = sky.glow.getOrElse(0) { Env.DEFAULT_SKY.glow[0] }.toFloat().coerceIn(0f, 40f),
            glowFocus = sky.glow.getOrElse(2) { Env.DEFAULT_SKY.glow[2] }.toFloat().coerceIn(-10f, 0f),
            cloudColorR = sky.cloudColor.getOrElse(0) { Env.DEFAULT_SKY.cloudColor[0] }.toFloat().coerceIn(0f, 1f),
            cloudColorG = sky.cloudColor.getOrElse(1) { Env.DEFAULT_SKY.cloudColor[1] }.toFloat().coerceIn(0f, 1f),
            cloudColorB = sky.cloudColor.getOrElse(2) { Env.DEFAULT_SKY.cloudColor[2] }.toFloat().coerceIn(0f, 1f),
            cloudScrollX = sky.cloudScrollRate.getOrElse(0) { Env.DEFAULT_SKY.cloudScrollRate[0] }.toFloat().coerceIn(-10f, 10f),
            cloudScrollY = sky.cloudScrollRate.getOrElse(1) { Env.DEFAULT_SKY.cloudScrollRate[1] }.toFloat().coerceIn(-10f, 10f),
            cloudVariance = sky.cloudVariance.toFloat().coerceIn(0f, 1f),
            sunId = sky.sunId,
            moonId = sky.moonId,
            cloudId = sky.cloudId,
            bloomId = sky.bloomId,
            rainbowId = sky.rainbowId,
            haloId = sky.haloId,
        )
    }

    private fun withWaterFields(water: Water): EepDraftState = copy(
        baseWater = water,
        fogR = water.fogColor[0].toFloat().coerceIn(0f, 1f),
        fogG = water.fogColor[1].toFloat().coerceIn(0f, 1f),
        fogB = water.fogColor[2].toFloat().coerceIn(0f, 1f),
        waterFogDensity = water.fogDensity.toFloat().coerceIn(0f, 10f),
        underwaterFogMod = water.fogMod.toFloat().coerceIn(0.05f, 2f),
        fresnelScale = water.fresnelScale.toFloat().coerceIn(0f, 1f),
        fresnelOffset = water.fresnelOffset.toFloat().coerceIn(0f, 1f),
        blurMultiplier = water.blurMultiplier.toFloat().coerceIn(0f, 0.25f),
        waterNormalMap = water.normalMap,
        normalScaleX = water.normalScale.getOrElse(0) { Env.DEFAULT_WATER.normalScale[0] }.toFloat().coerceIn(0f, 10f),
        normalScaleY = water.normalScale.getOrElse(1) { Env.DEFAULT_WATER.normalScale[1] }.toFloat().coerceIn(0f, 10f),
        normalScaleZ = water.normalScale.getOrElse(2) { Env.DEFAULT_WATER.normalScale[2] }.toFloat().coerceIn(0f, 10f),
        wave1DirectionX = water.wave1Direction.getOrElse(0) { Env.DEFAULT_WATER.wave1Direction[0] }.toFloat().coerceIn(-10f, 10f),
        wave1DirectionY = water.wave1Direction.getOrElse(1) { Env.DEFAULT_WATER.wave1Direction[1] }.toFloat().coerceIn(-10f, 10f),
        wave2DirectionX = water.wave2Direction.getOrElse(0) { Env.DEFAULT_WATER.wave2Direction[0] }.toFloat().coerceIn(-10f, 10f),
        wave2DirectionY = water.wave2Direction.getOrElse(1) { Env.DEFAULT_WATER.wave2Direction[1] }.toFloat().coerceIn(-10f, 10f),
        scaleAbove = water.scaleAbove.toFloat().coerceIn(0f, 3f),
        scaleBelow = water.scaleBelow.toFloat().coerceIn(0f, 3f),
    )

    companion object {
        private fun normalizeOffsetHours(dayOffsetSeconds: Double): Float {
            if (!dayOffsetSeconds.isFinite()) return 16f
            val hours = dayOffsetSeconds / 3600.0
            val wrapped = ((hours % 24.0) + 24.0) % 24.0
            return wrapped.toFloat().coerceIn(0f, 24f)
        }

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
            val extracted = EnvironmentSerializer.extractDayCycleTracks(env.dayCycleMap())
            val waterFrames = extracted.waterTrack.ifEmpty { listOf(0.0 to sample.water) }
            val skyFrames1 = extracted.skyTrack1.ifEmpty { listOf(0.0 to sample.sky) }
            val alts = env.trackAltitudes
            val alt2 = alts.getOrElse(0) { 1000.0 }.toFloat().coerceIn(100f, 4000f)
            val alt3 = alts.getOrElse(1) { 2000.0 }.toFloat().coerceIn(100f, 4000f)
            val alt4 = alts.getOrElse(2) { 3000.0 }.toFloat().coerceIn(100f, 4000f)
            return EepDraftState(
                baseSky = sample.sky,
                baseWater = sample.water,
                sunId = sample.sky.sunId,
                moonId = sample.sky.moonId,
                cloudId = sample.sky.cloudId,
                bloomId = sample.sky.bloomId,
                rainbowId = sample.sky.rainbowId,
                haloId = sample.sky.haloId,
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
                dayOffsetHours = normalizeOffsetHours(env.dayOffset),
                timeOfDayFraction = 0.5f,
                selectedTrack = 1,
                selectedKeyframeIndex = 0,
                trackAltitude2 = alt2,
                trackAltitude3 = alt3,
                trackAltitude4 = alt4,
                waterTrack = waterFrames,
                skyTrack1 = skyFrames1,
                skyTrack2 = extracted.skyTrack2,
                skyTrack3 = extracted.skyTrack3,
                skyTrack4 = extracted.skyTrack4,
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
                    trackAltitudes = parsed.trackAltitudes,
                )
            }
            return fromEnvironment(resolvedEnv, nowSeconds).copy(
                useFourPhaseCycle = parsed is ParsedEnvironmentSettings.DayCycleSettings,
            )
        }
    }
}
