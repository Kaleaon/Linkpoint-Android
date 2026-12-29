package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Legacy single-light camera-space placement preset, retained for backward-compatible
 * migration of saved looks serialized prior to the 3-point studio lighting rig.
 */
enum class StudioLightPlacement(
    val label: String,
    val rightMeters: Float,
    val upMeters: Float,
    val forwardMeters: Float,
) {
    KEY("Key", 1.2f, 0.6f, 0.5f),
    FILL("Fill", -1.2f, 0.2f, 0.5f),
    FRONT("Front", 0f, 0.3f, 0.3f),
    OVERHEAD("Overhead", 0f, 2.0f, 1.0f),
}

/** Fixed 3-point studio lighting rig slots. */
enum class StudioLightSlot(val label: String) {
    KEY("Key"),
    FILL("Fill"),
    RIM("Rim"),
}

/** One-tap portrait lighting presets that populate all three studio slots. */
enum class StudioLightPreset(val id: String, val label: String) {
    REMBRANDT("rembrandt", "Rembrandt"),
    BUTTERFLY("butterfly", "Butterfly"),
    NEON_RIM("neon_rim", "Neon Rim"),
    SOFT_CLAMSHELL("soft_clamshell", "Soft Clamshell"),
    ;

    companion object {
        fun fromId(id: String?): StudioLightPreset? = entries.firstOrNull { it.id == id }
    }
}

/** Quick RGB color gel swatches for studio portrait lighting. */
enum class StudioLightGelSwatch(
    val id: String,
    val label: String,
    val r: Float,
    val g: Float,
    val b: Float,
    val blend: Float,
) {
    NEUTRAL("neutral", "Neutral", 1f, 1f, 1f, 0f),
    AMBER("amber", "Amber", 1f, 0.72f, 0.32f, 0.65f),
    ROSE("rose", "Rose", 1f, 0.56f, 0.76f, 0.70f),
    CYAN("cyan", "Cyan", 0.30f, 0.84f, 0.96f, 0.85f),
    MAGENTA("magenta", "Magenta", 0.97f, 0.32f, 0.63f, 0.85f),
    VIOLET("violet", "Violet", 0.62f, 0.25f, 0.96f, 0.85f),
}

/** Configuration for a single studio light slot (Key, Fill, or Rim). */
data class StudioLightSlotState(
    val enabled: Boolean = true,
    /** Horizontal orbit angle around subject in degrees: 0 = front (toward camera), +90 = right, -90 = left, +-180 = rear. */
    val azimuthDegrees: Float = DEFAULT_AZIMUTH_DEGREES,
    /** Vertical elevation angle in degrees: -45 = below subject, 0 = eye level, +85 = overhead. */
    val elevationDegrees: Float = DEFAULT_ELEVATION_DEGREES,
    /** Distance from subject focus point in meters. */
    val distanceMeters: Float = DEFAULT_DISTANCE_METERS,
    /** Requested luminous intensity in candela before thermal capping. */
    val intensityCandela: Float = StudioLightState.DEFAULT_INTENSITY_CANDELA,
    /** Black-body color temperature in Kelvin. */
    val colorTemperatureKelvin: Float = StudioLightState.DEFAULT_COLOR_TEMPERATURE_KELVIN,
    /** Optional RGB color gel red channel in 0..1. */
    val gelR: Float = 1f,
    /** Optional RGB color gel green channel in 0..1. */
    val gelG: Float = 1f,
    /** Optional RGB color gel blue channel in 0..1. */
    val gelB: Float = 1f,
    /** Mix factor between Kelvin color (0) and RGB gel tint (1). */
    val gelBlend: Float = 0f,
) {
    fun sanitized(): StudioLightSlotState = StudioLightSlotState(
        enabled = enabled,
        azimuthDegrees = azimuthDegrees.finiteOr(DEFAULT_AZIMUTH_DEGREES)
            .coerceIn(StudioLightState.MIN_AZIMUTH_DEGREES, StudioLightState.MAX_AZIMUTH_DEGREES),
        elevationDegrees = elevationDegrees.finiteOr(DEFAULT_ELEVATION_DEGREES)
            .coerceIn(StudioLightState.MIN_ELEVATION_DEGREES, StudioLightState.MAX_ELEVATION_DEGREES),
        distanceMeters = distanceMeters.finiteOr(DEFAULT_DISTANCE_METERS)
            .coerceIn(StudioLightState.MIN_DISTANCE_METERS, StudioLightState.MAX_DISTANCE_METERS),
        intensityCandela = intensityCandela.finiteOr(StudioLightState.DEFAULT_INTENSITY_CANDELA)
            .coerceIn(0f, StudioLightState.MAX_INTENSITY_CANDELA),
        colorTemperatureKelvin = colorTemperatureKelvin.finiteOr(StudioLightState.DEFAULT_COLOR_TEMPERATURE_KELVIN)
            .coerceIn(StudioLightState.MIN_COLOR_TEMPERATURE_KELVIN, StudioLightState.MAX_COLOR_TEMPERATURE_KELVIN),
        gelR = gelR.finiteOr(1f).coerceIn(0f, 1f),
        gelG = gelG.finiteOr(1f).coerceIn(0f, 1f),
        gelB = gelB.finiteOr(1f).coerceIn(0f, 1f),
        gelBlend = gelBlend.finiteOr(0f).coerceIn(0f, 1f),
    )

    companion object {
        const val DEFAULT_AZIMUTH_DEGREES = 45f
        const val DEFAULT_ELEVATION_DEGREES = 30f
        const val DEFAULT_DISTANCE_METERS = 2.2f

        private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback
    }
}

