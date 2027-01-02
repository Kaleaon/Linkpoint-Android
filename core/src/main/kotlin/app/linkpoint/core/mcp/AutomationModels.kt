package app.linkpoint.core.mcp

import app.linkpoint.core.net.NetworkTransport
import app.linkpoint.core.tools.RegionRatingKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** High-level grouping for [AutomationTriggerType] in the rule editor UI. */
enum class AutomationTriggerCategory {
    LOCATION,
    SOCIAL_CROWD,
    DEVICE,
    SCHEDULE,
}

/** Trigger event categories supported by [AutomationRuleEngine]. */
enum class AutomationTriggerType {
    REGION_ENTER,
    PARCEL_ENTER,
    REGION_MATURITY_ENTER,
    CROWD_COUNT_HIGH,
    CROWD_COUNT_LOW,
    FRIEND_NEARBY,
    FRIEND_ONLINE,
    SCHEDULE_WINDOW_START,
    BATTERY_BELOW,
    BATTERY_AT_LEAST,
    CHARGER_CONNECTED,
    CHARGER_DISCONNECTED,
    BATTERY_SAVER,
    THERMAL_THROTTLE,
    BATTERY_OR_THERMAL,
    APP_BACKGROUND,
    BLUETOOTH_AUDIO_CONNECTED,
    BLUETOOTH_AUDIO_DISCONNECTED,
    NETWORK_WIFI,
    NETWORK_CELLULAR,
    CAR_MODE_CONNECTED,
    CAR_MODE_DISCONNECTED,
    ;

    val category: AutomationTriggerCategory
        get() = when (this) {
            REGION_ENTER, PARCEL_ENTER, REGION_MATURITY_ENTER -> AutomationTriggerCategory.LOCATION

            CROWD_COUNT_HIGH, CROWD_COUNT_LOW, FRIEND_NEARBY, FRIEND_ONLINE -> AutomationTriggerCategory.SOCIAL_CROWD

            SCHEDULE_WINDOW_START -> AutomationTriggerCategory.SCHEDULE

            BATTERY_BELOW,
            BATTERY_AT_LEAST,
            CHARGER_CONNECTED,
            CHARGER_DISCONNECTED,
            BATTERY_SAVER,
            THERMAL_THROTTLE,
            BATTERY_OR_THERMAL,
            APP_BACKGROUND,
            BLUETOOTH_AUDIO_CONNECTED,
            BLUETOOTH_AUDIO_DISCONNECTED,
            NETWORK_WIFI,
            NETWORK_CELLULAR,
            CAR_MODE_CONNECTED,
            CAR_MODE_DISCONNECTED,
            -> AutomationTriggerCategory.DEVICE
        }

    val requiresLocationMatch: Boolean
        get() = this == REGION_ENTER || this == PARCEL_ENTER

    val usesMatchValue: Boolean
        get() = when (this) {
            REGION_ENTER,
            PARCEL_ENTER,
            REGION_MATURITY_ENTER,
            CROWD_COUNT_HIGH,
            CROWD_COUNT_LOW,
            FRIEND_NEARBY,
            FRIEND_ONLINE,
            SCHEDULE_WINDOW_START,
            BATTERY_BELOW,
            BATTERY_AT_LEAST,
            BLUETOOTH_AUDIO_CONNECTED,
            BLUETOOTH_AUDIO_DISCONNECTED,
            -> true

            CHARGER_CONNECTED,
            CHARGER_DISCONNECTED,
            BATTERY_SAVER,
            THERMAL_THROTTLE,
            BATTERY_OR_THERMAL,
            APP_BACKGROUND,
            NETWORK_WIFI,
            NETWORK_CELLULAR,
            CAR_MODE_CONNECTED,
            CAR_MODE_DISCONNECTED,
            -> false
        }

    val blocksTeleportSteps: Boolean
        get() = this == REGION_ENTER || this == PARCEL_ENTER || this == REGION_MATURITY_ENTER

    val defaultDebounceMs: Long
        get() = when (this) {
            REGION_ENTER, PARCEL_ENTER, REGION_MATURITY_ENTER -> DEFAULT_LOCATION_DEBOUNCE_MS

            CROWD_COUNT_HIGH, CROWD_COUNT_LOW -> DEFAULT_CROWD_DEBOUNCE_MS

            FRIEND_NEARBY, FRIEND_ONLINE -> DEFAULT_SOCIAL_DEBOUNCE_MS

            SCHEDULE_WINDOW_START -> DEFAULT_SCHEDULE_DEBOUNCE_MS

            BATTERY_BELOW,
            BATTERY_AT_LEAST,
            CHARGER_CONNECTED,
            CHARGER_DISCONNECTED,
            BATTERY_SAVER,
            THERMAL_THROTTLE,
            BATTERY_OR_THERMAL,
            -> DEFAULT_POWER_DEBOUNCE_MS

            APP_BACKGROUND -> DEFAULT_BACKGROUND_DEBOUNCE_MS

            BLUETOOTH_AUDIO_CONNECTED, BLUETOOTH_AUDIO_DISCONNECTED -> DEFAULT_BLUETOOTH_DEBOUNCE_MS

            NETWORK_WIFI, NETWORK_CELLULAR -> DEFAULT_NETWORK_DEBOUNCE_MS

            CAR_MODE_CONNECTED, CAR_MODE_DISCONNECTED -> DEFAULT_CAR_MODE_DEBOUNCE_MS
        }

    companion object {
        const val DEFAULT_LOCATION_DEBOUNCE_MS: Long = 3_000L
        const val DEFAULT_CROWD_DEBOUNCE_MS: Long = 5_000L
        const val DEFAULT_SOCIAL_DEBOUNCE_MS: Long = 3_000L
        const val DEFAULT_SCHEDULE_DEBOUNCE_MS: Long = 0L
        const val DEFAULT_POWER_DEBOUNCE_MS: Long = 5_000L
        const val DEFAULT_BACKGROUND_DEBOUNCE_MS: Long = 15_000L
        const val DEFAULT_BLUETOOTH_DEBOUNCE_MS: Long = 3_000L
        const val DEFAULT_NETWORK_DEBOUNCE_MS: Long = 5_000L
        const val DEFAULT_CAR_MODE_DEBOUNCE_MS: Long = 3_000L
        const val DEFAULT_COOLDOWN_MS: Long = 60_000L
        const val MIN_DEBOUNCE_MS: Long = 0L
        const val MAX_DEBOUNCE_MS: Long = 120_000L
        const val MIN_COOLDOWN_MS: Long = 5_000L
        const val MAX_COOLDOWN_MS: Long = 3_600_000L
    }
}

/** How multiple guard conditions attached to an [AutomationRule] are combined. */
enum class AutomationConditionMatchMode {
    ALL,
    ANY,
}

