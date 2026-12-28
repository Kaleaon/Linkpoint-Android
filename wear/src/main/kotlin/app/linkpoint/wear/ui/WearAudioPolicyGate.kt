package app.linkpoint.wear.ui

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import app.linkpoint.core.wear.WearPresenceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Snapshot of Android OS audio policy inputs consulted by [WearAudioPolicyGate].
 */
data class WearOsAudioPolicyState(
    val audioMode: Int = AudioManager.MODE_NORMAL,
    val ringerMode: Int = AudioManager.RINGER_MODE_NORMAL,
    val interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
    val soundEffectsEnabled: Boolean = true,
) {
    val isAudioModeNormal: Boolean
        get() = audioMode == AudioManager.MODE_NORMAL

    val isRingerModeAudible: Boolean
        get() = ringerMode == AudioManager.RINGER_MODE_NORMAL

    val isInterruptionFilterAllowed: Boolean
        get() = interruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL ||
            interruptionFilter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN

    fun allowsUiSound(): Boolean = isAudioModeNormal &&
        isRingerModeAudible &&
        isInterruptionFilterAllowed &&
        soundEffectsEnabled

    companion object {
        val FAIL_CLOSED = WearOsAudioPolicyState(
            audioMode = AudioManager.MODE_IN_COMMUNICATION,
            ringerMode = AudioManager.RINGER_MODE_SILENT,
            interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE,
            soundEffectsEnabled = false,
        )
    }
}

/**
 * Policy decision emitted by [WearAudioPolicyGate.evaluateFeedback].
 */
data class WearAudioDecision(
    val allowAudio: Boolean,
    val allowHapticFallback: Boolean,
    val allowHaptics: Boolean,
)

/**
 * Lightweight Wear OS audio policy gate that caches Android OS audio state asynchronously
 * (avoiding main-thread system-service IPCs on every tap) and refreshes on lifecycle/broadcast
 * updates.
 *
 * Keeps `:wear` independent of `:core` and `:media-audio`.
 */