/**
 * User-facing 3-point studio lighting rig settings, persisted with the cinematic look.
 * Strictly client-only render state — never transmitted to the Second Life grid.
 */
data class StudioLightState(
    val enabled: Boolean = false,
    val activePresetId: String? = StudioLightPreset.REMBRANDT.id,
    val key: StudioLightSlotState = DEFAULT_KEY,
    val fill: StudioLightSlotState = DEFAULT_FILL,
    val rim: StudioLightSlotState = DEFAULT_RIM,
) {
    /** Client-only invariant: studio lights are local render state, never grid state. */
    val isClientOnly: Boolean get() = true

    fun slot(slot: StudioLightSlot): StudioLightSlotState = when (slot) {
        StudioLightSlot.KEY -> key
        StudioLightSlot.FILL -> fill
        StudioLightSlot.RIM -> rim
    }

    fun withSlot(
        slot: StudioLightSlot,
        slotState: StudioLightSlotState,
        clearPreset: Boolean = true,
    ): StudioLightState = when (slot) {
        StudioLightSlot.KEY -> copy(
            activePresetId = if (clearPreset) null else activePresetId,
            key = slotState,
        )

        StudioLightSlot.FILL -> copy(
            activePresetId = if (clearPreset) null else activePresetId,
            fill = slotState,
        )

        StudioLightSlot.RIM -> copy(
            activePresetId = if (clearPreset) null else activePresetId,
            rim = slotState,
        )
    }

    fun sanitized(): StudioLightState = StudioLightState(
        enabled = enabled,
        activePresetId = activePresetId?.trim()?.takeIf { StudioLightPreset.fromId(it) != null },
        key = key.sanitized(),
        fill = fill.sanitized(),
        rim = rim.sanitized(),
    )

    companion object {
        const val MAX_SLOTS = 3
        const val DEFAULT_INTENSITY_CANDELA = 60f
        const val MAX_INTENSITY_CANDELA = 240f
        const val DEFAULT_COLOR_TEMPERATURE_KELVIN = 5600f
        const val MIN_COLOR_TEMPERATURE_KELVIN = 2200f
        const val MAX_COLOR_TEMPERATURE_KELVIN = 7500f
        const val MIN_AZIMUTH_DEGREES = -180f
        const val MAX_AZIMUTH_DEGREES = 180f
        const val MIN_ELEVATION_DEGREES = -45f
        const val MAX_ELEVATION_DEGREES = 85f
        const val MIN_DISTANCE_METERS = 0.5f
        const val MAX_DISTANCE_METERS = 6.0f
        const val DEFAULT_DISTANCE_METERS = StudioLightSlotState.DEFAULT_DISTANCE_METERS

        /** Intensity ceiling per active light while the device is thermally throttling. */
        const val THERMAL_CAP_CANDELA = 40f

        /** Filament point-light falloff distance for studio lights. */
        const val FALLOFF_METERS = 12f

        /** Fallback focus distance when resolving without an explicit target point. */
        const val DEFAULT_FOCUS_DISTANCE_METERS = 2.5f

        val DEFAULT_KEY = StudioLightSlotState(
            enabled = true,
            azimuthDegrees = 45f,
            elevationDegrees = 32f,
            distanceMeters = 2.2f,
            intensityCandela = 150f,
            colorTemperatureKelvin = 5200f,
        )

        val DEFAULT_FILL = StudioLightSlotState(
            enabled = true,
            azimuthDegrees = -55f,
            elevationDegrees = 12f,
            distanceMeters = 2.6f,
            intensityCandela = 45f,
            colorTemperatureKelvin = 6200f,
        )

        val DEFAULT_RIM = StudioLightSlotState(
            enabled = true,
            azimuthDegrees = -145f,
            elevationDegrees = 36f,
            distanceMeters = 2.4f,
            intensityCandela = 90f,
            colorTemperatureKelvin = 5800f,
        )

        val DEFAULT = StudioLightState()

        /** Build a 3-point rig from one of the four built-in portrait presets. */
        fun fromPreset(
            preset: StudioLightPreset,
            enabled: Boolean = true,
        ): StudioLightState = when (preset) {
            StudioLightPreset.REMBRANDT -> StudioLightState(
                enabled = enabled,
                activePresetId = preset.id,
                key = DEFAULT_KEY,
                fill = DEFAULT_FILL,
                rim = DEFAULT_RIM,
            )

            StudioLightPreset.BUTTERFLY -> StudioLightState(
                enabled = enabled,
                activePresetId = preset.id,
                key = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = 0f,
                    elevationDegrees = 45f,
                    distanceMeters = 2.0f,
                    intensityCandela = 160f,
                    colorTemperatureKelvin = 5600f,
                ),
                fill = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = 0f,
                    elevationDegrees = -20f,
                    distanceMeters = 1.8f,
                    intensityCandela = 65f,
                    colorTemperatureKelvin = 5400f,
                ),
                rim = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = 170f,
                    elevationDegrees = 42f,
                    distanceMeters = 2.5f,
                    intensityCandela = 80f,
                    colorTemperatureKelvin = 6000f,
                ),
            )

            StudioLightPreset.NEON_RIM -> StudioLightState(
                enabled = enabled,
                activePresetId = preset.id,
                key = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = 38f,
                    elevationDegrees = 24f,
                    distanceMeters = 2.2f,
                    intensityCandela = 110f,
                    colorTemperatureKelvin = 4600f,
                ),
                fill = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = -50f,
                    elevationDegrees = 16f,
                    distanceMeters = 2.4f,
                    intensityCandela = 85f,
                    colorTemperatureKelvin = 6500f,
                    gelR = StudioLightGelSwatch.CYAN.r,
                    gelG = StudioLightGelSwatch.CYAN.g,
                    gelB = StudioLightGelSwatch.CYAN.b,
                    gelBlend = 0.80f,
                ),
                rim = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = -135f,
                    elevationDegrees = 32f,
                    distanceMeters = 2.4f,
                    intensityCandela = 140f,
                    colorTemperatureKelvin = 5600f,
                    gelR = StudioLightGelSwatch.MAGENTA.r,
                    gelG = StudioLightGelSwatch.MAGENTA.g,
                    gelB = StudioLightGelSwatch.MAGENTA.b,
                    gelBlend = 0.85f,
                ),
            )

            StudioLightPreset.SOFT_CLAMSHELL -> StudioLightState(
                enabled = enabled,
                activePresetId = preset.id,
                key = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = 15f,
                    elevationDegrees = 30f,
                    distanceMeters = 2.2f,
                    intensityCandela = 135f,
                    colorTemperatureKelvin = 5500f,
                ),
                fill = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = -15f,
                    elevationDegrees = -18f,
                    distanceMeters = 2.0f,
                    intensityCandela = 95f,
                    colorTemperatureKelvin = 5600f,
                ),
                rim = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = 160f,
                    elevationDegrees = 38f,
                    distanceMeters = 2.6f,
                    intensityCandela = 60f,
                    colorTemperatureKelvin = 5800f,
                ),
            )
        }

        /**
         * Migrate a legacy single-light JSON payload into a 3-point rig where only the Key
         * slot is active and positioned to match the legacy placement preset.
         */
        fun fromLegacyPlacement(
            enabled: Boolean,
            placement: StudioLightPlacement,
            intensityCandela: Float = DEFAULT_INTENSITY_CANDELA,
            colorTemperatureKelvin: Float = DEFAULT_COLOR_TEMPERATURE_KELVIN,
        ): StudioLightState {
            val (azimuth, elevation, distance) = when (placement) {
                StudioLightPlacement.KEY -> Triple(35f, 22f, 2.2f)
                StudioLightPlacement.FILL -> Triple(-35f, 10f, 2.2f)
                StudioLightPlacement.FRONT -> Triple(0f, 10f, 2.0f)
                StudioLightPlacement.OVERHEAD -> Triple(0f, 70f, 2.4f)
            }
            return StudioLightState(
                enabled = enabled,
                activePresetId = null,
                key = StudioLightSlotState(
                    enabled = true,
                    azimuthDegrees = azimuth,
                    elevationDegrees = elevation,
                    distanceMeters = distance,
                    intensityCandela = intensityCandela,
                    colorTemperatureKelvin = colorTemperatureKelvin,
                ),
                fill = DEFAULT_FILL.copy(enabled = false),
                rim = DEFAULT_RIM.copy(enabled = false),
            ).sanitized()
        }
    }
}