/** Typed live-context guard condition evaluated before scheduling and executing an [AutomationRule]. */
enum class AutomationConditionType {
    REGION_NAME,
    PARCEL_NAME,
    REGION_MATURITY,
    CROWD_AT_LEAST,
    CROWD_AT_MOST,
    FRIEND_NEARBY,
    FRIEND_ONLINE,
    LOCAL_SCHEDULE,
    BATTERY_BELOW,
    BATTERY_AT_LEAST,
    CHARGING,
    ON_BATTERY,
    BATTERY_SAVER_ACTIVE,
    THERMAL_THROTTLE_ACTIVE,
    NETWORK_WIFI,
    NETWORK_CELLULAR,
    BLUETOOTH_AUDIO_CONNECTED,
}

/** Single guard condition attached to an [AutomationRule]. */
data class AutomationCondition(
    val type: AutomationConditionType,
    val matchValue: String = "",
) {
    fun sanitized(): AutomationCondition = copy(
        matchValue = matchValue.trim().take(96),
    )
}

/**
 * Local time-of-day schedule window with optional ISO day-of-week filter (`1` = Monday .. `7` = Sunday).
 *
 * Canonical string encoding:
 * - `"20:00-02:00"` (every day, wraps across midnight)
 * - `"20:00-02:00@5,6"` (Friday & Saturday evenings, including after-midnight tail)
 */
data class AutomationScheduleWindow(
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val daysOfWeek: Set<Int> = emptySet(),
) {
    fun isActiveAt(minuteOfDay: Int?, dayOfWeek: Int?): Boolean {
        if (minuteOfDay == null || minuteOfDay !in 0 until MINUTES_PER_DAY) return false
        if (daysOfWeek.isNotEmpty() && (dayOfWeek == null || dayOfWeek !in 1..7)) return false
        if (startMinuteOfDay == endMinuteOfDay) {
            return daysOfWeek.isEmpty() || dayOfWeek in daysOfWeek
        }
        return if (startMinuteOfDay < endMinuteOfDay) {
            minuteOfDay in startMinuteOfDay until endMinuteOfDay &&
                (daysOfWeek.isEmpty() || dayOfWeek in daysOfWeek)
        } else {
            // Overnight window (e.g. 20:00–02:00): post-midnight belongs to the previous day's evening.
            when {
                minuteOfDay >= startMinuteOfDay -> daysOfWeek.isEmpty() || dayOfWeek in daysOfWeek

                minuteOfDay < endMinuteOfDay -> {
                    if (daysOfWeek.isEmpty()) {
                        true
                    } else {
                        val prevDay = if (dayOfWeek == 1) 7 else (dayOfWeek!! - 1)
                        prevDay in daysOfWeek
                    }
                }

                else -> false
            }
        }
    }

    fun format(): String {
        val base = "${formatMinute(startMinuteOfDay)}-${formatMinute(endMinuteOfDay)}"
        if (daysOfWeek.isEmpty()) return base
        val sortedDays = daysOfWeek.filter { it in 1..7 }.sorted().joinToString(",")
        return if (sortedDays.isEmpty()) base else "$base@$sortedDays"
    }

    companion object {
        const val MINUTES_PER_DAY: Int = 24 * 60
        const val DEFAULT_START_MINUTE: Int = 20 * 60
        const val DEFAULT_END_MINUTE: Int = 2 * 60
        const val DEFAULT_ENCODED: String = "20:00-02:00"

        fun formatMinute(minuteOfDay: Int): String {
            val clamped = minuteOfDay.coerceIn(0, MINUTES_PER_DAY - 1)
            val hour = clamped / 60
            val minute = clamped % 60
            return "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"
        }

        fun parseTimeToMinute(raw: String): Int? {
            val parts = raw.trim().split(':')
            if (parts.size != 2) return null
            val hour = parts[0].toIntOrNull() ?: return null
            val minute = parts[1].toIntOrNull() ?: return null
            if (hour !in 0..23 || minute !in 0..59) return null
            return hour * 60 + minute
        }

        fun parse(raw: String): AutomationScheduleWindow? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val atParts = trimmed.split('@', limit = 2)
            val rangePart = atParts[0].trim()
            val sepIdx = rangePart.indexOf('-')
            if (sepIdx <= 0 || sepIdx >= rangePart.lastIndex) return null
            val start = parseTimeToMinute(rangePart.substring(0, sepIdx)) ?: return null
            val end = parseTimeToMinute(rangePart.substring(sepIdx + 1)) ?: return null
            val days = if (atParts.size == 2 && atParts[1].isNotBlank()) {
                val parsed = atParts[1]
                    .split(',')
                    .mapNotNull { token -> token.trim().toIntOrNull()?.takeIf { it in 1..7 } }
                    .toSet()
                if (parsed.isEmpty()) return null
                parsed
            } else {
                emptySet()
            }
            return AutomationScheduleWindow(
                startMinuteOfDay = start,
                endMinuteOfDay = end,
                daysOfWeek = days,
            )
        }
    }
}

/** Parsing and formatting helpers for region maturity filter strings (e.g. `"MODERATE,ADULT"`). */
object AutomationMaturityMatcher {
    val SELECTABLE_TIERS: List<RegionRatingKind> = listOf(
        RegionRatingKind.GENERAL,
        RegionRatingKind.MODERATE,
        RegionRatingKind.ADULT,
    )

    fun parseTiers(raw: String): Set<RegionRatingKind> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptySet()
        return trimmed.split(',', '|', ' ')
            .mapNotNull { token ->
                when (token.trim().uppercase(Locale.ROOT)) {
                    "GENERAL", "PG", "G" -> RegionRatingKind.GENERAL
                    "MODERATE", "MATURE", "M" -> RegionRatingKind.MODERATE
                    "ADULT", "A" -> RegionRatingKind.ADULT
                    else -> null
                }
            }
            .toSet()
    }

    fun formatTiers(tiers: Set<RegionRatingKind>): String = SELECTABLE_TIERS
        .filter { it in tiers }
        .joinToString(",") { it.name }

    fun matches(raw: String, actual: RegionRatingKind): Boolean {
        if (actual !in SELECTABLE_TIERS) return false
        val tiers = parseTiers(raw)
        return tiers.isEmpty() || actual in tiers
    }
}

/** Helpers for encoding/decoding Contact Set targets inside `matchValue`. */
object AutomationContactSetMatch {
    const val CONTACT_SET_PREFIX: String = "contact_set:"

    fun forContactSet(setId: String): String = "$CONTACT_SET_PREFIX${setId.trim()}"

    fun extractContactSetId(matchValue: String): String? {
        val trimmed = matchValue.trim()
        if (!trimmed.startsWith(CONTACT_SET_PREFIX, ignoreCase = true)) return null
        return trimmed.substring(CONTACT_SET_PREFIX.length).trim().takeIf { it.isNotEmpty() }
    }
}

/** Helpers for parsing crowd-count thresholds and computing hysteresis margins. */
object AutomationCrowdThreshold {
    const val MIN_THRESHOLD: Int = 1
    const val MAX_THRESHOLD: Int = 200
    const val DEFAULT_HIGH_THRESHOLD: Int = 20
    const val DEFAULT_LOW_THRESHOLD: Int = 5

    fun parseThreshold(raw: String, defaultValue: Int): Int {
        val parsed = raw.trim().toIntOrNull() ?: defaultValue
        return parsed.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
    }

