package app.linkpoint.core.scene

import java.util.UUID
import kotlin.math.PI

/**
 * Curated starter presets for the Build Studio Particles tab.
 *
 * Each preset produces a PSBlock-clamped [ParticleParams] configured for immediate visual clarity
 * on both Filament and OpenGL ES renderers as well as clean `llParticleSystem` LSL export.
 */
enum class ParticlePreset(val id: String) {
    FIRE("fire"),
    SMOKE("smoke"),
    SPARKLES("sparkles"),
    RAIN("rain"),
    FOUNTAIN("fountain"),
    MAGIC_SWIRL("magic_swirl"),
    RIBBON_TRAIL("ribbon_trail"),
    ;

    fun toParticleParams(): ParticleParams = ParticleParamsClamping.clamp(
        when (this) {
            FIRE -> ParticleParams(
                partFlags = 0L,
                pattern = ParticleParams.PATTERN_ANGLE_CONE,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0.0f,
                outerAngle = 0.45f,
                burstRate = 0.05f,
                burstRadius = 0.15f,
                burstSpeedMin = 0.35f,
                burstSpeedMax = 0.95f,
                burstPartCount = 12,
                angularVelocity = Vec3.ZERO,
                partAcceleration = Vec3(0f, 0f, 0.85f),
                textureId = ZERO_UUID,
                targetId = ZERO_UUID,
                dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                    ParticleParams.FLAG_INTERP_SCALE or
                    ParticleParams.FLAG_EMISSIVE or
                    ParticleParams.FLAG_GLOW_EXT or
                    ParticleParams.FLAG_BLEND_EXT,
                partMaxAge = 1.8f,
                startColor = floatArrayOf(1.0f, 0.68f, 0.15f, 0.95f),
                endColor = floatArrayOf(0.85f, 0.12f, 0.02f, 0.0f),
                startScaleX = 0.28f,
                startScaleY = 0.28f,
                endScaleX = 0.08f,
                endScaleY = 0.12f,
                startGlow = 0.35f,
                endGlow = 0.05f,
                blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
                blendFuncDest = ParticleParams.BF_ONE,
            )

            SMOKE -> ParticleParams(
                partFlags = 0L,
                pattern = ParticleParams.PATTERN_ANGLE_CONE,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0.0f,
                outerAngle = 0.55f,
                burstRate = 0.12f,
                burstRadius = 0.1f,
                burstSpeedMin = 0.25f,
                burstSpeedMax = 0.6f,
                burstPartCount = 4,
                angularVelocity = Vec3.ZERO,
                partAcceleration = Vec3(0f, 0f, 0.25f),
                textureId = ZERO_UUID,
                targetId = ZERO_UUID,
                dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                    ParticleParams.FLAG_INTERP_SCALE or
                    ParticleParams.FLAG_WIND,
                partMaxAge = 4.5f,
                startColor = floatArrayOf(0.32f, 0.34f, 0.38f, 0.65f),
                endColor = floatArrayOf(0.72f, 0.74f, 0.78f, 0.0f),
                startScaleX = 0.32f,
                startScaleY = 0.32f,
                endScaleX = 1.6f,
                endScaleY = 1.6f,
                startGlow = 0f,
                endGlow = 0f,
                blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
                blendFuncDest = ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
            )

            SPARKLES -> ParticleParams(
                partFlags = 0L,
                pattern = ParticleParams.PATTERN_EXPLODE,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0f,
                outerAngle = 0f,
                burstRate = 0.08f,
                burstRadius = 0.25f,
                burstSpeedMin = 0.4f,
                burstSpeedMax = 1.4f,
                burstPartCount = 8,
                angularVelocity = Vec3.ZERO,
                partAcceleration = Vec3(0f, 0f, -0.35f),
                textureId = ZERO_UUID,
                targetId = ZERO_UUID,
                dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                    ParticleParams.FLAG_INTERP_SCALE or
                    ParticleParams.FLAG_EMISSIVE or
                    ParticleParams.FLAG_GLOW_EXT or
                    ParticleParams.FLAG_BLEND_EXT,
                partMaxAge = 1.4f,
                startColor = floatArrayOf(1.0f, 0.94f, 0.62f, 1.0f),
                endColor = floatArrayOf(0.45f, 0.88f, 1.0f, 0.0f),
                startScaleX = 0.14f,
                startScaleY = 0.14f,
                endScaleX = 0.04f,
                endScaleY = 0.04f,
                startGlow = 0.6f,
                endGlow = 0.0f,
                blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
                blendFuncDest = ParticleParams.BF_ONE,
            )

            RAIN -> ParticleParams(
                partFlags = 0L,
                pattern = ParticleParams.PATTERN_DROP,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0f,
                outerAngle = 0f,
                burstRate = 0.04f,
                burstRadius = 3.0f,
                burstSpeedMin = 0f,
                burstSpeedMax = 0f,
                burstPartCount = 16,
                angularVelocity = Vec3.ZERO,
                partAcceleration = Vec3(0f, 0f, -9.8f),
                textureId = ZERO_UUID,
                targetId = ZERO_UUID,
                dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                    ParticleParams.FLAG_FOLLOW_VELOCITY or
                    ParticleParams.FLAG_BOUNCE,
                partMaxAge = 1.6f,
                startColor = floatArrayOf(0.72f, 0.86f, 1.0f, 0.75f),
                endColor = floatArrayOf(0.58f, 0.76f, 0.96f, 0.25f),
                startScaleX = 0.04f,
                startScaleY = 0.45f,
                endScaleX = 0.04f,
                endScaleY = 0.45f,
                startGlow = 0f,
                endGlow = 0f,
                blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
                blendFuncDest = ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
            )

            FOUNTAIN -> ParticleParams(
                partFlags = 0L,
                pattern = ParticleParams.PATTERN_ANGLE_CONE,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0.05f,
                outerAngle = 0.35f,
                burstRate = 0.04f,
                burstRadius = 0.08f,
                burstSpeedMin = 2.4f,
                burstSpeedMax = 3.4f,
                burstPartCount = 10,
                angularVelocity = Vec3.ZERO,
                partAcceleration = Vec3(0f, 0f, -4.5f),
                textureId = ZERO_UUID,
                targetId = ZERO_UUID,
                dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                    ParticleParams.FLAG_INTERP_SCALE or
                    ParticleParams.FLAG_BOUNCE,
                partMaxAge = 2.2f,
                startColor = floatArrayOf(0.65f, 0.92f, 1.0f, 0.85f),
                endColor = floatArrayOf(0.92f, 0.98f, 1.0f, 0.0f),
                startScaleX = 0.16f,
                startScaleY = 0.16f,
                endScaleX = 0.42f,
                endScaleY = 0.42f,
                startGlow = 0f,
                endGlow = 0f,
                blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
                blendFuncDest = ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
            )

            MAGIC_SWIRL -> ParticleParams(
                partFlags = 0L,
                pattern = ParticleParams.PATTERN_ANGLE_CONE_EMPTY,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0.9f,
                outerAngle = 1.4f,
                burstRate = 0.05f,
                burstRadius = 0.35f,
                burstSpeedMin = 0.4f,
                burstSpeedMax = 0.9f,
                burstPartCount = 6,
                angularVelocity = Vec3(0f, 0f, 2.5f),
                partAcceleration = Vec3(0f, 0f, 0.35f),
                textureId = ZERO_UUID,
                targetId = ZERO_UUID,
                dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                    ParticleParams.FLAG_INTERP_SCALE or
                    ParticleParams.FLAG_EMISSIVE or
                    ParticleParams.FLAG_FOLLOW_VELOCITY or
                    ParticleParams.FLAG_GLOW_EXT or
                    ParticleParams.FLAG_BLEND_EXT,
                partMaxAge = 2.5f,
                startColor = floatArrayOf(0.68f, 0.32f, 1.0f, 0.95f),
                endColor = floatArrayOf(0.14f, 0.88f, 0.96f, 0.0f),
                startScaleX = 0.22f,
                startScaleY = 0.22f,
                endScaleX = 0.06f,
                endScaleY = 0.06f,
                startGlow = 0.5f,
                endGlow = 0.15f,
                blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
                blendFuncDest = ParticleParams.BF_ONE,
            )

            RIBBON_TRAIL -> ParticleParams(
                partFlags = 0L,
                pattern = ParticleParams.PATTERN_DROP,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0f,
                outerAngle = 0f,
                burstRate = 0.03f,
                burstRadius = 0f,
                burstSpeedMin = 0f,
                burstSpeedMax = 0f,
                burstPartCount = 1,
                angularVelocity = Vec3.ZERO,
                partAcceleration = Vec3(0f, 0f, 0.4f),
                textureId = ZERO_UUID,
                targetId = ZERO_UUID,
                dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                    ParticleParams.FLAG_INTERP_SCALE or
                    ParticleParams.FLAG_EMISSIVE or
                    ParticleParams.FLAG_RIBBON or
                    ParticleParams.FLAG_FOLLOW_SRC or
                    ParticleParams.FLAG_GLOW_EXT,
                partMaxAge = 2.0f,
                startColor = floatArrayOf(0.13f, 0.83f, 0.93f, 0.95f),
                endColor = floatArrayOf(0.92f, 0.28f, 0.78f, 0.0f),
                startScaleX = 0.24f,
                startScaleY = 0.24f,
                endScaleX = 0.04f,
                endScaleY = 0.04f,
                startGlow = 0.4f,
                endGlow = 0.0f,
                blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
                blendFuncDest = ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
            )
        },
    )