class WearAudioPolicyGate internal constructor(
    private val queryOsState: () -> WearOsAudioPolicyState,
    private val observerHandle: ObserverHandle,
    private val refreshExecutor: Executor = Dispatchers.IO.asExecutor(),
) {
    internal interface ObserverHandle {
        fun register(
            onPolicyChanged: () -> Unit,
            onAudioModeChanged: (Int) -> Unit,
        )

        fun unregister()
    }

    internal object NoOpObserverHandle : ObserverHandle {
        override fun register(
            onPolicyChanged: () -> Unit,
            onAudioModeChanged: (Int) -> Unit,
        ) = Unit

        override fun unregister() = Unit
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object Api31ModeChangedBridge {
        fun register(
            audioManager: AudioManager,
            executor: Executor,
            onModeChanged: (Int) -> Unit,
        ): () -> Unit {
            val listener = AudioManager.OnModeChangedListener { mode -> onModeChanged(mode) }
            audioManager.addOnModeChangedListener(executor, listener)
            return { audioManager.removeOnModeChangedListener(listener) }
        }
    }

    private class AndroidObserverHandle(
        private val appContext: Context,
        private val audioManager: AudioManager?,
        private val refreshExecutor: Executor,
        private val sdkInt: Int,
    ) : ObserverHandle {
        private var policyReceiver: BroadcastReceiver? = null
        private var soundEffectsObserver: ContentObserver? = null
        private var unregisterModeListener: (() -> Unit)? = null

        override fun register(
            onPolicyChanged: () -> Unit,
            onAudioModeChanged: (Int) -> Unit,
        ) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val action = intent?.action
                    if (
                        action == AudioManager.RINGER_MODE_CHANGED_ACTION ||
                        action == NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED
                    ) {
                        onPolicyChanged()
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            }
            val receiverRegistered = runCatching {
                val _ = ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }.isSuccess
            if (receiverRegistered) {
                policyReceiver = receiver
            }

            val soundEffectsUri = runCatching {
                Settings.System.getUriFor(Settings.System.SOUND_EFFECTS_ENABLED)
            }.getOrNull()
            if (soundEffectsUri != null) {
                val handler = runCatching { Looper.getMainLooper()?.let(::Handler) }.getOrNull()
                val observer = object : ContentObserver(handler) {
                    override fun onChange(selfChange: Boolean) {
                        onPolicyChanged()
                    }
                }
                val observerRegistered = runCatching {
                    appContext.contentResolver.registerContentObserver(soundEffectsUri, false, observer)
                }.isSuccess
                if (observerRegistered) {
                    soundEffectsObserver = observer
                }
            }

            val manager = audioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sdkInt >= Build.VERSION_CODES.S && manager != null) {
                val _ = runCatching {
                    unregisterModeListener = Api31ModeChangedBridge.register(
                        audioManager = manager,
                        executor = refreshExecutor,
                        onModeChanged = onAudioModeChanged,
                    )
                }
            }
        }

        override fun unregister() {
            val receiver = policyReceiver
            policyReceiver = null
            if (receiver != null) {
                val _ = runCatching { appContext.unregisterReceiver(receiver) }
            }

            val observer = soundEffectsObserver
            soundEffectsObserver = null
            if (observer != null) {
                val _ = runCatching { appContext.contentResolver.unregisterContentObserver(observer) }
            }

            val unregisterMode = unregisterModeListener
            unregisterModeListener = null
            if (unregisterMode != null) {
                val _ = runCatching { unregisterMode() }
            }
        }
    }

    constructor(
        context: Context,
        refreshExecutor: Executor = Dispatchers.IO.asExecutor(),
        sdkInt: Int = Build.VERSION.SDK_INT,
    ) : this(
        appContext = context.applicationContext ?: context,
        audioManager = runCatching {
            (context.applicationContext ?: context).getSystemService(AudioManager::class.java)
        }.getOrNull(),
        notificationManager = runCatching {
            (context.applicationContext ?: context).getSystemService(NotificationManager::class.java)
        }.getOrNull(),
        refreshExecutor = refreshExecutor,
        sdkInt = sdkInt,
    )

    private constructor(
        appContext: Context,
        audioManager: AudioManager?,
        notificationManager: NotificationManager?,
        refreshExecutor: Executor,
        sdkInt: Int,
    ) : this(
        queryOsState = {
            WearOsAudioPolicyState(
                audioMode = runCatching { audioManager?.mode ?: AudioManager.MODE_NORMAL }
                    .getOrDefault(AudioManager.MODE_NORMAL),
                ringerMode = runCatching { audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL }
                    .getOrDefault(AudioManager.RINGER_MODE_NORMAL),
                interruptionFilter = runCatching {
                    notificationManager?.currentInterruptionFilter
                        ?: NotificationManager.INTERRUPTION_FILTER_UNKNOWN
                }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN),
                soundEffectsEnabled = runCatching {
                    Settings.System.getInt(
                        appContext.contentResolver,
                        Settings.System.SOUND_EFFECTS_ENABLED,
                        1,
                    ) != 0
                }.getOrDefault(true),
            )
        },
        observerHandle = AndroidObserverHandle(
            appContext = appContext,
            audioManager = audioManager,
            refreshExecutor = refreshExecutor,
            sdkInt = sdkInt,
        ),
        refreshExecutor = refreshExecutor,
    )

    private val cachedState = AtomicReference<WearOsAudioPolicyState?>(null)
    private val refreshInFlight = AtomicBoolean(false)
    private val refreshPending = AtomicBoolean(false)
    private val observerLock = Any()
    private var observing = false

    fun currentOsState(): WearOsAudioPolicyState {
        val current = cachedState.get()
        if (current != null) return current
        refreshAsync()
        return WearOsAudioPolicyState.FAIL_CLOSED
    }

    fun evaluateFeedback(
        snapshot: WearPresenceSnapshot,
        localUiAudioMuted: Boolean,
        osState: WearOsAudioPolicyState = currentOsState(),
    ): WearAudioDecision {
        val allowAudio = !localUiAudioMuted &&
            snapshot.uiSoundsEnabled &&
            !snapshot.voiceActive &&
            osState.allowsUiSound()
        val allowHaptics = snapshot.hapticFeedbackEnabled
        return WearAudioDecision(
            allowAudio = allowAudio,
            allowHapticFallback = !allowAudio && allowHaptics,
            allowHaptics = allowHaptics,
        )
    }

    fun startObserving() {
        synchronized(observerLock) {
            if (observing) return
            observing = true
            val registered = runCatching {
                observerHandle.register(
                    onPolicyChanged = { refreshAsync() },
                    onAudioModeChanged = { mode -> onAudioModeChanged(mode) },
                )
            }.isSuccess
            if (!registered) {
                observing = false
            }
        }
        refreshAsync()
    }

    fun stopObserving() {
        synchronized(observerLock) {
            if (!observing) return
            observing = false
            val _ = runCatching { observerHandle.unregister() }
        }
    }

    fun refreshAsync() {
        refreshPending.set(true)
        drainRefresh()
    }

    private fun onAudioModeChanged(mode: Int) {
        val updated = cachedState.updateAndGet { current ->
            current?.copy(audioMode = mode)
        }
        if (updated == null) {
            refreshAsync()
        }
    }

    private fun drainRefresh() {
        if (!refreshInFlight.compareAndSet(false, true)) return
        try {
            refreshExecutor.execute {
                try {
                    while (refreshPending.getAndSet(false)) {
                        val next = runCatching { queryOsState() }.getOrNull()
                        if (next != null) {
                            cachedState.set(next)
                        }
                    }
                } finally {
                    refreshInFlight.set(false)
                    if (refreshPending.get()) {
                        drainRefresh()
                    }
                }
            }
        } catch (_: Exception) {
            refreshPending.set(false)
            refreshInFlight.set(false)
        }
    }
}
