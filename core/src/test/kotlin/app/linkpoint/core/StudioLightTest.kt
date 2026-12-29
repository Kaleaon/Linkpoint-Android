package app.linkpoint.core

import app.linkpoint.core.scene.CinematicLookCodec
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.StudioLight
import app.linkpoint.core.scene.StudioLightGelSwatch
import app.linkpoint.core.scene.StudioLightPlacement
import app.linkpoint.core.scene.StudioLightPreset
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightSlotState
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class StudioLightTest {

    private val eye = Vec3(128f, 128f, 30f)
    private val target = Vec3(131f, 128f, 30f)
    private val forward = Vec3(1f, 0f, 0f)
    private val up = Vec3(0f, 0f, 1f)

    @Test
    fun disabledOrZeroIntensitySlotsResolveToEmpty() {
        assertTrue(StudioLight.resolveAll(StudioLightState.DEFAULT, eye, target, up, false).isEmpty())
        val zeroed = StudioLightState(
            enabled = true,
            key = StudioLightState.DEFAULT_KEY.copy(intensityCandela = 0f),
            fill = StudioLightState.DEFAULT_FILL.copy(enabled = false),
            rim = StudioLightState.DEFAULT_RIM.copy(intensityCandela = 0f),
        )
        assertTrue(StudioLight.resolveAll(zeroed, eye, target, up, false).isEmpty())
    }

    @Test
    fun sphericalCoordinatesPlaceFrontRightLeftRearAndOverheadAroundTarget() {
        // Forward is +X, up is +Z, so camera-right is -Y and toward-camera is -X.
        val front = StudioLightState(
            enabled = true,
            key = StudioLightSlotState(
                enabled = true,
                azimuthDegrees = 0f,
                elevationDegrees = 0f,
                distanceMeters = 2.0f,
                intensityCandela = 100f,
            ),
            fill = StudioLightState.DEFAULT_FILL.copy(enabled = false),
            rim = StudioLightState.DEFAULT_RIM.copy(enabled = false),
        )
        val frontResolved = StudioLight.resolveAll(front, eye, target, up, false).single()
        assertEquals(StudioLightSlot.KEY, frontResolved.slot)
        assertEquals(target.x - 2.0f, frontResolved.position.x, 1e-4f)
        assertEquals(target.y, frontResolved.position.y, 1e-4f)
        assertEquals(target.z, frontResolved.position.z, 1e-4f)

        val rightAndRear = StudioLightState(
            enabled = true,
            key = StudioLightSlotState(
                enabled = true,
                azimuthDegrees = 90f,
                elevationDegrees = 0f,
                distanceMeters = 3.0f,
                intensityCandela = 120f,
            ),
            fill = StudioLightSlotState(
                enabled = true,
                azimuthDegrees = -90f,
                elevationDegrees = 0f,
                distanceMeters = 2.5f,
                intensityCandela = 60f,
            ),
            rim = StudioLightSlotState(
                enabled = true,
                azimuthDegrees = 180f,
                elevationDegrees = 0f,
                distanceMeters = 2.0f,
                intensityCandela = 90f,
            ),
        )
        val allThree = StudioLight.resolveAll(rightAndRear, eye, target, up, false)
        assertEquals(3, allThree.size)
        // +90° azimuth -> camera-right (-Y)
        assertEquals(target.x, allThree[0].position.x, 1e-4f)
        assertEquals(target.y - 3.0f, allThree[0].position.y, 1e-4f)
        assertEquals(target.z, allThree[0].position.z, 1e-4f)
        // -90° azimuth -> camera-left (+Y)
        assertEquals(target.x, allThree[1].position.x, 1e-4f)
        assertEquals(target.y + 2.5f, allThree[1].position.y, 1e-4f)
        // 180° azimuth -> behind subject (+X)
        assertEquals(target.x + 2.0f, allThree[2].position.x, 1e-4f)
        assertEquals(target.y, allThree[2].position.y, 1e-4f)

        // Elevated light stays at exact spherical distance from target
        val elevated = StudioLightState(
            enabled = true,
            key = StudioLightSlotState(
                enabled = true,
                azimuthDegrees = 45f,
                elevationDegrees = 60f,
                distanceMeters = 2.4f,
                intensityCandela = 100f,
            ),
            fill = StudioLightState.DEFAULT_FILL.copy(enabled = false),
            rim = StudioLightState.DEFAULT_RIM.copy(enabled = false),
        )
        val elevatedPos = StudioLight.resolveAll(elevated, eye, target, up, false).single().position
        val dx = elevatedPos.x - target.x
        val dy = elevatedPos.y - target.y
        val dz = elevatedPos.z - target.z
        assertEquals(2.4f, sqrt(dx * dx + dy * dy + dz * dz), 1e-4f)
        assertTrue(elevatedPos.z > target.z + 2.0f)
    }

    @Test
    fun thermalThrottlingCapsActiveLightsAndReportsPerLightFlag() {
        val state = StudioLightState(
            enabled = true,
            key = StudioLightState.DEFAULT_KEY.copy(enabled = true, intensityCandela = 200f),
            fill = StudioLightState.DEFAULT_FILL.copy(enabled = true, intensityCandela = 30f),
            rim = StudioLightState.DEFAULT_RIM.copy(enabled = true, intensityCandela = 140f),
        )
        val resolved = StudioLight.resolveAll(state, eye, target, up, thermalThrottling = true)
        assertEquals(3, resolved.size)

        val key = resolved.first { it.slot == StudioLightSlot.KEY }
        assertEquals(StudioLightState.THERMAL_CAP_CANDELA, key.intensityCandela, 1e-4f)
        assertEquals(200f, key.requestedIntensityCandela, 1e-4f)
        assertTrue(key.thermallyCapped)

        val fill = resolved.first { it.slot == StudioLightSlot.FILL }
        assertEquals(30f, fill.intensityCandela, 1e-4f)
        assertFalse(fill.thermallyCapped)

        val rim = resolved.first { it.slot == StudioLightSlot.RIM }
        assertEquals(StudioLightState.THERMAL_CAP_CANDELA, rim.intensityCandela, 1e-4f)
        assertTrue(rim.thermallyCapped)
    }

    @Test
    fun degenerateCameraBasisResolvesToEmpty() {
        val state = StudioLightState.fromPreset(StudioLightPreset.REMBRANDT, enabled = true)
        assertTrue(StudioLight.resolveAll(state, eye, eye, up, false).isEmpty())
        assertTrue(StudioLight.resolveAll(state, eye, Vec3(0f, 0f, 0f), up, false, 2.5f).isEmpty())
        assertTrue(StudioLight.resolveAll(state, eye, forward, forward, false, 2.5f).isEmpty())
    }

    @Test
    fun colorTemperatureAndRgbGelMixingProduceExpectedTint() {
        val warm = StudioLight.colorTemperatureToRgb(2200f)
        assertEquals(1f, warm.first, 1e-4f)
        assertTrue(warm.third < warm.second)
        assertTrue(warm.second < warm.first)

        val neutral = StudioLight.colorTemperatureToRgb(6600f)
        assertTrue(neutral.first > 0.9f && neutral.second > 0.9f && neutral.third > 0.9f)

        val cool = StudioLight.colorTemperatureToRgb(7500f)
        assertEquals(1f, cool.third, 1e-4f)
        assertTrue(cool.first < cool.third)

        // Blend 0 returns pure Kelvin color
        val noGel = StudioLight.mixKelvinAndGel(5600f, 0f, 0f, 1f, 0f)
        val kelvin5600 = StudioLight.colorTemperatureToRgb(5600f)
        assertEquals(kelvin5600, noGel)

        // Full magenta gel shifts strongly toward red + blue with suppressed green
        val magenta = StudioLight.mixKelvinAndGel(
            kelvin = 5600f,
            gelR = StudioLightGelSwatch.MAGENTA.r,
            gelG = StudioLightGelSwatch.MAGENTA.g,
            gelB = StudioLightGelSwatch.MAGENTA.b,
            gelBlend = 1f,
        )
        assertEquals(1f, magenta.first, 1e-4f)
        assertTrue(magenta.third > magenta.second)

        // HSV <-> RGB round-trip
        val (r, g, b) = StudioLight.hsvToRgb(210f, 0.8f, 1f)
        val (h, s, v) = StudioLight.rgbToHsv(r, g, b)
        assertEquals(210f, h, 0.5f)
        assertEquals(0.8f, s, 1e-3f)
        assertEquals(1f, v, 1e-3f)
    }

    @Test
    fun allFourPortraitPresetsPopulateAllThreeSlots() {
        for (preset in StudioLightPreset.entries) {
            val state = StudioLightState.fromPreset(preset, enabled = true)
            assertTrue(state.enabled)
            assertEquals(preset.id, state.activePresetId)
            assertTrue(state.isClientOnly)
            val resolved = StudioLight.resolveAll(state, eye, target, up, thermalThrottling = false)
            assertEquals("Preset ${preset.name} must resolve all 3 lights", 3, resolved.size)
            assertEquals(
                listOf(StudioLightSlot.KEY, StudioLightSlot.FILL, StudioLightSlot.RIM),
                resolved.map { it.slot },
            )
        }
        val neonRim = StudioLightState.fromPreset(StudioLightPreset.NEON_RIM, enabled = true)
        assertTrue(neonRim.rim.gelBlend > 0.5f)
        assertTrue(neonRim.fill.gelBlend > 0.5f)
    }

    @Test
    fun sanitizedClampsAndRejectsNonFiniteAcrossSlots() {
        val safe = StudioLightState(
            enabled = true,
            activePresetId = "unknown_preset",
            key = StudioLightSlotState(
                enabled = true,
                azimuthDegrees = Float.NaN,
                elevationDegrees = 120f,
                distanceMeters = -5f,
                intensityCandela = Float.POSITIVE_INFINITY,
                colorTemperatureKelvin = 99999f,
                gelR = -1f,
                gelG = 2f,
                gelB = Float.NaN,
                gelBlend = 3f,
            ),
        ).sanitized()
        assertNull(safe.activePresetId)
        assertEquals(StudioLightSlotState.DEFAULT_AZIMUTH_DEGREES, safe.key.azimuthDegrees, 1e-4f)
        assertEquals(StudioLightState.MAX_ELEVATION_DEGREES, safe.key.elevationDegrees, 1e-4f)
        assertEquals(StudioLightState.MIN_DISTANCE_METERS, safe.key.distanceMeters, 1e-4f)
        assertEquals(StudioLightState.DEFAULT_INTENSITY_CANDELA, safe.key.intensityCandela, 1e-4f)
        assertEquals(StudioLightState.MAX_COLOR_TEMPERATURE_KELVIN, safe.key.colorTemperatureKelvin, 1e-4f)
        assertEquals(0f, safe.key.gelR, 1e-4f)
        assertEquals(1f, safe.key.gelG, 1e-4f)
        assertEquals(1f, safe.key.gelB, 1e-4f)
        assertEquals(1f, safe.key.gelBlend, 1e-4f)
        assertTrue(safe.isClientOnly)
    }

    @Test
    fun threePointRigRoundTripsThroughCinematicLookCodec() {
        val rig = StudioLightState.fromPreset(StudioLightPreset.NEON_RIM, enabled = true)
            .withSlot(
                StudioLightSlot.RIM,
                StudioLightState.fromPreset(StudioLightPreset.NEON_RIM).rim.copy(
                    azimuthDegrees = -140f,
                    elevationDegrees = 28f,
                    distanceMeters = 3.1f,
                ),
                clearPreset = false,
            )
        val settings = CinematicLookSettings(studioLight = rig)
        val decoded = CinematicLookCodec.decodeSettings(CinematicLookCodec.encodeSettings(settings))
        assertEquals(settings.studioLight, decoded.studioLight)
        assertEquals(
            StudioLightState.DEFAULT,
            CinematicLookCodec.decodeSettings("{}").studioLight,
        )
    }

    @Test
    fun legacySingleLightJsonMigratesCleanlyToThreePointRig() {
        val legacyJson = """
            {
              "lookFilter": "NEUTRAL",
              "studioLight": {
                "enabled": true,
                "placement": "OVERHEAD",
                "intensityCandela": 120.0,
                "colorTemperatureKelvin": 3200.0
              }
            }
        """.trimIndent()
        val decoded = CinematicLookCodec.decodeSettings(legacyJson).studioLight
        val expected = StudioLightState.fromLegacyPlacement(
            enabled = true,
            placement = StudioLightPlacement.OVERHEAD,
            intensityCandela = 120f,
            colorTemperatureKelvin = 3200f,
        )
        assertEquals(expected, decoded)
        assertTrue(decoded.enabled)
        assertTrue(decoded.key.enabled)
        assertFalse(decoded.fill.enabled)
        assertFalse(decoded.rim.enabled)
        assertEquals(120f, decoded.key.intensityCandela, 1e-4f)
        assertEquals(3200f, decoded.key.colorTemperatureKelvin, 1e-4f)
        assertTrue(decoded.key.elevationDegrees >= 60f)
    }
}
