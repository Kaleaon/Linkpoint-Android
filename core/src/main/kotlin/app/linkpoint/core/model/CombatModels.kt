package app.linkpoint.core.model

import app.linkpoint.core.llsd.asLlsdMap

/**
 * Second Life Combat 2.0 `combat_on_death` action values posted to `DispatchRegionInfo`.
 * Matches official Second Life Viewer `llfloatercombatsettings.cpp` and `floater_combat_settings.xml`.
 */
enum class CombatDeathAction(val code: Int) {
    TELEPORT_HOME(0),
    TELEPORT_TELEHUB(1),
    STAY_IN_PLACE(2),
    ;

    companion object {
        fun fromCode(code: Int): CombatDeathAction = entries.firstOrNull { it.code == code } ?: TELEPORT_HOME
    }
}

/** Bitmask constants for Second Life Combat 2.0 `combat_flags` posted to `DispatchRegionInfo`. */
object CombatRegionFlags {
    const val ALLOW_DAMAGE_ADJUSTMENTS: Int = 1 shl 0
    const val RESTORE_HEALTH_ON_DEATH: Int = 1 shl 1
    const val RESTRICT_COMBAT_LOG: Int = 1 shl 2

    fun toBitmask(
        allowDamageAdjustments: Boolean,
        restoreHealthOnDeath: Boolean,
        restrictCombatLog: Boolean,
    ): Int {
        var mask = 0
        if (allowDamageAdjustments) mask = mask or ALLOW_DAMAGE_ADJUSTMENTS
        if (restoreHealthOnDeath) mask = mask or RESTORE_HEALTH_ON_DEATH
        if (restrictCombatLog) mask = mask or RESTRICT_COMBAT_LOG
        return mask
    }
}

/** Validation outcome for Combat 2.0 numeric region settings inputs. */
enum class CombatSettingsValidationError {
    DPS_THROTTLE_OUT_OF_RANGE,
    DAMAGE_LIMIT_OUT_OF_RANGE,
    HPS_REGEN_OUT_OF_RANGE,
    INVULN_TIME_OUT_OF_RANGE,
}

/**
 * Combat 2.0 region settings read from simulator responses and posted to `DispatchRegionInfo`.
 * On regions without `DispatchRegionInfo` (OpenSim / legacy regions), [supportsCombat2] is false
 * and updates fall back to legacy `EstateOwnerMessage("setregioninfo")` with [allowDamage].
 */