    companion object {
        val ZERO_UUID: UUID = UUID(0L, 0L)
    }
}

/**
 * Second Life / OpenSimulator PSBlock clamping helpers enforcing fixed-point wire ranges
 * defined in [ParticleParams.encode] and LSL `llParticleSystem` limits.
 */
object ParticleParamsClamping {
    const val MIN_MAX_AGE = 0f
    const val MAX_MAX_AGE = 255.996f
    const val MIN_PART_MAX_AGE = 0.1f
    const val MAX_PART_MAX_AGE = 30.0f
    const val MIN_BURST_RATE = 0.0f
    const val MAX_BURST_RATE = 255.996f
    const val MIN_BURST_RADIUS = 0.0f
    const val MAX_BURST_RADIUS = 50.0f
    const val MIN_BURST_SPEED = 0.0f
    const val MAX_BURST_SPEED = 255.996f
    const val MIN_BURST_COUNT = 0
    const val MAX_BURST_COUNT = 255
    const val MIN_ANGLE = 0.0f
    const val MAX_ANGLE = PI.toFloat()
    const val MIN_SCALE = 0.03125f
    const val MAX_SCALE = 4.0f
    const val MIN_ACCEL = -100.0f
    const val MAX_ACCEL = 100.0f
    const val MIN_OMEGA = -256.0f
    const val MAX_OMEGA = 255.992f
    const val MIN_COLOR = 0.0f
    const val MAX_COLOR = 1.0f
    const val MIN_GLOW = 0.0f
    const val MAX_GLOW = 1.0f

