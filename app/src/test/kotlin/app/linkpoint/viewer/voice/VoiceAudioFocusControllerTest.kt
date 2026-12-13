package app.linkpoint.viewer.voice

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceAudioFocusControllerTest {

    private class FakeAudioBridge(
        initialMode: Int = AudioManager.MODE_NORMAL,
        initialSpeakerphone: Boolean = false,
    ) : VoiceAudioFocusController.AudioBridge {
        var currentMode: Int = initialMode
        var currentSpeakerphoneOn: Boolean = initialSpeakerphone
        var focusRequestCount: Int = 0
        var focusAbandonCount: Int = 0
        var lastAbandonExternalLoss: Boolean = false
        var nextFocusResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var noisyRegistered: Boolean = false
        var scoReceiverRegistered: Boolean = false
        var commListenerRegistered: Boolean = false
        var deviceCallbackRegistered: Boolean = false
        var availableCommDevices: List<Int> = emptyList()
        var availableOutputDevices: List<Int> = emptyList()
        var selectedCommDeviceType: Int? = null
        var clearCommDeviceCount: Int = 0
        var scoAvailableOffCall: Boolean = true
        var scoStartedCount: Int = 0
        var scoStoppedCount: Int = 0
        var currentBluetoothScoOn: Boolean = false

        private var focusListener: ((Int) -> Unit)? = null
        private var noisyListener: (() -> Unit)? = null
        private var scoListener: ((Int) -> Unit)? = null
        private var deviceCallback: (() -> Unit)? = null

        override fun getMode(): Int = currentMode
        override fun setMode(mode: Int) {
            currentMode = mode
        }
        override fun isSpeakerphoneOn(): Boolean = currentSpeakerphoneOn
        override fun setSpeakerphoneOn(on: Boolean) {
            currentSpeakerphoneOn = on
        }

        override fun requestAudioFocus(onFocusChange: (Int) -> Unit): Int {
            focusRequestCount++
            if (nextFocusResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusListener = onFocusChange
            }
            return nextFocusResult
        }

        override fun abandonAudioFocus() {
            abandonAudioFocus(externalLoss = false)
        }

        override fun abandonAudioFocus(externalLoss: Boolean) {
            focusAbandonCount++
            lastAbandonExternalLoss = externalLoss
            focusListener = null
        }

        override fun getAvailableCommunicationDeviceTypes(): List<Int> = availableCommDevices

        override fun setCommunicationDeviceByType(type: Int): Boolean {
            if (type !in availableCommDevices) return false
            selectedCommDeviceType = type
            return true
        }

        override fun clearCommunicationDevice() {
            clearCommDeviceCount++
            selectedCommDeviceType = null
        }

        override fun registerCommunicationDeviceListener(onChanged: (Int?) -> Unit) {
            commListenerRegistered = true
        }

        override fun unregisterCommunicationDeviceListener() {
            commListenerRegistered = false
        }

        override fun getAvailableOutputDeviceTypes(): List<Int> = availableOutputDevices
        override fun isBluetoothScoAvailableOffCall(): Boolean = scoAvailableOffCall
        override fun startBluetoothSco() {
            scoStartedCount++
        }
        override fun stopBluetoothSco() {
            scoStoppedCount++
        }
        override fun setBluetoothScoOn(on: Boolean) {
            currentBluetoothScoOn = on
        }

        override fun registerAudioDeviceCallback(onDevicesChanged: () -> Unit) {
            deviceCallbackRegistered = true
            deviceCallback = onDevicesChanged
        }

        override fun unregisterAudioDeviceCallback() {
            deviceCallbackRegistered = false
            deviceCallback = null
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            noisyRegistered = true
            noisyListener = onNoisy
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            noisyRegistered = false
            noisyListener = null
        }

        override fun registerScoStateReceiver(onScoState: (Int) -> Unit) {
            scoReceiverRegistered = true
            scoListener = onScoState
        }

        override fun unregisterScoStateReceiver() {
            scoReceiverRegistered = false
            scoListener = null
        }

        fun dispatchFocusChange(change: Int) {
            focusListener?.invoke(change)
        }
        fun dispatchNoisy() {
            noisyListener?.invoke()
        }
        fun dispatchScoState(state: Int) {
            scoListener?.invoke(state)
        }
        fun dispatchDevicesChanged() {
            deviceCallback?.invoke()
        }
    }

    @Test
    fun acquireAndReleaseManageFocusModeReceiversAndAreIdempotent() {
        val bridge = FakeAudioBridge(initialMode = AudioManager.MODE_NORMAL).apply {
            availableCommDevices = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        }
        val controller = VoiceAudioFocusController(
            bridge = bridge,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            onFocusSuspended = {},
            onFocusRestored = {},
        )

        controller.acquire()
        controller.acquire() // idempotent
        assertTrue(controller.isAcquired)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, bridge.currentMode)
        assertEquals(1, bridge.focusRequestCount)
        assertTrue(bridge.noisyRegistered)
        assertTrue(bridge.commListenerRegistered)
        assertTrue(bridge.deviceCallbackRegistered)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, bridge.selectedCommDeviceType)

        controller.release()
        controller.release() // idempotent
        assertFalse(controller.isAcquired)
        assertEquals(AudioManager.MODE_NORMAL, bridge.currentMode)
        assertEquals(1, bridge.focusAbandonCount)
        assertEquals(1, bridge.clearCommDeviceCount)
        assertFalse(bridge.noisyRegistered)
        assertFalse(bridge.commListenerRegistered)
        assertFalse(bridge.deviceCallbackRegistered)
        assertNull(controller.activeCommunicationDeviceType)
    }

    @Test
    fun transientFocusLossSuspendsAndGainRestoresWithoutOverridingManualMute() {
        val bridge = FakeAudioBridge().apply {
            availableCommDevices = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        }
        var userMicEnabled = true
        var focusSuspended = false
        var effectiveMic = true

        fun syncMic() {
            effectiveMic = userMicEnabled && !focusSuspended
        }

        val controller = VoiceAudioFocusController(
            bridge = bridge,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            onFocusSuspended = {
                focusSuspended = true
                syncMic()
            },
            onFocusRestored = {
                focusSuspended = false
                syncMic()
            },
        )
        controller.acquire()

        // Incoming phone call (AUDIOFOCUS_LOSS_TRANSIENT) mutes local mic without releasing session.
        bridge.dispatchFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertTrue(controller.isFocusMuted)
        assertTrue(controller.isAcquired)
        assertFalse(effectiveMic)

        // Focus returns -> unmuted user gets mic back.
        bridge.dispatchFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse(controller.isFocusMuted)
        assertTrue(effectiveMic)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, bridge.currentMode)

        // User manually mutes mic, then another transient focus loss + gain occurs:
        // AUDIOFOCUS_GAIN must NEVER unmute a manually muted user.
        userMicEnabled = false
        syncMic()
        assertFalse(effectiveMic)

        bridge.dispatchFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(effectiveMic)
        bridge.dispatchFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse(controller.isFocusMuted)
        assertFalse(effectiveMic)

        controller.release()
    }

    @Test
    fun permanentFocusLossSuspendsAndReleasesAudioResources() {
        val bridge = FakeAudioBridge(initialMode = AudioManager.MODE_NORMAL).apply {
            availableCommDevices = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        }
        var permanentLossCount = 0
        val controller = VoiceAudioFocusController(
            bridge = bridge,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            onFocusSuspended = {},
            onFocusRestored = {},
            onFocusLostPermanently = { permanentLossCount++ },
        )
        controller.acquire()

        bridge.dispatchFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, permanentLossCount)
        assertFalse(controller.isAcquired)
        assertEquals(1, bridge.focusAbandonCount)
        assertEquals(AudioManager.MODE_NORMAL, bridge.currentMode)
        assertFalse(bridge.noisyRegistered)
    }

    @Test
    fun api31CommunicationDevicePriorityAndBecomingNoisyFallback() {
        val bridge = FakeAudioBridge().apply {
            availableCommDevices = listOf(
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                VoiceAudioFocusController.TYPE_BLE_HEADSET_COMPAT,
            )
        }
        val controller = VoiceAudioFocusController(
            bridge = bridge,
            sdkInt = Build.VERSION_CODES.S,
            onFocusSuspended = {},
            onFocusRestored = {},
        )
        controller.acquire()
        assertEquals(VoiceAudioFocusController.TYPE_BLE_HEADSET_COMPAT, bridge.selectedCommDeviceType)

        // BLE disconnects -> falls back to Bluetooth SCO.
        bridge.availableCommDevices = listOf(
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        )
        bridge.dispatchDevicesChanged()
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, bridge.selectedCommDeviceType)

        // Bluetooth SCO disconnects -> falls back to wired headset.
        bridge.availableCommDevices = listOf(
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
        )
        bridge.dispatchDevicesChanged()
        assertEquals(AudioDeviceInfo.TYPE_WIRED_HEADSET, bridge.selectedCommDeviceType)

        // Wired headset unplugged -> ACTION_AUDIO_BECOMING_NOISY routes safely to earpiece (not speaker).
        bridge.availableCommDevices = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        bridge.dispatchNoisy()
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, bridge.selectedCommDeviceType)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, controller.activeCommunicationDeviceType)

        controller.release()
    }

    @Test
    @Suppress("DEPRECATION") // Exercises API 26-30 legacy SCO_AUDIO_STATE_CONNECTED fallback path.
    fun api26To30BluetoothScoRoutingAndBecomingNoisyFallback() {
        val bridge = FakeAudioBridge(initialSpeakerphone = true).apply {
            availableOutputDevices = listOf(
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            )
        }
        val controller = VoiceAudioFocusController(
            bridge = bridge,
            sdkInt = Build.VERSION_CODES.Q, // API 29
            onFocusSuspended = {},
            onFocusRestored = {},
        )
        controller.acquire()
        assertTrue(bridge.scoReceiverRegistered)
        assertEquals(1, bridge.scoStartedCount)
        assertTrue(bridge.currentBluetoothScoOn)
        assertFalse(bridge.currentSpeakerphoneOn)

        // SCO connects.
        bridge.dispatchScoState(AudioManager.SCO_AUDIO_STATE_CONNECTED)
        assertTrue(bridge.currentBluetoothScoOn)
        assertFalse(bridge.currentSpeakerphoneOn)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, controller.activeCommunicationDeviceType)

        // Headset unplugs -> ACTION_AUDIO_BECOMING_NOISY disables SCO and keeps speakerphone off.
        bridge.availableOutputDevices = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        bridge.dispatchNoisy()
        assertFalse(bridge.currentBluetoothScoOn)
        assertEquals(1, bridge.scoStoppedCount)
        assertFalse(bridge.currentSpeakerphoneOn)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, controller.activeCommunicationDeviceType)

        controller.release()
        assertFalse(bridge.scoReceiverRegistered)
        assertTrue(bridge.currentSpeakerphoneOn) // restored prior speakerphone state
    }

    @Test
    fun api31ClearsCommunicationDeviceWhenNoPreferredDeviceExists() {
        val bridge = FakeAudioBridge().apply {
            availableCommDevices = listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        }
        val controller = VoiceAudioFocusController(
            bridge = bridge,
            sdkInt = Build.VERSION_CODES.S,
            onFocusSuspended = {},
            onFocusRestored = {},
        )
        controller.acquire()
        assertEquals(AudioDeviceInfo.TYPE_WIRED_HEADSET, bridge.selectedCommDeviceType)
        assertEquals(0, bridge.clearCommDeviceCount)

        // Headset disconnects on an earpiece-less tablet (only speaker remains).
        bridge.availableCommDevices = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        bridge.dispatchDevicesChanged()
        assertEquals(1, bridge.clearCommDeviceCount)
        assertNull(bridge.selectedCommDeviceType)
        assertNull(controller.activeCommunicationDeviceType)

        controller.release()
    }

    @Test
    @Suppress("DEPRECATION") // Exercises API 26-30 legacy SCO_AUDIO_STATE_DISCONNECTED reset path.
    fun api26To30ScoDisconnectResetsScoRequestedSoReconnectRestartsSco() {
        val bridge = FakeAudioBridge().apply {
            availableOutputDevices = listOf(
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            )
        }
        val controller = VoiceAudioFocusController(
            bridge = bridge,
            sdkInt = Build.VERSION_CODES.Q, // API 29
            onFocusSuspended = {},
            onFocusRestored = {},
        )
        controller.acquire()
        assertEquals(1, bridge.scoStartedCount)

        // SCO disconnects via broadcast (e.g. headset dropped SCO link).
        bridge.dispatchScoState(AudioManager.SCO_AUDIO_STATE_DISCONNECTED)
        assertFalse(bridge.currentBluetoothScoOn)
        assertFalse(bridge.currentSpeakerphoneOn)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, controller.activeCommunicationDeviceType)

        // Headset reconnects and audio devices change -> startBluetoothSco() MUST be called again.
        bridge.availableOutputDevices = listOf(
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        )
        bridge.dispatchDevicesChanged()
        assertEquals(2, bridge.scoStartedCount)
        assertTrue(bridge.currentBluetoothScoOn)
        assertEquals(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, controller.activeCommunicationDeviceType)

        controller.release()
    }

    @Test
    fun permanentFocusLossCanBeReacquiredAndRestoresModeAndRouting() {
        val bridge = FakeAudioBridge(initialMode = AudioManager.MODE_NORMAL).apply {
            availableCommDevices = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        }
        var permanentLossCount = 0
        val controller = VoiceAudioFocusController(
            bridge = bridge,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            onFocusSuspended = {},
            onFocusRestored = {},
            onFocusLostPermanently = { permanentLossCount++ },
        )
        assertTrue(controller.acquire())

        // External app triggers permanent AUDIOFOCUS_LOSS.
        bridge.dispatchFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, permanentLossCount)
        assertTrue(controller.isFocusMuted)
        assertFalse(controller.isAcquired)
        assertTrue(bridge.lastAbandonExternalLoss)
        assertEquals(AudioManager.MODE_NORMAL, bridge.currentMode)

        // If Android denies focus during another active exclusive call, reacquire returns false.
        bridge.nextFocusResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        assertFalse(controller.reacquire())
        assertFalse(controller.isAcquired)
        assertTrue(controller.isFocusMuted)

        // Once Android grants focus again, reacquire restores mode, receivers, and routing.
        bridge.nextFocusResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        assertTrue(controller.reacquire())
        assertTrue(controller.isAcquired)
        assertFalse(controller.isFocusMuted)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, bridge.currentMode)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, bridge.selectedCommDeviceType)
        assertTrue(bridge.noisyRegistered)

        controller.release()
        assertFalse(bridge.lastAbandonExternalLoss)
    }

    @Test
    fun viewerHostHandoverWiresVoiceAndParcelAudioReconnect() {
        val rootDir = listOf(File("."), File("..")).first {
            File(it, "app/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt").exists()
        }
        val hostSrc = File(rootDir, "app/src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt").readText()
        assertTrue(hostSrc.contains("session.probeOrReconnectAfterHandover()"))
        assertTrue(hostSrc.contains("session.voice.onNetworkHandover()"))
        assertTrue(hostSrc.contains("parcelAudio.reconnectActiveStreams()"))
    }
}
