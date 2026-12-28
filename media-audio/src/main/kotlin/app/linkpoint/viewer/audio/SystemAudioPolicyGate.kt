package app.linkpoint.viewer.audio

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
class SystemAudioPolicyGate constructor(
    private val bridge: PolicyBridge,
) {
    constructor(context: Context) : this(AndroidPolicyBridge(context.applicationContext))

    /** Snapshot of audio policy cache readiness and monotonic update revision. */
    data class PolicyState(
        val isCacheWarm: Boolean,
        val revision: Long,
    )

    /**
     * Reactive stream of policy cache readiness and revision updates.
     * Emits whenever background warmup commits a snapshot, a live audio-mode listener updates the
     * cached mode, or cached state is invalidated.
     */
    val policyState: StateFlow<PolicyState>
        get() = bridge.policyState

    /**
     * Reactive stream of Android OS Do Not Disturb state (`true` when the active interruption
     * filter restricts alerts, i.e., neither [NotificationManager.INTERRUPTION_FILTER_ALL] nor
     * [NotificationManager.INTERRUPTION_FILTER_UNKNOWN]).
     */
    val isDoNotDisturbActive: StateFlow<Boolean>
        get() = bridge.isDoNotDisturbActive

    /** Current Android audio mode, falling back safely to [AudioManager.MODE_NORMAL]. */
    fun audioMode(refreshIfCold: Boolean = true): Int = runCatching { bridge.getAudioMode(refreshIfCold) }.getOrDefault(AudioManager.MODE_NORMAL)

    /** True when Android is not in a phone call, VoIP communication, or ringtone audio mode. */
    fun isAudioModeNormal(refreshIfCold: Boolean = true): Boolean = audioMode(refreshIfCold) == AudioManager.MODE_NORMAL

    /** True when the OS ringer mode permits audible alerts ([AudioManager.RINGER_MODE_NORMAL]). */
    fun isRingerModeAudible(refreshIfCold: Boolean = true): Boolean = runCatching { bridge.getRingerMode(refreshIfCold) }.getOrDefault(AudioManager.RINGER_MODE_NORMAL) ==
        AudioManager.RINGER_MODE_NORMAL

    /**
     * True when Android Do Not Disturb does not restrict alerts
     * ([NotificationManager.INTERRUPTION_FILTER_ALL] or [NotificationManager.INTERRUPTION_FILTER_UNKNOWN]).
     */
    fun isInterruptionFilterAllowed(refreshIfCold: Boolean = true): Boolean {
        val filter = runCatching { bridge.getCurrentInterruptionFilter(refreshIfCold) }
            .getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        return !isDndInterruptionFilter(filter)
    }

    /** True when system touch/UI sound effects are enabled ([Settings.System.SOUND_EFFECTS_ENABLED]). */
    fun isSoundEffectsEnabled(refreshIfCold: Boolean = true): Boolean = runCatching { bridge.isSoundEffectsEnabled(refreshIfCold) }.getOrDefault(true)

    /** True while OS audio policy observers are currently registered. */
    val isObserving: Boolean
        get() = runCatching { bridge.isObserving }.getOrDefault(false)

    /** Reactive stream of [isObserving] transitions. */
    val isObservingState: StateFlow<Boolean>
        get() = bridge.isObservingState

    /** Registers OS audio policy observers (idempotent and exception-safe). */
    fun startObserving() {
        val _ = runCatching { bridge.startObserving() }
    }

    /** Unregisters OS audio policy observers (idempotent and exception-safe). */
    fun stopObserving() {
        val _ = runCatching { bridge.stopObserving() }
    }

    /** Schedules an asynchronous background refresh of the cached OS audio policy snapshot. */
    fun warmUpAsync() {
        val _ = runCatching { bridge.warmUpAsync() }
    }

    /** Invalidates any cached OS audio policy state so subsequent checks query fresh system state. */
    fun invalidateCachedState() {
        val _ = runCatching { bridge.invalidateCachedState() }
    }

    /**
     * Evaluates OS policy for foreground UI chimes and UI sound previews.
     *
     * Explicit user-initiated UI previews and viewer event chimes may pass
     * [respectSoundEffectsSetting] = `false` to bypass [Settings.System.SOUND_EFFECTS_ENABLED],
     * and VIP alerts may pass [bypassDnd] = `true` to bypass Android Do Not Disturb while still
     * respecting OS Silent, Vibrate, and active call/communication/ringtone modes.
     */
    fun allowsUiChime(
        respectSoundEffectsSetting: Boolean = true,
        bypassDnd: Boolean = false,
        refreshIfCold: Boolean = true,
    ): Boolean {
        if (!isAudioModeNormal(refreshIfCold)) return false
        if (!isRingerModeAudible(refreshIfCold)) return false
        if (!bypassDnd && !isInterruptionFilterAllowed(refreshIfCold)) return false
        if (respectSoundEffectsSetting && !isSoundEffectsEnabled(refreshIfCold)) return false
        return true
    }

    /**
     * Evaluates OS policy for explicit user-initiated notification tone previews in Sound settings.
     * Bypasses [Settings.System.SOUND_EFFECTS_ENABLED], but strictly enforces OS Silent, Vibrate,
     * Do Not Disturb, and call/communication/ringtone audio modes.
     */
    fun allowsTonePreview(refreshIfCold: Boolean = true): Boolean = allowsUiChime(
        respectSoundEffectsSetting = false,
        refreshIfCold = refreshIfCold,
    )

    /**
     * Evaluates OS policy for foreground incoming voice call ringtones.
     * Strictly enforces OS Silent, Vibrate, and suppresses ringing during active cellular, VoIP,
     * or ringtone audio modes. Enforces OS Do Not Disturb unless [bypassDnd] is `true` (e.g.
     * for starred VIP friend direct P2P voice calls).
     */
    fun allowsIncomingRingtone(bypassDnd: Boolean = false): Boolean {
        if (!isAudioModeNormal()) return false
        if (!isRingerModeAudible()) return false
        if (!bypassDnd && !isInterruptionFilterAllowed()) return false
        return true
    }

    /**
     * Evaluates OS policy for Commute Mode spoken readout (Text-to-Speech).
     * Strictly enforces OS Silent, Vibrate, and suppresses speech during active cellular, VoIP,
     * or ringtone audio modes, while bypassing [Settings.System.SOUND_EFFECTS_ENABLED] because
     * spoken readout is speech playback rather than a touch sound effect. VIP alerts may pass
     * [bypassDnd] = `true` to break through Android Do Not Disturb.
     */
    fun allowsSpokenReadout(
        bypassDnd: Boolean = false,
        refreshIfCold: Boolean = true,
    ): Boolean {
        if (!isAudioModeNormal(refreshIfCold)) return false
        if (!isRingerModeAudible(refreshIfCold)) return false
        if (!bypassDnd && !isInterruptionFilterAllowed(refreshIfCold)) return false
        return true
    }

    interface PolicyBridge {
        val policyState: StateFlow<PolicyState>
            get() = ALWAYS_WARM_POLICY_STATE

        val isDoNotDisturbActive: StateFlow<Boolean>
            get() = DEFAULT_DND_ACTIVE_STATE

        val isObserving: Boolean
            get() = false

        val isObservingState: StateFlow<Boolean>
            get() = DEFAULT_OBSERVING_STATE

        fun getAudioMode(): Int
        fun getAudioMode(refreshIfCold: Boolean): Int = getAudioMode()
        fun getRingerMode(): Int
        fun getRingerMode(refreshIfCold: Boolean): Int = getRingerMode()
        fun getCurrentInterruptionFilter(): Int
        fun getCurrentInterruptionFilter(refreshIfCold: Boolean): Int = getCurrentInterruptionFilter()
        fun isSoundEffectsEnabled(): Boolean
        fun isSoundEffectsEnabled(refreshIfCold: Boolean): Boolean = isSoundEffectsEnabled()
        fun invalidateCachedState() = Unit
        fun startObserving() = Unit
        fun stopObserving() = Unit
        fun warmUpAsync() = Unit
    }

    class AndroidPolicyBridge private constructor(
        private val audioModeProvider: () -> Int,
        private val ringerModeProvider: () -> Int,
        private val interruptionFilterProvider: () -> Int,
        private val soundEffectsEnabledProvider: () -> Boolean,
        private val clockMs: () -> Long,
        private val ttlMs: Long,
        private val refreshExecutor: Executor,
        private val sdkInt: Int,
        private val observerHandle: ObserverHandle,
    ) : PolicyBridge {
        interface ObserverHandle {
            fun register(
                onPolicyChanged: () -> Unit,
                onAudioModeChanged: (Int) -> Unit,
            )

            fun unregister()
        }

        private object NoOpObserverHandle : ObserverHandle {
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
            appContext: Context,
            clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
            ttlMs: Long = DEFAULT_STATE_CACHE_TTL_MS,
            refreshExecutor: Executor = Dispatchers.IO.asExecutor(),
            sdkInt: Int = Build.VERSION.SDK_INT,
        ) : this(
            audioManager = runCatching { appContext.getSystemService(AudioManager::class.java) }.getOrNull(),
            notificationManager = runCatching {
                appContext.getSystemService(NotificationManager::class.java)
            }.getOrNull(),
            appContext = appContext,
            clockMs = clockMs,
            ttlMs = ttlMs,
            refreshExecutor = refreshExecutor,
            sdkInt = sdkInt,
        )

        private constructor(
            audioManager: AudioManager?,
            notificationManager: NotificationManager?,
            appContext: Context,
            clockMs: () -> Long,
            ttlMs: Long,
            refreshExecutor: Executor,
            sdkInt: Int,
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
            sdkInt = sdkInt,
            observerHandle = AndroidObserverHandle(
                appContext = appContext,
                audioManager = audioManager,
                refreshExecutor = refreshExecutor,
                sdkInt = sdkInt,
            ),
        )

        constructor(
            audioModeProvider: () -> Int,
            ringerModeProvider: () -> Int,
            interruptionFilterProvider: () -> Int,
            soundEffectsEnabledProvider: () -> Boolean,
            clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
            ttlMs: Long = DEFAULT_STATE_CACHE_TTL_MS,
            refreshExecutor: Executor = Dispatchers.IO.asExecutor(),
            sdkInt: Int = Build.VERSION.SDK_INT,
            observerHandle: ObserverHandle = NoOpObserverHandle,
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
            sdkInt = sdkInt,
            observerHandle = observerHandle,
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
        private val audioModeGeneration = AtomicLong(0L)
        private val latestObservedAudioMode = AtomicInteger(UNSET_AUDIO_MODE)
        private val _policyState = MutableStateFlow(PolicyState(isCacheWarm = false, revision = 0L))
        override val policyState: StateFlow<PolicyState> = _policyState.asStateFlow()
        private val _isDoNotDisturbActive = MutableStateFlow(false)
        override val isDoNotDisturbActive: StateFlow<Boolean> = _isDoNotDisturbActive.asStateFlow()
        private val _isObservingState = MutableStateFlow(false)
        override val isObservingState: StateFlow<Boolean> = _isObservingState.asStateFlow()
        private val refreshInFlight = AtomicBoolean(false)
        private val refreshPending = AtomicBoolean(false)
        private val pendingRefreshGeneration = AtomicLong(-1L)
        private val observerLock = Any()
        private var observing: Boolean = false

        override val isObserving: Boolean
            get() = synchronized(observerLock) { observing }

        override fun getAudioMode(): Int = getAudioMode(refreshIfCold = true)

        override fun getAudioMode(refreshIfCold: Boolean): Int = getOrRefreshState(checkLegacyAudioModeTtl = true, refreshIfCold = refreshIfCold).audioMode

        override fun getRingerMode(): Int = getRingerMode(refreshIfCold = true)

        override fun getRingerMode(refreshIfCold: Boolean): Int = getOrRefreshState(checkLegacyAudioModeTtl = false, refreshIfCold = refreshIfCold).ringerMode

        override fun getCurrentInterruptionFilter(): Int = getCurrentInterruptionFilter(refreshIfCold = true)

        override fun getCurrentInterruptionFilter(refreshIfCold: Boolean): Int = getOrRefreshState(checkLegacyAudioModeTtl = false, refreshIfCold = refreshIfCold).interruptionFilter

        override fun isSoundEffectsEnabled(): Boolean = isSoundEffectsEnabled(refreshIfCold = true)

        override fun isSoundEffectsEnabled(refreshIfCold: Boolean): Boolean = getOrRefreshState(checkLegacyAudioModeTtl = false, refreshIfCold = refreshIfCold).soundEffectsEnabled

        override fun startObserving() {
            synchronized(observerLock) {
                if (observing) return
                observing = true
                val registered = runCatching {
                    observerHandle.register(
                        onPolicyChanged = { triggerBackgroundRefresh() },
                        onAudioModeChanged = { mode -> onAudioModeChanged(mode) },
                    )
                }.isSuccess
                if (!registered) {
                    observing = false
                }
                _isObservingState.value = observing
            }
        }

        override fun stopObserving() {
            synchronized(observerLock) {
                if (!observing) return
                observing = false
                val _ = runCatching { observerHandle.unregister() }
                _isObservingState.value = false
                clearCachedState()
            }
        }

        override fun warmUpAsync() {
            triggerBackgroundRefresh()
        }

        override fun invalidateCachedState() {
            clearCachedState()
            if (isObserving) {
                triggerBackgroundRefresh()
            }
        }

        private fun clearCachedState() {
            refreshPending.set(false)
            val _ = cacheGeneration.incrementAndGet()
            latestObservedAudioMode.set(UNSET_AUDIO_MODE)
            cachedState.set(null)
            _policyState.update { current ->
                if (current.isCacheWarm) current.copy(isCacheWarm = false) else current
            }
        }

        private fun onAudioModeChanged(mode: Int) {
            latestObservedAudioMode.set(mode)
            val _ = audioModeGeneration.incrementAndGet()
            val updated = cachedState.updateAndGet { current ->
                current?.copy(audioMode = mode)
            }
            if (updated != null) {
                _policyState.update { current ->
                    PolicyState(
                        isCacheWarm = cachedState.get() != null,
                        revision = current.revision + 1L,
                    )
                }
            } else {
                triggerBackgroundRefresh()
            }
        }

        private fun getOrRefreshState(
            checkLegacyAudioModeTtl: Boolean,
            refreshIfCold: Boolean = true,
        ): CachedAudioState {
            val current = cachedState.get()
            if (current == null) {
                if (refreshIfCold) {
                    triggerBackgroundRefresh()
                }
                return FAIL_CLOSED_STATE
            }
            if (
                refreshIfCold &&
                checkLegacyAudioModeTtl &&
                sdkInt < Build.VERSION_CODES.S &&
                clockMs() - current.fetchedAtMs >= ttlMs
            ) {
                triggerBackgroundRefresh()
            }
            return current
        }

        private fun triggerBackgroundRefresh() {
            pendingRefreshGeneration.set(cacheGeneration.get())
            refreshPending.set(true)
            drainBackgroundRefresh()
        }

        private fun drainBackgroundRefresh() {
            if (!refreshInFlight.compareAndSet(false, true)) return
            try {
                refreshExecutor.execute {
                    try {
                        while (refreshPending.getAndSet(false)) {
                            val generation = pendingRefreshGeneration.get()
                            val modeGeneration = audioModeGeneration.get()
                            val snapshot = querySnapshot(clockMs())
                            if (cacheGeneration.get() == generation) {
                                val committed = cachedState.updateAndGet { current ->
                                    if (cacheGeneration.get() != generation) {
                                        current
                                    } else if (audioModeGeneration.get() != modeGeneration) {
                                        val preservedAudioMode = current?.audioMode
                                            ?: latestObservedAudioMode.get().takeIf { it != UNSET_AUDIO_MODE }
                                            ?: snapshot.audioMode
                                        snapshot.copy(audioMode = preservedAudioMode)
                                    } else {
                                        snapshot
                                    }
                                }
                                if (committed != null && cacheGeneration.get() == generation) {
                                    _isDoNotDisturbActive.value = isDndInterruptionFilter(committed.interruptionFilter)
                                    _policyState.update { current ->
                                        if (cacheGeneration.get() == generation && cachedState.get() != null) {
                                            PolicyState(isCacheWarm = true, revision = current.revision + 1L)
                                        } else {
                                            current.copy(isCacheWarm = cachedState.get() != null)
                                        }
                                    }
                                }
                            }
                        }
                    } finally {
                        refreshInFlight.set(false)
                        if (refreshPending.get()) {
                            drainBackgroundRefresh()
                        }
                    }
                }
            } catch (_: Exception) {
                refreshPending.set(false)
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

        private companion object {
            const val UNSET_AUDIO_MODE: Int = Int.MIN_VALUE

            val FAIL_CLOSED_STATE = CachedAudioState(
                audioMode = AudioManager.MODE_IN_COMMUNICATION,
                ringerMode = AudioManager.RINGER_MODE_SILENT,
                interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE,
                soundEffectsEnabled = false,
                fetchedAtMs = 0L,
            )
        }
    }

    companion object {
        const val DEFAULT_STATE_CACHE_TTL_MS: Long = 2_000L
        private val ALWAYS_WARM_POLICY_STATE: StateFlow<PolicyState> = MutableStateFlow(
            PolicyState(isCacheWarm = true, revision = 0L),
        ).asStateFlow()
        private val DEFAULT_DND_ACTIVE_STATE: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        private val DEFAULT_OBSERVING_STATE: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

        /**
         * Returns `true` when [interruptionFilter] represents an active Android Do Not Disturb
         * restriction (`PRIORITY`, `NONE`, or `ALARMS`), and `false` for `ALL` or `UNKNOWN`.
         */
        internal fun isDndInterruptionFilter(interruptionFilter: Int): Boolean = interruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            interruptionFilter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }
}