/** Resolved punctual-light spec ready for a Filament or GLES point light. */
data class ResolvedStudioLight(
    val slot: StudioLightSlot = StudioLightSlot.KEY,
    val position: Vec3,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    /** Effective intensity after any thermal cap. */
    val intensityCandela: Float,
    /** Intensity the user asked for, before the thermal cap. */
    val requestedIntensityCandela: Float,
    val falloffMeters: Float,
    /** True when thermal throttling reduced the effective intensity. */
    val thermallyCapped: Boolean,
)

/** Pure-Kotlin 3-point studio light resolver: spherical orbit placement, Kelvin + RGB gel mixing, thermal cap. */
object StudioLight {

    /**
     * Resolve all enabled slots in [state] around [target] (the avatar or camera focus point)
     * using the camera basis formed by `(target - eye)` and [up]. Returns up to 3 lights in
     * slot order (`KEY`, `FILL`, `RIM`).
     *
     * Returns an empty list when [state] is disabled, no slot is active with positive intensity,
     * or the camera basis is degenerate.
     */
    fun resolveAll(
        state: StudioLightState,
        eye: Vec3,
        target: Vec3,
        up: Vec3,
        thermalThrottling: Boolean,
    ): List<ResolvedStudioLight> {
        val safe = state.sanitized()
        if (!safe.enabled) return emptyList()
        val forward = Vec3(target.x - eye.x, target.y - eye.y, target.z - eye.z)
        return resolveAllWithBasis(
            safe = safe,
            anchor = target,
            forward = forward,
            up = up,
            thermalThrottling = thermalThrottling,
        )
    }

