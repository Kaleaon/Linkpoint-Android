package app.linkpoint.core.scene

import java.util.Locale
import java.util.UUID

/**
 * Playback mode for a Build Studio spatial sound emitter script.
 *
 * Maps directly to the corresponding Second Life / OpenSimulator LSL sound functions:
 * - [LOOP]: `llLoopSound`
 * - [SYNC_MASTER]: `llLoopSoundMaster`
 * - [SYNC_SLAVE]: `llLoopSoundSlave`
 * - [TRIGGER_LIMITED]: `llTriggerSoundLimited`
 */
enum class SoundEmitterMode {
    LOOP,
    SYNC_MASTER,
    SYNC_SLAVE,
    TRIGGER_LIMITED,
}

/**
 * LSL event trigger condition under which the generated sound emitter script fires.
 */
enum class SoundTriggerCondition {
    STATE_ENTRY,
    TOUCH_START,
    COLLISION_START,
    ON_REZ,
}

/**
 * Quick-start soundscape authoring presets for Build Studio's Sound tab.
 */
enum class SoundEmitterPreset(
    val gain: Float,
    val mode: SoundEmitterMode,
    val radius: Float,
    val triggerCondition: SoundTriggerCondition,
) {
    AMBIENT_RAIN(
        gain = 0.65f,
        mode = SoundEmitterMode.LOOP,
        radius = 12f,
        triggerCondition = SoundTriggerCondition.STATE_ENTRY,
    ),
    FIREPLACE(
        gain = 0.75f,
        mode = SoundEmitterMode.LOOP,
        radius = 6f,
        triggerCondition = SoundTriggerCondition.STATE_ENTRY,
    ),
    SYNC_MASTER_SPEAKER(
        gain = 0.9f,
        mode = SoundEmitterMode.SYNC_MASTER,
        radius = 20f,
        triggerCondition = SoundTriggerCondition.STATE_ENTRY,
    ),
    SYNC_SLAVE_SPEAKER(
        gain = 0.9f,
        mode = SoundEmitterMode.SYNC_SLAVE,
        radius = 20f,
        triggerCondition = SoundTriggerCondition.STATE_ENTRY,
    ),
    PROXIMITY_CHIME(
        gain = 0.8f,
        mode = SoundEmitterMode.TRIGGER_LIMITED,
        radius = 8f,
        triggerCondition = SoundTriggerCondition.TOUCH_START,
    ),
    ;

    fun toParams(soundId: UUID = SoundEmitterParams.ZERO_UUID): SoundEmitterParams = SoundEmitterParams(
        soundId = soundId,
        gain = gain,
        mode = mode,
        radius = radius,
        triggerCondition = triggerCondition,
    )
}

/**
 * Transient viewport preview override for a prim's `llSetSoundRadius` cube bounds while editing
 * in Build Studio's Sound tab.
 */
data class SoundRadiusPreviewOverride(
    val localId: Long,
    val radiusMeters: Float,
)

/**
 * Authoring parameters for a spatial sound emitter prim in Build Studio.
 *
 * - [soundId]: Sound asset UUID (`ZERO_UUID` resolves to the first sound in prim inventory in LSL).
 * - [gain]: Volume in `0.0..1.0`.
 * - [mode]: LSL playback mode (`llLoopSound`, `llLoopSoundMaster`, `llLoopSoundSlave`, `llTriggerSoundLimited`).
 * - [radius]: Half-width of the `llSetSoundRadius` cube in metres (`0.0` = unlimited).
 * - [triggerCondition]: LSL event handler that invokes playback.
 */
data class SoundEmitterParams(
    val soundId: UUID = ZERO_UUID,
    val gain: Float = DEFAULT_GAIN,
    val mode: SoundEmitterMode = SoundEmitterMode.LOOP,
    val radius: Float = DEFAULT_RADIUS_METERS,
    val triggerCondition: SoundTriggerCondition = SoundTriggerCondition.STATE_ENTRY,
) {
    /** Returns a copy with [gain] clamped to `0.0..1.0` and [radius] validated non-negative (`0.0..MAX_RADIUS_METERS`). */
    fun sanitized(): SoundEmitterParams = copy(
        gain = clampGain(gain),
        radius = clampRadius(radius),
    )

    /** Converts [mode] into the corresponding [SoundFlags] bitmask for local preview or offline prim state. */
    fun toSoundFlags(): Int = when (mode) {
        SoundEmitterMode.LOOP -> SoundFlags.LOOP
        SoundEmitterMode.SYNC_MASTER -> SoundFlags.LOOP or SoundFlags.SYNC_MASTER
        SoundEmitterMode.SYNC_SLAVE -> SoundFlags.LOOP or SoundFlags.SYNC_SLAVE
        SoundEmitterMode.TRIGGER_LIMITED -> 0
    }

    /** Converts these sanitized authoring parameters into an [ObjectSound] snapshot. */
    fun toObjectSound(ownerId: UUID? = null): ObjectSound {
        val clean = sanitized()
        return ObjectSound(
            soundId = clean.soundId,
            gain = clean.gain,
            flags = clean.toSoundFlags(),
            radius = clean.radius,
            ownerId = ownerId,
        )
    }

    companion object {
        val ZERO_UUID: UUID = UUID(0L, 0L)
        const val MIN_GAIN: Float = 0f
        const val MAX_GAIN: Float = 1f
        const val DEFAULT_GAIN: Float = 0.8f
        const val MIN_RADIUS_METERS: Float = 0f
        const val MAX_RADIUS_METERS: Float = 256f
        const val DEFAULT_RADIUS_METERS: Float = 10f
        const val DEFAULT_LIMITED_RADIUS_METERS: Float = 10f

        fun clampGain(value: Float): Float = if (value.isFinite()) {
            value.coerceIn(MIN_GAIN, MAX_GAIN)
        } else {
            MIN_GAIN
        }

        fun clampRadius(value: Float): Float = if (value.isFinite()) {
            value.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
        } else {
            MIN_RADIUS_METERS
        }

        /** Pre-populates [SoundEmitterParams] from an existing prim's [ObjectSound] state. */
        fun fromObjectSound(sound: ObjectSound): SoundEmitterParams {
            val mode = when {
                sound.isSyncMaster -> SoundEmitterMode.SYNC_MASTER
                sound.isSyncSlave -> SoundEmitterMode.SYNC_SLAVE
                sound.loops -> SoundEmitterMode.LOOP
                else -> SoundEmitterMode.TRIGGER_LIMITED
            }
            return SoundEmitterParams(
                soundId = sound.soundId,
                gain = clampGain(sound.gain),
                mode = mode,
                radius = clampRadius(sound.radius),
                triggerCondition = SoundTriggerCondition.STATE_ENTRY,
            )
        }
    }
}