    /**
     * Hysteresis band preventing oscillating avatar counts near [threshold] from re-firing rules.
     * For thresholds `>= 3`, requires a 2-avatar swing past the threshold to re-arm; for smaller
     * thresholds (`1..2`), requires a 1-avatar swing.
     */
    fun hysteresisMargin(threshold: Int): Int = if (threshold >= 3) 2 else 1
}

/** Helpers for parsing battery percentage thresholds (clamped 5%..95%) and hysteresis margins. */
object AutomationBatteryThreshold {
    const val MIN_PERCENT: Int = 5
    const val MAX_PERCENT: Int = 95
    const val DEFAULT_BELOW_PERCENT: Int = 20
    const val DEFAULT_AT_LEAST_PERCENT: Int = 80
    const val HYSTERESIS_PERCENT: Int = 3
    val PRESET_PERCENTS: List<Int> = listOf(10, 15, 20, 30, 80)

    fun parseThreshold(raw: String, defaultValue: Int): Int {
        val parsed = raw.trim().removeSuffix("%").trim().toIntOrNull() ?: defaultValue
        return parsed.coerceIn(MIN_PERCENT, MAX_PERCENT)
    }
}

/**
 * User-configured binding connecting a live [AutomationTriggerType] transition to a [QuickRoutine].
 */
data class AutomationRule(
    val id: String,
    val name: String,
    val routineId: String,
    val triggerType: AutomationTriggerType,
    val matchValue: String = "",
    val enabled: Boolean = true,
    val debounceMs: Long = triggerType.defaultDebounceMs,
    val cooldownMs: Long = AutomationTriggerType.DEFAULT_COOLDOWN_MS,
    val gridScope: String = "",
    val conditions: List<AutomationCondition> = emptyList(),
    val conditionMatchMode: AutomationConditionMatchMode = AutomationConditionMatchMode.ALL,
    val mirrorToOutboundBridge: Boolean = false,
) {
    fun sanitized(): AutomationRule = copy(
        id = id.trim().take(64).ifBlank { "rule_${System.currentTimeMillis()}" },
        name = name.trim().take(64).ifBlank { "Automation Rule" },
        routineId = routineId.trim().take(64),
        matchValue = matchValue.trim().take(96),
        debounceMs = debounceMs.coerceIn(
            AutomationTriggerType.MIN_DEBOUNCE_MS,
            AutomationTriggerType.MAX_DEBOUNCE_MS,
        ),
        cooldownMs = cooldownMs.coerceIn(
            AutomationTriggerType.MIN_COOLDOWN_MS,
            AutomationTriggerType.MAX_COOLDOWN_MS,
        ),
        gridScope = gridScope.trim().lowercase(Locale.ROOT).take(64),
        conditions = conditions.take(MAX_CONDITIONS).map { it.sanitized() },
    )

    companion object {
        const val MAX_CONDITIONS: Int = 8
    }
}

/**
 * Immutable snapshot of live session, parcel, maturity, crowd, social, schedule, power/thermal,
 * device audio, network transport, and lifecycle context fed into [AutomationRuleEngine].
 */
data class AutomationContextSnapshot(
    val regionName: String? = null,
    val regionHandle: Long? = null,
    val regionMaturity: RegionRatingKind = RegionRatingKind.UNKNOWN,
    val parcelLocalId: Int? = null,
    val parcelName: String? = null,
    val batteryPercent: Int? = null,
    val isCharging: Boolean = false,
    val batterySaverActive: Boolean = false,
    val thermalThrottlingActive: Boolean = false,
    val appInForeground: Boolean = true,
    val gridScope: String? = null,
    val bluetoothAudioConnected: Boolean = false,
    val bluetoothAudioDeviceLabel: String? = null,
    val networkTransport: NetworkTransport = NetworkTransport.NONE,
    val carModeActive: Boolean = false,
    val nearbyAvatarCount: Int = 0,
    val nearbyFriendIds: Set<String> = emptySet(),
    val nearbyFriendNames: Set<String> = emptySet(),
    val onlineFriendIds: Set<String> = emptySet(),
    val onlineFriendNames: Set<String> = emptySet(),
    val nearbyContactSetIds: Set<String> = emptySet(),
    val onlineContactSetIds: Set<String> = emptySet(),
    val nearbyContactSetMemberIds: Map<String, Set<String>> = emptyMap(),
    val onlineContactSetMemberIds: Map<String, Set<String>> = emptyMap(),
    val localMinuteOfDay: Int? = null,
    val localDayOfWeek: Int? = null,
)

/**
 * Supported typed step templates for the Routine Builder UI.
 * Every template compiles to a safe, non-destructive [QuickRoutineStep] executed via [McpCatalog].
 */
enum class AutomationStepKind(val toolName: String) {
    OUTFIT("wear_or_detach_inventory"),
    AO_SET("select_ao_set"),
    EEP_ENVIRONMENT("set_eep_environment"),
    LANDMARK("teleport_to_slurl"),
    PRESENCE("send_social_message"),
    CAMERA("set_camera_preset"),
    WEATHER("set_weather"),
    GRAPHICS("configure_viewer_settings"),
    STOP_MOVEMENT("stop_movement"),
    AVATAR_POSE("apply_avatar_pose"),
    CINEMATIC_LOOK("set_cinematic_look"),
    HUD_TAP("trigger_hud_macro"),
    EXTERNAL_BROADCAST("outbound_external_broadcast"),
    LOCAL_WEBHOOK("outbound_local_webhook"),
    ;

    val isOutboundBridgeStep: Boolean
        get() = this == EXTERNAL_BROADCAST || this == LOCAL_WEBHOOK

    companion object {
        fun fromToolName(toolName: String): AutomationStepKind? = entries.firstOrNull { it.toolName == toolName }

        fun isOutboundStepTool(toolName: String): Boolean = toolName == EXTERNAL_BROADCAST.toolName ||
            toolName == LOCAL_WEBHOOK.toolName
    }
}

/**
 * Typed step builders ensuring every user-created routine step uses valid, non-destructive
 * [McpCatalog.TOOLS] arguments.
 */
object AutomationStepBuilders {
    const val TELEPORT_TOOL_NAME = "teleport_to_slurl"
    const val TELEPORT_HISTORY_TOOL_NAME = "teleport_history_action"

    fun outfitStep(
        outfitQuery: String,
        replaceOutfit: Boolean = true,
        folderUuid: String? = null,
    ): QuickRoutineStep {
        val clean = outfitQuery.trim().take(96)
        val cleanFolderUuid = folderUuid?.trim()?.takeIf { it.isNotEmpty() }
        return QuickRoutineStep(
            label = if (clean.isNotEmpty()) "Outfit: $clean" else "Wear Outfit",
            toolName = "wear_or_detach_inventory",
            arguments = buildJsonObject {
                put("action", "wear_outfit")
                if (cleanFolderUuid != null) put("folderUuid", cleanFolderUuid)
                put("query", clean)
                put("replaceOutfit", replaceOutfit)
            },
        )
    }

