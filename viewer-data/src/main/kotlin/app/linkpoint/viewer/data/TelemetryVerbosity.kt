package app.linkpoint.viewer.data

/**
 * Controls whether World 3D HUD overlays display plain-language labels ([SIMPLE]) or raw
 * technical telemetry counters and abbreviations ([ADVANCED]).
 */
enum class TelemetryVerbosity(val storageKey: String) {
    SIMPLE("simple"),
    ADVANCED("advanced"),
    ;

    companion object {
        fun fromKey(raw: String?): TelemetryVerbosity = when (raw?.trim()?.lowercase()) {
            ADVANCED.storageKey -> ADVANCED
            SIMPLE.storageKey -> SIMPLE
            else -> SIMPLE
        }
    }
}