/**
 * Pure-Kotlin generator that converts [SoundEmitterParams] into a valid, compilable Second Life /
 * OpenSimulator LSL sound emitter script with `llSetSoundRadius`.
 */
object SoundEmitterLslGenerator {
    /**
     * Generates a complete runnable LSL script for [params], clamping gain to `0.0..1.0` and
     * validating non-negative radius values before formatting with [Locale.ROOT].
     */
    fun generate(params: SoundEmitterParams): String {
        val clean = params.sanitized()
        val gainLiteral = formatFloat(clean.gain)
        val radiusLiteral = formatFloat(clean.radius)
        val soundExpr = if (clean.soundId == SoundEmitterParams.ZERO_UUID) {
            "llGetInventoryName(INVENTORY_SOUND, 0)"
        } else {
            "\"${clean.soundId}\""
        }

        val playbackLines = buildPlaybackLines(
            mode = clean.mode,
            soundExpr = soundExpr,
            gainLiteral = gainLiteral,
            radius = clean.radius,
        )

        return buildString {
            val _ = appendLine("// Generated by Linkpoint Build Studio")
            val _ = appendLine("default")
            val _ = appendLine("{")
            when (clean.triggerCondition) {
                SoundTriggerCondition.STATE_ENTRY -> {
                    val _ = appendLine("    state_entry()")
                    val _ = appendLine("    {")
                    val _ = appendLine("        llSetSoundRadius($radiusLiteral);")
                    for (line in playbackLines) {
                        val _ = appendLine("        $line")
                    }
                    val _ = appendLine("    }")
                }

                SoundTriggerCondition.TOUCH_START -> {
                    val _ = appendLine("    state_entry()")
                    val _ = appendLine("    {")
                    val _ = appendLine("        llSetSoundRadius($radiusLiteral);")
                    val _ = appendLine("    }")
                    val _ = appendLine()
                    val _ = appendLine("    touch_start(integer total_number)")
                    val _ = appendLine("    {")
                    for (line in playbackLines) {
                        val _ = appendLine("        $line")
                    }
                    val _ = appendLine("    }")
                }

                SoundTriggerCondition.COLLISION_START -> {
                    val _ = appendLine("    state_entry()")
                    val _ = appendLine("    {")
                    val _ = appendLine("        llSetSoundRadius($radiusLiteral);")
                    val _ = appendLine("    }")
                    val _ = appendLine()
                    val _ = appendLine("    collision_start(integer total_number)")
                    val _ = appendLine("    {")
                    for (line in playbackLines) {
                        val _ = appendLine("        $line")
                    }
                    val _ = appendLine("    }")
                }

                SoundTriggerCondition.ON_REZ -> {
                    val _ = appendLine("    state_entry()")
                    val _ = appendLine("    {")
                    val _ = appendLine("        llSetSoundRadius($radiusLiteral);")
                    val _ = appendLine("    }")
                    val _ = appendLine()
                    val _ = appendLine("    on_rez(integer start_param)")
                    val _ = appendLine("    {")
                    val _ = appendLine("        llSetSoundRadius($radiusLiteral);")
                    for (line in playbackLines) {
                        val _ = appendLine("        $line")
                    }
                    val _ = appendLine("    }")
                }
            }
            val _ = appendLine("}")
        }
    }

    private fun buildPlaybackLines(
        mode: SoundEmitterMode,
        soundExpr: String,
        gainLiteral: String,
        radius: Float,
    ): List<String> = when (mode) {
        SoundEmitterMode.LOOP -> listOf("llLoopSound($soundExpr, $gainLiteral);")

        SoundEmitterMode.SYNC_MASTER -> listOf("llLoopSoundMaster($soundExpr, $gainLiteral);")

        SoundEmitterMode.SYNC_SLAVE -> listOf("llLoopSoundSlave($soundExpr, $gainLiteral);")

        SoundEmitterMode.TRIGGER_LIMITED -> {
            val effectiveHalf = if (radius > 0f) radius else SoundEmitterParams.DEFAULT_LIMITED_RADIUS_METERS
            val halfLiteral = formatFloat(effectiveHalf)
            listOf(
                "vector pos = llGetPos();",
                "vector half = <$halfLiteral, $halfLiteral, $halfLiteral>;",
                "llTriggerSoundLimited($soundExpr, $gainLiteral, pos + half, pos - half);",
            )
        }
    }

    private fun formatFloat(value: Float): String {
        val safe = if (value.isFinite()) value else 0f
        val formatted = String.format(Locale.ROOT, "%.4f", safe)
        val trimmed = formatted.trimEnd('0')
        return if (trimmed.endsWith('.')) "${trimmed}0" else trimmed
    }
}
