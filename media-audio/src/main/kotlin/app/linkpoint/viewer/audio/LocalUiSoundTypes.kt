package app.linkpoint.viewer.audio

import android.media.Ringtone
import android.media.SoundPool

enum class UiSoundCategory {
    CHAT,
    IM_AND_GROUPS,
    INVENTORY_AND_COMMERCE,
    WORLD_EVENTS,
    CAMERA_AND_UI,
}

enum class UiSoundEffect(val category: UiSoundCategory) {
    IM_RECEIVED(UiSoundCategory.IM_AND_GROUPS),
    CHAT_MESSAGE(UiSoundCategory.CHAT),
    GROUP_NOTICE(UiSoundCategory.IM_AND_GROUPS),
    OFFER_RECEIVED(UiSoundCategory.INVENTORY_AND_COMMERCE),
    PAYMENT(UiSoundCategory.INVENTORY_AND_COMMERCE),
    INVENTORY_UNPACKED(UiSoundCategory.INVENTORY_AND_COMMERCE),
    TELEPORT(UiSoundCategory.WORLD_EVENTS),
    SNAPSHOT_SHUTTER(UiSoundCategory.CAMERA_AND_UI),
    FRIEND_ONLINE(UiSoundCategory.WORLD_EVENTS),
    ALERT(UiSoundCategory.WORLD_EVENTS),
    KEYWORD_ALERT(UiSoundCategory.WORLD_EVENTS),
}

/**
 * Adapter around Android's [SoundPool] for deterministic JVM testing without native audio bindings.
 */
interface UiSoundPoolHandle {
    fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit)
    fun load(path: String): Int
    fun unload(sampleId: Int): Boolean
    fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int
    fun stop(streamId: Int)
    fun release()
}

/**
 * Adapter around Android's system-delegated [Ringtone] playback for custom foreground notification
 * tones, enabling deterministic JVM unit testing without native media bindings.
 */
interface UiCustomTonePlayer {
    fun setVolume(leftVolume: Float, rightVolume: Float)
    fun setOnCompletionListener(listener: () -> Unit)
    fun setOnErrorListener(listener: (what: Int, extra: Int) -> Boolean)
    fun prepare(uri: String)
    fun start()
    fun isPlaying(): Boolean = true
    fun stop()
    fun release()
}