    /**
     * Overload accepting `(eye, forward, up)` when no explicit focus target is available;
     * anchors the orbit sphere at `eye + normalize(forward) * DEFAULT_FOCUS_DISTANCE_METERS`.
     */
    fun resolveAll(
        state: StudioLightState,
        eye: Vec3,
        forward: Vec3,
        up: Vec3,
        thermalThrottling: Boolean,
        focusDistanceMeters: Float = StudioLightState.DEFAULT_FOCUS_DISTANCE_METERS,
    ): List<ResolvedStudioLight> {
        val safe = state.sanitized()
        if (!safe.enabled) return emptyList()
        val fwd = forward.normalizedOrNull() ?: return emptyList()
        val safeFocus = if (focusDistanceMeters.isFinite() && focusDistanceMeters > 0f) {
            focusDistanceMeters
        } else {
            StudioLightState.DEFAULT_FOCUS_DISTANCE_METERS
        }
        val anchor = Vec3(
            eye.x + fwd.x * safeFocus,
            eye.y + fwd.y * safeFocus,
            eye.z + fwd.z * safeFocus,
        )
        return resolveAllWithBasis(
            safe = safe,
            anchor = anchor,
            forward = fwd,
            up = up,
            thermalThrottling = thermalThrottling,
        )
    }

