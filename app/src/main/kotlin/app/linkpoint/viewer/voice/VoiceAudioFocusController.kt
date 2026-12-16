package app.linkpoint.viewer.voice

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages Android voice-communication audio focus, headset/Bluetooth routing,
 * and `ACTION_AUDIO_BECOMING_NOISY` handling for active WebRTC voice peer connections.
 *
 * - Requests `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE` with `USAGE_VOICE_COMMUNICATION`
 *   and `CONTENT_TYPE_SPEECH` on [acquire], and abandons focus cleanly on [release].
 * - On API 31+, routes communication audio using `AudioManager.setCommunicationDevice`
 *   and observes changes with `OnCommunicationDeviceChangedListener` + `AudioDeviceCallback`.
 * - On API 26–30, manages Bluetooth SCO with `startBluetoothSco`, `setBluetoothScoOn`,
 *   and `ACTION_SCO_AUDIO_STATE_UPDATED`.
 * - Registers dynamic receivers with `ContextCompat.RECEIVER_NOT_EXPORTED` and unregisters
 *   all listeners/receivers idempotently on [release].
 */
class VoiceAudioFocusController internal constructor(
    private val bridge: AudioBridge,
    private val sdkInt: Int,
    private val onFocusSuspended: () -> Unit,
    private val onFocusRestored: () -> Unit,
    private val onFocusLostPermanently: () -> Unit = onFocusSuspended,
    private val onAudioModeChanged: () -> Unit = {},
) {
    constructor(
        context: Context,
        onFocusSuspended: () -> Unit,
        onFocusRestored: () -> Unit,
        onFocusLostPermanently: () -> Unit = onFocusSuspended,
        coordinator: AppAudioFocusCoordinator? = null,
        onAudioModeChanged: () -> Unit = {},
    ) : this(
        bridge = AndroidAudioBridge(context.applicationContext, coordinator),
        sdkInt = Build.VERSION.SDK_INT,
        onFocusSuspended = onFocusSuspended,
        onFocusRestored = onFocusRestored,
        onFocusLostPermanently = onFocusLostPermanently,
        onAudioModeChanged = onAudioModeChanged,
    )

    private val acquired = AtomicBoolean(false)

    @Volatile
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL

    @Volatile
    private var previousSpeakerphoneOn: Boolean = false

    @Volatile
    private var scoRequested: Boolean = false

    @Volatile
    private var routingSuspended: Boolean = false

    @Volatile
    var isFocusMuted: Boolean = false
        private set

    @Volatile
    var isFocusDucked: Boolean = false
        private set

    @Volatile
    var activeCommunicationDeviceType: Int? = null
        private set

    val isAcquired: Boolean
        get() = acquired.get()

    /**
     * Acquire voice communication audio focus, set audio mode, and configure headset routing.
     * Idempotent when already acquired. Returns `true` when focus is held.
     */
    fun acquire(): Boolean {
        if (!acquired.compareAndSet(false, true)) return !isFocusMuted
        previousAudioMode = bridge.getMode()
        if (sdkInt < Build.VERSION_CODES.S) {
            previousSpeakerphoneOn = bridge.isSpeakerphoneOn()
        }
        val result = runCatching {
            bridge.requestAudioFocus { focusChange -> onAudioFocusChange(focusChange) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            isFocusMuted = true
            isFocusDucked = false
            routingSuspended = false
            acquired.set(false)
            return false
        }
        isFocusMuted = false
        isFocusDucked = false
        routingSuspended = false
        setAudioMode(AudioManager.MODE_IN_COMMUNICATION)
        val _ = runCatching { bridge.registerAudioBecomingNoisyReceiver { onAudioBecomingNoisy() } }

        if (sdkInt >= Build.VERSION_CODES.S) {
            val _ = runCatching {
                bridge.registerCommunicationDeviceListener { type ->
                    if (acquired.get() && !isFocusMuted) {
                        activeCommunicationDeviceType = type
                    }
                }
            }
            val _ = runCatching { bridge.registerAudioDeviceCallback { refreshCommunicationRouting() } }
            refreshCommunicationRouting()
        } else {
            val _ = runCatching {
                bridge.registerScoStateReceiver { state, isInitialSticky ->
                    onScoAudioStateUpdated(state, isInitialSticky)
                }
            }
            val _ = runCatching { bridge.registerAudioDeviceCallback { refreshLegacyRouting() } }
            refreshLegacyRouting()
        }
        return true
    }

    /**
     * Re-acquire voice communication focus after `AUDIOFOCUS_LOSS` (when released) or while
     * suspended by a transient loss. Restores `MODE_IN_COMMUNICATION` and headset routing when
     * focus is granted.
     */
    fun reacquire(): Boolean {
        if (!acquired.get()) {
            return acquire()
        }
        if (!isFocusMuted && !routingSuspended) return true
        val result = runCatching {
            bridge.requestAudioFocus { focusChange -> onAudioFocusChange(focusChange) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            return false
        }
        isFocusMuted = false
        isFocusDucked = false
        routingSuspended = false
        setAudioMode(AudioManager.MODE_IN_COMMUNICATION)
        if (sdkInt >= Build.VERSION_CODES.S) {
            refreshCommunicationRouting()
        } else {
            refreshLegacyRouting()
        }
        return true
    }

    /** Abandon audio focus, unregister all receivers/listeners, and restore prior audio mode and routing. Idempotent. */
    fun release() {
        releaseInternal(externalLoss = false)
    }

    private fun suspendRoutingAndMode() {
        if (routingSuspended) return
        routingSuspended = true
        activeCommunicationDeviceType = null
        if (sdkInt >= Build.VERSION_CODES.S) {
            val _ = runCatching { bridge.clearCommunicationDevice() }
        } else {
            if (scoRequested) {
                scoRequested = false
                val _ = runCatching { bridge.setBluetoothScoOn(false) }
                val _ = runCatching { bridge.stopBluetoothSco() }
            }
            val _ = runCatching { bridge.setSpeakerphoneOn(previousSpeakerphoneOn) }
        }
        setAudioMode(previousAudioMode)
    }

    private fun releaseInternal(externalLoss: Boolean) {
        if (!acquired.compareAndSet(true, false)) return
        isFocusDucked = false
        val _ = runCatching { bridge.unregisterAudioBecomingNoisyReceiver() }
        val _ = runCatching { bridge.unregisterAudioDeviceCallback() }
        if (sdkInt >= Build.VERSION_CODES.S) {
            val _ = runCatching { bridge.unregisterCommunicationDeviceListener() }
        } else {
            val _ = runCatching { bridge.unregisterScoStateReceiver() }
        }
        suspendRoutingAndMode()
        routingSuspended = false
        val _ = runCatching { bridge.abandonAudioFocus(externalLoss = externalLoss) }
    }

    private fun setAudioMode(mode: Int) {
        val _ = runCatching { bridge.setMode(mode) }
        val _ = runCatching { onAudioModeChanged() }
    }

    internal fun onAudioFocusChange(focusChange: Int) {
        if (!acquired.get()) return
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                isFocusDucked = false
                isFocusMuted = true
                onFocusSuspended()
                suspendRoutingAndMode()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isFocusDucked = true
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                val shouldRestore = isFocusMuted || routingSuspended
                isFocusDucked = false
                if (shouldRestore) {
                    isFocusMuted = false
                    routingSuspended = false
                    setAudioMode(AudioManager.MODE_IN_COMMUNICATION)
                    if (sdkInt >= Build.VERSION_CODES.S) {
                        refreshCommunicationRouting()
                    } else {
                        refreshLegacyRouting()
                    }
                    onFocusRestored()
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                isFocusDucked = false
                isFocusMuted = true
                onFocusSuspended()
                releaseInternal(externalLoss = true)
                if (onFocusLostPermanently !== onFocusSuspended) {
                    onFocusLostPermanently()
                }
            }
        }
    }

    internal fun onAudioBecomingNoisy() {
        if (!acquired.get() || isFocusMuted) return
        if (sdkInt >= Build.VERSION_CODES.S) {
            refreshCommunicationRouting()
        } else {
            if (scoRequested) {
                scoRequested = false
                val _ = runCatching { bridge.setBluetoothScoOn(false) }
                val _ = runCatching { bridge.stopBluetoothSco() }
            }
            val _ = runCatching { bridge.setSpeakerphoneOn(false) }
            activeCommunicationDeviceType = selectLegacyFallbackDeviceType(bridge.getAvailableOutputDeviceTypes())
        }
    }

    internal fun onScoAudioStateUpdated(
        state: Int,
        isInitialSticky: Boolean = false,
    ) {
        if (isInitialSticky || !acquired.get() || isFocusMuted || sdkInt >= Build.VERSION_CODES.S) return
        when (state) {
            LegacyAudioApi26To30.SCO_AUDIO_STATE_CONNECTED -> {
                val _ = runCatching { bridge.setSpeakerphoneOn(false) }
                val _ = runCatching { bridge.setBluetoothScoOn(true) }
                activeCommunicationDeviceType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }

            LegacyAudioApi26To30.SCO_AUDIO_STATE_DISCONNECTED -> {
                if (scoRequested) {
                    scoRequested = false
                    val _ = runCatching { bridge.setBluetoothScoOn(false) }
                    val _ = runCatching { bridge.stopBluetoothSco() }
                } else {
                    val _ = runCatching { bridge.setBluetoothScoOn(false) }
                }
                val _ = runCatching { bridge.setSpeakerphoneOn(false) }
                activeCommunicationDeviceType = selectLegacyFallbackDeviceType(bridge.getAvailableOutputDeviceTypes())
            }
        }
    }

    internal fun refreshCommunicationRouting() {
        if (!acquired.get() || isFocusMuted || sdkInt < Build.VERSION_CODES.S) return
        val preferred = selectPreferredDeviceType(bridge.getAvailableCommunicationDeviceTypes())
        if (preferred != null) {
            val applied = runCatching { bridge.setCommunicationDeviceByType(preferred) }.getOrDefault(false)
            if (applied) {
                activeCommunicationDeviceType = preferred
            }
        } else {
            val _ = runCatching { bridge.clearCommunicationDevice() }
            activeCommunicationDeviceType = null
        }
    }

    internal fun refreshLegacyRouting() {
        if (!acquired.get() || isFocusMuted || sdkInt >= Build.VERSION_CODES.S) return
        val outputs = bridge.getAvailableOutputDeviceTypes()
        val hasBtSco = AudioDeviceInfo.TYPE_BLUETOOTH_SCO in outputs && bridge.isBluetoothScoAvailableOffCall()
        if (hasBtSco) {
            val _ = runCatching { bridge.setSpeakerphoneOn(false) }
            if (!scoRequested) {
                scoRequested = true
                val _ = runCatching { bridge.startBluetoothSco() }
            }
            val _ = runCatching { bridge.setBluetoothScoOn(true) }
            activeCommunicationDeviceType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        } else {
            if (scoRequested) {
                scoRequested = false
                val _ = runCatching { bridge.setBluetoothScoOn(false) }
                val _ = runCatching { bridge.stopBluetoothSco() }
            }
            val _ = runCatching { bridge.setSpeakerphoneOn(false) }
            activeCommunicationDeviceType = selectLegacyFallbackDeviceType(outputs)
        }
    }

    internal interface AudioBridge {
        fun getMode(): Int
        fun setMode(mode: Int)
        fun isSpeakerphoneOn(): Boolean
        fun setSpeakerphoneOn(on: Boolean)
        fun requestAudioFocus(onFocusChange: (Int) -> Unit): Int
        fun abandonAudioFocus()
        fun abandonAudioFocus(externalLoss: Boolean) = abandonAudioFocus()
        fun getAvailableCommunicationDeviceTypes(): List<Int>
        fun setCommunicationDeviceByType(type: Int): Boolean
        fun clearCommunicationDevice()
        fun registerCommunicationDeviceListener(onChanged: (Int?) -> Unit)
        fun unregisterCommunicationDeviceListener()
        fun getAvailableOutputDeviceTypes(): List<Int>
        fun isBluetoothScoAvailableOffCall(): Boolean
        fun startBluetoothSco()
        fun stopBluetoothSco()
        fun setBluetoothScoOn(on: Boolean)
        fun registerAudioDeviceCallback(onDevicesChanged: () -> Unit)
        fun unregisterAudioDeviceCallback()
        fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit)
        fun unregisterAudioBecomingNoisyReceiver()
        fun registerScoStateReceiver(onScoState: (Int, Boolean) -> Unit)
        fun unregisterScoStateReceiver()
    }

    private class AndroidAudioBridge(
        private val appContext: Context,
        private val coordinator: AppAudioFocusCoordinator? = null,
    ) : AudioBridge {
        private val audioManager: AudioManager? =
            appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        private val focusLock = Any()
        private var focusRequest: AudioFocusRequest? = null
        private var noisyReceiver: BroadcastReceiver? = null
        private var scoReceiver: BroadcastReceiver? = null
        private var deviceCallback: AudioDeviceCallback? = null
        private var commDeviceListener: Any? = null

        override fun getMode(): Int = audioManager?.mode ?: AudioManager.MODE_NORMAL

        override fun setMode(mode: Int) {
            audioManager?.mode = mode
        }

        override fun isSpeakerphoneOn(): Boolean = LegacyAudioApi26To30.isSpeakerphoneOn(audioManager)

        override fun setSpeakerphoneOn(on: Boolean) {
            LegacyAudioApi26To30.setSpeakerphoneOn(audioManager, on)
        }

        override fun requestAudioFocus(onFocusChange: (Int) -> Unit): Int {
            if (coordinator != null) {
                return coordinator.requestVoiceFocus(this, onFocusChange)
            }
            val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            val previous = synchronized(focusLock) {
                val existing = focusRequest
                focusRequest = null
                existing
            }
            if (previous != null) {
                val _ = am.abandonAudioFocusRequest(previous)
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            synchronized(focusLock) {
                focusRequest = req
            }
            val result = try {
                am.requestAudioFocus(req)
            } catch (t: Throwable) {
                synchronized(focusLock) {
                    if (focusRequest === req) {
                        focusRequest = null
                    }
                }
                throw t
            }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(focusLock) {
                    if (focusRequest === req) {
                        focusRequest = null
                    }
                }
            }
            return result
        }

        override fun abandonAudioFocus() {
            abandonAudioFocus(externalLoss = false)
        }

        override fun abandonAudioFocus(externalLoss: Boolean) {
            if (coordinator != null) {
                coordinator.abandonVoiceFocus(this, externalLoss = externalLoss)
                return
            }
            val req = synchronized(focusLock) {
                val existing = focusRequest
                focusRequest = null
                existing
            } ?: return
            val _ = audioManager?.abandonAudioFocusRequest(req)
        }

        override fun getAvailableCommunicationDeviceTypes(): List<Int> {
            val am = audioManager ?: return emptyList()
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getAvailableCommunicationDeviceTypesApi31(am)
            } else {
                emptyList()
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun getAvailableCommunicationDeviceTypesApi31(am: AudioManager): List<Int> = am.availableCommunicationDevices.map { it.type }

        override fun setCommunicationDeviceByType(type: Int): Boolean {
            val am = audioManager ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setCommunicationDeviceByTypeApi31(am, type)
            } else {
                false
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun setCommunicationDeviceByTypeApi31(am: AudioManager, type: Int): Boolean {
            val device = am.availableCommunicationDevices.firstOrNull { it.type == type } ?: return false
            return am.setCommunicationDevice(device)
        }

        override fun clearCommunicationDevice() {
            val am = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                clearCommunicationDeviceApi31(am)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun clearCommunicationDeviceApi31(am: AudioManager) {
            am.clearCommunicationDevice()
        }

        override fun registerCommunicationDeviceListener(onChanged: (Int?) -> Unit) {
            val am = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                registerCommunicationDeviceListenerApi31(am, onChanged)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun registerCommunicationDeviceListenerApi31(
            am: AudioManager,
            onChanged: (Int?) -> Unit,
        ) {
            unregisterCommunicationDeviceListenerApi31(am)
            val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
                onChanged(device?.type)
            }
            commDeviceListener = listener
            am.addOnCommunicationDeviceChangedListener(ContextCompat.getMainExecutor(appContext), listener)
        }

        override fun unregisterCommunicationDeviceListener() {
            val am = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                unregisterCommunicationDeviceListenerApi31(am)
            }
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun unregisterCommunicationDeviceListenerApi31(am: AudioManager) {
            val listener = commDeviceListener as? AudioManager.OnCommunicationDeviceChangedListener ?: return
            commDeviceListener = null
            am.removeOnCommunicationDeviceChangedListener(listener)
        }

        override fun getAvailableOutputDeviceTypes(): List<Int> {
            val am = audioManager ?: return emptyList()
            return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        }

        override fun isBluetoothScoAvailableOffCall(): Boolean = LegacyAudioApi26To30.isBluetoothScoAvailableOffCall(audioManager)

        override fun startBluetoothSco() {
            LegacyAudioApi26To30.startBluetoothSco(audioManager)
        }

        override fun stopBluetoothSco() {
            LegacyAudioApi26To30.stopBluetoothSco(audioManager)
        }

        override fun setBluetoothScoOn(on: Boolean) {
            LegacyAudioApi26To30.setBluetoothScoOn(audioManager, on)
        }

        override fun registerAudioDeviceCallback(onDevicesChanged: () -> Unit) {
            val am = audioManager ?: return
            unregisterAudioDeviceCallback()
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    onDevicesChanged()
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    onDevicesChanged()
                }
            }
            deviceCallback = cb
            am.registerAudioDeviceCallback(cb, null)
        }

        override fun unregisterAudioDeviceCallback() {
            val cb = deviceCallback ?: return
            deviceCallback = null
            audioManager?.unregisterAudioDeviceCallback(cb)
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            unregisterAudioBecomingNoisyReceiver()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                        onNoisy()
                    }
                }
            }
            noisyReceiver = receiver
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            val receiver = noisyReceiver ?: return
            noisyReceiver = null
            appContext.unregisterReceiver(receiver)
        }

        override fun registerScoStateReceiver(onScoState: (Int, Boolean) -> Unit) {
            unregisterScoStateReceiver()
            scoReceiver = LegacyAudioApi26To30.registerScoStateReceiver(appContext, onScoState)
        }

        override fun unregisterScoStateReceiver() {
            val receiver = scoReceiver ?: return
            scoReceiver = null
            appContext.unregisterReceiver(receiver)
        }
    }

    companion object {
        @SuppressLint("InlinedApi")
        val COMMUNICATION_DEVICE_PRIORITY: List<Int> = listOf(
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
        )

        fun selectPreferredDeviceType(availableTypes: Collection<Int>): Int? = COMMUNICATION_DEVICE_PRIORITY.firstOrNull { it in availableTypes }

        fun selectLegacyFallbackDeviceType(availableTypes: Collection<Int>): Int = when {
            AudioDeviceInfo.TYPE_WIRED_HEADSET in availableTypes -> AudioDeviceInfo.TYPE_WIRED_HEADSET
            AudioDeviceInfo.TYPE_USB_HEADSET in availableTypes -> AudioDeviceInfo.TYPE_USB_HEADSET
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES in availableTypes -> AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            else -> AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
    }
}

