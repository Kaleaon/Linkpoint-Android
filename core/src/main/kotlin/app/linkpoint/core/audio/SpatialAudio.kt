package app.linkpoint.core.audio

import app.linkpoint.core.scene.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Where the ears are: [position] in region metres, [forward] the way the listener faces, [up] (Second Life is Z-up), and [velocity] in m/s. */
data class Listener(
    val position: Vec3,
    val forward: Vec3 = Vec3(1f, 0f, 0f),
    val up: Vec3 = Vec3(0f, 0f, 1f),
    val velocity: Vec3 = Vec3.ZERO,
) {
    companion object {
        /** A listener facing [yaw] radians (0 faces +X, east, like the avatar's body yaw). */
        fun atYaw(position: Vec3, yaw: Float, velocity: Vec3 = Vec3.ZERO) = Listener(
            position = position,
            forward = Vec3(cos(yaw), sin(yaw), 0f),
            velocity = velocity,
        )
    }
}

/**
 * Configurable Second Life 3D audio physics parameters:
 * - [rolloffFactor]: Distance attenuation multiplier (`0f` = no distance attenuation, `1f` = standard inverse distance, `>1f` = steeper falloff).
 * - [underwaterRolloffFactor]: Additional rolloff multiplier applied while the listener is submerged (`1f` = unchanged).
 * - [dopplerFactor]: Scales radial Doppler pitch shift (`0f` = disabled, `1f` = physical 343 m/s speed of sound).
 */
data class SpatialAudioConfig(
    val rolloffFactor: Float = DEFAULT_ROLLOFF_FACTOR,
    val underwaterRolloffFactor: Float = DEFAULT_UNDERWATER_ROLLOFF_FACTOR,
    val dopplerFactor: Float = DEFAULT_DOPPLER_FACTOR,
) {
    /** Returns a copy with all factors guaranteed finite and clamped to valid audio bounds. */
    fun sanitized(): SpatialAudioConfig = SpatialAudioConfig(
        rolloffFactor = sanitize(rolloffFactor, MIN_ROLLOFF_FACTOR, MAX_ROLLOFF_FACTOR, DEFAULT_ROLLOFF_FACTOR),
        underwaterRolloffFactor = sanitize(
            underwaterRolloffFactor,
            MIN_UNDERWATER_ROLLOFF_FACTOR,
            MAX_UNDERWATER_ROLLOFF_FACTOR,
            DEFAULT_UNDERWATER_ROLLOFF_FACTOR,
        ),
        dopplerFactor = sanitize(dopplerFactor, MIN_DOPPLER_FACTOR, MAX_DOPPLER_FACTOR, DEFAULT_DOPPLER_FACTOR),
    )

    companion object {
        const val MIN_ROLLOFF_FACTOR = 0f
        const val MAX_ROLLOFF_FACTOR = 4f
        const val DEFAULT_ROLLOFF_FACTOR = 1f

        const val MIN_UNDERWATER_ROLLOFF_FACTOR = 0f
        const val MAX_UNDERWATER_ROLLOFF_FACTOR = 4f
        const val DEFAULT_UNDERWATER_ROLLOFF_FACTOR = 1f

        const val MIN_DOPPLER_FACTOR = 0f
        const val MAX_DOPPLER_FACTOR = 4f
        const val DEFAULT_DOPPLER_FACTOR = 1f

        val DEFAULT = SpatialAudioConfig()

        private fun sanitize(value: Float, min: Float, max: Float, fallback: Float): Float = if (value.isFinite()) {
            value.coerceIn(min, max)
        } else {
            fallback
        }
    }
}

/**
 * What to feed a stereo output for one sound: per-channel volumes (0..1, already including the sound's own gain and the
 * distance), plus the distance itself and whether it is worth playing at all.
 */
data class SpatialParams(val left: Float, val right: Float, val distance: Float, val audible: Boolean) {
    val loudness: Float get() = max(left, right)
}

/**
 * 3D spatial state for an active sound channel in both world space and listener-local space.
 *
 * Listener-local coordinates use a right-handed basis derived from [Listener.forward] and [Listener.up]:
 * - [relativeRight]: positive to the listener's right, negative to the left.
 * - [relativeForward]: positive in front of the listener, negative behind.
 * - [relativeUp]: positive above the listener, negative below.
 *
 * [attenuation] is the distance/radius-attenuated scalar gain (0..1, including master volume)
 * before stereo panning, suitable for multichannel spatial rendering.
 */