    fun aoSetStep(
        setName: String,
        setId: String? = null,
        enabled: Boolean = true,
    ): QuickRoutineStep {
        val cleanName = setName.trim().take(64)
        return QuickRoutineStep(
            label = if (cleanName.isNotEmpty()) "AO: $cleanName" else "Select AO Set",
            toolName = "select_ao_set",
            arguments = buildJsonObject {
                if (!setId.isNullOrBlank()) put("setId", setId.trim())
                if (cleanName.isNotEmpty()) put("setName", cleanName)
                put("enabled", enabled)
            },
        )
    }

    fun eepEnvironmentStep(
        mode: String = "preset",
        preset: String = "Midday",
    ): QuickRoutineStep {
        val cleanMode = mode.trim().lowercase().ifBlank { "preset" }
        val cleanPreset = preset.trim().take(64)
        val label = if (cleanMode == "shared" || cleanMode == "region") {
            "EEP: Shared Region"
        } else if (cleanPreset.isNotEmpty()) {
            "EEP: $cleanPreset"
        } else {
            "EEP Environment"
        }
        return QuickRoutineStep(
            label = label,
            toolName = "set_eep_environment",
            arguments = buildJsonObject {
                put("mode", cleanMode)
                if (cleanPreset.isNotEmpty()) put("preset", cleanPreset)
            },
        )
    }

    fun landmarkStep(destination: String): QuickRoutineStep {
        val clean = destination.trim().take(160)
        return QuickRoutineStep(
            label = if (clean.isNotEmpty()) "Teleport: $clean" else "Teleport",
            toolName = TELEPORT_TOOL_NAME,
            arguments = buildJsonObject {
                put("destination", clean)
            },
        )
    }

    fun teleportHomeStep(): QuickRoutineStep = QuickRoutineStep(
        label = "Teleport: Home",
        toolName = TELEPORT_HISTORY_TOOL_NAME,
        arguments = buildJsonObject {
            put("action", "home")
        },
    )

    fun presenceStep(presence: String): QuickRoutineStep {
        val normalized = when (presence.trim().lowercase()) {
            "away" -> "away"
            "busy" -> "busy"
            else -> "online"
        }
        val title = normalized.replaceFirstChar { it.uppercase() }
        return QuickRoutineStep(
            label = "Presence: $title",
            toolName = "send_social_message",
            arguments = buildJsonObject {
                put("mode", "presence")
                put("presence", normalized)
            },
        )
    }

    fun cameraStep(preset: String): QuickRoutineStep {
        val normalized = preset.trim().lowercase().ifBlank { "behind" }
        val title = normalized.replaceFirstChar { it.uppercase() }
        return QuickRoutineStep(
            label = "Camera: $title",
            toolName = "set_camera_preset",
            arguments = buildJsonObject {
                put("preset", normalized)
            },
        )
    }

    fun weatherStep(preset: String): QuickRoutineStep {
        val normalized = preset.trim().lowercase().ifBlank { "clear" }
        val title = normalized.split('_').joinToString(" ") { part ->
            part.replaceFirstChar { it.uppercase() }
        }
        return QuickRoutineStep(
            label = "Weather: $title",
            toolName = "set_weather",
            arguments = buildJsonObject {
                put("preset", normalized)
            },
        )
    }

    fun graphicsStep(
        graphicsPreset: String = "medium",
        drawDistanceMeters: Int? = null,
        miniMapVisible: Boolean? = null,
        pocketModeEnabled: Boolean? = null,
        frameRateCap: String? = null,
        cellularDataSaverPreset: String? = null,
    ): QuickRoutineStep {
        val normalizedPreset = graphicsPreset.trim().lowercase(Locale.ROOT).ifBlank { "medium" }
        val normalizedFps = frameRateCap?.trim()?.lowercase(Locale.ROOT)?.takeIf {
            it in VALID_FRAME_RATE_CAPS
        }
        val normalizedDataSaver = cellularDataSaverPreset?.trim()?.lowercase(Locale.ROOT)?.takeIf {
            it in VALID_DATA_SAVER_PRESETS
        }
        val parts = buildList {
            add("${normalizedPreset.replaceFirstChar { it.uppercase() }} Graphics")
            if (drawDistanceMeters != null) add("$drawDistanceMeters m Draw")
            if (normalizedFps != null) {
                add(if (normalizedFps == "auto") "Auto FPS" else "$normalizedFps FPS")
            }
            if (normalizedDataSaver != null) {
                add("${normalizedDataSaver.replaceFirstChar { it.uppercase() }} Data Saver")
            }
            if (pocketModeEnabled == true) add("Pocket 3D-Off")
            if (pocketModeEnabled == false) add("Resume 3D")
            if (miniMapVisible == false) add("Hide Minimap")
            if (miniMapVisible == true) add("Show Minimap")
        }
        return QuickRoutineStep(
            label = parts.joinToString(" · "),
            toolName = "configure_viewer_settings",
            arguments = buildJsonObject {
                put("graphicsPreset", normalizedPreset)
                if (drawDistanceMeters != null) {
                    put("drawDistanceMeters", drawDistanceMeters.coerceIn(32, 512))
                }
                if (miniMapVisible != null) {
                    put("miniMapVisible", miniMapVisible)
                }
                if (pocketModeEnabled != null) {
                    put("pocketModeEnabled", pocketModeEnabled)
                }
                if (normalizedFps != null) {
                    put("frameRateCap", normalizedFps)
                }
                if (normalizedDataSaver != null) {
                    put("cellularDataSaverPreset", normalizedDataSaver)
                }
            },
        )
    }

    val VALID_FRAME_RATE_CAPS: Set<String> = setOf("auto", "24", "30", "45", "60")
    val VALID_DATA_SAVER_PRESETS: Set<String> = setOf("balanced", "strict", "ultra")

    fun stopMovementStep(): QuickRoutineStep = QuickRoutineStep(
        label = "Stop Movement",
        toolName = "stop_movement",
    )

    fun hudTapStep(
        macroName: String,
        macroId: String? = null,
    ): QuickRoutineStep {
        val cleanName = macroName.trim().take(64)
        val cleanId = macroId?.trim()?.takeIf { it.isNotEmpty() }?.take(128)
        return QuickRoutineStep(
            label = if (cleanName.isNotEmpty()) "HUD: $cleanName" else "HUD Tap",
            toolName = AutomationStepKind.HUD_TAP.toolName,
            arguments = buildJsonObject {
                if (cleanId != null) put("macroId", cleanId)
                if (cleanName.isNotEmpty()) put("macroName", cleanName)
            },
        )
    }

    fun externalBroadcastStep(
        eventName: String,
        targetPackage: String = "",
        includeContext: Boolean = true,
        signWithHmac: Boolean = true,
    ): QuickRoutineStep {
        val cleanEvent = eventName.trim().take(96).ifBlank { "routine_event" }
        val cleanPackage = targetPackage.trim().take(128)
        return QuickRoutineStep(
            label = "External Broadcast · $cleanEvent",
            toolName = AutomationStepKind.EXTERNAL_BROADCAST.toolName,
            arguments = buildJsonObject {
                put("eventName", cleanEvent)
                if (cleanPackage.isNotEmpty()) put("targetPackage", cleanPackage)
                put("includeContext", includeContext)
                put("signWithHmac", signWithHmac)
            },
        )
    }

