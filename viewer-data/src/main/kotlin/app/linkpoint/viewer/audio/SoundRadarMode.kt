package app.linkpoint.viewer.audio

/** Display mode for the Sound Radar directional audio indicator. */
enum class SoundRadarMode(val key: String) {
    OFF("off"),
    AUTO_WHEN_MUTED("auto_when_muted"),
    ALWAYS_ON("always_on"),
    ;

    companion object {
        fun fromKey(key: String?): SoundRadarMode = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: AUTO_WHEN_MUTED
    }
}
