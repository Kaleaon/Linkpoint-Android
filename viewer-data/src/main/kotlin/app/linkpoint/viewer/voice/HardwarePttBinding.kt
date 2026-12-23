package app.linkpoint.viewer.voice

/** User-selectable hardware key binding for Push-to-Talk voice transmission. */
enum class HardwarePttBinding(
    val key: String,
    val androidKeyCode: Int,
) {
    OFF("off", 0),
    VOLUME_DOWN("volume_down", 25),
    VOLUME_UP("volume_up", 24),
    HEADSET_HOOK("headset_hook", 79),
    ;

    companion object {
        // ABI-frozen Android KeyEvent constants so routing stays pure-JVM testable.
        const val KEYCODE_UNKNOWN: Int = 0
        const val KEYCODE_VOLUME_UP: Int = 24
        const val KEYCODE_VOLUME_DOWN: Int = 25
        const val KEYCODE_HEADSETHOOK: Int = 79

        fun fromKey(raw: String?): HardwarePttBinding = entries.firstOrNull {
            it.key.equals(raw?.trim(), ignoreCase = true)
        } ?: OFF
    }
}