data class ChannelSpatialState(
    val worldPosition: Vec3,
    val relativeRight: Float,
    val relativeForward: Float,
    val relativeUp: Float,
    val distanceMeters: Float,
    val attenuation: Float,
)

/**
 * Full 3D spatial pose for a single sound channel: world [position] in region metres, distance-attenuated scalar [gain]
 * (0..1, including master volume and distance/radius fade), [distance] in metres, listener-relative [azimuthRad]
 * (`0` = front, `+PI/2` = right, `-PI/2` = left, `±PI` = back) and [elevationRad] (`+PI/2` = up, `-PI/2` = down),
 * plus Doppler [pitchRatio] (`1.0f` = normal speed, clamped to `[SpatialAudio.MIN_PITCH_RATIO, SpatialAudio.MAX_PITCH_RATIO]`).
 */
data class SpatialSourcePose(
    val position: Vec3,
    val gain: Float,
    val distance: Float,
    val azimuthRad: Float,
    val elevationRad: Float,
    val pitchRatio: Float = 1f,
)

/**
 * Turns "a sound is at P with gain G and radius R" and "the listener is here, facing there" into left/right volumes.
 *
 * - **Distance:** configurable inverse-distance rolloff with a 1 m reference
 *   (`REFERENCE_DISTANCE / (REFERENCE_DISTANCE + effectiveRolloff * max(0, dist - REFERENCE_DISTANCE))`),
 *   where `effectiveRolloff` applies [SpatialAudioConfig.underwaterRolloffFactor] when submerged,
 *   then a fade to silence over the last quarter of [maxDistance] so sounds do not click off.
 * - **Radius:** the sound-radius a script sets is the half-width of a *cube* around the source outside which the sound is
 *   silent (llSetSoundRadius); we fade across the outer 10 % of it. A radius of 0 means "no limit" and [maxDistance] applies.
 * - **Pan:** constant-power panning on the sideways component of the direction to the source, relative to where the listener
 *   faces. Centre is full volume on both channels, directly left or right is full on one and silent on the other. Sources
 *   closer than a metre are pulled towards the centre (you cannot tell which side of your head a sound at your feet is on).
 * - **Doppler:** radial pitch shift from relative source and listener velocity along the line of sight (`c = 343 m/s`),
 *   scaled by [SpatialAudioConfig.dopplerFactor] and clamped to `[MIN_PITCH_RATIO, MAX_PITCH_RATIO]`.
 *
 * This is a model chosen for plausibility, not a copy of any viewer's mixer.
 */
object SpatialAudio {
    const val REFERENCE_DISTANCE = 1f
    const val DEFAULT_MAX_DISTANCE = 96f
    const val SPEED_OF_SOUND_MPS = 343f
    const val MIN_PITCH_RATIO = 0.5f
    const val MAX_PITCH_RATIO = 2.0f
    private const val SILENT_BELOW = 0.002f
    private val SQRT2 = sqrt(2f)

    fun computeAttenuation(
        distance: Float,
        config: SpatialAudioConfig = SpatialAudioConfig.DEFAULT,
        underwater: Boolean = false,
    ): Float {
        if (!distance.isFinite() || distance < 0f) return 0f
        val safe = config.sanitized()
        val effectiveRolloff = if (underwater) {
            (safe.rolloffFactor * safe.underwaterRolloffFactor).coerceAtLeast(0f)
        } else {
            safe.rolloffFactor.coerceAtLeast(0f)
        }
        val excess = max(0f, distance - REFERENCE_DISTANCE)
        val denom = REFERENCE_DISTANCE + effectiveRolloff * excess
        if (!denom.isFinite() || denom <= 0f) return 1f
        return (REFERENCE_DISTANCE / denom).coerceIn(0f, 1f)
    }