    private fun resolveAllWithBasis(
        safe: StudioLightState,
        anchor: Vec3,
        forward: Vec3,
        up: Vec3,
        thermalThrottling: Boolean,
    ): List<ResolvedStudioLight> {
        val fwd = forward.normalizedOrNull() ?: return emptyList()
        // Camera right = forward x up (Z-up world: +X forward, +Z up -> -Y right).
        val right = cross(fwd, up).normalizedOrNull() ?: return emptyList()
        val trueUp = cross(right, fwd)

        val result = ArrayList<ResolvedStudioLight>(StudioLightState.MAX_SLOTS)
        for (slot in StudioLightSlot.entries) {
            val slotState = safe.slot(slot)
            if (!slotState.enabled || slotState.intensityCandela <= 0f) continue
            val azRad = slotState.azimuthDegrees.toDouble() * PI / 180.0
            val elRad = slotState.elevationDegrees.toDouble() * PI / 180.0
            val cosEl = cos(elRad).toFloat()
            val sinEl = sin(elRad).toFloat()
            val sinAz = sin(azRad).toFloat()
            val cosAz = cos(azRad).toFloat()

            // Azimuth 0° faces the camera (-fwd), +90° is camera-right (+right), ±180° is behind subject (+fwd).
            val dirX = right.x * (sinAz * cosEl) + trueUp.x * sinEl - fwd.x * (cosAz * cosEl)
            val dirY = right.y * (sinAz * cosEl) + trueUp.y * sinEl - fwd.y * (cosAz * cosEl)
            val dirZ = right.z * (sinAz * cosEl) + trueUp.z * sinEl - fwd.z * (cosAz * cosEl)

            val position = Vec3(
                anchor.x + dirX * slotState.distanceMeters,
                anchor.y + dirY * slotState.distanceMeters,
                anchor.z + dirZ * slotState.distanceMeters,
            )
            val (r, g, b) = mixKelvinAndGel(
                kelvin = slotState.colorTemperatureKelvin,
                gelR = slotState.gelR,
                gelG = slotState.gelG,
                gelB = slotState.gelB,
                gelBlend = slotState.gelBlend,
            )
            val effective = if (thermalThrottling) {
                minOf(slotState.intensityCandela, StudioLightState.THERMAL_CAP_CANDELA)
            } else {
                slotState.intensityCandela
            }
            result += ResolvedStudioLight(
                slot = slot,
                position = position,
                colorR = r,
                colorG = g,
                colorB = b,
                intensityCandela = effective,
                requestedIntensityCandela = slotState.intensityCandela,
                falloffMeters = StudioLightState.FALLOFF_METERS,
                thermallyCapped = effective < slotState.intensityCandela,
            )
        }
        return result
    }

    /**
     * Mix black-body Kelvin RGB with an optional RGB color gel according to [gelBlend] (0..1),
     * normalizing the peak channel to 1 so intensity remains governed by candela.
     */
    fun mixKelvinAndGel(
        kelvin: Float,
        gelR: Float,
        gelG: Float,
        gelB: Float,
        gelBlend: Float,
    ): Triple<Float, Float, Float> {
        val (kr, kg, kb) = colorTemperatureToRgb(kelvin)
        val blend = (if (gelBlend.isFinite()) gelBlend else 0f).coerceIn(0f, 1f)
        if (blend <= 0f) return Triple(kr, kg, kb)
        val gr = (if (gelR.isFinite()) gelR else 1f).coerceIn(0f, 1f)
        val gg = (if (gelG.isFinite()) gelG else 1f).coerceIn(0f, 1f)
        val gb = (if (gelB.isFinite()) gelB else 1f).coerceIn(0f, 1f)
        val inv = 1f - blend
        val mr = kr * inv + gr * blend
        val mg = kg * inv + gg * blend
        val mb = kb * inv + gb * blend
        val peak = maxOf(mr, mg, mb)
        if (peak <= 1e-4f) return Triple(kr, kg, kb)
        return Triple(mr / peak, mg / peak, mb / peak)
    }

