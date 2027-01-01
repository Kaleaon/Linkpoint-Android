package app.linkpoint.viewer.world

/**
 * Continuous thermal headroom tier derived from `PowerManager.getThermalHeadroom(10)` (API 30+)
 * and `PowerManager.currentThermalStatus` (API 29+).
 */
enum class ThermalHeadroomTier {
    /** Headroom `< 0.75f` (or unavailable): full quality and target refresh rate. */
    NORMAL,

    /** Headroom in `0.75f..<0.90f`: step down dynamic resolution ceiling by 10% and cap optional post-FX. */
    PRE_THROTTLE,

    /** Headroom `>= 0.90f` or `THERMAL_STATUS_MODERATE`+: engage full thermal protection (FPS step-down + reduced scale). */
    THROTTLED,
}

/**
 * Graded thermal pressure level consumed by `AdaptiveFrameGovernor`
 * to step down GPU workloads proactively before OS throttling starts.
 */
enum class ThermalPressure {
    NONE,
    ELEVATED,
    THROTTLING,
}

/**
 * Android Game Dashboard / `GameManager` mode snapshot (API 31+), mapped to a pure-Kotlin enum
 * so frame pacing and render resolution policies remain JVM-testable.
 */
enum class AndroidGameMode(
    val key: String,
) {
    /** API < 31 or `GameManager.GAME_MODE_UNSUPPORTED`. */
    UNSUPPORTED(key = "unsupported"),

    /** `GameManager.GAME_MODE_STANDARD` — balanced default behavior. */
    STANDARD(key = "standard"),

    /** `GameManager.GAME_MODE_PERFORMANCE` — favors native refresh rate unless thermally constrained. */
    PERFORMANCE(key = "performance"),

    /** `GameManager.GAME_MODE_BATTERY` — enforces 30 FPS eco pacing and resolution caps. */
    BATTERY(key = "battery"),

    /** `GameManager.GAME_MODE_CUSTOM` (API 34+) — user-customized Game Dashboard profile. */
    CUSTOM(key = "custom"),
    ;

    companion object {
        const val PLATFORM_MODE_UNSUPPORTED = 0
        const val PLATFORM_MODE_STANDARD = 1
        const val PLATFORM_MODE_PERFORMANCE = 2
        const val PLATFORM_MODE_BATTERY = 3
        const val PLATFORM_MODE_CUSTOM = 4

        fun fromPlatformMode(platformMode: Int): AndroidGameMode = when (platformMode) {
            PLATFORM_MODE_STANDARD -> STANDARD
            PLATFORM_MODE_PERFORMANCE -> PERFORMANCE
            PLATFORM_MODE_BATTERY -> BATTERY
            PLATFORM_MODE_CUSTOM -> CUSTOM
            else -> UNSUPPORTED
        }
    }
}

/**
 * Snapshot of current device power and thermal conditions used by `AdaptiveVSyncController`
 * and `UiEffectsPolicy`.
 */
data class DevicePowerState(
    val isCharging: Boolean = false,
    val batteryPercent: Int = 100,
    val osPowerSaveMode: Boolean = false,
    val thermalThrottling: Boolean = false,
    val isSevereThermal: Boolean = false,
    val appBatterySaver: Boolean = false,
    val inPictureInPicture: Boolean = false,
    val thermalHeadroom: Float? = null,
    val gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
) {
    /** Validated thermal headroom forecast (`>= 0f`, finite), or `null` when unavailable/invalid. */
    val sanitizedThermalHeadroom: Float?
        get() = sanitizeThermalHeadroom(thermalHeadroom)

    /** Continuous thermal headroom tier combining OS thermal status and proactive headroom forecasting. */
    val thermalTier: ThermalHeadroomTier
        get() {
            if (thermalThrottling) return ThermalHeadroomTier.THROTTLED
            val headroom = sanitizedThermalHeadroom ?: return ThermalHeadroomTier.NORMAL
            return when {
                headroom >= THERMAL_HEADROOM_CRITICAL_THRESHOLD -> ThermalHeadroomTier.THROTTLED
                headroom >= THERMAL_HEADROOM_WARN_THRESHOLD -> ThermalHeadroomTier.PRE_THROTTLE
                else -> ThermalHeadroomTier.NORMAL
            }
        }

    /** Graded thermal pressure level derived from thermal headroom and OS thermal status. */
    val thermalPressure: ThermalPressure
        get() = when (thermalTier) {
            ThermalHeadroomTier.NORMAL -> ThermalPressure.NONE
            ThermalHeadroomTier.PRE_THROTTLE -> ThermalPressure.ELEVATED
            ThermalHeadroomTier.THROTTLED -> ThermalPressure.THROTTLING
        }

    /** True when headroom `>= 0.90f` or `THERMAL_STATUS_MODERATE`+ engages full thermal protection. */
    val isThermalProtectionActive: Boolean
        get() = thermalTier == ThermalHeadroomTier.THROTTLED

    /** True when headroom is in `0.75f..<0.90f`, triggering proactive resolution/post-FX step-down. */
    val isThermalPreThrottle: Boolean
        get() = thermalTier == ThermalHeadroomTier.PRE_THROTTLE

    /** True when Android Game Dashboard selected `GAME_MODE_BATTERY`. */
    val isGameModeBattery: Boolean
        get() = gameMode == AndroidGameMode.BATTERY

    /** True when Android Game Dashboard selected `GAME_MODE_PERFORMANCE`. */
    val isGameModePerformance: Boolean
        get() = gameMode == AndroidGameMode.PERFORMANCE

    /** True when in-app Battery Saver, OS Battery Saver, or Android Game Mode Battery is active. */
    val effectiveBatterySaver: Boolean
        get() = appBatterySaver || osPowerSaveMode || isGameModeBattery

    /** True when [settingBatterySaver] or [effectiveBatterySaver] is active. */
    fun isEffectiveBatterySaver(settingBatterySaver: Boolean = false): Boolean = settingBatterySaver || effectiveBatterySaver

    /** True when running unplugged with low battery (1..20%). */
    val isLowUnpluggedBattery: Boolean
        get() = !isCharging && batteryPercent in 1..LOW_BATTERY_THRESHOLD_PERCENT

    /** True when OS/app power saving, Game Mode Battery, PiP mode, thermal pressure, or low unplugged battery warrants 30 FPS eco pacing. */
    val isPowerConstrained: Boolean
        get() = effectiveBatterySaver ||
            inPictureInPicture ||
            isThermalProtectionActive ||
            isLowUnpluggedBattery

    /** True when running unplugged on normal battery without thermal or power-save pressure. */
    val isUnpluggedNormal: Boolean
        get() = !isCharging && !isPowerConstrained

    companion object {
        const val LOW_BATTERY_THRESHOLD_PERCENT = 20
        const val MODERATE_BATTERY_THRESHOLD_PERCENT = 40
        const val THERMAL_HEADROOM_WARN_THRESHOLD = 0.75f
        const val THERMAL_HEADROOM_CRITICAL_THRESHOLD = 0.90f

        fun sanitizeThermalHeadroom(raw: Float?): Float? = if (raw == null || raw.isNaN() || raw.isInfinite() || raw < 0f) null else raw
    }
}
