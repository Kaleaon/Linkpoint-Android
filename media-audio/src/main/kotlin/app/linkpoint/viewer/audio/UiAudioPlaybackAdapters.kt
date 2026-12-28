package app.linkpoint.viewer.audio

import android.media.Ringtone
import android.media.SoundPool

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
