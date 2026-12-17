package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import androidx.core.net.toUri
import app.linkpoint.viewer.data.Prefs

/**
 * Shared synchronized Android [Ringtone] lifecycle helper for tone previews and incoming call
 * ringtones. Tracks active playback tokens, guards creation/play races with a bounded canceled
 * token set, rolls back active entries on `play()` failures, and always invokes `Ringtone.stop()`
 * outside [bridgeLock].
 */
internal class ManagedAndroidRingtonePlayer internal constructor(
    private val ringtoneFactory: (uriString: String?, ringtoneType: Int, looping: Boolean) -> RingtoneHandle?,
) {
    constructor(appContext: Context) : this(
        ringtoneFactory = { uriString, ringtoneType, looping ->
            createAndroidRingtoneHandle(
                appContext = appContext.applicationContext,
                uriString = uriString,
                ringtoneType = ringtoneType,
                looping = looping,
            )
        },
    )

    internal interface RingtoneHandle {
        val isPlaying: Boolean
        fun play()
        fun stop()
    }

    private class AndroidRingtoneHandle(
        private val ringtone: Ringtone,
    ) : RingtoneHandle {
        override val isPlaying: Boolean
            get() = ringtone.isPlaying

        override fun play() {
            ringtone.play()
        }

        override fun stop() {
            ringtone.stop()
        }
    }

    private val bridgeLock = Any()
    private val ringtones = LinkedHashMap<Long, RingtoneHandle>()
    private val canceledTokens = LinkedHashSet<Long>()

    fun play(
        token: Long,
        uriString: String?,
        ringtoneType: Int,
        looping: Boolean,
        reuseExistingToken: Boolean,
    ): Boolean {
        val canceledBeforeCreate = synchronized(bridgeLock) {
            canceledTokens.remove(token)
        }
        if (canceledBeforeCreate) return false

        val existing = if (reuseExistingToken) {
            synchronized(bridgeLock) { ringtones[token] }
        } else {
            null
        }
        val ringtone = if (existing != null) {
            existing
        } else {
            if (Prefs.isSilentNotificationTone(uriString)) return false
            val created = ringtoneFactory(uriString, ringtoneType, looping) ?: return false
            val canceledDuringCreate = synchronized(bridgeLock) {
                if (canceledTokens.remove(token)) {
                    true
                } else {
                    val _ = ringtones.put(token, created)
                    false
                }
            }
            if (canceledDuringCreate) {
                val _ = runCatching { created.stop() }
                return false
            }
            created
        }

        val shouldCallPlay = !(reuseExistingToken && ringtone.isPlaying)
        if (shouldCallPlay) {
            try {
                ringtone.play()
            } catch (t: Throwable) {
                synchronized(bridgeLock) {
                    if (ringtones[token] === ringtone) {
                        val _ = ringtones.remove(token)
                    }
                }
                throw t
            }
        }

        val removedDuringPlay = synchronized(bridgeLock) { ringtones[token] !== ringtone }
        if (removedDuringPlay) {
            val _ = runCatching { ringtone.stop() }
            return false
        }
        return true
    }

    fun stop(token: Long) {
        val ringtone = synchronized(bridgeLock) {
            val existing = ringtones.remove(token)
            if (existing == null) {
                val _ = canceledTokens.add(token)
                while (canceledTokens.size > MAX_CANCELED_TOKENS) {
                    val oldest = canceledTokens.iterator().next()
                    val _ = canceledTokens.remove(oldest)
                }
            }
            existing
        } ?: return
        if (ringtone.isPlaying) {
            ringtone.stop()
        }
    }

    fun isPlaying(token: Long): Boolean {
        val ringtone = synchronized(bridgeLock) { ringtones[token] } ?: return false
        return ringtone.isPlaying
    }

    internal companion object {
        internal const val MAX_CANCELED_TOKENS: Int = 32

        private fun createAndroidRingtoneHandle(
            appContext: Context,
            uriString: String?,
            ringtoneType: Int,
            looping: Boolean,
        ): RingtoneHandle? {
            if (Prefs.isSilentNotificationTone(uriString)) return null
            val requestedUri = Prefs.normalizeNotificationToneUri(uriString)?.let { raw ->
                runCatching { raw.toUri() }.getOrNull()
            }
            val defaultUri = runCatching {
                RingtoneManager.getDefaultUri(ringtoneType)
            }.getOrNull() ?: runCatching {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            }.getOrNull()
            val ringtone = runCatching {
                requestedUri?.let { RingtoneManager.getRingtone(appContext, it) }
            }.getOrNull() ?: runCatching {
                defaultUri?.let { RingtoneManager.getRingtone(appContext, it) }
            }.getOrNull() ?: return null

            val usage = if (ringtoneType == RingtoneManager.TYPE_RINGTONE) {
                AudioAttributes.USAGE_NOTIFICATION_RINGTONE
            } else {
                AudioAttributes.USAGE_NOTIFICATION
            }
            ringtone.audioAttributes = AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (looping) {
                ringtone.isLooping = true
            }
            return AndroidRingtoneHandle(ringtone)
        }
    }
}