    fun localWebhookStep(
        endpointId: String,
        eventName: String,
        endpointLabel: String = "",
        includeContext: Boolean = true,
        signWithHmac: Boolean = true,
    ): QuickRoutineStep {
        val cleanEndpointId = endpointId.trim().take(64)
        val cleanEvent = eventName.trim().take(96).ifBlank { "routine_event" }
        val cleanEndpointLabel = endpointLabel.trim().take(64)
        return QuickRoutineStep(
            label = "Smart-Home Webhook · $cleanEvent",
            toolName = AutomationStepKind.LOCAL_WEBHOOK.toolName,
            arguments = buildJsonObject {
                put("endpointId", cleanEndpointId)
                if (cleanEndpointLabel.isNotEmpty()) put("endpointLabel", cleanEndpointLabel)
                put("eventName", cleanEvent)
                put("includeContext", includeContext)
                put("signWithHmac", signWithHmac)
            },
        )
    }

    /** Returns `true` if [step] is an explicit Home teleport step (`teleport_history_action` with `action = "home"`). */
    fun isTeleportHomeStep(step: QuickRoutineStep): Boolean = step.toolName == TELEPORT_HISTORY_TOOL_NAME &&
        (step.arguments["action"] as? JsonPrimitive)?.contentOrNull?.trim()?.equals("home", ignoreCase = true) == true

    /** Returns `true` if [routine] contains a `teleport_to_slurl` or `teleport_history_action(action="home")` step. */
    fun containsTeleportStep(routine: QuickRoutine): Boolean = routine.steps.any { step ->
        step.toolName == TELEPORT_TOOL_NAME || isTeleportHomeStep(step)
    }

    /** Returns `true` if [routine] is safe to bind to an automatic rule of [triggerType]. */
    fun isRoutineSafeForTrigger(
        routine: QuickRoutine,
        triggerType: AutomationTriggerType,
    ): Boolean {
        if (routine.steps.isEmpty()) return false
        if (routine.steps.any { !QuickRoutineRunner.isToolAllowedInRoutine(it.toolName) }) return false
        if (triggerType.blocksTeleportSteps && containsTeleportStep(routine)) return false
        return true
    }

    /**
     * Builds a schema-driven [QuickRoutineStep] for any routine-eligible [McpCatalog.TOOLS] tool.
     * Enforces [McpAppFunctionsSchema.isToolAllowedInRoutine] (returns `null` for disallowed or
     * unknown tools).
     */
    fun genericToolStep(
        toolName: String,
        arguments: JsonObject = buildJsonObject {},
        label: String? = null,
    ): QuickRoutineStep? {
        val def = McpCatalog.TOOLS_BY_NAME[toolName] ?: return null
        if (!McpAppFunctionsSchema.isToolAllowedInRoutine(def)) return null
        val cleanLabel = label?.trim()?.takeIf { it.isNotEmpty() } ?: buildDefaultToolStepLabel(def, arguments)
        return QuickRoutineStep(
            label = cleanLabel.take(80),
            toolName = def.name,
            arguments = arguments,
        )
    }

