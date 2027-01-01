package app.linkpoint.viewer.ui

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.Sky
import app.linkpoint.viewer.ViewerHost

internal fun applyQuickSkyPreset(host: ViewerHost, preset: String) {
    when (preset) {
        "Region" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Region")
            val _ = host.session.clearFixedEnvironment()
        }

        "Midday" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Midday", azimuthDeg = 20f, elevationDeg = 76f)
            host.session.setFixedEnvironment(
                buildPhototoolsSky(
                    base = Env.DEFAULT_SKY,
                    azimuthDeg = 20.0,
                    elevationDeg = 76.0,
                    sunlight = doubleArrayOf(0.95, 0.96, 1.0),
                    ambient = doubleArrayOf(0.32, 0.34, 0.38),
                    blueHorizon = doubleArrayOf(0.45, 0.56, 0.78),
                    blueDensity = doubleArrayOf(0.22, 0.48, 0.84),
                    hazeHorizon = 0.14,
                    starBrightness = 0.0,
                ),
                Env.DEFAULT_WATER,
            )
        }

        "Golden Hour" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Golden Hour", azimuthDeg = 245f, elevationDeg = 18f)
            host.session.setFixedEnvironment(
                buildPhototoolsSky(
                    base = Env.DEFAULT_SKY,
                    azimuthDeg = 245.0,
                    elevationDeg = 18.0,
                    sunlight = doubleArrayOf(1.0, 0.72, 0.42),
                    ambient = doubleArrayOf(0.28, 0.22, 0.20),
                    blueHorizon = doubleArrayOf(0.88, 0.55, 0.34),
                    blueDensity = doubleArrayOf(0.32, 0.42, 0.64),
                    hazeHorizon = 0.34,
                    starBrightness = 20.0,
                ),
                Env.DEFAULT_WATER,
            )
        }

        "Portrait" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Portrait", azimuthDeg = 42f, elevationDeg = 52f)
            host.session.setFixedEnvironment(
                buildPortraitCalWlSky(),
                Env.DEFAULT_WATER,
            )
        }

        "Sunset" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Sunset", azimuthDeg = 265f, elevationDeg = 6f)
            host.session.setFixedEnvironment(
                buildPhototoolsSky(
                    base = Env.DEFAULT_SKY,
                    azimuthDeg = 265.0,
                    elevationDeg = 6.0,
                    sunlight = doubleArrayOf(0.98, 0.44, 0.24),
                    ambient = doubleArrayOf(0.22, 0.16, 0.22),
                    blueHorizon = doubleArrayOf(0.84, 0.34, 0.28),
                    blueDensity = doubleArrayOf(0.22, 0.24, 0.48),
                    hazeHorizon = 0.46,
                    starBrightness = 120.0,
                ),
                Env.DEFAULT_WATER,
            )
        }

        "Midnight" -> {
            host.auroraWeather.setPhototoolsSkyPreset("Midnight", azimuthDeg = 180f, elevationDeg = -28f)
            host.session.setFixedEnvironment(
                buildPhototoolsSky(
                    base = Env.DEFAULT_SKY,
                    azimuthDeg = 180.0,
                    elevationDeg = -28.0,
                    sunlight = doubleArrayOf(0.08, 0.10, 0.16),
                    ambient = doubleArrayOf(0.08, 0.10, 0.16),
                    blueHorizon = doubleArrayOf(0.06, 0.09, 0.18),
                    blueDensity = doubleArrayOf(0.04, 0.07, 0.16),
                    hazeHorizon = 0.20,
                    starBrightness = 500.0,
                ),
                Env.DEFAULT_WATER,
            )
        }
    }
}

/** Soft, even, shadow-flattering avatar portrait lighting (CalWL-inspired). */
internal fun buildPortraitCalWlSky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 42.0,
    elevationDeg = 52.0,
    sunlight = doubleArrayOf(0.92, 0.91, 0.90),
    ambient = doubleArrayOf(0.56, 0.56, 0.58),
    blueHorizon = doubleArrayOf(0.62, 0.72, 0.86),
    blueDensity = doubleArrayOf(0.28, 0.46, 0.72),
    hazeHorizon = 0.12,
    starBrightness = 0.0,
)
