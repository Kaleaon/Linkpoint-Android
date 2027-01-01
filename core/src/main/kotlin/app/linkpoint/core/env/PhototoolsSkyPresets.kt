package app.linkpoint.core.env

/**
 * Pure Phototools EEP sky preset builders shared between the Phototools UI and
 * [app.linkpoint.viewer.ViewerHost] unified scene preset restoration.
 */
object PhototoolsSkyPresets {
    fun buildPhototoolsSky(
        base: Sky,
        azimuthDeg: Double,
        elevationDeg: Double,
        sunlight: DoubleArray = base.sunlightColor,
        ambient: DoubleArray = base.ambient,
        blueHorizon: DoubleArray = base.blueHorizon,
        blueDensity: DoubleArray = base.blueDensity,
        hazeHorizon: Double = base.hazeHorizon,
        starBrightness: Double = base.starBrightness,
    ): Sky = EnvironmentSerializer.withSunAngles(
        base = base,
        azimuthDeg = azimuthDeg,
        elevationDeg = elevationDeg,
        sunlight = sunlight,
        ambient = ambient,
        blueHorizon = blueHorizon,
        starBrightness = starBrightness,
        blueDensity = blueDensity,
        hazeHorizon = hazeHorizon,
    )

    fun middaySky(): Sky = buildPhototoolsSky(
        base = Env.DEFAULT_SKY,
        azimuthDeg = 20.0,
        elevationDeg = 76.0,
        sunlight = doubleArrayOf(0.95, 0.96, 1.0),
        ambient = doubleArrayOf(0.32, 0.34, 0.38),
        blueHorizon = doubleArrayOf(0.45, 0.56, 0.78),
        blueDensity = doubleArrayOf(0.22, 0.48, 0.84),
        hazeHorizon = 0.14,
        starBrightness = 0.0,
    )

    fun goldenHourSky(): Sky = buildPhototoolsSky(
        base = Env.DEFAULT_SKY,
        azimuthDeg = 245.0,
        elevationDeg = 18.0,
        sunlight = doubleArrayOf(1.0, 0.72, 0.42),
        ambient = doubleArrayOf(0.28, 0.22, 0.20),
        blueHorizon = doubleArrayOf(0.88, 0.55, 0.34),
        blueDensity = doubleArrayOf(0.32, 0.42, 0.64),
        hazeHorizon = 0.34,
        starBrightness = 20.0,
    )

    fun sunsetSky(): Sky = buildPhototoolsSky(
        base = Env.DEFAULT_SKY,
        azimuthDeg = 265.0,
        elevationDeg = 6.0,
        sunlight = doubleArrayOf(0.98, 0.44, 0.24),
        ambient = doubleArrayOf(0.22, 0.16, 0.22),
        blueHorizon = doubleArrayOf(0.84, 0.34, 0.28),
        blueDensity = doubleArrayOf(0.22, 0.24, 0.48),
        hazeHorizon = 0.46,
        starBrightness = 120.0,
    )

    fun midnightSky(): Sky = buildPhototoolsSky(
        base = Env.DEFAULT_SKY,
        azimuthDeg = 180.0,
        elevationDeg = -28.0,
        sunlight = doubleArrayOf(0.08, 0.10, 0.16),
        ambient = doubleArrayOf(0.08, 0.10, 0.16),
        blueHorizon = doubleArrayOf(0.06, 0.09, 0.18),
        blueDensity = doubleArrayOf(0.04, 0.07, 0.16),
        hazeHorizon = 0.20,
        starBrightness = 500.0,
    )

    /**
     * Resolve a saved Phototools sky preset name and sun orientation into a [Sky] instance,
     * returning `null` for `"Region"` (which clears any fixed environment override).
     */
    fun resolveSkyForState(
        activePreset: String,
        sunAzimuthDeg: Float,
        sunElevationDeg: Float,
    ): Sky? = when (activePreset) {
        "Region" -> null

        "Midday" -> middaySky()

        "Golden Hour" -> goldenHourSky()

        "Sunset" -> sunsetSky()

        "Midnight" -> midnightSky()

        else -> buildPhototoolsSky(
            base = Env.DEFAULT_SKY,
            azimuthDeg = sunAzimuthDeg.toDouble(),
            elevationDeg = sunElevationDeg.toDouble(),
        )
    }
}

/**
 * Built-in Phototools EEP water presets shared between the Phototools UI and
 * [app.linkpoint.viewer.ViewerHost] environment state restoration.
 */