    /**
     * Computes clamped radial Doppler pitch ratio (`0.5f..2.0f`) from relative listener and source
     * velocities along the unit vector from listener to source.
     */
    fun computeDopplerPitchRatio(
        listenerPosition: Vec3,
        listenerVelocity: Vec3,
        sourcePosition: Vec3,
        sourceVelocity: Vec3,
        dopplerFactor: Float = SpatialAudioConfig.DEFAULT_DOPPLER_FACTOR,
    ): Float {
        if (!dopplerFactor.isFinite() || dopplerFactor <= 0f) return 1f
        val safeDoppler = dopplerFactor.coerceIn(SpatialAudioConfig.MIN_DOPPLER_FACTOR, SpatialAudioConfig.MAX_DOPPLER_FACTOR)
        if (safeDoppler <= 0f) return 1f
        val to = sourcePosition - listenerPosition
        val dist = to.length()
        if (!dist.isFinite() || dist <= 1e-4f) return 1f
        val safeListenerVel = if (listenerVelocity.isFinite()) listenerVelocity else Vec3.ZERO
        val safeSourceVel = if (sourceVelocity.isFinite()) sourceVelocity else Vec3.ZERO
        if (safeListenerVel == Vec3.ZERO && safeSourceVel == Vec3.ZERO) return 1f

        val invDist = 1f / dist
        val ux = to.x * invDist
        val uy = to.y * invDist
        val uz = to.z * invDist

        // Radial velocity components along the listener -> source unit vector:
        // vListener > 0 means listener approaches source; vSource > 0 means source recedes from listener.
        val vListener = safeListenerVel.x * ux + safeListenerVel.y * uy + safeListenerVel.z * uz
        val vSource = safeSourceVel.x * ux + safeSourceVel.y * uy + safeSourceVel.z * uz
        val numerator = SPEED_OF_SOUND_MPS + safeDoppler * vListener
        val denominator = SPEED_OF_SOUND_MPS + safeDoppler * vSource
        if (!numerator.isFinite() || !denominator.isFinite()) return 1f
        if (denominator <= 1e-3f) {
            return if (numerator > 0f) MAX_PITCH_RATIO else MIN_PITCH_RATIO
        }
        if (numerator <= 0f) return MIN_PITCH_RATIO
        return (numerator / denominator).coerceIn(MIN_PITCH_RATIO, MAX_PITCH_RATIO)
    }

    fun spatialize(
        listener: Listener,
        source: Vec3,
        gain: Float,
        radius: Float = 0f,
        maxDistance: Float = DEFAULT_MAX_DISTANCE,
        config: SpatialAudioConfig = SpatialAudioConfig.DEFAULT,
        underwater: Boolean = false,
    ): SpatialParams {
        val to = source - listener.position
        val dist = to.length()
        if (!dist.isFinite()) return SpatialParams(0f, 0f, 0f, false)
        val g = if (gain.isFinite()) gain.coerceIn(0f, 1f) else 0f
        if (g <= 0f) return SpatialParams(0f, 0f, dist, false)

        // Radius: a cube around the *source*, so the test uses the listener's offset along each axis.
        var fade = 1f
        if (radius > 0f) {
            val edge = max(abs(to.x), max(abs(to.y), abs(to.z)))
            if (edge >= radius) return SpatialParams(0f, 0f, dist, false)
            val start = radius * 0.9f
            if (edge > start) fade = (radius - edge) / (radius - start)
        } else {
            if (dist >= maxDistance) return SpatialParams(0f, 0f, dist, false)
            val start = maxDistance * 0.75f
            if (dist > start) fade = (maxDistance - dist) / (maxDistance - start)
        }

        val attenuation = computeAttenuation(dist, config = config, underwater = underwater)
        val level = (g * attenuation * fade).coerceIn(0f, 1f)
        if (level < SILENT_BELOW) return SpatialParams(0f, 0f, dist, false)

        // Sideways position in [-1, 1]; positive is the listener's right.
        val right = listener.forward.cross(listener.up).normalizedOrZero()
        var pan = if (dist > 1e-4f) (to.dot(right) / dist).coerceIn(-1f, 1f) else 0f
        if (dist < REFERENCE_DISTANCE) pan *= dist / REFERENCE_DISTANCE
        val angle = (pan + 1f) * (PI.toFloat() / 4f)
        val l = min(1f, SQRT2 * cos(angle)) * level
        val r = min(1f, SQRT2 * sin(angle)) * level
        return SpatialParams(l, r, dist, true)
    }

