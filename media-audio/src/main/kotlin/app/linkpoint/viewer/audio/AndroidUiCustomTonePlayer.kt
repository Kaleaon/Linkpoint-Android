package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.net.toUri
import app.linkpoint.viewer.data.NotificationToneUriValidator
import app.linkpoint.viewer.data.Prefs

/**
 * Synchronized Android [Ringtone] player for foreground custom notification tones.
 *
 * Guards [ringtone], [volume], and terminal [released] state under [stateLock] while keeping all
 * [Ringtone] Binder IPC (`play`, `stop`, `isPlaying`, attribute/volume updates, and
 * [RingtoneManager] lookups) outside [stateLock] to prevent deadlocks and stop playback if
 * [release] races with [prepare] or [start].
 */
internal class AndroidUiCustomTonePlayer internal constructor(
    private val context: Context,
    private val isUriReadable: (Context, Uri) -> Boolean = NotificationToneUriValidator::isReadable,
    private val ringtoneLookup: (Context, Uri) -> Ringtone? = { ctx, uri ->
        RingtoneManager.getRingtone(ctx, uri)
    },
    private val handleAdapter: (Ringtone) -> RingtoneHandle = ::AndroidRingtoneHandle,
) : UiCustomTonePlayer {
    internal interface RingtoneHandle {
        var audioAttributes: AudioAttributes
        var isLooping: Boolean
        var volume: Float
        val isPlaying: Boolean
        fun play()
        fun stop()
    }

    private class AndroidRingtoneHandle(
        private val ringtone: Ringtone,
    ) : RingtoneHandle {
        override var audioAttributes: AudioAttributes
            get() = ringtone.audioAttributes
            set(value) {
                ringtone.audioAttributes = value
            }

        override var isLooping: Boolean
            get() = ringtone.isLooping
            set(value) {
                ringtone.isLooping = value
            }

        override var volume: Float
            get() = ringtone.volume
            set(value) {
                ringtone.volume = value
            }

        override val isPlaying: Boolean
            get() = ringtone.isPlaying

        override fun play() {
            ringtone.play()
        }

        override fun stop() {
            ringtone.stop()
        }
    }

    private val appContext = context.applicationContext ?: context
    private val stateLock = Any()
    private var ringtone: RingtoneHandle? = null
    private var volume: Float = 1f
    private var released: Boolean = false

    override fun setVolume(leftVolume: Float, rightVolume: Float) {
        val scalar = ((leftVolume + rightVolume) * 0.5f).coerceIn(0f, 1f)
        val active = synchronized(stateLock) {
            volume = scalar
            if (released) null else ringtone
        }
        if (active != null) {
            val _ = runCatching { active.volume = scalar }
        }
    }

    override fun setOnCompletionListener(listener: () -> Unit) {
        // Ringtone does not expose a completion callback; LocalUiSounds polls isPlaying().
    }

    override fun setOnErrorListener(listener: (what: Int, extra: Int) -> Boolean) {
        // Ringtone surfaces resolution/playback errors synchronously via exceptions or null lookup.
    }

    override fun prepare(uri: String) {
        if (synchronized(stateLock) { released }) return
        val normalized = Prefs.normalizeNotificationToneUri(uri)
        if (normalized == null || Prefs.isSilentNotificationTone(normalized)) {
            throw IllegalArgumentException("Invalid or silent custom tone URI: $uri")
        }
        val parsedUri = normalized.toUri()
        if (!isUriReadable(appContext, parsedUri)) {
            throw SecurityException("Custom tone URI is not readable: $uri")
        }
        val resolvedRingtone = ringtoneLookup(appContext, parsedUri)
            ?: throw IllegalStateException("RingtoneManager returned null for URI: $uri")
        val resolved = handleAdapter(resolvedRingtone)
        val initialVolume = synchronized(stateLock) {
            if (released) null else volume
        }
        if (initialVolume == null) {
            val _ = runCatching { resolved.stop() }
            return
        }
        resolved.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        resolved.isLooping = false
        resolved.volume = initialVolume

        var updatedVolume: Float? = null
        val toStop = synchronized(stateLock) {
            if (released) {
                resolved
            } else {
                val previous = ringtone
                ringtone = resolved
                if (volume != initialVolume) {
                    updatedVolume = volume
                }
                previous
            }
        }
        if (toStop != null) {
            val _ = runCatching { toStop.stop() }
        }
        val latestVolume = updatedVolume
        if (latestVolume != null) {
            val _ = runCatching { resolved.volume = latestVolume }
        }
    }

    override fun start() {
        val active = synchronized(stateLock) {
            if (released) return
            ringtone ?: throw IllegalStateException("Ringtone not prepared")
        }
        active.play()
        val racedRelease = synchronized(stateLock) { released || ringtone !== active }
        if (racedRelease) {
            val _ = runCatching { active.stop() }
        }
    }

    override fun isPlaying(): Boolean {
        val active = synchronized(stateLock) {
            if (released) null else ringtone
        } ?: return false
        return runCatching { active.isPlaying }.getOrDefault(false)
    }

    override fun stop() {
        val active = synchronized(stateLock) { ringtone } ?: return
        val _ = runCatching { active.stop() }
    }

    override fun release() {
        val active = synchronized(stateLock) {
            released = true
            val current = ringtone
            ringtone = null
            current
        }
        if (active != null) {
            val _ = runCatching { active.stop() }
        }
    }
}