    /** Convert HSV (hue in 0..360, saturation & value in 0..1) to normalized RGB in 0..1. */
    fun hsvToRgb(
        hueDegrees: Float,
        saturation: Float = 1f,
        value: Float = 1f,
    ): Triple<Float, Float, Float> {
        val h = (((if (hueDegrees.isFinite()) hueDegrees else 0f) % 360f) + 360f) % 360f
        val s = (if (saturation.isFinite()) saturation else 1f).coerceIn(0f, 1f)
        val v = (if (value.isFinite()) value else 1f).coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Triple(
            (r1 + m).coerceIn(0f, 1f),
            (g1 + m).coerceIn(0f, 1f),
            (b1 + m).coerceIn(0f, 1f),
        )
    }

    /** Convert RGB in 0..1 to HSV (hue in 0..360, saturation & value in 0..1). */
    fun rgbToHsv(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        val rc = (if (r.isFinite()) r else 1f).coerceIn(0f, 1f)
        val gc = (if (g.isFinite()) g else 1f).coerceIn(0f, 1f)
        val bc = (if (b.isFinite()) b else 1f).coerceIn(0f, 1f)
        val max = maxOf(rc, gc, bc)
        val min = minOf(rc, gc, bc)
        val delta = max - min
        val hue = when {
            delta < 1e-5f -> 0f
            max == rc -> 60f * (((gc - bc) / delta) % 6f)
            max == gc -> 60f * (((bc - rc) / delta) + 2f)
            else -> 60f * (((rc - gc) / delta) + 4f)
        }
        val normalizedHue = ((hue % 360f) + 360f) % 360f
        val sat = if (max < 1e-5f) 0f else delta / max
        return Triple(normalizedHue, sat.coerceIn(0f, 1f), max.coerceIn(0f, 1f))
    }

    /**
     * Black-body color temperature to linear-ish RGB in 0..1 (Tanner Helland
     * approximation, max channel normalized to 1). Warm at low Kelvin,
     * neutral near 6600 K, cool blue above.
     */
    fun colorTemperatureToRgb(kelvin: Float): Triple<Float, Float, Float> {
        val temp = (if (kelvin.isFinite()) kelvin else StudioLightState.DEFAULT_COLOR_TEMPERATURE_KELVIN)
            .coerceIn(1000f, 12000f) / 100f
        val r = if (temp <= 66f) {
            255f
        } else {
            329.698727446f * (temp - 60f).pow(-0.1332047592f)
        }
        val g = if (temp <= 66f) {
            99.4708025861f * ln(temp) - 161.1195681661f
        } else {
            288.1221695283f * (temp - 60f).pow(-0.0755148492f)
        }
        val b = when {
            temp >= 66f -> 255f
            temp <= 19f -> 0f
            else -> 138.5177312231f * ln(temp - 10f) - 305.0447927307f
        }
        val rc = r.coerceIn(0f, 255f)
        val gc = g.coerceIn(0f, 255f)
        val bc = b.coerceIn(0f, 255f)
        val maxChannel = maxOf(rc, gc, bc).coerceAtLeast(1f)
        return Triple(rc / maxChannel, gc / maxChannel, bc / maxChannel)
    }

    private fun cross(a: Vec3, b: Vec3): Vec3 = Vec3(
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x,
    )

    private fun Vec3.normalizedOrNull(): Vec3? {
        val len = sqrt(x * x + y * y + z * z)
        if (!len.isFinite() || len < 1e-6f) return null
        return Vec3(x / len, y / len, z / len)
    }
}