object PhototoolsWaterPresets {
    const val REGION = "Region"
    const val DEFAULT = "Default"
    const val CLEAR_TROPICAL = "Clear Tropical"
    const val GLASS_CALM = "Glass Calm"
    const val DEEP_OCEAN = "Deep Ocean"
    const val MURKY = "Murky"

    val PRESET_NAMES: List<String> = listOf(
        REGION,
        DEFAULT,
        CLEAR_TROPICAL,
        GLASS_CALM,
        DEEP_OCEAN,
        MURKY,
    )

    fun defaultWater(): Water = Env.DEFAULT_WATER

    fun clearTropicalWater(): Water = Water(
        fogColor = doubleArrayOf(0.06, 0.42, 0.50),
        fogDensity = 0.85,
        fogMod = 0.22,
        fresnelOffset = 0.42,
        fresnelScale = 0.45,
        blurMultiplier = 0.025,
        normalScale = doubleArrayOf(1.5, 1.5, 1.5),
        scaleAbove = 0.025,
        scaleBelow = 0.16,
        wave1Direction = doubleArrayOf(0.85, -0.30),
        wave2Direction = doubleArrayOf(0.95, -0.85),
        normalMap = Env.DEFAULT_WATER_NORMAL,
        transparentTexture = Env.DEFAULT_WATER_TRANSPARENT,
    )

    fun glassCalmWater(): Water = Water(
        fogColor = doubleArrayOf(0.03, 0.20, 0.30),
        fogDensity = 1.2,
        fogMod = 0.25,
        fresnelOffset = 0.65,
        fresnelScale = 0.55,
        blurMultiplier = 0.01,
        normalScale = doubleArrayOf(0.55, 0.55, 0.55),
        scaleAbove = 0.012,
        scaleBelow = 0.10,
        wave1Direction = doubleArrayOf(0.25, -0.10),
        wave2Direction = doubleArrayOf(0.30, -0.22),
        normalMap = Env.DEFAULT_WATER_NORMAL,
        transparentTexture = Env.DEFAULT_WATER_TRANSPARENT,
    )

    fun deepOceanWater(): Water = Water(
        fogColor = doubleArrayOf(0.008, 0.055, 0.14),
        fogDensity = 3.2,
        fogMod = 0.30,
        fresnelOffset = 0.48,
        fresnelScale = 0.42,
        blurMultiplier = 0.05,
        normalScale = doubleArrayOf(2.4, 2.4, 2.4),
        scaleAbove = 0.045,
        scaleBelow = 0.25,
        wave1Direction = doubleArrayOf(1.45, -0.65),
        wave2Direction = doubleArrayOf(1.60, -1.35),
        normalMap = Env.DEFAULT_WATER_NORMAL,
        transparentTexture = Env.DEFAULT_WATER_TRANSPARENT,
    )

    fun murkyWater(): Water = Water(
        fogColor = doubleArrayOf(0.09, 0.13, 0.08),
        fogDensity = 4.8,
        fogMod = 0.38,
        fresnelOffset = 0.35,
        fresnelScale = 0.32,
        blurMultiplier = 0.08,
        normalScale = doubleArrayOf(1.9, 1.9, 1.9),
        scaleAbove = 0.035,
        scaleBelow = 0.24,
        wave1Direction = doubleArrayOf(0.55, -0.20),
        wave2Direction = doubleArrayOf(0.65, -0.50),
        normalMap = Env.DEFAULT_WATER_NORMAL,
        transparentTexture = Env.DEFAULT_WATER_TRANSPARENT,
    )

    /**
     * Resolve a Phototools water preset name into a [Water] instance, returning `null` for
     * [REGION] (use region/shared water) or unrecognized names.
     */
    fun resolveWaterForPreset(presetName: String): Water? = when (presetName.trim()) {
        REGION -> null
        DEFAULT -> defaultWater()
        CLEAR_TROPICAL -> clearTropicalWater()
        GLASS_CALM -> glassCalmWater()
        DEEP_OCEAN -> deepOceanWater()
        MURKY -> murkyWater()
        else -> null
    }

    /** Step cyclically forward (`delta > 0`) or backward (`delta < 0`) across [PRESET_NAMES]. */
    fun stepPreset(currentPreset: String, delta: Int): String {
        val currentIndex = PRESET_NAMES.indexOfFirst { it.equals(currentPreset.trim(), ignoreCase = true) }
            .takeIf { it >= 0 } ?: 0
        val size = PRESET_NAMES.size
        val nextIndex = ((currentIndex + delta) % size + size) % size
        return PRESET_NAMES[nextIndex]
    }
}