    /**
     * Computes 3D world and listener-local coordinates for [source] relative to [listener],
     * paired with the distance and attenuated gain [attenuation] (0..1).
     */
    fun channelSpatialState(
        listener: Listener,
        source: Vec3,
        distance: Float,
        attenuation: Float,
    ): ChannelSpatialState {
        val to = source - listener.position
        val fwd = listener.forward.normalizedOrZero()
        val right = fwd.cross(listener.up).normalizedOrZero()
        val up = right.cross(fwd).normalizedOrZero()
        return ChannelSpatialState(
            worldPosition = source,
            relativeRight = to.dot(right),
            relativeForward = to.dot(fwd),
            relativeUp = to.dot(up),
            distanceMeters = distance,
            attenuation = attenuation.coerceIn(0f, 1f),
        )
    }

    /**
     * Computes full 3D listener-relative pose, distance-attenuated gain, and Doppler pitch ratio
     * for a sound at [source]. Returns `null` when the sound is silent or outside [radius] / [maxDistance].
     */
    fun computeSourcePose(
        listener: Listener,
        source: Vec3,
        gain: Float,
        radius: Float = 0f,
        maxDistance: Float = DEFAULT_MAX_DISTANCE,
        masterVolume: Float = 1f,
        sourceVelocity: Vec3 = Vec3.ZERO,
        config: SpatialAudioConfig = SpatialAudioConfig.DEFAULT,
        underwater: Boolean = false,
    ): SpatialSourcePose? {
        val to = source - listener.position
        val dist = to.length()
        if (!dist.isFinite()) return null
        val safeGain = if (gain.isFinite()) gain.coerceIn(0f, 1f) else 0f
        val safeMaster = if (masterVolume.isFinite()) masterVolume.coerceIn(0f, 1f) else 0f
        val g = safeGain * safeMaster
        if (g <= 0f) return null

        var fade = 1f
        if (radius > 0f) {
            val edge = max(abs(to.x), max(abs(to.y), abs(to.z)))
            if (edge >= radius) return null
            val start = radius * 0.9f
            if (edge > start) fade = (radius - edge) / (radius - start)
        } else {
            if (dist >= maxDistance) return null
            val start = maxDistance * 0.75f
            if (dist > start) fade = (maxDistance - dist) / (maxDistance - start)
        }

        val attenuation = computeAttenuation(dist, config = config, underwater = underwater)
        val level = (g * attenuation * fade).coerceIn(0f, 1f)
        if (level < SILENT_BELOW) return null

        val fwd = listener.forward.normalizedOrZero().let { if (it.length() > 1e-6f) it else Vec3(1f, 0f, 0f) }
        val right = fwd.cross(listener.up).normalizedOrZero().let { if (it.length() > 1e-6f) it else Vec3(0f, -1f, 0f) }
        val trueUp = right.cross(fwd).normalizedOrZero().let { if (it.length() > 1e-6f) it else Vec3(0f, 0f, 1f) }

        val azimuth: Float
        val elevation: Float
        if (dist > 1e-4f) {
            val localX = to.dot(right)
            val localY = to.dot(fwd)
            val localZ = to.dot(trueUp)
            var az = atan2(localX, localY)
            if (dist < REFERENCE_DISTANCE) az *= dist / REFERENCE_DISTANCE
            azimuth = az
            elevation = atan2(localZ, hypot(localX, localY))
        } else {
            azimuth = 0f
            elevation = 0f
        }
        val pitchRatio = computeDopplerPitchRatio(
            listenerPosition = listener.position,
            listenerVelocity = listener.velocity,
            sourcePosition = source,
            sourceVelocity = sourceVelocity,
            dopplerFactor = config.sanitized().dopplerFactor,
        )
        return SpatialSourcePose(
            position = source,
            gain = level,
            distance = dist,
            azimuthRad = azimuth,
            elevationRad = elevation,
            pitchRatio = pitchRatio,
        )
    }

    private fun Vec3.isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

    private fun Vec3.normalizedOrZero(): Vec3 {
        val l = length()
        return if (l > 1e-9f) this * (1f / l) else Vec3.ZERO
    }
}