/**
 * Isolates deprecated API 26–30 speakerphone and Bluetooth SCO APIs into a single suppressed helper.
 *
 * API 31+ voice routing uses `AudioManager.setCommunicationDevice`, `OnCommunicationDeviceChangedListener`,
 * and `AudioDeviceCallback` exclusively and never invokes these helpers.
 */
@Suppress("DEPRECATION")
internal object LegacyAudioApi26To30 {
    const val SCO_AUDIO_STATE_CONNECTED: Int = AudioManager.SCO_AUDIO_STATE_CONNECTED
    const val SCO_AUDIO_STATE_DISCONNECTED: Int = AudioManager.SCO_AUDIO_STATE_DISCONNECTED

    fun isSpeakerphoneOn(audioManager: AudioManager?): Boolean = audioManager?.isSpeakerphoneOn ?: false

    fun setSpeakerphoneOn(audioManager: AudioManager?, on: Boolean) {
        audioManager?.isSpeakerphoneOn = on
    }

    fun isBluetoothScoAvailableOffCall(audioManager: AudioManager?): Boolean = audioManager?.isBluetoothScoAvailableOffCall ?: false

    fun startBluetoothSco(audioManager: AudioManager?) {
        audioManager?.startBluetoothSco()
    }

    fun stopBluetoothSco(audioManager: AudioManager?) {
        audioManager?.stopBluetoothSco()
    }

    fun setBluetoothScoOn(audioManager: AudioManager?, on: Boolean) {
        audioManager?.isBluetoothScoOn = on
    }

    fun registerScoStateReceiver(
        appContext: Context,
        onScoState: (Int, Boolean) -> Unit,
    ): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (isInitialStickyBroadcast) return
                if (intent?.action == AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) {
                    val state = intent.getIntExtra(
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
                    )
                    onScoState(state, false)
                }
            }
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return receiver
    }
}