    val VALID_PATTERNS: IntArray = intArrayOf(
        ParticleParams.PATTERN_DROP,
        ParticleParams.PATTERN_EXPLODE,
        ParticleParams.PATTERN_ANGLE,
        ParticleParams.PATTERN_ANGLE_CONE,
        ParticleParams.PATTERN_ANGLE_CONE_EMPTY,
    )

    val VALID_BLEND_FUNCS: IntArray = intArrayOf(
        ParticleParams.BF_ONE,
        ParticleParams.BF_ZERO,
        ParticleParams.BF_DEST_COLOR,
        ParticleParams.BF_SOURCE_COLOR,
        ParticleParams.BF_ONE_MINUS_DEST_COLOR,
        ParticleParams.BF_ONE_MINUS_SOURCE_COLOR,
        ParticleParams.BF_SOURCE_ALPHA,
        ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
    )

    fun sanitizePattern(pattern: Int): Int = if (pattern in VALID_PATTERNS) {
        pattern
    } else {
        ParticleParams.PATTERN_EXPLODE
    }

    private fun safeClamp(value: Float, min: Float, max: Float, fallback: Float = min): Float = if (value.isFinite()) value.coerceIn(min, max) else fallback

    private fun clampRgba(raw: FloatArray): FloatArray = FloatArray(4) { i ->
        safeClamp(raw.getOrElse(i) { 1f }, MIN_COLOR, MAX_COLOR, fallback = 1f)
    }

