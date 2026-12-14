package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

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

    /** Invalidates any cached OS audio policy state so subsequent checks query fresh system state. */
    fun invalidateCachedState() {
        val _ = runCatching { bridge.invalidateCachedState() }
    }

    /**
     * Evaluates OS policy for foreground UI chimes and UI sound previews.
     *
     * Explicit user-initiated UI previews and viewer event chimes may pass
     * [respectSoundEffectsSetting] = `false` to bypass [Settings.System.SOUND_EFFECTS_ENABLED],
     * while still respecting OS Silent, Vibrate, DND, and active call/communication/ringtone modes.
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
        fun invalidateCachedState() = Unit
    }

    internal class AndroidPolicyBridge private constructor(
        private val audioModeProvider: () -> Int,
        private val ringerModeProvider: () -> Int,
        private val interruptionFilterProvider: () -> Int,
        private val soundEffectsEnabledProvider: () -> Boolean,
        private val clockMs: () -> Long,
        private val ttlMs: Long,
        private val refreshExecutor: Executor,
    ) : PolicyBridge {
        constructor(
            appContext: Context,
            clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
            ttlMs: Long = DEFAULT_STATE_CACHE_TTL_MS,
            refreshExecutor: Executor = Dispatchers.IO.asExecutor(),
        ) : this(
            audioManager = runCatching { appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull(),
            notificationManager = runCatching {
                appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            }.getOrNull(),
            appContext = appContext,
            clockMs = clockMs,
            ttlMs = ttlMs,
            refreshExecutor = refreshExecutor,
        )

        private constructor(
            audioManager: AudioManager?,
            notificationManager: NotificationManager?,
            appContext: Context,
            clockMs: () -> Long,
            ttlMs: Long,
            refreshExecutor: Executor,
        ) : this(
            audioModeProvider = {
                runCatching { audioManager?.mode ?: AudioManager.MODE_NORMAL }
                    .getOrDefault(AudioManager.MODE_NORMAL)
            },
            ringerModeProvider = {
                runCatching { audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL }
                    .getOrDefault(AudioManager.RINGER_MODE_NORMAL)
            },
            interruptionFilterProvider = {
                runCatching {
                    notificationManager?.currentInterruptionFilter
                        ?: NotificationManager.INTERRUPTION_FILTER_UNKNOWN
                }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
            },
            soundEffectsEnabledProvider = {
                val resolver = appContext.contentResolver
                runCatching {
                    Settings.System.getInt(resolver, Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0
                }.getOrDefault(true)
            },
            clockMs = clockMs,
            ttlMs = ttlMs,
            refreshExecutor = refreshExecutor,
        )

        internal constructor(
            audioModeProvider: () -> Int,
            ringerModeProvider: () -> Int,
            interruptionFilterProvider: () -> Int,
            soundEffectsEnabledProvider: () -> Boolean,
            clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
            ttlMs: Long = DEFAULT_STATE_CACHE_TTL_MS,
            refreshExecutor: Executor = Dispatchers.IO.asExecutor(),
            @Suppress("UNUSED_PARAMETER")
            testMarker: Unit = Unit,
        ) : this(
            audioModeProvider = audioModeProvider,
            ringerModeProvider = ringerModeProvider,
            interruptionFilterProvider = interruptionFilterProvider,
            soundEffectsEnabledProvider = soundEffectsEnabledProvider,
            clockMs = clockMs,
            ttlMs = ttlMs,
            refreshExecutor = refreshExecutor,
        )

        private data class CachedAudioState(
            val audioMode: Int,
            val ringerMode: Int,
            val interruptionFilter: Int,
            val soundEffectsEnabled: Boolean,
            val fetchedAtMs: Long,
        )

        private val cachedState = AtomicReference<CachedAudioState?>(null)
        private val cacheGeneration = AtomicLong(0L)
        private val refreshInFlight = AtomicBoolean(false)

        override fun getAudioMode(): Int = getOrRefreshState().audioMode

        override fun getRingerMode(): Int = getOrRefreshState().ringerMode

        override fun getCurrentInterruptionFilter(): Int = getOrRefreshState().interruptionFilter

        override fun isSoundEffectsEnabled(): Boolean = getOrRefreshState().soundEffectsEnabled

        override fun invalidateCachedState() {
            val _ = cacheGeneration.incrementAndGet()
            cachedState.set(null)
        }

        private fun getOrRefreshState(): CachedAudioState {
            val now = clockMs()
            val current = cachedState.get()
            if (current != null) {
                if (now - current.fetchedAtMs >= ttlMs) {
                    triggerBackgroundRefresh()
                }
                return current
            }
            return refreshSynchronously()
        }

        private fun refreshSynchronously(): CachedAudioState {
            val generation = cacheGeneration.get()
            val snapshot = querySnapshot(clockMs())
            if (cacheGeneration.get() == generation) {
                cachedState.set(snapshot)
            }
            return snapshot
        }

        private fun triggerBackgroundRefresh() {
            if (!refreshInFlight.compareAndSet(false, true)) return
            val generation = cacheGeneration.get()
            try {
                refreshExecutor.execute {
                    try {
                        val snapshot = querySnapshot(clockMs())
                        if (cacheGeneration.get() == generation) {
                            cachedState.set(snapshot)
                        }
                    } finally {
                        refreshInFlight.set(false)
                    }
                }
            } catch (_: Exception) {
                refreshInFlight.set(false)
            }
        }

        private fun querySnapshot(fetchedAtMs: Long): CachedAudioState = CachedAudioState(
            audioMode = runCatching { audioModeProvider() }.getOrDefault(AudioManager.MODE_NORMAL),
            ringerMode = runCatching { ringerModeProvider() }.getOrDefault(AudioManager.RINGER_MODE_NORMAL),
            interruptionFilter = runCatching { interruptionFilterProvider() }
                .getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN),
            soundEffectsEnabled = runCatching { soundEffectsEnabledProvider() }.getOrDefault(true),
            fetchedAtMs = fetchedAtMs,
        )
    }

    companion object {
        const val DEFAULT_STATE_CACHE_TTL_MS: Long = 2_000L
    }
}
