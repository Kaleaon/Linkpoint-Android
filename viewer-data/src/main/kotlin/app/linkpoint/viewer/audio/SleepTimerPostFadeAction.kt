package app.linkpoint.viewer.audio

/** Session action dispatched after the bedtime sleep timer finishes fading out parcel audio. */
enum class SleepTimerPostFadeAction(val key: String) {
    PAUSE_STREAM("pause_stream"),
    PAUSE_AND_AWAY("pause_and_away"),
    PAUSE_AND_DISCONNECT("pause_and_disconnect"),
    ;

    companion object {
        fun fromKey(key: String?): SleepTimerPostFadeAction = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: PAUSE_STREAM
    }
}
