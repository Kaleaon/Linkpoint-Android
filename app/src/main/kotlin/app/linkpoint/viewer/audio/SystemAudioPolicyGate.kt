package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.provider.Settings

/**
 * Shared Android OS audio policy gate consulted by foreground UI chimes, incoming call ringtones,
 * and notification tone previews.
 *
 * Centralizes reads of [AudioManager.getMode], [AudioManager.getRingerMode],
 * [NotificationManager.getCurrentInterruptionFilter], and
 * [Settings.System.SOUND_EFFECTS_ENABLED] behind a JVM-testable [PolicyBridge].
 */
class SystemAudioPolicyGate internal constructor(
    private val bridge: PolicyBridge,
) {
    constructor(context: Context) : this(AndroidPolicyBridge(context.applicationContext))

    /** Current Android audio mode, falling back safely to [AudioManager.MODE_NORMAL]. */
    fun audioMode(): Int = runCatching { bridge.getAudioMode() }.getOrDefault(AudioManager.MODE_NORMAL)

    /** True when Android is not in a phone call, VoIP communication, or ringtone audio mode. */
    fun isAudioModeNormal(): Boolean = audioMode() == AudioManager.MODE_NORMAL

    /** True when the OS ringer mode permits audible alerts ([AudioManager.RINGER_MODE_NORMAL]). */
    fun isRingerModeAudible(): Boolean = runCatching { bridge.getRingerMode() }.getOrDefault(AudioManager.RINGER_MODE_NORMAL) ==
        AudioManager.RINGER_MODE_NORMAL

    /**
     * True when Android Do Not Disturb does not restrict alerts
     * ([NotificationManager.INTERRUPTION_FILTER_ALL] or [NotificationManager.INTERRUPTION_FILTER_UNKNOWN]).
     */
    fun isInterruptionFilterAllowed(): Boolean {
        val filter = runCatching { bridge.getCurrentInterruptionFilter() }
            .getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        return filter == NotificationManager.INTERRUPTION_FILTER_ALL ||
            filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    /** True when system touch/UI sound effects are enabled ([Settings.System.SOUND_EFFECTS_ENABLED]). */
    fun isSoundEffectsEnabled(): Boolean = runCatching { bridge.isSoundEffectsEnabled() }.getOrDefault(true)

    /**
     * Evaluates OS policy for foreground UI chimes and UI sound previews.
     *
     * Explicit user-initiated UI previews may pass [respectSoundEffectsSetting] = `false` to bypass
     * [Settings.System.SOUND_EFFECTS_ENABLED], while still respecting OS Silent, Vibrate, DND, and
     * active call/communication/ringtone modes.
     */
    fun allowsUiChime(respectSoundEffectsSetting: Boolean = true): Boolean {
        if (!isAudioModeNormal()) return false
        if (!isRingerModeAudible()) return false
        if (!isInterruptionFilterAllowed()) return false
        if (respectSoundEffectsSetting && !isSoundEffectsEnabled()) return false
        return true
    }

    /**
     * Evaluates OS policy for explicit user-initiated notification tone previews in Sound settings.
     * Bypasses [Settings.System.SOUND_EFFECTS_ENABLED], but strictly enforces OS Silent, Vibrate,
     * Do Not Disturb, and call/communication/ringtone audio modes.
     */
    fun allowsTonePreview(): Boolean = allowsUiChime(respectSoundEffectsSetting = false)

    /**
     * Evaluates OS policy for foreground incoming voice call ringtones.
     * Strictly enforces OS Silent, Vibrate, Do Not Disturb, and suppresses ringing during active
     * cellular or VoIP calls.
     */
    fun allowsIncomingRingtone(): Boolean {
        val mode = audioMode()
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
            return false
        }
        if (!isRingerModeAudible()) return false
        if (!isInterruptionFilterAllowed()) return false
        return true
    }

    internal interface PolicyBridge {
        fun getAudioMode(): Int
        fun getRingerMode(): Int
        fun getCurrentInterruptionFilter(): Int
        fun isSoundEffectsEnabled(): Boolean
    }

    internal class AndroidPolicyBridge(
        appContext: Context,
    ) : PolicyBridge {
        private val audioManager: AudioManager? =
            runCatching { appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()
        private val notificationManager: NotificationManager? =
            runCatching { appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager }.getOrNull()
        private val contentResolver = appContext.contentResolver

        override fun getAudioMode(): Int = runCatching { audioManager?.mode ?: AudioManager.MODE_NORMAL }
            .getOrDefault(AudioManager.MODE_NORMAL)

        override fun getRingerMode(): Int = runCatching { audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL }
            .getOrDefault(AudioManager.RINGER_MODE_NORMAL)

        override fun getCurrentInterruptionFilter(): Int = runCatching {
            notificationManager?.currentInterruptionFilter
                ?: NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)

        override fun isSoundEffectsEnabled(): Boolean = runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0
        }.getOrDefault(true)
    }
}