    private fun buildDefaultToolStepLabel(
        def: McpToolDefinition,
        arguments: JsonObject,
    ): String {
        val previewKeys = listOf("action", "preset", "mode", "query", "destination", "message", "tab", "suite")
        val firstSummary = previewKeys.firstNotNullOfOrNull { key ->
            (arguments[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
        return if (firstSummary != null) {
            "${def.title}: ${firstSummary.take(28)}"
        } else {
            def.title
        }
    }

    /** Formats a concise single-line summary of [steps] for rule and routine cards. */
    fun summarizeSteps(steps: List<QuickRoutineStep>): String = steps.take(3).joinToString(" · ") { it.label }
}

/**
 * Curated starter automatic rules shown out-of-the-box (disabled by default until the resident
 * enables them or edits their target region/routine, preventing unexpected background actions).
 */
object DefaultAutomationRules {
    val THERMAL_BATTERY_GUARD = AutomationRule(
        id = "rule_thermal_battery_guard",
        name = "Thermal & Battery Guard",
        routineId = BuiltInRoutines.BATTERY_SAVER.id,
        triggerType = AutomationTriggerType.BATTERY_OR_THERMAL,
        enabled = false,
        debounceMs = AutomationTriggerType.DEFAULT_POWER_DEBOUNCE_MS,
        cooldownMs = AutomationTriggerType.DEFAULT_COOLDOWN_MS,
    )

    val STEALTH_BACKGROUND = AutomationRule(
        id = "rule_stealth_background",
        name = "Stealth Background",
        routineId = BuiltInRoutines.STEALTH_AWAY.id,
        triggerType = AutomationTriggerType.APP_BACKGROUND,
        enabled = false,
        debounceMs = AutomationTriggerType.DEFAULT_BACKGROUND_DEBOUNCE_MS,
        cooldownMs = AutomationTriggerType.DEFAULT_COOLDOWN_MS,
    )

    val COMMUTE_MODE = AutomationRule(
        id = "rule_commute_mode",
        name = "Commute Mode",
        routineId = BuiltInRoutines.COMMUTE_MODE.id,
        triggerType = AutomationTriggerType.CAR_MODE_CONNECTED,
        enabled = false,
        debounceMs = AutomationTriggerType.DEFAULT_CAR_MODE_DEBOUNCE_MS,
        cooldownMs = AutomationTriggerType.DEFAULT_COOLDOWN_MS,
    )

    val LOW_BATTERY_ENDURANCE = AutomationRule(
        id = "rule_low_battery_endurance",
        name = "Low Battery Endurance",
        routineId = BuiltInRoutines.LOW_BATTERY_ENDURANCE.id,
        triggerType = AutomationTriggerType.BATTERY_BELOW,
        matchValue = AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT.toString(),
        enabled = false,
        debounceMs = AutomationTriggerType.DEFAULT_POWER_DEBOUNCE_MS,
        cooldownMs = AutomationTriggerType.DEFAULT_COOLDOWN_MS,
        conditions = listOf(AutomationCondition(type = AutomationConditionType.ON_BATTERY)),
    )

    val CRITICAL_3D_PAUSE = AutomationRule(
        id = "rule_critical_3d_pause",
        name = "Critical 3D Pause",
        routineId = BuiltInRoutines.CRITICAL_3D_PAUSE.id,
        triggerType = AutomationTriggerType.BATTERY_BELOW,
        matchValue = "10",
        enabled = false,
        debounceMs = AutomationTriggerType.DEFAULT_POWER_DEBOUNCE_MS,
        cooldownMs = AutomationTriggerType.DEFAULT_COOLDOWN_MS,
        conditions = listOf(AutomationCondition(type = AutomationConditionType.ON_BATTERY)),
    )

    val CHARGER_RESTORE = AutomationRule(
        id = "rule_charger_restore",
        name = "Charger Restore",
        routineId = BuiltInRoutines.CHARGER_RESTORE.id,
        triggerType = AutomationTriggerType.CHARGER_CONNECTED,
        enabled = false,
        debounceMs = AutomationTriggerType.DEFAULT_POWER_DEBOUNCE_MS,
        cooldownMs = AutomationTriggerType.DEFAULT_COOLDOWN_MS,
    )

    val STARTER_RULES: List<AutomationRule> = listOf(
        THERMAL_BATTERY_GUARD,
        LOW_BATTERY_ENDURANCE,
        CRITICAL_3D_PAUSE,
        CHARGER_RESTORE,
        STEALTH_BACKGROUND,
        COMMUTE_MODE,
    )
}

/** Step stripped during single-recipe import because its MCP tool is disallowed in routines. */
data class StrippedRecipeStep(
    val index: Int,
    val label: String,
    val toolName: String,
    val reason: String,
)

/** Local device/inventory reference inside an imported recipe that may need remapping. */
data class LocalReferenceNotice(
    val stepIndex: Int,
    val stepLabel: String,
    val toolName: String,
    val fieldName: String,
    val referenceValue: String,
)

/** Fail-closed failure reasons for [AutomationStorageCodec.decodeRecipe]. */
enum class RoutineRecipeFailureReason {
    EMPTY_PAYLOAD,
    PAYLOAD_TOO_LARGE,
    MALFORMED_JSON,
    UNSUPPORTED_SCHEMA_VERSION,
    INVALID_ENVELOPE,
    NO_SAFE_STEPS,
}

/** Result of decoding a shared single-routine recipe (JSON or `linkpoint://routine-recipe`). */
sealed interface RoutineRecipeDecodeResult {
    data class Success(
        val routine: QuickRoutine,
        val strippedSteps: List<StrippedRecipeStep> = emptyList(),
        val localReferences: List<LocalReferenceNotice> = emptyList(),
    ) : RoutineRecipeDecodeResult

    data class Failure(
        val reason: RoutineRecipeFailureReason,
        val detail: String,
    ) : RoutineRecipeDecodeResult
}

/**
 * Versioned JSON serializer/deserializer for custom [QuickRoutine] definitions and
 * [AutomationRule] bindings persisted in `Prefs` and exported via `SettingsBackupCodec`.
 *
 * Fail-closed invariants:
 * - Unknown/corrupt JSON payloads decode to empty lists without throwing.
 * - Any step referencing a `WORLD_BUILD`, `requireConfirmationFloor`, or unknown MCP tool is
 *   stripped during decode and encode.
 */
object AutomationStorageCodec {
    const val SCHEMA_VERSION: Int = 1
    const val RECIPE_SCHEMA_VERSION: Int = 1
    const val RECIPE_ENVELOPE_TYPE: String = "linkpoint.routine.recipe"
    const val MAX_RECIPE_PAYLOAD_BYTES: Int = 16_384
    const val RECIPE_DEEP_LINK_SCHEME_HOST: String = "linkpoint://routine-recipe"
    const val RECIPE_DEEP_LINK_PREFIX: String = "$RECIPE_DEEP_LINK_SCHEME_HOST?v=$RECIPE_SCHEMA_VERSION&d="

    @OptIn(ExperimentalEncodingApi::class)
    private val urlSafeBase64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    fun encodeCustomRoutines(routines: List<QuickRoutine>): String {
        val sanitized = routines.mapNotNull { routine -> sanitizeRoutine(routine) }
        val root = buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put(
                "routines",
                buildJsonArray {
                    for (routine in sanitized) {
                        add(
                            buildJsonObject {
                                put("id", routine.id)
                                put("name", routine.name)
                                put("summary", routine.summary)
                                put("icon", routine.icon.name)
                                put(
                                    "steps",
                                    buildJsonArray {
                                        for (step in routine.steps) {
                                            add(
                                                buildJsonObject {
                                                    put("label", step.label)
                                                    put("toolName", step.toolName)
                                                    put("arguments", step.arguments)
                                                },
                                            )
                                        }
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
        return root.toString()
    }

    fun decodeCustomRoutines(raw: String?): List<QuickRoutine> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val version = root["schemaVersion"]?.jsonPrimitive?.intOrNull ?: return emptyList()
            if (version != SCHEMA_VERSION) return emptyList()
            val array = root["routines"]?.jsonArray ?: return emptyList()
            array.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                val summary = obj["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val iconName = obj["icon"]?.jsonPrimitive?.contentOrNull
                val icon = iconName?.let { runCatching { QuickRoutineIcon.valueOf(it) }.getOrNull() }
                    ?: QuickRoutineIcon.AUTO_AWESOME
                val stepsArray = obj["steps"] as? JsonArray ?: return@mapNotNull null
                val steps = stepsArray.mapNotNull { stepElem ->
                    val stepObj = stepElem as? JsonObject ?: return@mapNotNull null
                    val toolName = stepObj["toolName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (!QuickRoutineRunner.isToolAllowedInRoutine(toolName)) return@mapNotNull null
                    val label = stepObj["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        .ifEmpty { McpCatalog.TOOLS_BY_NAME[toolName]?.title ?: toolName }
                    val args = (stepObj["arguments"] as? JsonObject) ?: buildJsonObject {}
                    QuickRoutineStep(label = label.take(80), toolName = toolName, arguments = args)
                }
                if (steps.isEmpty()) return@mapNotNull null
                QuickRoutine(
                    id = id.take(64),
                    name = name.take(64),
                    summary = summary.ifBlank { AutomationStepBuilders.summarizeSteps(steps) }.take(160),
                    icon = icon,
                    steps = steps,
                    isBuiltIn = false,
                )
            }
        }.getOrDefault(emptyList())
    }

    fun encodeRules(rules: List<AutomationRule>): String {
        val sanitized = rules.map { it.sanitized() }.filter { it.routineId.isNotEmpty() }
        val root = buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put(
                "rules",
                buildJsonArray {
                    for (rule in sanitized) {
                        add(
                            buildJsonObject {
                                put("id", rule.id)
                                put("name", rule.name)
                                put("routineId", rule.routineId)
                                put("triggerType", rule.triggerType.name)
                                put("matchValue", rule.matchValue)
                                put("enabled", rule.enabled)
                                put("debounceMs", rule.debounceMs)
                                put("cooldownMs", rule.cooldownMs)
                                if (rule.gridScope.isNotEmpty()) {
                                    put("gridScope", rule.gridScope)
                                }
                                if (rule.mirrorToOutboundBridge) {
                                    put("mirrorToOutboundBridge", true)
                                }
                                if (rule.conditions.isNotEmpty()) {
                                    put("conditionMatchMode", rule.conditionMatchMode.name)
                                    put(
                                        "conditions",
                                        buildJsonArray {
                                            for (condition in rule.conditions) {
                                                add(
                                                    buildJsonObject {
                                                        put("type", condition.type.name)
                                                        put("matchValue", condition.matchValue)
                                                    },
                                                )
                                            }
                                        },
                                    )
                                }
                            },
                        )
                    }
                },
            )
        }
        return root.toString()
    }

    /**
     * Decodes persisted rules, or returns `null` when [raw] is null/blank (signaling "not yet
     * initialized" so the host can seed [DefaultAutomationRules.STARTER_RULES]).
     */
    fun decodeRules(raw: String?): List<AutomationRule>? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val version = root["schemaVersion"]?.jsonPrimitive?.intOrNull ?: return emptyList()
            if (version != SCHEMA_VERSION) return emptyList()
            val array = root["rules"]?.jsonArray ?: return emptyList()
            array.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val routineId = obj["routineId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val triggerRaw = obj["triggerType"]?.jsonPrimitive?.contentOrNull
                val triggerType = triggerRaw?.let {
                    runCatching { AutomationTriggerType.valueOf(it) }.getOrNull()
                } ?: return@mapNotNull null
                if (id.isEmpty() || name.isEmpty() || routineId.isEmpty()) return@mapNotNull null
                val conditions = (obj["conditions"] as? JsonArray)?.mapNotNull { condElem ->
                    val condObj = condElem as? JsonObject ?: return@mapNotNull null
                    val typeRaw = condObj["type"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val condType = runCatching { AutomationConditionType.valueOf(typeRaw) }.getOrNull()
                        ?: return@mapNotNull null
                    AutomationCondition(
                        type = condType,
                        matchValue = condObj["matchValue"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }.orEmpty()
                val matchModeRaw = obj["conditionMatchMode"]?.jsonPrimitive?.contentOrNull
                val conditionMatchMode = matchModeRaw?.let {
                    runCatching { AutomationConditionMatchMode.valueOf(it) }.getOrNull()
                } ?: AutomationConditionMatchMode.ALL
                AutomationRule(
                    id = id,
                    name = name,
                    routineId = routineId,
                    triggerType = triggerType,
                    matchValue = obj["matchValue"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    enabled = obj["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                    debounceMs = obj["debounceMs"]?.jsonPrimitive?.longOrNull
                        ?: triggerType.defaultDebounceMs,
                    cooldownMs = obj["cooldownMs"]?.jsonPrimitive?.longOrNull
                        ?: AutomationTriggerType.DEFAULT_COOLDOWN_MS,
                    gridScope = obj["gridScope"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    conditions = conditions,
                    conditionMatchMode = conditionMatchMode,
                    mirrorToOutboundBridge = obj["mirrorToOutboundBridge"]?.jsonPrimitive?.booleanOrNull ?: false,
                ).sanitized()
            }
        }.getOrDefault(emptyList())
    }

    /** Sanitizes a custom routine, stripping any disallowed tools and enforcing safe limits. */
    fun sanitizeRoutine(routine: QuickRoutine): QuickRoutine? {
        val safeSteps = routine.steps.filter { QuickRoutineRunner.isToolAllowedInRoutine(it.toolName) }
        if (safeSteps.isEmpty()) return null
        val cleanName = routine.name.trim().take(64).ifBlank { "Custom Routine" }
        val cleanId = routine.id.trim().take(64).ifBlank { "custom_${System.currentTimeMillis()}" }
        val cleanSummary = routine.summary.trim().ifBlank { AutomationStepBuilders.summarizeSteps(safeSteps) }.take(160)
        return routine.copy(
            id = cleanId,
            name = cleanName,
            summary = cleanSummary,
            steps = safeSteps,
            isBuiltIn = false,
        )
    }

    /** Helper to read a string argument from a [QuickRoutineStep]. */
    fun QuickRoutineStep.stringArg(key: String): String = (arguments[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Helper to read a boolean argument from a [QuickRoutineStep]. */
    fun QuickRoutineStep.boolArg(key: String, default: Boolean = false): Boolean = (arguments[key] as? JsonPrimitive)?.booleanOrNull ?: default

    /** Helper to read an int argument from a [QuickRoutineStep]. */
    fun QuickRoutineStep.intArg(key: String): Int? = (arguments[key] as? JsonPrimitive)?.intOrNull

    /**
     * Encodes a single [QuickRoutine] into a versioned JSON recipe envelope.
     * Returns `null` if the routine has no safe steps or exceeds [MAX_RECIPE_PAYLOAD_BYTES].
     */
    fun encodeRecipeJson(routine: QuickRoutine): String? {
        val sanitized = sanitizeRoutine(routine) ?: return null
        val root = buildJsonObject {
            put("type", RECIPE_ENVELOPE_TYPE)
            put("schemaVersion", RECIPE_SCHEMA_VERSION)
            put(
                "recipe",
                buildJsonObject {
                    put("id", sanitized.id)
                    put("name", sanitized.name)
                    put("summary", sanitized.summary)
                    put("icon", sanitized.icon.name)
                    put(
                        "steps",
                        buildJsonArray {
                            for (step in sanitized.steps) {
                                add(
                                    buildJsonObject {
                                        put("label", step.label)
                                        put("toolName", step.toolName)
                                        put("arguments", step.arguments)
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }
        val encoded = root.toString()
        if (encoded.toByteArray(Charsets.UTF_8).size > MAX_RECIPE_PAYLOAD_BYTES) return null
        return encoded
    }

    /**
     * Encodes a single [QuickRoutine] into a shareable `linkpoint://routine-recipe?v=1&d=...`
     * deep link suitable for QR codes and messaging apps.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun encodeRecipeDeepLink(routine: QuickRoutine): String? {
        val jsonPayload = encodeRecipeJson(routine) ?: return null
        val encodedBytes = urlSafeBase64.encode(jsonPayload.toByteArray(Charsets.UTF_8))
        val uri = "$RECIPE_DEEP_LINK_PREFIX$encodedBytes"
        if (uri.toByteArray(Charsets.UTF_8).size > MAX_RECIPE_PAYLOAD_BYTES) return null
        return uri
    }

    /**
     * Decodes a single-routine recipe from either a `linkpoint://routine-recipe?...` deep link
     * or a raw JSON recipe envelope. Always fails closed without throwing exceptions.
     */
    fun decodeRecipe(rawOrDeepLink: String?): RoutineRecipeDecodeResult {
        val trimmed = rawOrDeepLink?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.EMPTY_PAYLOAD,
                detail = "Recipe payload is empty.",
            )
        }
        return if (trimmed.startsWith(RECIPE_DEEP_LINK_SCHEME_HOST, ignoreCase = true)) {
            decodeRecipeDeepLink(trimmed)
        } else {
            decodeRecipeJson(trimmed)
        }
    }

    /**
     * Decodes a `linkpoint://routine-recipe?v=1&d=<base64url>` deep link.
     * Fails closed on oversized payloads, unsupported versions, or malformed Base64/JSON.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun decodeRecipeDeepLink(uri: String?): RoutineRecipeDecodeResult {
        val trimmed = uri?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.EMPTY_PAYLOAD,
                detail = "Recipe deep link is empty.",
            )
        }
        if (trimmed.toByteArray(Charsets.UTF_8).size > MAX_RECIPE_PAYLOAD_BYTES) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.PAYLOAD_TOO_LARGE,
                detail = "Recipe deep link exceeds maximum allowed size ($MAX_RECIPE_PAYLOAD_BYTES bytes).",
            )
        }
        if (!trimmed.startsWith(RECIPE_DEEP_LINK_SCHEME_HOST, ignoreCase = true)) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.INVALID_ENVELOPE,
                detail = "Unsupported recipe deep link prefix.",
            )
        }
        val queryStart = trimmed.indexOf('?')
        if (queryStart < 0 || queryStart == trimmed.lastIndex) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.INVALID_ENVELOPE,
                detail = "Missing query parameters in recipe deep link.",
            )
        }
        val params = LinkedHashMap<String, String>()
        for (pair in trimmed.substring(queryStart + 1).split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            params[key] = value
        }
        val version = params["v"]?.toIntOrNull()
        if (version != RECIPE_SCHEMA_VERSION) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.UNSUPPORTED_SCHEMA_VERSION,
                detail = "Unsupported recipe link version '${params["v"].orEmpty()}'.",
            )
        }
        val dataParam = params["d"].orEmpty()
        if (dataParam.isEmpty()) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.INVALID_ENVELOPE,
                detail = "Missing encoded recipe data parameter.",
            )
        }
        val decodedJson = runCatching {
            urlSafeBase64.decode(dataParam).decodeToString()
        }.getOrElse {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.MALFORMED_JSON,
                detail = "Malformed Base64URL recipe payload.",
            )
        }
        return decodeRecipeJson(decodedJson)
    }

    /**
     * Decodes a versioned JSON recipe envelope, stripping disallowed tools with explicit
     * [StrippedRecipeStep] warnings and flagging local device/inventory references.
     * Never throws exceptions.
     */
    fun decodeRecipeJson(raw: String?): RoutineRecipeDecodeResult {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.EMPTY_PAYLOAD,
                detail = "Recipe JSON is empty.",
            )
        }
        if (trimmed.toByteArray(Charsets.UTF_8).size > MAX_RECIPE_PAYLOAD_BYTES) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.PAYLOAD_TOO_LARGE,
                detail = "Recipe payload exceeds maximum allowed size ($MAX_RECIPE_PAYLOAD_BYTES bytes).",
            )
        }
        val root = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
            ?: return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.MALFORMED_JSON,
                detail = "Payload is not a valid JSON object.",
            )

        val envelopeType = (root["type"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (envelopeType != RECIPE_ENVELOPE_TYPE) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.INVALID_ENVELOPE,
                detail = "Unexpected recipe envelope type '$envelopeType'.",
            )
        }

        val version = (root["schemaVersion"] as? JsonPrimitive)?.intOrNull
        if (version != RECIPE_SCHEMA_VERSION) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.UNSUPPORTED_SCHEMA_VERSION,
                detail = "Unsupported recipe schema version '${version ?: "missing"}'.",
            )
        }

        val recipeObj = root["recipe"] as? JsonObject
            ?: return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.INVALID_ENVELOPE,
                detail = "Missing 'recipe' object in envelope.",
            )

        val name = (recipeObj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.INVALID_ENVELOPE,
                detail = "Recipe is missing a routine name.",
            )
        }

        val stepsArray = recipeObj["steps"] as? JsonArray
            ?: return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.INVALID_ENVELOPE,
                detail = "Recipe is missing a 'steps' array.",
            )

        val id = (recipeObj["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            .ifBlank { "imported_${System.currentTimeMillis()}" }
            .take(64)
        val summary = (recipeObj["summary"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val iconName = (recipeObj["icon"] as? JsonPrimitive)?.contentOrNull
        val icon = iconName?.let { runCatching { QuickRoutineIcon.valueOf(it) }.getOrNull() }
            ?: QuickRoutineIcon.AUTO_AWESOME

        val safeSteps = mutableListOf<QuickRoutineStep>()
        val strippedSteps = mutableListOf<StrippedRecipeStep>()
        val localReferences = mutableListOf<LocalReferenceNotice>()

        stepsArray.forEachIndexed { idx, stepElem ->
            val stepObj = stepElem as? JsonObject
            if (stepObj == null) {
                strippedSteps += StrippedRecipeStep(
                    index = idx,
                    label = "Step ${idx + 1}",
                    toolName = "unknown",
                    reason = "Malformed step entry.",
                )
                return@forEachIndexed
            }
            val toolName = (stepObj["toolName"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val label = (stepObj["label"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                .ifEmpty { McpCatalog.TOOLS_BY_NAME[toolName]?.title ?: toolName.ifEmpty { "Step ${idx + 1}" } }
                .take(80)
            if (!QuickRoutineRunner.isToolAllowedInRoutine(toolName)) {
                strippedSteps += StrippedRecipeStep(
                    index = idx,
                    label = label,
                    toolName = toolName.ifEmpty { "unknown" },
                    reason = "Tool '$toolName' is disallowed in routines and was stripped for safety.",
                )
                return@forEachIndexed
            }
            val args = (stepObj["arguments"] as? JsonObject) ?: buildJsonObject {}
            val keptIndex = safeSteps.size
            val step = QuickRoutineStep(label = label, toolName = toolName, arguments = args)
            safeSteps += step
            collectLocalReferences(keptIndex, step, localReferences)
        }

        if (safeSteps.isEmpty()) {
            return RoutineRecipeDecodeResult.Failure(
                reason = RoutineRecipeFailureReason.NO_SAFE_STEPS,
                detail = if (strippedSteps.isNotEmpty()) {
                    "All ${strippedSteps.size} steps used disallowed tools and were stripped."
                } else {
                    "Recipe contains no executable steps."
                },
            )
        }

        val routine = QuickRoutine(
            id = id,
            name = name.take(64),
            summary = summary.ifBlank { AutomationStepBuilders.summarizeSteps(safeSteps) }.take(160),
            icon = icon,
            steps = safeSteps,
            isBuiltIn = false,
        )
        return RoutineRecipeDecodeResult.Success(
            routine = routine,
            strippedSteps = strippedSteps,
            localReferences = localReferences,
        )
    }

    private fun collectLocalReferences(
        stepIndex: Int,
        step: QuickRoutineStep,
        out: MutableList<LocalReferenceNotice>,
    ) {
        val candidateFields = when (step.toolName) {
            "wear_or_detach_inventory" -> listOf("folderUuid", "itemUuid", "query")
            "select_ao_set" -> listOf("setId", "setName")
            "trigger_hud_macro" -> listOf("macroId", "macroName")
            "set_eep_environment" -> listOf("itemUuid")
            else -> emptyList()
        }
        for (field in candidateFields) {
            val value = step.stringArg(field).trim()
            if (value.isNotEmpty()) {
                out += LocalReferenceNotice(
                    stepIndex = stepIndex,
                    stepLabel = step.label,
                    toolName = step.toolName,
                    fieldName = field,
                    referenceValue = value,
                )
            }
        }
    }
}