data class RegionCombatSettings(
    val allowDamage: Boolean = false,
    val restrictCombatLog: Boolean = false,
    val allowDamageAdjustments: Boolean = false,
    val restoreHealthOnDeath: Boolean = false,
    val onDeathAction: CombatDeathAction = CombatDeathAction.TELEPORT_HOME,
    val dpsThrottle: Float = 0f,
    val damageLimit: Float = 100f,
    val hpsRegenRate: Float = 0f,
    val invulnerabilityTimeSeconds: Float = 0f,
    val supportsCombat2: Boolean = false,
    val loaded: Boolean = false,
) {
    val combatFlags: Int
        get() = CombatRegionFlags.toBitmask(
            allowDamageAdjustments = allowDamageAdjustments,
            restoreHealthOnDeath = restoreHealthOnDeath,
            restrictCombatLog = restrictCombatLog,
        )

    /** Serializes all Combat 2.0 parameters for an HTTP POST to `DispatchRegionInfo`. */
    fun toDispatchRegionInfoLlsd(): Map<String, Any> = linkedMapOf(
        "allow_damage" to allowDamage,
        "combat_flags" to combatFlags,
        "combat_on_death" to onDeathAction.code,
        "combat_dps_throttle" to dpsThrottle.coerceIn(MIN_DPS_THROTTLE, MAX_DPS_THROTTLE).toDouble(),
        "combat_damage_limit" to damageLimit.coerceIn(MIN_DAMAGE_LIMIT, MAX_DAMAGE_LIMIT).toDouble(),
        "combat_hps_rate" to hpsRegenRate.coerceIn(MIN_HPS_REGEN_RATE, MAX_HPS_REGEN_RATE).toDouble(),
        "combat_invuln_time" to invulnerabilityTimeSeconds.coerceIn(MIN_INVULN_TIME_SECONDS, MAX_INVULN_TIME_SECONDS).toDouble(),
    )

    companion object {
        const val MIN_DPS_THROTTLE: Float = 0f
        const val MAX_DPS_THROTTLE: Float = 10_000f
        const val MIN_DAMAGE_LIMIT: Float = 0f
        const val MAX_DAMAGE_LIMIT: Float = 10_000f
        const val MIN_HPS_REGEN_RATE: Float = 0f
        const val MAX_HPS_REGEN_RATE: Float = 100f
        const val MIN_INVULN_TIME_SECONDS: Float = 0f
        const val MAX_INVULN_TIME_SECONDS: Float = 300f

        fun validateNumericValues(
            dpsThrottle: Float?,
            damageLimit: Float?,
            hpsRegenRate: Float?,
            invulnerabilityTimeSeconds: Float?,
        ): List<CombatSettingsValidationError> {
            val errors = ArrayList<CombatSettingsValidationError>(4)
            if (dpsThrottle == null || !dpsThrottle.isFinite() || dpsThrottle < MIN_DPS_THROTTLE || dpsThrottle > MAX_DPS_THROTTLE) {
                errors += CombatSettingsValidationError.DPS_THROTTLE_OUT_OF_RANGE
            }
            if (damageLimit == null || !damageLimit.isFinite() || damageLimit < MIN_DAMAGE_LIMIT || damageLimit > MAX_DAMAGE_LIMIT) {
                errors += CombatSettingsValidationError.DAMAGE_LIMIT_OUT_OF_RANGE
            }
            if (hpsRegenRate == null || !hpsRegenRate.isFinite() || hpsRegenRate < MIN_HPS_REGEN_RATE || hpsRegenRate > MAX_HPS_REGEN_RATE) {
                errors += CombatSettingsValidationError.HPS_REGEN_OUT_OF_RANGE
            }
            if (
                invulnerabilityTimeSeconds == null ||
                !invulnerabilityTimeSeconds.isFinite() ||
                invulnerabilityTimeSeconds < MIN_INVULN_TIME_SECONDS ||
                invulnerabilityTimeSeconds > MAX_INVULN_TIME_SECONDS
            ) {
                errors += CombatSettingsValidationError.INVULN_TIME_OUT_OF_RANGE
            }
            return errors
        }

        /** Parses Combat 2.0 region settings from a `DispatchRegionInfo` or `SimulatorFeatures` LLSD map. */
        fun fromLlsd(
            raw: Map<String, Any?>,
            fallbackAllowDamage: Boolean = false,
            supportsCombat2: Boolean = true,
        ): RegionCombatSettings {
            val map = raw["combat_settings"].asLlsdMap() ?: raw
            val allowDamage = (map["allow_damage"] as? Boolean) ?: fallbackAllowDamage
            val flags = (map["combat_flags"] as? Number)?.toInt() ?: 0
            val onDeathCode = (map["combat_on_death"] as? Number)?.toInt() ?: CombatDeathAction.TELEPORT_HOME.code
            val dpsThrottle = (map["combat_dps_throttle"] as? Number)?.toFloat()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(MIN_DPS_THROTTLE, MAX_DPS_THROTTLE)
                ?: 0f
            val damageLimit = (map["combat_damage_limit"] as? Number)?.toFloat()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(MIN_DAMAGE_LIMIT, MAX_DAMAGE_LIMIT)
                ?: 100f
            val hpsRegenRate = (map["combat_hps_rate"] as? Number)?.toFloat()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(MIN_HPS_REGEN_RATE, MAX_HPS_REGEN_RATE)
                ?: 0f
            val invulnTime = (map["combat_invuln_time"] as? Number)?.toFloat()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(MIN_INVULN_TIME_SECONDS, MAX_INVULN_TIME_SECONDS)
                ?: 0f
            return RegionCombatSettings(
                allowDamage = allowDamage,
                restrictCombatLog = (flags and CombatRegionFlags.RESTRICT_COMBAT_LOG) != 0,
                allowDamageAdjustments = (flags and CombatRegionFlags.ALLOW_DAMAGE_ADJUSTMENTS) != 0,
                restoreHealthOnDeath = (flags and CombatRegionFlags.RESTORE_HEALTH_ON_DEATH) != 0,
                onDeathAction = CombatDeathAction.fromCode(onDeathCode),
                dpsThrottle = dpsThrottle,
                damageLimit = damageLimit,
                hpsRegenRate = hpsRegenRate,
                invulnerabilityTimeSeconds = invulnTime,
                supportsCombat2 = supportsCombat2,
                loaded = true,
            )
        }
    }
}

/** Category of an in-memory combat log entry. */
enum class CombatLogEventKind {
    DAMAGE,
    HEAL,
    COLLISION,
    DEATH,
    RESET,
}

/** One bounded in-memory combat log entry displayed in the Combat Status sheet. */
data class CombatLogEntry(
    val id: Long,
    val timestampMs: Long,
    val kind: CombatLogEventKind,
    val deltaHealth: Float,
    val resultingHealth: Float,
    val sourceName: String? = null,
    val detail: String = "",
    val collisionType: MeanCollisionType? = null,
)

/** Emitted when simulator `HealthMessage` reports a reduction in avatar health. */
data class HealthDropEvent(
    val previousHealth: Float,
    val newHealth: Float,
    val dropAmount: Float,
    val timestampMs: Long,
)