    fun clamp(params: ParticleParams): ParticleParams {
        val speedMin = safeClamp(params.burstSpeedMin, MIN_BURST_SPEED, MAX_BURST_SPEED)
        val speedMax = safeClamp(params.burstSpeedMax, speedMin, MAX_BURST_SPEED, fallback = speedMin)
        val startGlow = safeClamp(params.startGlow, MIN_GLOW, MAX_GLOW)
        val endGlow = safeClamp(params.endGlow, MIN_GLOW, MAX_GLOW)
        val blendSrc = ParticleParams.sanitizeBlendFunc(
            params.blendFuncSource,
            ParticleParams.BF_SOURCE_ALPHA,
        )
        val blendDst = ParticleParams.sanitizeBlendFunc(
            params.blendFuncDest,
            ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
        )
        val hasGlow = startGlow > 0f || endGlow > 0f
        val hasBlend = blendSrc != ParticleParams.BF_SOURCE_ALPHA ||
            blendDst != ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA
        var flags = params.dataFlags and (
            ParticleParams.FLAG_INTERP_COLOR or
                ParticleParams.FLAG_INTERP_SCALE or
                ParticleParams.FLAG_BOUNCE or
                ParticleParams.FLAG_WIND or
                ParticleParams.FLAG_FOLLOW_SRC or
                ParticleParams.FLAG_FOLLOW_VELOCITY or
                ParticleParams.FLAG_TARGET_POS or
                ParticleParams.FLAG_TARGET_LINEAR or
                ParticleParams.FLAG_EMISSIVE or
                ParticleParams.FLAG_RIBBON
            )
        if (hasGlow) flags = flags or ParticleParams.FLAG_GLOW_EXT
        if (hasBlend) flags = flags or ParticleParams.FLAG_BLEND_EXT

        return params.copy(
            partFlags = params.partFlags and 0xFFFF_FFFFL,
            pattern = sanitizePattern(params.pattern),
            maxAge = safeClamp(params.maxAge, MIN_MAX_AGE, MAX_MAX_AGE),
            startAge = safeClamp(params.startAge, MIN_MAX_AGE, MAX_MAX_AGE),
            innerAngle = safeClamp(params.innerAngle, MIN_ANGLE, MAX_ANGLE),
            outerAngle = safeClamp(params.outerAngle, MIN_ANGLE, MAX_ANGLE),
            burstRate = safeClamp(params.burstRate, MIN_BURST_RATE, MAX_BURST_RATE),
            burstRadius = safeClamp(params.burstRadius, MIN_BURST_RADIUS, MAX_BURST_RADIUS),
            burstSpeedMin = speedMin,
            burstSpeedMax = speedMax,
            burstPartCount = params.burstPartCount.coerceIn(MIN_BURST_COUNT, MAX_BURST_COUNT),
            angularVelocity = Vec3(
                x = safeClamp(params.angularVelocity.x, MIN_OMEGA, MAX_OMEGA, fallback = 0f),
                y = safeClamp(params.angularVelocity.y, MIN_OMEGA, MAX_OMEGA, fallback = 0f),
                z = safeClamp(params.angularVelocity.z, MIN_OMEGA, MAX_OMEGA, fallback = 0f),
            ),
            partAcceleration = Vec3(
                x = safeClamp(params.partAcceleration.x, MIN_ACCEL, MAX_ACCEL, fallback = 0f),
                y = safeClamp(params.partAcceleration.y, MIN_ACCEL, MAX_ACCEL, fallback = 0f),
                z = safeClamp(params.partAcceleration.z, MIN_ACCEL, MAX_ACCEL, fallback = 0f),
            ),
            dataFlags = flags,
            partMaxAge = safeClamp(params.partMaxAge, MIN_PART_MAX_AGE, MAX_PART_MAX_AGE, fallback = 1.0f),
            startColor = clampRgba(params.startColor),
            endColor = clampRgba(params.endColor),
            startScaleX = safeClamp(params.startScaleX, MIN_SCALE, MAX_SCALE, fallback = 0.25f),
            startScaleY = safeClamp(params.startScaleY, MIN_SCALE, MAX_SCALE, fallback = 0.25f),
            endScaleX = safeClamp(params.endScaleX, MIN_SCALE, MAX_SCALE, fallback = 0.25f),
            endScaleY = safeClamp(params.endScaleY, MIN_SCALE, MAX_SCALE, fallback = 0.25f),
            startGlow = startGlow,
            endGlow = endGlow,
            blendFuncSource = blendSrc,
            blendFuncDest = blendDst,
        )
    }
}
