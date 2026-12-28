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
