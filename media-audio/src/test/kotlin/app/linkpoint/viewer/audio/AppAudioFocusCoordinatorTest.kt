package app.linkpoint.viewer.audio

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AppAudioFocusCoordinatorTest {

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var voiceRequestCount: Int = 0
        var voiceAbandonCount: Int = 0
        var ringtoneRequestCount: Int = 0
        var ringtoneAbandonCount: Int = 0
        var micCaptureRequestCount: Int = 0
        var micCaptureAbandonCount: Int = 0
        var dictationRequestCount: Int = 0
        var dictationAbandonCount: Int = 0
        var tonePreviewRequestCount: Int = 0
        var tonePreviewAbandonCount: Int = 0
        var spokenReadoutRequestCount: Int = 0
        var spokenReadoutAbandonCount: Int = 0
        var uiChimeRequestCount: Int = 0
        var uiChimeAbandonCount: Int = 0
        var mediaRequestCount: Int = 0
        var mediaAbandonCount: Int = 0
        var noisyRegisterCount: Int = 0
        var noisyUnregisterCount: Int = 0
        var isNoisyReceiverRegistered: Boolean = false
        private var onAudioBecomingNoisyCallback: (() -> Unit)? = null
        var nextVoiceResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextRingtoneResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextMicCaptureResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextDictationResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextTonePreviewResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextSpokenReadoutResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextUiChimeResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextMediaResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val callLog: MutableList<String> = mutableListOf()
        val activeVoiceTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val activeRingtoneTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val activeMicCaptureTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val activeDictationTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val activeTonePreviewTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val activeSpokenReadoutTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val activeUiChimeTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val uiChimeFocusChangeListeners = mutableListOf<(Int) -> Unit>()
        val activeMediaTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val abandonedVoiceTokens = mutableListOf<Long>()
        val abandonedRingtoneTokens = mutableListOf<Long>()
        val abandonedMicCaptureTokens = mutableListOf<Long>()
        val abandonedDictationTokens = mutableListOf<Long>()
        val abandonedTonePreviewTokens = mutableListOf<Long>()
        val abandonedSpokenReadoutTokens = mutableListOf<Long>()
        val abandonedUiChimeTokens = mutableListOf<Long>()
        val abandonedMediaTokens = mutableListOf<Long>()

        var onVoiceRequest: ((Long) -> Unit)? = null
        var onRingtoneRequest: ((Long) -> Unit)? = null
        var onTonePreviewRequest: ((Long) -> Unit)? = null
        var onUiChimeRequest: ((Long) -> Unit)? = null
        var onMediaRequest: ((Long) -> Unit)? = null

        override fun requestVoiceFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            voiceRequestCount++
            callLog += "requestVoice"
            onVoiceRequest?.invoke(token)
            if (nextVoiceResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeVoiceTokens.put(token, onFocusChange)
            }
            return nextVoiceResult
        }

        override fun abandonVoiceFocus(token: Long) {
            abandonedVoiceTokens += token
            if (activeVoiceTokens.remove(token) != null) {
                voiceAbandonCount++
                callLog += "abandonVoice"
            }
        }

        override fun requestRingtoneFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            ringtoneRequestCount++
            callLog += "requestRingtone"
            onRingtoneRequest?.invoke(token)
            if (nextRingtoneResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeRingtoneTokens.put(token, onFocusChange)
            }
            return nextRingtoneResult
        }

        override fun abandonRingtoneFocus(token: Long) {
            abandonedRingtoneTokens += token
            if (activeRingtoneTokens.remove(token) != null) {
                ringtoneAbandonCount++
                callLog += "abandonRingtone"
            }
        }

        override fun requestMicCaptureFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            micCaptureRequestCount++
            callLog += "requestMicCapture"
            if (nextMicCaptureResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeMicCaptureTokens.put(token, onFocusChange)
            }
            return nextMicCaptureResult
        }

        override fun abandonMicCaptureFocus(token: Long) {
            abandonedMicCaptureTokens += token
            if (activeMicCaptureTokens.remove(token) != null) {
                micCaptureAbandonCount++
                callLog += "abandonMicCapture"
            }
        }

        override fun requestDictationFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            dictationRequestCount++
            callLog += "requestDictation"
            if (nextDictationResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeDictationTokens.put(token, onFocusChange)
            }
            return nextDictationResult
        }

        override fun abandonDictationFocus(token: Long) {
            abandonedDictationTokens += token
            if (activeDictationTokens.remove(token) != null) {
                dictationAbandonCount++
                callLog += "abandonDictation"
            }
        }

        override fun requestTonePreviewFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            tonePreviewRequestCount++
            callLog += "requestTonePreview"
            onTonePreviewRequest?.invoke(token)
            if (nextTonePreviewResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeTonePreviewTokens.put(token, onFocusChange)
            }
            return nextTonePreviewResult
        }

        override fun abandonTonePreviewFocus(token: Long) {
            abandonedTonePreviewTokens += token
            if (activeTonePreviewTokens.remove(token) != null) {
                tonePreviewAbandonCount++
                callLog += "abandonTonePreview"
            }
        }

        override fun requestSpokenReadoutFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            spokenReadoutRequestCount++
            callLog += "requestSpokenReadout"
            if (nextSpokenReadoutResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeSpokenReadoutTokens.put(token, onFocusChange)
            }
            return nextSpokenReadoutResult
        }

        override fun abandonSpokenReadoutFocus(token: Long) {
            abandonedSpokenReadoutTokens += token
            if (activeSpokenReadoutTokens.remove(token) != null) {
                spokenReadoutAbandonCount++
                callLog += "abandonSpokenReadout"
            }
        }

        override fun requestUiChimeFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            uiChimeRequestCount++
            callLog += "requestUiChime"
            onUiChimeRequest?.invoke(token)
            uiChimeFocusChangeListeners += onFocusChange
            if (nextUiChimeResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeUiChimeTokens.put(token, onFocusChange)
            }
            return nextUiChimeResult
        }

        override fun abandonUiChimeFocus(token: Long) {
            abandonedUiChimeTokens += token
            if (activeUiChimeTokens.remove(token) != null) {
                uiChimeAbandonCount++
                callLog += "abandonUiChime"
            }
        }

        override fun requestMediaFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            mediaRequestCount++
            callLog += "requestMedia"
            onMediaRequest?.invoke(token)
            if (nextMediaResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeMediaTokens.put(token, onFocusChange)
            }
            return nextMediaResult
        }

        override fun abandonMediaFocus(token: Long) {
            abandonedMediaTokens += token
            if (activeMediaTokens.remove(token) != null) {
                mediaAbandonCount++
                callLog += "abandonMedia"
            }
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            noisyRegisterCount++
            isNoisyReceiverRegistered = true
            onAudioBecomingNoisyCallback = onNoisy
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            if (isNoisyReceiverRegistered) {
                noisyUnregisterCount++
                isNoisyReceiverRegistered = false
                onAudioBecomingNoisyCallback = null
            }
        }

        fun dispatchAudioBecomingNoisy() {
            onAudioBecomingNoisyCallback?.invoke()
        }

        fun dispatchUiChimeFocusChange(change: Int) {
            activeUiChimeTokens.values.lastOrNull()?.invoke(change)
        }

        fun dispatchUiChimeFocusChangeAt(index: Int, change: Int) {
            uiChimeFocusChangeListeners[index].invoke(change)
        }

        fun dispatchVoiceFocusChange(change: Int) {
            activeVoiceTokens.values.lastOrNull()?.invoke(change)
        }

        fun dispatchRingtoneFocusChange(change: Int) {
            activeRingtoneTokens.values.lastOrNull()?.invoke(change)
        }

        fun dispatchMicCaptureFocusChange(change: Int) {
            activeMicCaptureTokens.values.lastOrNull()?.invoke(change)
        }

        fun dispatchDictationFocusChange(change: Int) {
            activeDictationTokens.values.lastOrNull()?.invoke(change)
        }

        fun dispatchTonePreviewFocusChange(change: Int) {
            activeTonePreviewTokens.values.lastOrNull()?.invoke(change)
        }

        fun dispatchMediaFocusChange(change: Int) {
            activeMediaTokens.values.lastOrNull()?.invoke(change)
        }
    }

    @Test
    fun voicePriorityBlocksMediaGainAndRestoresMediaOnNormalRelease() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()
        val voiceChanges = mutableListOf<Int>()

        // Parcel music starts while voice is idle -> acquires shared media focus.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)

        // Voice session acquires focus -> abandons media focus, ducks parcel audio, acquires voice.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) { voiceChanges += it },
        )
        assertTrue(coordinator.isVoiceFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)
        assertEquals(1, bridge.voiceRequestCount)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Starting/reconnecting parcel streams during voice never requests Android AUDIOFOCUS_GAIN.
        assertEquals(MediaFocusState.DUCKED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.DUCKED, coordinator.requestMediaFocusRecovery())
        assertEquals(1, bridge.mediaRequestCount)
        assertTrue(voiceChanges.isEmpty())

        // Normal voice release restores parcel media focus to GAINED.
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertFalse(coordinator.isVoiceFocusActive)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun parcelMusicAndMediaShareSingleMediaFocusGrantWhenVoiceIsIdle() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // Music starts -> requests media focus once.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Parcel audio media also starts -> reuses the same media focus grant without re-requesting.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(0, bridge.mediaAbandonCount)
        assertTrue(coordinator.isMediaFocusHeld)

        // Both streams stop -> abandons media focus cleanly.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))
        assertEquals(1, bridge.mediaAbandonCount)
        assertFalse(coordinator.isMediaFocusHeld)
    }

    @Test
    fun externalFocusChangesWhenVoiceIdleDuckPauseResumeAndRespectPermanentLoss() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Transient ducking -> DUCKED, then GAIN -> GAINED.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // Transient loss -> PAUSED, then GAIN -> GAINED.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // Permanent loss -> PAUSED and abandons media focus.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)

        // Subsequent passive re-applies with wanted=true do not steal focus back from external app.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Explicit user-initiated recovery re-acquires media focus when voice is idle.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, bridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun externalVoicePermanentLossPausesParcelMediaWithoutStealingFocusBack() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()
        var lastVoiceChange: Int? = null

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) { lastVoiceChange = it },
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External app triggers AUDIOFOCUS_LOSS on voice.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = true)

        assertEquals(AudioManager.AUDIOFOCUS_LOSS, lastVoiceChange)
        assertFalse(coordinator.isVoiceFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        // Media focus was NOT re-requested on external loss.
        assertEquals(1, bridge.mediaRequestCount)
    }

    @Test
    fun staleOwnerAbandonVoiceFocusDoesNotClearActiveVoiceOrRestoreMedia() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val ownerA = Any()
        val ownerB = Any()

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Owner A acquires voice focus, then Owner B takes over voice focus.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(ownerA) {},
        )
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(ownerB) {},
        )
        val abandonCountBeforeStale = bridge.voiceAbandonCount
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Stale Owner A finishes closing and calls abandonVoiceFocus -> must be ignored.
        coordinator.abandonVoiceFocus(ownerA, externalLoss = false)
        assertTrue(coordinator.isVoiceFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(abandonCountBeforeStale, bridge.voiceAbandonCount)
        assertEquals(1, bridge.mediaRequestCount)

        // Active Owner B releases -> voice focus is abandoned and parcel media restores.
        coordinator.abandonVoiceFocus(ownerB, externalLoss = false)
        assertFalse(coordinator.isVoiceFocusActive)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(abandonCountBeforeStale + 1, bridge.voiceAbandonCount)
        assertEquals(2, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun failedVoiceFocusRequestPausesParcelMediaUntilExplicitRecovery() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()

        // Parcel music is playing before voice join attempt.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)

        // External phone call causes Android to deny voice focus.
        bridge.nextVoiceResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertFalse(coordinator.isVoiceFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // ParcelAudioPlayer re-observing mediaFocusState calls setMediaPlaybackWanted(true);
        // coordinator must keep parcel media PAUSED without re-requesting AUDIOFOCUS_GAIN.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)
        assertFalse(coordinator.isMediaFocusHeld)

        // Explicit user-initiated recovery restores parcel media focus once external call ends.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, bridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun repeatedRequestVoiceFocusAbandonsPriorRequestBeforeRequestingNewOne() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()

        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertEquals(listOf("requestVoice"), bridge.callLog)

        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertEquals(listOf("requestVoice", "abandonVoice", "requestVoice"), bridge.callLog)
        assertEquals(1, bridge.voiceAbandonCount)
        assertEquals(2, bridge.voiceRequestCount)
    }

    @Test
    fun streamPlayerDisablesAutomaticExoFocusAndKeepsBecomingNoisyEnabled() {
        val rootDir = listOf(File("."), File("..")).first {
            File(it, "media-audio/src/main/kotlin/app/linkpoint/viewer/audio/StreamPlayer.kt").exists()
        }
        val src = File(rootDir, "media-audio/src/main/kotlin/app/linkpoint/viewer/audio/StreamPlayer.kt").readText()
        assertTrue(src.contains(".setAudioAttributes(audioAttrs, false)"))
        assertTrue(src.contains(".setHandleAudioBecomingNoisy(true)"))
        assertTrue(src.contains("PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY"))
        assertTrue(src.contains("onAudioBecomingNoisy()"))
    }

    @Test
    fun mediaAudioBecomingNoisyAbandonsFocusStaysPausedAcrossPassiveUpdatesAndVoiceReleaseUntilRecovery() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()

        // Active parcel playback acquires shared AUDIOFOCUS_GAIN.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(0, bridge.mediaAbandonCount)

        // Headphones disconnect -> abandons media focus and transitions to PAUSED.
        coordinator.onMediaAudioBecomingNoisy()
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Second noisy callback (e.g. both music & media streams firing) is a no-op without double-abandoning.
        coordinator.onMediaAudioBecomingNoisy()
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Passive setMediaPlaybackWanted(true) re-applies keep media PAUSED and do not re-request focus.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)
        assertFalse(coordinator.isMediaFocusHeld)

        // Starting and releasing a voice call does not un-pause or restart parcel audio aloud.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertFalse(coordinator.isVoiceFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Explicit user recovery restores AUDIOFOCUS_GAIN and transitions to GAINED.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, bridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun mediaAudioBecomingNoisyIsNoOpWhenMediaNotWanted() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        coordinator.onMediaAudioBecomingNoisy()

        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(0, bridge.mediaRequestCount)
        assertEquals(0, bridge.mediaAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun mediaAudioBecomingNoisyDuringActiveVoiceStaysPausedAfterVoiceRelease() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaAbandonCount)

        // Noisy disconnect while ducked during voice call marks permanent pause without double-abandoning.
        coordinator.onMediaAudioBecomingNoisy()
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaAbandonCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))

        // Voice release sees mediaLostPermanently == true and keeps media PAUSED.
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Explicit recovery resumes parcel media once user taps play/reconnect.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, bridge.mediaRequestCount)
    }

    @Test
    fun uiChimeGrantsInternalCoMixLeaseWhileParcelMediaHeldWithoutDucking() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        val lease1 = coordinator.acquireUiChimeLease()
        val lease2 = coordinator.acquireUiChimeLease()
        assertTrue(lease1 != null && !lease1.externalFocus)
        assertTrue(lease2 != null && !lease2.externalFocus)
        assertEquals(0, bridge.uiChimeRequestCount)
        assertEquals(0, bridge.uiChimeAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, coordinator.activeUiChimeLeases)

        coordinator.releaseUiChimeLease(lease1!!)
        assertEquals(1, coordinator.activeUiChimeLeases)
        coordinator.releaseUiChimeLease(lease2!!)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertEquals(0, bridge.uiChimeRequestCount)
        assertEquals(0, bridge.uiChimeAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun uiChimeAcquiresAndReleasesExternalTransientFocusWhenParcelMediaIdle() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertFalse(coordinator.isMediaFocusHeld)
        val lease1 = coordinator.acquireUiChimeLease()
        val lease2 = coordinator.acquireUiChimeLease()
        assertTrue(lease1 != null && lease1.externalFocus)
        assertTrue(lease2 != null && lease2.externalFocus)
        assertEquals(1, bridge.uiChimeRequestCount)
        assertEquals(0, bridge.uiChimeAbandonCount)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(2, coordinator.activeUiChimeLeases)

        coordinator.releaseUiChimeLease(lease1!!)
        assertEquals(0, bridge.uiChimeAbandonCount)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)

        coordinator.releaseUiChimeLease(lease2!!)
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
    }

    @Test
    fun enforcesStrictPriorityVoiceOverRingtoneOverTonePreviewOverParcelMediaAndBlocksUiChimes() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()
        val ringtoneOwner = Any()
        val previewOwner = Any()
        val ringtoneChanges = mutableListOf<Int>()
        val previewChanges = mutableListOf<Int>()

        // Parcel media starts first.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        // Tone preview overrides parcel media and blocks UI chimes.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(previewOwner) { previewChanges += it },
        )
        assertTrue(coordinator.isTonePreviewFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(null, coordinator.acquireUiChimeLease())
        assertEquals(0, bridge.uiChimeRequestCount)

        // Ringtone preempts tone preview and notifies preview listener; UI chimes stay blocked.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) { ringtoneChanges += it },
        )
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertTrue(coordinator.isRingtoneFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), previewChanges)
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_FAILED, coordinator.requestTonePreviewFocus(previewOwner) {})
        assertEquals(null, coordinator.acquireUiChimeLease())

        // Voice preempts ringtone and notifies ringtone listener; ringtone & preview are denied while voice is active.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertTrue(coordinator.isVoiceFocusActive)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), ringtoneChanges)
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_FAILED, coordinator.requestRingtoneFocus(ringtoneOwner) {})
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_FAILED, coordinator.requestTonePreviewFocus(previewOwner) {})
        assertEquals(null, coordinator.acquireUiChimeLease())
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Releasing voice restores parcel media to GAINED.
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertFalse(coordinator.isVoiceFocusActive)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun externalRingtonePermanentLossPausesParcelMediaUntilExplicitRecovery() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val ringtoneOwner = Any()
        var lastChange: Int? = null

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) { lastChange = it },
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External app triggers AUDIOFOCUS_LOSS during active ringtone.
        bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.abandonRingtoneFocus(ringtoneOwner, externalLoss = true)

        assertEquals(AudioManager.AUDIOFOCUS_LOSS, lastChange)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)

        // Passive re-applies keep parcel media PAUSED without stealing focus back.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Explicit recovery re-acquires media focus.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, bridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun externalTonePreviewPermanentLossPausesParcelMediaUntilExplicitRecovery() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val previewOwner = Any()
        var lastChange: Int? = null

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(previewOwner) { lastChange = it },
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External app triggers AUDIOFOCUS_LOSS during active tone preview.
        bridge.dispatchTonePreviewFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.abandonTonePreviewFocus(previewOwner, externalLoss = true)

        assertEquals(AudioManager.AUDIOFOCUS_LOSS, lastChange)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)

        // Passive re-applies keep parcel media PAUSED without stealing focus back.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Explicit recovery re-acquires media focus.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, bridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun supersededConcurrentRequestsOnAllLanesAbandonOnlyOwnTokenAndPreserveNewerGrant() {
        // 1. Voice lane
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val owner1 = Any()
            val owner2 = Any()
            var nestedResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
            var firstToken = -1L
            bridge.onVoiceRequest = { token ->
                if (firstToken == -1L) {
                    firstToken = token
                    nestedResult = coordinator.requestVoiceFocus(owner2) {}
                }
            }
            val outerResult = coordinator.requestVoiceFocus(owner1) {}
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, nestedResult)
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_FAILED, outerResult)
            assertTrue(coordinator.isVoiceFocusActive)
            assertEquals(1, bridge.activeVoiceTokens.size)
            assertFalse(firstToken in bridge.activeVoiceTokens)
            assertTrue(firstToken in bridge.abandonedVoiceTokens)
        }

        // 2. Ringtone lane
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val owner1 = Any()
            val owner2 = Any()
            var nestedResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
            var firstToken = -1L
            bridge.onRingtoneRequest = { token ->
                if (firstToken == -1L) {
                    firstToken = token
                    nestedResult = coordinator.requestRingtoneFocus(owner2) {}
                }
            }
            val outerResult = coordinator.requestRingtoneFocus(owner1) {}
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, nestedResult)
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_FAILED, outerResult)
            assertTrue(coordinator.isRingtoneFocusActive)
            assertEquals(1, bridge.activeRingtoneTokens.size)
            assertFalse(firstToken in bridge.activeRingtoneTokens)
            assertTrue(firstToken in bridge.abandonedRingtoneTokens)
        }

        // 3. Tone preview lane
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val owner1 = Any()
            val owner2 = Any()
            var nestedResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
            var firstToken = -1L
            bridge.onTonePreviewRequest = { token ->
                if (firstToken == -1L) {
                    firstToken = token
                    nestedResult = coordinator.requestTonePreviewFocus(owner2) {}
                }
            }
            val outerResult = coordinator.requestTonePreviewFocus(owner1) {}
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, nestedResult)
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_FAILED, outerResult)
            assertTrue(coordinator.isTonePreviewFocusActive)
            assertEquals(1, bridge.activeTonePreviewTokens.size)
            assertFalse(firstToken in bridge.activeTonePreviewTokens)
            assertTrue(firstToken in bridge.abandonedTonePreviewTokens)
        }

        // 4. UI chime lane: concurrent idle callers share one active OS token instead of dropping the earlier chime
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            var nestedLease: AppAudioFocusCoordinator.UiChimeFocusLease? = null
            var firstToken = -1L
            bridge.onUiChimeRequest = { token ->
                if (firstToken == -1L) {
                    firstToken = token
                    nestedLease = coordinator.acquireUiChimeLease()
                }
            }
            val outerLease = coordinator.acquireUiChimeLease()
            assertTrue(nestedLease != null && nestedLease!!.externalFocus)
            assertTrue(outerLease != null && outerLease.externalFocus)
            assertTrue(coordinator.isUiChimeExternalFocusHeld)
            assertEquals(2, coordinator.activeUiChimeLeases)
            assertEquals(1, bridge.activeUiChimeTokens.size)
            assertFalse(firstToken in bridge.activeUiChimeTokens)
            assertTrue(firstToken in bridge.abandonedUiChimeTokens)

            coordinator.releaseUiChimeLease(outerLease!!)
            assertTrue(coordinator.isUiChimeExternalFocusHeld)
            assertEquals(1, coordinator.activeUiChimeLeases)
            assertEquals(1, bridge.activeUiChimeTokens.size)

            coordinator.releaseUiChimeLease(nestedLease!!)
            assertFalse(coordinator.isUiChimeExternalFocusHeld)
            assertEquals(0, coordinator.activeUiChimeLeases)
            assertTrue(bridge.activeUiChimeTokens.isEmpty())
        }

        // 4b. UI chime lane preempted mid-request by abandonUiChimeFocus still rejects the late caller
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            var requestedToken = -1L
            bridge.onUiChimeRequest = { token ->
                requestedToken = token
                coordinator.abandonUiChimeFocus()
            }
            val lease = coordinator.acquireUiChimeLease()
            assertEquals(null, lease)
            assertFalse(coordinator.isUiChimeExternalFocusHeld)
            assertEquals(0, coordinator.activeUiChimeLeases)
            assertTrue(bridge.activeUiChimeTokens.isEmpty())
            assertTrue(requestedToken in bridge.abandonedUiChimeTokens)
        }

        // 5. Media lane
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            var nestedState: MediaFocusState? = null
            var firstToken = -1L
            bridge.onMediaRequest = { token ->
                if (firstToken == -1L) {
                    firstToken = token
                    nestedState = coordinator.requestMediaFocusRecovery()
                }
            }
            val outerState = coordinator.setMediaPlaybackWanted(true)
            assertEquals(MediaFocusState.GAINED, nestedState)
            assertEquals(MediaFocusState.GAINED, outerState)
            assertTrue(coordinator.isMediaFocusHeld)
            assertEquals(1, bridge.activeMediaTokens.size)
            assertFalse(firstToken in bridge.activeMediaTokens)
            assertTrue(firstToken in bridge.abandonedMediaTokens)
        }
    }

    @Test
    fun transientVoiceFocusLossKeepsParcelMediaPausedAcrossReassertionsUntilVoiceGain() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()
        val voiceChanges = mutableListOf<Int>()

        // Parcel media starts, then voice acquires focus and ducks parcel media.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) { voiceChanges += it },
        )
        assertTrue(coordinator.isVoiceFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External phone call or navigation prompt triggers AUDIOFOCUS_LOSS_TRANSIENT on voice.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), voiceChanges)
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Ringtones, tone previews, and UI chimes remain blocked during transient voice suspension.
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_FAILED, coordinator.requestRingtoneFocus(Any()) {})
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_FAILED, coordinator.requestTonePreviewFocus(Any()) {})
        assertEquals(null, coordinator.acquireUiChimeLease())
        assertEquals(0, bridge.ringtoneRequestCount)
        assertEquals(0, bridge.tonePreviewRequestCount)
        assertEquals(0, bridge.uiChimeRequestCount)

        // Passive setMediaPlaybackWanted(true), explicit recovery, and false->true toggle all stay PAUSED
        // and never request Android AUDIOFOCUS_GAIN for media.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.requestMediaFocusRecovery())
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)
        assertFalse(coordinator.isMediaFocusHeld)

        // Android returns voice focus -> clears transient suspension and restores DUCKED state.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(
            listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_GAIN),
            voiceChanges,
        )
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.DUCKED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Normal voice release restores parcel media to GAINED.
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertFalse(coordinator.isVoiceFocusActive)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun transientVoiceFocusLossClearedByAbandonVoiceFocusRestoresParcelMediaToGained() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Voice is transiently suspended -> parcel media pauses.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Normal voice abandonment clears transient suspension and restores parcel media to GAINED.
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertFalse(coordinator.isVoiceFocusActive)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun transientVoiceSuspensionClearedByCanDuckAndPreservesPermanentMediaLossOnVoiceGain() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )

        // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK clears transient suspension and returns to DUCKED.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.DUCKED, coordinator.setMediaPlaybackWanted(true))

        // Noisy disconnect during transient suspension sets mediaLostPermanently; subsequent
        // AUDIOFOCUS_GAIN on voice must not un-pause parcel media.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        coordinator.onMediaAudioBecomingNoisy()
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Releasing voice also keeps parcel media PAUSED until explicit user recovery.
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, bridge.mediaRequestCount)
    }

    @Test
    fun requestVoiceFocusAndReleaseClearTransientVoiceSuspension() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val owner1 = Any()
        val owner2 = Any()

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(owner1) {},
        )
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Fresh requestVoiceFocus clears transient suspension and returns parcel media to DUCKED.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(owner2) {},
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.DUCKED, coordinator.setMediaPlaybackWanted(true))

        // release() during transient suspension clears all state cleanly.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        coordinator.release()
        assertFalse(coordinator.isVoiceFocusActive)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun transientRingtoneLossParksTokenKeepsParcelMediaPausedAndResumesOnGain() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val ringtoneOwner = Any()
        val ringtoneChanges = mutableListOf<Int>()

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) { change ->
                ringtoneChanges += change
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    coordinator.abandonRingtoneFocus(
                        owner = ringtoneOwner,
                        externalLoss = false,
                        transientExternalLoss = true,
                    )
                }
            },
        )
        assertTrue(coordinator.isRingtoneFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External AUDIOFOCUS_LOSS_TRANSIENT stops ringtone, parks token, and keeps parcel media PAUSED.
        bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), ringtoneChanges)
        assertFalse(coordinator.isRingtoneFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(0, bridge.ringtoneAbandonCount)
        assertEquals(1, bridge.activeRingtoneTokens.size)

        // Passive setMediaPlaybackWanted(true) keeps media PAUSED without stealing focus back.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(null, coordinator.acquireUiChimeLease())

        // Android returns focus -> abandons parked ringtone token and restores parcel media to GAINED.
        bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), ringtoneChanges)
        assertEquals(1, bridge.ringtoneAbandonCount)
        assertTrue(bridge.activeRingtoneTokens.isEmpty())
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun transientTonePreviewLossParksTokenKeepsParcelMediaPausedAndResumesOnGain() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val previewOwner = Any()
        val previewChanges = mutableListOf<Int>()

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(previewOwner) { change ->
                previewChanges += change
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    coordinator.abandonTonePreviewFocus(
                        owner = previewOwner,
                        externalLoss = false,
                        transientExternalLoss = true,
                    )
                }
            },
        )
        assertTrue(coordinator.isTonePreviewFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // External AUDIOFOCUS_LOSS_TRANSIENT stops preview, parks token, and keeps parcel media PAUSED.
        bridge.dispatchTonePreviewFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), previewChanges)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(0, bridge.tonePreviewAbandonCount)
        assertEquals(1, bridge.activeTonePreviewTokens.size)

        // Passive re-apply stays PAUSED without requesting media focus.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Android returns focus -> abandons parked preview token and restores parcel media to GAINED.
        bridge.dispatchTonePreviewFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), previewChanges)
        assertEquals(1, bridge.tonePreviewAbandonCount)
        assertTrue(bridge.activeTonePreviewTokens.isEmpty())
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun parkedToneTokensEscalatedToPermanentLossAbandonAndRequireExplicitMediaRecovery() {
        // Ringtone parked token escalates to AUDIOFOCUS_LOSS.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val ringtoneOwner = Any()

            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(ringtoneOwner) { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        coordinator.abandonRingtoneFocus(ringtoneOwner, transientExternalLoss = true)
                    }
                },
            )
            bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(1, bridge.activeRingtoneTokens.size)
            assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

            bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            assertEquals(1, bridge.ringtoneAbandonCount)
            assertTrue(bridge.activeRingtoneTokens.isEmpty())
            assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
            assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(1, bridge.mediaRequestCount)

            assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
            assertEquals(2, bridge.mediaRequestCount)
            assertTrue(coordinator.isMediaFocusHeld)
        }

        // Tone preview parked token escalates to AUDIOFOCUS_LOSS.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val previewOwner = Any()

            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(previewOwner) { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        coordinator.abandonTonePreviewFocus(previewOwner, transientExternalLoss = true)
                    }
                },
            )
            bridge.dispatchTonePreviewFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(1, bridge.activeTonePreviewTokens.size)
            assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

            bridge.dispatchTonePreviewFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            assertEquals(1, bridge.tonePreviewAbandonCount)
            assertTrue(bridge.activeTonePreviewTokens.isEmpty())
            assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
            assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(1, bridge.mediaRequestCount)

            assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
            assertEquals(2, bridge.mediaRequestCount)
            assertTrue(coordinator.isMediaFocusHeld)
        }
    }

    @Test
    fun parkedToneTokensAreAbandonedWhenMediaStopsNoisyOrNewLaneRequestStarts() {
        // Stopping parcel media abandons parked ringtone token immediately.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val owner = Any()
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(owner) { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        coordinator.abandonRingtoneFocus(owner, transientExternalLoss = true)
                    }
                },
            )
            bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(1, bridge.activeRingtoneTokens.size)

            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))
            assertEquals(1, bridge.ringtoneAbandonCount)
            assertTrue(bridge.activeRingtoneTokens.isEmpty())
        }

        // Noisy disconnect abandons parked tone preview token immediately.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val owner = Any()
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(owner) { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        coordinator.abandonTonePreviewFocus(owner, transientExternalLoss = true)
                    }
                },
            )
            bridge.dispatchTonePreviewFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(1, bridge.activeTonePreviewTokens.size)

            coordinator.onMediaAudioBecomingNoisy()
            assertEquals(1, bridge.tonePreviewAbandonCount)
            assertTrue(bridge.activeTonePreviewTokens.isEmpty())
            assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        }

        // New voice, ringtone, or tone preview request abandons parked ringtone token immediately.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val ringtoneOwner = Any()
            val previewOwner = Any()
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(ringtoneOwner) { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        coordinator.abandonRingtoneFocus(ringtoneOwner, transientExternalLoss = true)
                    }
                },
            )
            bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(1, bridge.activeRingtoneTokens.size)

            // Starting a tone preview abandons the parked ringtone token.
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(previewOwner) { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        coordinator.abandonTonePreviewFocus(previewOwner, transientExternalLoss = true)
                    }
                },
            )
            assertEquals(1, bridge.ringtoneAbandonCount)
            assertTrue(bridge.activeRingtoneTokens.isEmpty())

            // Transient loss on preview parks preview token; starting voice abandons it.
            bridge.dispatchTonePreviewFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(1, bridge.activeTonePreviewTokens.size)
            val voiceOwner = Any()
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
            assertEquals(1, bridge.tonePreviewAbandonCount)
            assertTrue(bridge.activeTonePreviewTokens.isEmpty())
            coordinator.abandonVoiceFocus(voiceOwner)
            assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        }

        // Transient loss without mediaWanted abandons immediately without parking.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val owner = Any()
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(owner) { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        coordinator.abandonRingtoneFocus(owner, transientExternalLoss = true)
                    }
                },
            )
            bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(1, bridge.ringtoneAbandonCount)
            assertTrue(bridge.activeRingtoneTokens.isEmpty())
        }
    }

    @Test
    fun internalLanePreemptionDoesNotParkPreemptedToneOrBlockMediaRestore() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val voiceOwner = Any()
        val ringtoneOwner = Any()
        val previewOwner = Any()

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(previewOwner) { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    coordinator.abandonTonePreviewFocus(previewOwner, transientExternalLoss = true)
                }
            },
        )
        // Ringtone preempts preview -> preview listener calls abandon with transientExternalLoss=true,
        // which must be a no-op because owner was already cleared.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    coordinator.abandonRingtoneFocus(ringtoneOwner, transientExternalLoss = true)
                }
            },
        )
        assertEquals(1, bridge.tonePreviewAbandonCount)
        assertTrue(bridge.activeTonePreviewTokens.isEmpty())
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Voice preempts ringtone -> ringtone listener's abandon is also a no-op.
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        assertEquals(1, bridge.ringtoneAbandonCount)
        assertTrue(bridge.activeRingtoneTokens.isEmpty())
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Releasing voice restores parcel media to GAINED immediately.
        coordinator.abandonVoiceFocus(voiceOwner)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun telecomVoiceHoldPausesParcelMediaAndResumesToDuckedAndGained() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // Start parcel media -> GAINED.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)

        // Telecom voice activates -> parcel media ducks without raw voice focus request.
        coordinator.setTelecomVoiceActive(true)
        assertTrue(coordinator.isTelecomVoiceActive)
        assertFalse(coordinator.isTelecomVoiceHeld)
        assertEquals(0, bridge.voiceRequestCount)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Telecom call placed on hold (e.g., interrupting cellular call) -> parcel media pauses.
        coordinator.setTelecomVoiceHeld(true)
        assertTrue(coordinator.isTelecomVoiceHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Re-applying media wanted or recovery while held stays PAUSED and never requests raw media focus.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.PAUSED, coordinator.requestMediaFocusRecovery())
        assertEquals(1, bridge.mediaRequestCount)

        // Telecom call resumes -> parcel media returns to DUCKED (still under active Telecom voice).
        coordinator.setTelecomVoiceHeld(false)
        assertFalse(coordinator.isTelecomVoiceHeld)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Telecom voice ends while held -> clears hold flag and restores parcel media to GAINED.
        coordinator.setTelecomVoiceHeld(true)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        coordinator.setTelecomVoiceActive(false)
        assertFalse(coordinator.isTelecomVoiceActive)
        assertFalse(coordinator.isTelecomVoiceHeld)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(2, bridge.mediaRequestCount)
    }

    @Test
    fun telecomVoiceHoldIgnoredWhenInactiveAndClearedOnRelease() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        coordinator.setTelecomVoiceHeld(true)
        assertFalse(coordinator.isTelecomVoiceHeld)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        coordinator.setTelecomVoiceActive(true)
        coordinator.setTelecomVoiceHeld(true)
        assertTrue(coordinator.isTelecomVoiceHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        coordinator.release()
        assertFalse(coordinator.isTelecomVoiceActive)
        assertFalse(coordinator.isTelecomVoiceHeld)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun releaseClearsTelecomVoiceActiveSoSubsequentMediaAndRingtoneRequestsSucceed() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val ringtoneOwner = Any()

        coordinator.setTelecomVoiceActive(true)
        assertTrue(coordinator.isTelecomVoiceActive)
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestRingtoneFocus(ringtoneOwner) {},
        )

        coordinator.release()
        assertFalse(coordinator.isTelecomVoiceActive)
        assertFalse(coordinator.isVoiceFocusActive)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)

        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) {},
        )
        assertTrue(coordinator.isRingtoneFocusActive)
        assertEquals(1, bridge.ringtoneRequestCount)
    }

    @Test
    fun setTelecomVoiceActivePreemptionOrderNotifiesListenersBeforeAbandoningBridgeTokens() {
        // Active ringtone -> listener notified before ringtone token is abandoned.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(Any()) { change ->
                    bridge.callLog += "ringtoneListener:$change"
                },
            )
            bridge.callLog.clear()

            coordinator.setTelecomVoiceActive(true)
            assertTrue(coordinator.isTelecomVoiceActive)
            assertFalse(coordinator.isRingtoneFocusActive)
            assertEquals(
                listOf(
                    "ringtoneListener:${AudioManager.AUDIOFOCUS_LOSS_TRANSIENT}",
                    "abandonRingtone",
                ),
                bridge.callLog,
            )
        }

        // Active tone preview -> listener notified before tone preview token is abandoned.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(Any()) { change ->
                    bridge.callLog += "tonePreviewListener:$change"
                },
            )
            bridge.callLog.clear()

            coordinator.setTelecomVoiceActive(true)
            assertTrue(coordinator.isTelecomVoiceActive)
            assertFalse(coordinator.isTonePreviewFocusActive)
            assertEquals(
                listOf(
                    "tonePreviewListener:${AudioManager.AUDIOFOCUS_LOSS_TRANSIENT}",
                    "abandonTonePreview",
                ),
                bridge.callLog,
            )
        }

        // Active external UI chime -> abandoned cleanly.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertTrue(coordinator.acquireUiChimeLease() != null)
            bridge.callLog.clear()

            coordinator.setTelecomVoiceActive(true)
            assertFalse(coordinator.isUiChimeFocusHeld)
            assertEquals(listOf("abandonUiChime"), bridge.callLog)
        }

        // Active media -> abandoned and ducked.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            bridge.callLog.clear()

            coordinator.setTelecomVoiceActive(true)
            assertFalse(coordinator.isMediaFocusHeld)
            assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
            assertEquals(listOf("abandonMedia"), bridge.callLog)
        }

        // Active non-telecom voice -> previous voice token abandoned.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestVoiceFocus(Any()) {},
            )
            bridge.callLog.clear()

            coordinator.setTelecomVoiceActive(true)
            assertTrue(coordinator.isTelecomVoiceActive)
            assertEquals(listOf("abandonVoice"), bridge.callLog)
        }
    }

    @Test
    fun requestVoiceFocusPreemptionOrderNotifiesListenersBeforeAbandoningAndRequesting() {
        // Active ringtone -> listener notified, ringtone abandoned, then voice requested.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(Any()) { change ->
                    bridge.callLog += "ringtoneListener:$change"
                },
            )
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestVoiceFocus(Any()) {},
            )
            assertEquals(
                listOf(
                    "ringtoneListener:${AudioManager.AUDIOFOCUS_LOSS_TRANSIENT}",
                    "abandonRingtone",
                    "requestVoice",
                ),
                bridge.callLog,
            )
        }

        // Active tone preview -> listener notified, tone preview abandoned, then voice requested.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(Any()) { change ->
                    bridge.callLog += "tonePreviewListener:$change"
                },
            )
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestVoiceFocus(Any()) {},
            )
            assertEquals(
                listOf(
                    "tonePreviewListener:${AudioManager.AUDIOFOCUS_LOSS_TRANSIENT}",
                    "abandonTonePreview",
                    "requestVoice",
                ),
                bridge.callLog,
            )
        }

        // Active external UI chime -> abandoned before voice request.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertTrue(coordinator.acquireUiChimeLease() != null)
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestVoiceFocus(Any()) {},
            )
            assertEquals(listOf("abandonUiChime", "requestVoice"), bridge.callLog)
        }

        // Active media -> abandoned before voice request.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestVoiceFocus(Any()) {},
            )
            assertEquals(listOf("abandonMedia", "requestVoice"), bridge.callLog)
        }
    }

    @Test
    fun requestRingtoneFocusPreemptionOrderNotifiesTonePreviewBeforeAbandoningAndRequesting() {
        // Active tone preview -> listener notified, tone preview abandoned, then ringtone requested.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(Any()) { change ->
                    bridge.callLog += "tonePreviewListener:$change"
                },
            )
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(Any()) {},
            )
            assertEquals(
                listOf(
                    "tonePreviewListener:${AudioManager.AUDIOFOCUS_LOSS_TRANSIENT}",
                    "abandonTonePreview",
                    "requestRingtone",
                ),
                bridge.callLog,
            )
        }

        // Active external UI chime -> abandoned before ringtone request.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertTrue(coordinator.acquireUiChimeLease() != null)
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(Any()) {},
            )
            assertEquals(listOf("abandonUiChime", "requestRingtone"), bridge.callLog)
        }

        // Active media -> abandoned before ringtone request.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(Any()) {},
            )
            assertEquals(listOf("abandonMedia", "requestRingtone"), bridge.callLog)
        }

        // Replacing prior ringtone owner -> prior ringtone abandoned before new ringtone request.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(Any()) {},
            )
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(Any()) {},
            )
            assertEquals(listOf("abandonRingtone", "requestRingtone"), bridge.callLog)
        }
    }

    @Test
    fun requestTonePreviewFocusPreemptionOrderPreservesSameOwnerGuardAndAbandonOrder() {
        // Parked ringtone -> abandoned before tone preview request.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val ringtoneOwner = Any()
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestRingtoneFocus(ringtoneOwner) { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        coordinator.abandonRingtoneFocus(ringtoneOwner, transientExternalLoss = true)
                    }
                },
            )
            bridge.dispatchRingtoneFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(Any()) {},
            )
            assertEquals(listOf("abandonRingtone", "requestTonePreview"), bridge.callLog)
        }

        // Active external UI chime -> abandoned before tone preview request.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertTrue(coordinator.acquireUiChimeLease() != null)
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(Any()) {},
            )
            assertEquals(listOf("abandonUiChime", "requestTonePreview"), bridge.callLog)
        }

        // Active media -> abandoned before tone preview request.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(Any()) {},
            )
            assertEquals(listOf("abandonMedia", "requestTonePreview"), bridge.callLog)
        }

        // Different tone preview owner -> notifies prior listener before abandoning prior token and requesting new one.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val owner1 = Any()
            val owner2 = Any()
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(owner1) { change ->
                    bridge.callLog += "tonePreviewListener:$change"
                },
            )
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(owner2) {},
            )
            assertEquals(
                listOf(
                    "tonePreviewListener:${AudioManager.AUDIOFOCUS_LOSS_TRANSIENT}",
                    "abandonTonePreview",
                    "requestTonePreview",
                ),
                bridge.callLog,
            )
        }

        // Same tone preview owner -> does not self-notify, still abandons prior token before requesting new one.
        run {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val owner = Any()
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(owner) { change ->
                    bridge.callLog += "tonePreviewListener:$change"
                },
            )
            bridge.callLog.clear()

            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestTonePreviewFocus(owner) {},
            )
            assertEquals(listOf("abandonTonePreview", "requestTonePreview"), bridge.callLog)
        }
    }

    @Test
    fun spokenReadoutDucksParcelMediaPreemptsUiChimesAndRestoresMediaOnRelease() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val readoutOwner = Any()

        // While media is idle, a UI chime acquires an external transient token.
        val chimeLease = coordinator.acquireUiChimeLease()
        assertTrue(chimeLease != null)
        assertTrue(bridge.activeUiChimeTokens.isNotEmpty())

        // Spoken readout acquires focus -> preempts and abandons the UI chime token.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) {},
        )
        assertTrue(coordinator.isSpokenReadoutFocusActive)
        assertTrue(bridge.activeUiChimeTokens.isEmpty())

        // UI chimes are blocked while spoken readout is active.
        assertTrue(coordinator.acquireUiChimeLease() == null)
        coordinator.abandonSpokenReadoutFocus(readoutOwner)
        assertFalse(coordinator.isSpokenReadoutFocusActive)

        // Now start parcel media -> GAINED.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        // Spoken readout acquires focus -> ducks parcel media and blocks UI chimes.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) {},
        )
        assertTrue(coordinator.isSpokenReadoutFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.acquireUiChimeLease() == null)

        // Normal readout release restores parcel media to GAINED.
        coordinator.abandonSpokenReadoutFocus(readoutOwner)
        assertFalse(coordinator.isSpokenReadoutFocusActive)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun spokenReadoutIsPreemptedByVoiceTelecomRingtoneAndTonePreview() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val readoutOwner = Any()
        val readoutLosses = mutableListOf<Int>()

        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) { readoutLosses += it },
        )
        assertTrue(coordinator.isSpokenReadoutFocusActive)

        // Voice preempts spoken readout and notifies loss.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertFalse(coordinator.isSpokenReadoutFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), readoutLosses)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) {},
        )
        coordinator.abandonVoiceFocus(voiceOwner)

        // Telecom voice also preempts spoken readout.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) { readoutLosses += it },
        )
        coordinator.setTelecomVoiceActive(active = true)
        assertFalse(coordinator.isSpokenReadoutFocusActive)
        assertEquals(2, readoutLosses.size)
        coordinator.setTelecomVoiceActive(active = false)

        // Foreground ringtone preempts spoken readout.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) { readoutLosses += it },
        )
        val ringtoneOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) {},
        )
        assertFalse(coordinator.isSpokenReadoutFocusActive)
        coordinator.abandonRingtoneFocus(ringtoneOwner)

        // Tone preview preempts spoken readout.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) { readoutLosses += it },
        )
        val previewOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(previewOwner) {},
        )
        assertFalse(coordinator.isSpokenReadoutFocusActive)
        coordinator.abandonTonePreviewFocus(previewOwner)
    }

    @Test
    fun micCapturePausesMediaPreemptsLowerLanesAndRestoresMediaOnNormalRelease() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // Start parcel media first.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        // Start tone preview (ducks parcel media).
        val previewOwner = Any()
        val previewLosses = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(previewOwner) { previewLosses += it },
        )
        assertTrue(coordinator.isTonePreviewFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Request mic capture -> preempts tone preview and pauses parcel media.
        val micOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestMicCaptureFocus(micOwner) {},
        )
        assertTrue(coordinator.isMicCaptureFocusActive)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), previewLosses)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        // Lower-priority lanes (tone preview, spoken readout, UI chime) are blocked while mic capture is active.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestTonePreviewFocus(Any()) {},
        )
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestSpokenReadoutFocus(Any()) {},
        )
        assertTrue(coordinator.acquireUiChimeLease() == null)
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.PAUSED, coordinator.requestMediaFocusRecovery())

        // Normal mic capture abandon restores parcel media to GAINED.
        coordinator.abandonMicCaptureFocus(micOwner)
        assertFalse(coordinator.isMicCaptureFocusActive)
        assertEquals(1, bridge.micCaptureAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun micReleaseDoesNotPublishMediaGainBeforeFocusRequestReturns() {
        for (grant in listOf(false, true)) {
            val bridge = FakeFocusBridge()
            val coordinator = AppAudioFocusCoordinator(bridge)
            val micOwner = Any()

            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                coordinator.requestMicCaptureFocus(micOwner) {},
            )
            assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

            bridge.nextMediaResult = if (grant) {
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            var observedBeforeReturn: MediaFocusState? = null
            var heldBeforeReturn: Boolean? = null
            // This hook runs inside the bridge request before it returns the decision,
            // so it observes the in-flight state without wall-clock sleeps or blocking.
            bridge.onMediaRequest = {
                observedBeforeReturn = coordinator.mediaFocusState.value
                heldBeforeReturn = coordinator.isMediaFocusHeld
            }

            coordinator.abandonMicCaptureFocus(micOwner)

            assertEquals(MediaFocusState.PAUSED, observedBeforeReturn)
            assertEquals(false, heldBeforeReturn)
            assertEquals(if (grant) MediaFocusState.GAINED else MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
            assertEquals(grant, coordinator.isMediaFocusHeld)
        }
    }

    @Test
    fun micCapturePreemptsSpokenReadoutAndUiChimesAndIsDeniedOrPreemptedByVoiceAndRingtone() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // Active spoken readout is preempted by mic capture.
        val readoutOwner = Any()
        val readoutLosses = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) { readoutLosses += it },
        )
        val micOwner = Any()
        val micLosses = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestMicCaptureFocus(micOwner) { micLosses += it },
        )
        assertFalse(coordinator.isSpokenReadoutFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), readoutLosses)

        // Voice preempts active mic capture and denies new mic capture requests.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertFalse(coordinator.isMicCaptureFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), micLosses)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestMicCaptureFocus(Any()) {},
        )
        coordinator.abandonVoiceFocus(voiceOwner)

        // Telecom voice denies mic capture.
        coordinator.setTelecomVoiceActive(active = true)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestMicCaptureFocus(Any()) {},
        )
        coordinator.setTelecomVoiceActive(active = false)

        // UI chime external lease is preempted by mic capture.
        val chimeLease = coordinator.acquireUiChimeLease()
        assertTrue(chimeLease != null)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestMicCaptureFocus(micOwner) { micLosses += it },
        )
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(1, bridge.uiChimeAbandonCount)

        // Ringtone preempts active mic capture and denies new mic capture requests.
        val ringtoneOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) {},
        )
        assertFalse(coordinator.isMicCaptureFocusActive)
        assertEquals(2, micLosses.size)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestMicCaptureFocus(Any()) {},
        )
        coordinator.abandonRingtoneFocus(ringtoneOwner)
    }

    @Test
    fun micCaptureExternalLossNeverRestoresParcelMediaAndTransientLossParksUntilGain() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val micOwner = Any()
        val micChanges = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestMicCaptureFocus(micOwner) { micChanges += it },
        )
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // External permanent AUDIOFOCUS_LOSS must never restore parcel media on abandon.
        bridge.dispatchMicCaptureFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS), micChanges)
        coordinator.abandonMicCaptureFocus(micOwner, externalLoss = true)
        assertFalse(coordinator.isMicCaptureFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)

        // Recover media, start capture again, then simulate transient loss.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, bridge.mediaRequestCount)
        val micOwner2 = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestMicCaptureFocus(micOwner2) {},
        )
        bridge.dispatchMicCaptureFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        coordinator.abandonMicCaptureFocus(micOwner2, externalLoss = false, transientExternalLoss = true)
        assertFalse(coordinator.isMicCaptureFocusActive)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(2, bridge.mediaRequestCount)

        // Once Android delivers AUDIOFOCUS_GAIN for the parked token, parcel media restores.
        bridge.dispatchMicCaptureFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(3, bridge.mediaRequestCount)
    }

    @Test
    fun releaseAbandonsHeldMicCaptureFocusCleanly() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        val micOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestMicCaptureFocus(micOwner) {},
        )
        assertTrue(coordinator.isMicCaptureFocusActive)
        assertEquals(1, bridge.micCaptureRequestCount)

        coordinator.release()
        assertFalse(coordinator.isMicCaptureFocusActive)
        assertEquals(1, bridge.micCaptureAbandonCount)

        // Idempotent second release does not double-abandon.
        coordinator.release()
        assertEquals(1, bridge.micCaptureAbandonCount)
    }

    @Test
    fun overlayLeaseAcquiresAudioFocusWhenParcelIdleAndAbandonsOnRelease() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertFalse(coordinator.isOverlayMediaFocusActive)
        assertEquals(0, coordinator.activeOverlayMediaLeases)
        assertFalse(coordinator.isMediaFocusHeld)

        val lease = coordinator.acquireOverlayMediaLease()
        assertTrue(coordinator.isOverlayMediaFocusActive)
        assertEquals(1, coordinator.activeOverlayMediaLeases)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        coordinator.releaseOverlayMediaLease(lease)
        assertFalse(coordinator.isOverlayMediaFocusActive)
        assertEquals(0, coordinator.activeOverlayMediaLeases)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // Idempotent second release does not double-abandon.
        coordinator.releaseOverlayMediaLease(lease)
        assertEquals(1, bridge.mediaAbandonCount)
    }

    @Test
    fun overlayLeasePausesParcelAudioWhileActiveAndRestoresOnRelease() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)

        // Acquiring an overlay lease pauses parcel background streams and reuses held AUDIOFOCUS_GAIN.
        val lease = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)

        // Parcel playback remaining wanted or requesting recovery stays paused while overlay is active.
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.PAUSED, coordinator.requestMediaFocusRecovery())

        // Releasing the overlay lease restores parcel background streams without dropping focus.
        coordinator.releaseOverlayMediaLease(lease)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(0, bridge.mediaAbandonCount)
    }

    @Test
    fun overlayLeaseYieldsToHigherLanesAndRestoresWhenHigherLanesEnd() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val lease = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // 1. WebRTC voice ducks overlay and keeps parcel paused.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)
        coordinator.abandonVoiceFocus(voiceOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)

        // 2. Telecom voice ducks overlay, pauses on hold, and restores on call end.
        coordinator.setTelecomVoiceActive(true)
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        coordinator.setTelecomVoiceHeld(true)
        assertEquals(MediaFocusState.PAUSED, coordinator.overlayMediaFocusState.value)
        coordinator.setTelecomVoiceHeld(false)
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        coordinator.setTelecomVoiceActive(false)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // 3. Foreground ringtone ducks overlay and restores on abandon.
        val ringtoneOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) {},
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        coordinator.abandonRingtoneFocus(ringtoneOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // 4. Mic capture pauses overlay and restores on abandon.
        val micOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestMicCaptureFocus(micOwner) {},
        )
        assertEquals(MediaFocusState.PAUSED, coordinator.overlayMediaFocusState.value)
        coordinator.abandonMicCaptureFocus(micOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // 5. Notification tone preview ducks overlay and restores on abandon.
        val toneOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(toneOwner) {},
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        coordinator.abandonTonePreviewFocus(toneOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // 6. Spoken readout ducks overlay and restores on abandon.
        val spokenOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(spokenOwner) {},
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        coordinator.abandonSpokenReadoutFocus(spokenOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // Releasing overlay lease restores parcel audio.
        coordinator.releaseOverlayMediaLease(lease)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun overlayLeaseIsReferenceCountedAcrossMultipleOverlays() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val lease1 = coordinator.acquireOverlayMediaLease()
        val lease2 = coordinator.acquireOverlayMediaLease()
        assertEquals(2, coordinator.activeOverlayMediaLeases)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)

        // Releasing first lease keeps overlay active and parcel paused.
        coordinator.releaseOverlayMediaLease(lease1)
        assertEquals(1, coordinator.activeOverlayMediaLeases)
        assertTrue(coordinator.isOverlayMediaFocusActive)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Releasing second lease restores parcel audio.
        coordinator.releaseOverlayMediaLease(lease2)
        assertEquals(0, coordinator.activeOverlayMediaLeases)
        assertFalse(coordinator.isOverlayMediaFocusActive)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun overlayLeaseHandlesExternalFocusLossAndNoisyDisconnectWithoutAutoResume() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val lease = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // External transient duck -> gain.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // External permanent AUDIOFOCUS_LOSS pauses both overlay and parcel media without auto-resume.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(MediaFocusState.PAUSED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        // Releasing the overlay lease must NOT auto-resume parcel media after permanent loss.
        coordinator.releaseOverlayMediaLease(lease)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        // Explicit new overlay lease + noisy disconnect pauses both and abandons focus.
        val lease2 = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)

        coordinator.onOverlayMediaAudioBecomingNoisy()
        assertEquals(MediaFocusState.PAUSED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        // Explicit user recovery re-acquires focus for overlay.
        assertEquals(MediaFocusState.GAINED, coordinator.requestOverlayMediaFocusRecovery())
        assertTrue(coordinator.isMediaFocusHeld)
        coordinator.releaseOverlayMediaLease(lease2)
    }

    @Test
    fun dictationPausesMediaPreemptsLowerLanesAndRestoresMediaOnNormalRelease() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // Start parcel media first.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        // Start tone preview (ducks parcel media).
        val previewOwner = Any()
        val previewLosses = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(previewOwner) { previewLosses += it },
        )
        assertTrue(coordinator.isTonePreviewFocusActive)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Request dictation -> preempts tone preview and pauses parcel media.
        val dictationOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner) {},
        )
        assertTrue(coordinator.isDictationFocusActive)
        assertTrue(coordinator.hasHigherThanMediaFocus)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), previewLosses)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        // Lower-priority lanes (tone preview, spoken readout, UI chime) are blocked while dictation is active.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestTonePreviewFocus(Any()) {},
        )
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestSpokenReadoutFocus(Any()) {},
        )
        assertTrue(coordinator.acquireUiChimeLease() == null)
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.PAUSED, coordinator.requestMediaFocusRecovery())

        // Normal dictation abandon restores parcel media to GAINED.
        coordinator.abandonDictationFocus(dictationOwner)
        assertFalse(coordinator.isDictationFocusActive)
        assertFalse(coordinator.hasHigherThanMediaFocus)
        assertEquals(1, bridge.dictationAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun dictationPreemptsSpokenReadoutAndUiChimesAndIsDeniedOrPreemptedByVoiceAndRingtone() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // Active spoken readout is preempted by dictation.
        val readoutOwner = Any()
        val readoutLosses = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestSpokenReadoutFocus(readoutOwner) { readoutLosses += it },
        )
        val dictationOwner = Any()
        val dictationLosses = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner) { dictationLosses += it },
        )
        assertFalse(coordinator.isSpokenReadoutFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), readoutLosses)

        // Voice preempts active dictation and denies new dictation requests.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), dictationLosses)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestDictationFocus(Any()) {},
        )
        coordinator.abandonVoiceFocus(voiceOwner)

        // Telecom voice denies dictation.
        coordinator.setTelecomVoiceActive(active = true)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestDictationFocus(Any()) {},
        )
        coordinator.setTelecomVoiceActive(active = false)

        // UI chime external lease is preempted by dictation.
        val chimeLease = coordinator.acquireUiChimeLease()
        assertTrue(chimeLease != null)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner) { dictationLosses += it },
        )
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(1, bridge.uiChimeAbandonCount)

        // Ringtone preempts active dictation and denies new dictation requests.
        val ringtoneOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestRingtoneFocus(ringtoneOwner) {},
        )
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(2, dictationLosses.size)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestDictationFocus(Any()) {},
        )
        coordinator.abandonRingtoneFocus(ringtoneOwner)
    }

    @Test
    fun dictationExternalLossNeverRestoresParcelMediaAndTransientLossParksUntilGain() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val dictationOwner = Any()
        val dictationChanges = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner) { dictationChanges += it },
        )
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // External permanent AUDIOFOCUS_LOSS must never restore parcel media on abandon.
        bridge.dispatchDictationFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS), dictationChanges)
        coordinator.abandonDictationFocus(dictationOwner, externalLoss = true)
        assertFalse(coordinator.isDictationFocusActive)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)

        // Recover media, start dictation again, then simulate transient loss.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertEquals(2, bridge.mediaRequestCount)
        val dictationOwner2 = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner2) {},
        )
        bridge.dispatchDictationFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        coordinator.abandonDictationFocus(dictationOwner2, externalLoss = false, transientExternalLoss = true)
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(2, bridge.mediaRequestCount)

        // Once Android delivers AUDIOFOCUS_GAIN for the parked token, parcel media restores.
        bridge.dispatchDictationFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(3, bridge.mediaRequestCount)
    }

    @Test
    fun releaseAbandonsHeldDictationFocusCleanly() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        val dictationOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner) {},
        )
        assertTrue(coordinator.isDictationFocusActive)
        assertEquals(1, bridge.dictationRequestCount)

        coordinator.release()
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(1, bridge.dictationAbandonCount)

        // Idempotent second release does not double-abandon.
        coordinator.release()
        assertEquals(1, bridge.dictationAbandonCount)
    }

    @Test
    fun noisyReceiverRegistersOnlyWhileOverlayMediaOrTonePreviewIsActive() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(0, bridge.noisyRegisterCount)
        assertEquals(0, bridge.noisyUnregisterCount)

        // Parcel media alone does not register coordinator's noisy receiver (StreamPlayer handles it).
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(0, bridge.noisyRegisterCount)

        // Acquiring an overlay media lease registers the noisy receiver once.
        val lease1 = coordinator.acquireOverlayMediaLease()
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.noisyRegisterCount)

        // Overlapping overlay lease and tone preview reuse the single registration.
        val lease2 = coordinator.acquireOverlayMediaLease()
        val toneOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(toneOwner) {},
        )
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.noisyRegisterCount)

        // Releasing both overlay leases keeps receiver registered while tone preview is still active.
        coordinator.releaseOverlayMediaLease(lease1)
        coordinator.releaseOverlayMediaLease(lease2)
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(0, bridge.noisyUnregisterCount)

        // Abandoning tone preview returns both lanes to idle and unregisters immediately.
        coordinator.abandonTonePreviewFocus(toneOwner)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.noisyUnregisterCount)

        // Re-acquiring tone preview re-registers; voice preemption unregisters cleanly.
        val toneOwner2 = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(toneOwner2) {},
        )
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(2, bridge.noisyRegisterCount)

        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(2, bridge.noisyUnregisterCount)
        coordinator.abandonVoiceFocus(voiceOwner)

        // Coordinator release unregisters any active overlay lease's receiver with no leak.
        val _ = coordinator.acquireOverlayMediaLease()
        assertTrue(bridge.isNoisyReceiverRegistered)
        coordinator.release()
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(3, bridge.noisyUnregisterCount)
    }

    @Test
    fun noisyBroadcastPausesOverlayMediaAndIsIdempotentWithExoPlayerCallback() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        val lease = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
        assertTrue(bridge.isNoisyReceiverRegistered)

        // Broadcast arrives first: transitions overlay state to PAUSED and abandons AUDIOFOCUS_GAIN once.
        bridge.dispatchAudioBecomingNoisy()
        assertEquals(MediaFocusState.PAUSED, coordinator.overlayMediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)

        // ExoPlayer's own setHandleAudioBecomingNoisy(true) forwarding is idempotent.
        coordinator.onOverlayMediaAudioBecomingNoisy()
        assertEquals(MediaFocusState.PAUSED, coordinator.overlayMediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)

        // Releasing the lease unregisters the noisy receiver.
        coordinator.releaseOverlayMediaLease(lease)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.noisyUnregisterCount)
    }

    @Test
    fun noisyBroadcastDuringTonePreviewStopsOwnerWithoutPermanentParcelLossWhenMediaIdle() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        val previewOwner = Any()
        var noisyCallbacks = 0
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(
                owner = previewOwner,
                onAudioBecomingNoisy = {
                    noisyCallbacks++
                    coordinator.abandonTonePreviewFocus(previewOwner, externalLoss = false)
                },
            ) {},
        )
        assertTrue(coordinator.isTonePreviewFocusActive)
        assertTrue(bridge.isNoisyReceiverRegistered)

        bridge.dispatchAudioBecomingNoisy()
        assertEquals(1, noisyCallbacks)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.tonePreviewAbandonCount)

        // Because parcel media was idle, starting parcel media later succeeds immediately.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun noisyBroadcastDuringTonePreviewWithActiveParcelMediaPausesParcelMediaInsteadOfRestoring() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val previewOwner = Any()
        var noisyCallbacks = 0
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(
                owner = previewOwner,
                onAudioBecomingNoisy = {
                    noisyCallbacks++
                    coordinator.abandonTonePreviewFocus(previewOwner, externalLoss = false)
                },
            ) {},
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        // Noisy disconnect stops the preview and keeps active parcel media paused (never un-ducks onto speaker).
        bridge.dispatchAudioBecomingNoisy()
        assertEquals(1, noisyCallbacks)
        assertFalse(coordinator.isTonePreviewFocusActive)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)
    }

    @Test
    fun uiChimeStopCallbackInvokedOutsideLockOnAllHigherPriorityPreemptions() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        var sawClearedStateInsideCallback = false
        var crossThreadQuerySucceeded = false
        val stopCallback: () -> Unit = {
            stopCount++
            sawClearedStateInsideCallback = !coordinator.isUiChimeFocusHeld && coordinator.activeUiChimeLeases == 0
            // Verify coordinator.lock is NOT held by querying from another thread.
            var queried = false
            val t = Thread {
                val _ = coordinator.isUiChimeFocusHeld
                queried = true
            }
            t.start()
            t.join(2_000L)
            crossThreadQuerySucceeded = queried && !t.isAlive
        }
        coordinator.registerUiChimeStopCallback(stopCallback)

        // Idle UI_CHIME lane still invokes stop callback outside the lock to halt lease-free interaction cues.
        val idleVoiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(idleVoiceOwner) {})
        assertEquals(1, stopCount)
        assertTrue(sawClearedStateInsideCallback)
        assertTrue(crossThreadQuerySucceeded)
        assertEquals(0, bridge.uiChimeAbandonCount)
        coordinator.abandonVoiceFocus(idleVoiceOwner)

        fun verifyPreemptedBy(
            label: String,
            coMixedWithMedia: Boolean,
            preempt: () -> Unit,
            release: () -> Unit,
        ) {
            if (coMixedWithMedia) {
                assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            }
            val lease = coordinator.acquireUiChimeLease()
            assertTrue("Expected UI chime lease before $label", lease != null)
            if (coMixedWithMedia) {
                // Parcel media co-mixing stays at full volume.
                assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
                assertFalse(coordinator.isUiChimeExternalFocusHeld)
            } else {
                assertTrue(coordinator.isUiChimeExternalFocusHeld)
            }
            val beforeStops = stopCount
            sawClearedStateInsideCallback = false
            crossThreadQuerySucceeded = false

            preempt()

            assertEquals("Expected stop callback for $label (coMix=$coMixedWithMedia)", beforeStops + 1, stopCount)
            assertTrue("Expected cleared UI chime state in callback for $label", sawClearedStateInsideCallback)
            assertTrue("Expected callback invoked outside lock for $label", crossThreadQuerySucceeded)
            assertFalse(coordinator.isUiChimeFocusHeld)
            assertEquals(0, coordinator.activeUiChimeLeases)

            release()
            coordinator.releaseUiChimeLease(lease!!)
            if (coMixedWithMedia) {
                val _ = coordinator.setMediaPlaybackWanted(false)
            }
        }

        for (coMix in listOf(false, true)) {
            val voiceOwner = Any()
            verifyPreemptedBy(
                label = "VOICE",
                coMixedWithMedia = coMix,
                preempt = {
                    assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
                },
                release = { coordinator.abandonVoiceFocus(voiceOwner) },
            )

            verifyPreemptedBy(
                label = "TELECOM_VOICE",
                coMixedWithMedia = coMix,
                preempt = { coordinator.setTelecomVoiceActive(true) },
                release = { coordinator.setTelecomVoiceActive(false) },
            )

            val ringtoneOwner = Any()
            verifyPreemptedBy(
                label = "RINGTONE",
                coMixedWithMedia = coMix,
                preempt = {
                    assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestRingtoneFocus(ringtoneOwner) {})
                },
                release = { coordinator.abandonRingtoneFocus(ringtoneOwner) },
            )

            val micOwner = Any()
            verifyPreemptedBy(
                label = "MIC_CAPTURE",
                coMixedWithMedia = coMix,
                preempt = {
                    assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestMicCaptureFocus(micOwner) {})
                },
                release = { coordinator.abandonMicCaptureFocus(micOwner) },
            )

            val dictationOwner = Any()
            verifyPreemptedBy(
                label = "DICTATION",
                coMixedWithMedia = coMix,
                preempt = {
                    assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestDictationFocus(dictationOwner) {})
                },
                release = { coordinator.abandonDictationFocus(dictationOwner) },
            )

            val tonePreviewOwner = Any()
            verifyPreemptedBy(
                label = "TONE_PREVIEW",
                coMixedWithMedia = coMix,
                preempt = {
                    assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestTonePreviewFocus(tonePreviewOwner) {})
                },
                release = { coordinator.abandonTonePreviewFocus(tonePreviewOwner) },
            )

            val spokenOwner = Any()
            verifyPreemptedBy(
                label = "SPOKEN_READOUT",
                coMixedWithMedia = coMix,
                preempt = {
                    assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestSpokenReadoutFocus(spokenOwner) {})
                },
                release = { coordinator.abandonSpokenReadoutFocus(spokenOwner) },
            )
        }

        // Unregistering stops further callbacks.
        coordinator.unregisterUiChimeStopCallback(stopCallback)
        val lease = coordinator.acquireUiChimeLease()
        assertTrue(lease != null)
        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        assertEquals(15, stopCount)
        coordinator.abandonVoiceFocus(voiceOwner)
        coordinator.releaseUiChimeLease(lease!!)
    }

    @Test
    fun externalUiChimeFocusLossClearsLeasesInvokesStopCallbackAndIgnoresStaleGenerations() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        coordinator.registerUiChimeStopCallback { stopCount++ }

        val lease1 = coordinator.acquireUiChimeLease()
        assertTrue(lease1 != null)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.uiChimeRequestCount)

        // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK is ignored for UI chimes.
        bridge.dispatchUiChimeFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(0, stopCount)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(0, bridge.uiChimeAbandonCount)

        // External AUDIOFOCUS_LOSS clears leases, abandons OS token, unregisters noisy receiver, and invokes stop callback.
        bridge.dispatchUiChimeFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertFalse(bridge.isNoisyReceiverRegistered)

        // Late release of old lease is idempotent.
        coordinator.releaseUiChimeLease(lease1!!)
        assertEquals(1, bridge.uiChimeAbandonCount)

        // Acquire a new UI chime lease (generation 2).
        val lease2 = coordinator.acquireUiChimeLease()
        assertTrue(lease2 != null)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(2, bridge.uiChimeRequestCount)

        // Stale-generation callback from generation 1 must be ignored.
        bridge.dispatchUiChimeFocusChangeAt(0, AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, stopCount)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertTrue(bridge.isNoisyReceiverRegistered)

        // Active generation AUDIOFOCUS_LOSS_TRANSIENT stops active chime cleanly.
        bridge.dispatchUiChimeFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(2, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertEquals(2, bridge.uiChimeAbandonCount)
        assertFalse(bridge.isNoisyReceiverRegistered)
        coordinator.releaseUiChimeLease(lease2!!)
    }

    @Test
    fun noisyReceiverTracksExternalAndCoMixedUiChimeLeasesAndStopsOnDisconnect() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        coordinator.registerUiChimeStopCallback { stopCount++ }

        assertFalse(bridge.isNoisyReceiverRegistered)

        // External UI chime leases keep noisy receiver active until the final lease releases.
        val lease1 = coordinator.acquireUiChimeLease()
        assertTrue(lease1 != null)
        assertTrue(bridge.isNoisyReceiverRegistered)
        val lease2 = coordinator.acquireUiChimeLease()
        assertTrue(lease2 != null)
        assertEquals(2, coordinator.activeUiChimeLeases)
        coordinator.releaseUiChimeLease(lease1!!)
        assertTrue(bridge.isNoisyReceiverRegistered)
        coordinator.releaseUiChimeLease(lease2!!)
        assertFalse(bridge.isNoisyReceiverRegistered)

        // abandonUiChimeFocus() unregisters the noisy receiver.
        val lease3 = coordinator.acquireUiChimeLease()
        assertTrue(lease3 != null)
        assertTrue(bridge.isNoisyReceiverRegistered)
        coordinator.abandonUiChimeFocus()
        assertFalse(bridge.isNoisyReceiverRegistered)
        coordinator.releaseUiChimeLease(lease3!!)

        // Noisy disconnect while external UI chime lease is active stops chime and unregisters receiver.
        val lease4 = coordinator.acquireUiChimeLease()
        assertTrue(lease4 != null)
        assertTrue(bridge.isNoisyReceiverRegistered)
        bridge.dispatchAudioBecomingNoisy()
        assertEquals(1, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
        coordinator.releaseUiChimeLease(lease4!!)

        // Co-mixed UI chime lease (parcel media active) registers noisy receiver and preserves GAINED media.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertFalse(bridge.isNoisyReceiverRegistered)
        val coMixLease = coordinator.acquireUiChimeLease()
        assertTrue(coMixLease != null)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(bridge.isNoisyReceiverRegistered)

        // Releasing co-mixed lease unregisters noisy receiver while parcel media stays GAINED.
        coordinator.releaseUiChimeLease(coMixLease!!)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // Noisy disconnect while co-mixed pauses parcel media AND stops the UI chime.
        val coMixLease2 = coordinator.acquireUiChimeLease()
        assertTrue(coMixLease2 != null)
        assertTrue(bridge.isNoisyReceiverRegistered)
        bridge.dispatchAudioBecomingNoisy()
        assertEquals(2, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(bridge.isNoisyReceiverRegistered)
        coordinator.releaseUiChimeLease(coMixLease2!!)
    }

    @Test
    fun coHostedDictationDuringRawVoiceGrantsAppLocalLeasePausesAndRestoresMediaToDucked() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val overlayLease = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Acquire active raw voice focus -> ducks overlay media.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        assertTrue(coordinator.isVoiceFocusActive)
        assertTrue(coordinator.isVoiceFocusActiveAndUnheld)
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.voiceRequestCount)

        // Default requestDictationFocus (allowDuringActiveVoice = false) is still denied.
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestDictationFocus(Any()) {},
        )
        assertEquals(0, bridge.dictationRequestCount)

        // Co-hosted dictation succeeds without any OS dictation focus request and pauses overlay media.
        val dictationOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner, allowDuringActiveVoice = true) {},
        )
        assertTrue(coordinator.isDictationFocusActive)
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(0, bridge.dictationRequestCount)
        assertEquals(0, bridge.dictationAbandonCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Abandoning co-hosted dictation restores overlay media to DUCKED (voice still active) without OS abandon.
        coordinator.abandonDictationFocus(dictationOwner)
        assertFalse(coordinator.isDictationFocusActive)
        assertTrue(coordinator.isVoiceFocusActive)
        assertEquals(0, bridge.dictationRequestCount)
        assertEquals(0, bridge.dictationAbandonCount)
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Release overlay -> parcel media becomes DUCKED under voice, pauses during co-hosted dictation, returns to DUCKED.
        coordinator.releaseOverlayMediaLease(overlayLease)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        val dictationOwner2 = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner2, allowDuringActiveVoice = true) {},
        )
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(0, bridge.dictationRequestCount)

        coordinator.abandonDictationFocus(dictationOwner2)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(0, bridge.dictationAbandonCount)
        coordinator.abandonVoiceFocus(voiceOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun coHostedDictationDuringTelecomVoicePreemptsOnHoldAndDeniesWhileHeld() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        coordinator.setTelecomVoiceActive(active = true)
        assertTrue(coordinator.isVoiceFocusActiveAndUnheld)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        val dictationOwner = Any()
        val dictationLosses = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner, allowDuringActiveVoice = true) {
                dictationLosses += it
            },
        )
        assertTrue(coordinator.isDictationFocusActive)
        assertEquals(0, bridge.dictationRequestCount)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Putting Telecom voice on hold preempts active co-hosted dictation and denies new requests.
        coordinator.setTelecomVoiceHeld(true)
        assertFalse(coordinator.isVoiceFocusActiveAndUnheld)
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), dictationLosses)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestDictationFocus(Any(), allowDuringActiveVoice = true) {},
        )
        assertEquals(0, bridge.dictationRequestCount)

        // Ending Telecom hold restores media to DUCKED and permits co-hosted dictation again.
        coordinator.setTelecomVoiceHeld(false)
        assertTrue(coordinator.isVoiceFocusActiveAndUnheld)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        val dictationOwner2 = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner2, allowDuringActiveVoice = true) {},
        )
        assertTrue(coordinator.isDictationFocusActive)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        coordinator.abandonDictationFocus(dictationOwner2)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        coordinator.setTelecomVoiceActive(active = false)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun coHostedDictationPreemptsOnExternalRawVoiceLossAndDeniesWhileTransientlyLost() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val voiceOwner = Any()
        val voiceChanges = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) { voiceChanges += it },
        )

        val dictationOwner1 = Any()
        val dictationChanges1 = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner1, allowDuringActiveVoice = true) {
                dictationChanges1 += it
            },
        )
        assertTrue(coordinator.isDictationFocusActive)

        // External AUDIOFOCUS_LOSS_TRANSIENT on raw voice preempts co-hosted dictation and blocks new requests.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(coordinator.isVoiceFocusActiveAndUnheld)
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), dictationChanges1)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), voiceChanges)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            coordinator.requestDictationFocus(Any(), allowDuringActiveVoice = true) {},
        )

        // Voice regains focus -> co-hosted dictation allowed again.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(coordinator.isVoiceFocusActiveAndUnheld)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)

        val dictationOwner2 = Any()
        val dictationChanges2 = mutableListOf<Int>()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner2, allowDuringActiveVoice = true) {
                dictationChanges2 += it
            },
        )
        assertTrue(coordinator.isDictationFocusActive)

        // External permanent AUDIOFOCUS_LOSS on raw voice preempts co-hosted dictation and forwards AUDIOFOCUS_LOSS.
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(coordinator.isVoiceFocusActive)
        assertFalse(coordinator.isVoiceFocusActiveAndUnheld)
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS), dictationChanges2)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(0, bridge.dictationRequestCount)
        assertEquals(0, bridge.dictationAbandonCount)
    }

    @Test
    fun coHostedDictationStaysActiveWhenSpatialVoiceDisconnectsAndRestoresMediaOnDictationEnd() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))

        // Raw voice disconnects while co-hosted dictation is active -> dictation keeps parcel media PAUSED until end.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(voiceOwner) {},
        )
        val dictationOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner, allowDuringActiveVoice = true) {},
        )
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        coordinator.abandonVoiceFocus(voiceOwner)
        assertFalse(coordinator.isVoiceFocusActive)
        assertTrue(coordinator.isDictationFocusActive)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        coordinator.abandonDictationFocus(dictationOwner)
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)

        // Telecom voice disconnects while co-hosted dictation is active -> same preservation until dictation finishes.
        coordinator.setTelecomVoiceActive(active = true)
        val dictationOwner2 = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestDictationFocus(dictationOwner2, allowDuringActiveVoice = true) {},
        )
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        coordinator.setTelecomVoiceActive(active = false)
        assertFalse(coordinator.isVoiceFocusActive)
        assertTrue(coordinator.isDictationFocusActive)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        coordinator.abandonDictationFocus(dictationOwner2)
        assertFalse(coordinator.isDictationFocusActive)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(0, bridge.dictationRequestCount)
        assertEquals(0, bridge.dictationAbandonCount)
    }

    @Test
    fun worldAudioCoMixesWithParcelMediaAndOverlayMediaSharingSingleGrant() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // 3D world audio starts alone -> acquires the single AUDIOFOCUS_GAIN grant.
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        assertTrue(coordinator.isWorldAudioWanted)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(0, bridge.mediaAbandonCount)

        // Parcel media starts -> shares the single grant without a second OS request.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)

        // Overlay media starts -> pauses parcel media, co-mixes with 3D world audio at full gain.
        val overlayLease = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(0, bridge.mediaAbandonCount)

        // Overlay media releases -> parcel media returns to GAINED, 3D world audio stays GAINED.
        coordinator.releaseOverlayMediaLease(overlayLease)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(0, bridge.mediaAbandonCount)

        // Parcel media stops -> 3D world audio retains the shared grant.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertEquals(0, bridge.mediaAbandonCount)

        // 3D world audio stops -> abandons the shared grant cleanly.
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(false))
        assertFalse(coordinator.isWorldAudioWanted)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)
    }

    @Test
    fun worldAudioDucksForVoiceRingtoneTonePreviewSpokenReadoutAndExternalDuck() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Raw voice call -> DUCKED, normal release -> GAINED.
        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)

        // Telecom voice call -> DUCKED, end -> GAINED.
        coordinator.setTelecomVoiceActive(true)
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        coordinator.setTelecomVoiceActive(false)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Foreground ringtone -> DUCKED, release -> GAINED.
        val ringtoneOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestRingtoneFocus(ringtoneOwner) {})
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        coordinator.abandonRingtoneFocus(ringtoneOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Tone preview -> DUCKED, release -> GAINED.
        val previewOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestTonePreviewFocus(previewOwner) {})
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        coordinator.abandonTonePreviewFocus(previewOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Spoken readout -> DUCKED, release -> GAINED.
        val readoutOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestSpokenReadoutFocus(readoutOwner) {})
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        coordinator.abandonSpokenReadoutFocus(readoutOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // External transient duck -> DUCKED, GAIN -> GAINED.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
    }

    @Test
    fun worldAudioPausesForMicCaptureDictationTelecomHoldVoiceLossAndExternalLoss() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))

        // Mic capture -> PAUSED, release -> GAINED.
        val micOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestMicCaptureFocus(micOwner) {})
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        coordinator.abandonMicCaptureFocus(micOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Speech dictation -> PAUSED, release -> GAINED.
        val dictationOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestDictationFocus(dictationOwner) {})
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        coordinator.abandonDictationFocus(dictationOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Telecom voice hold -> PAUSED, unhold -> DUCKED, call end -> GAINED.
        coordinator.setTelecomVoiceActive(true)
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        coordinator.setTelecomVoiceHeld(true)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        coordinator.setTelecomVoiceHeld(false)
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        coordinator.setTelecomVoiceActive(false)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Transient voice focus loss -> PAUSED, gain -> DUCKED, end -> GAINED.
        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        bridge.dispatchVoiceFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        coordinator.abandonVoiceFocus(voiceOwner, externalLoss = false)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // External transient loss -> PAUSED, gain -> GAINED.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // External permanent AUDIOFOCUS_LOSS -> PAUSED until explicit recovery.
        val requestsBeforeLoss = bridge.mediaRequestCount
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        // Passive re-apply while still wanted must NOT steal focus back.
        assertEquals(MediaFocusState.PAUSED, coordinator.setWorldAudioWanted(true))
        assertEquals(requestsBeforeLoss, bridge.mediaRequestCount)

        // Explicit recovery re-acquires focus cleanly.
        assertEquals(MediaFocusState.GAINED, coordinator.requestWorldAudioFocusRecovery())
        assertEquals(requestsBeforeLoss + 1, bridge.mediaRequestCount)
        assertTrue(coordinator.isMediaFocusHeld)
    }

    @Test
    fun noisyReceiverRegistersForWorldAudioOnlyAndPausesUntilExplicitRecovery() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertFalse(bridge.isNoisyReceiverRegistered)

        // Starting only 3D world audio registers the noisy disconnect receiver.
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.noisyRegisterCount)
        assertTrue(coordinator.isMediaFocusHeld)

        // Headphone/Bluetooth disconnect abandons media focus and permanently pauses 3D world audio.
        bridge.dispatchAudioBecomingNoisy()
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(1, bridge.mediaAbandonCount)

        // Passive setWorldAudioWanted(true) does not auto-resume after noisy disconnect.
        assertEquals(MediaFocusState.PAUSED, coordinator.setWorldAudioWanted(true))
        assertEquals(1, bridge.mediaRequestCount)

        // Explicit user recovery resumes 3D world audio.
        assertEquals(MediaFocusState.GAINED, coordinator.requestWorldAudioFocusRecovery())
        assertTrue(coordinator.isMediaFocusHeld)
        assertEquals(2, bridge.mediaRequestCount)

        // Stopping or backgrounding 3D world audio unregisters the noisy receiver.
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(false))
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.noisyUnregisterCount)
        assertFalse(coordinator.isMediaFocusHeld)

        // Re-enabling and releasing coordinator also unregisters the noisy receiver cleanly.
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        assertTrue(bridge.isNoisyReceiverRegistered)
        coordinator.release()
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertFalse(coordinator.isWorldAudioWanted)
    }

    @Test
    fun uiChimeLeaseCoMixesWithWorldAudioAndRemainsUnaffectedOnNoisyDisconnect() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)

        // UI chime co-mixes with active 3D world audio without requesting external focus or ducking world audio.
        val coMixLease = coordinator.acquireUiChimeLease()
        assertTrue(coMixLease != null)
        assertEquals(0, bridge.uiChimeRequestCount)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        coordinator.releaseUiChimeLease(coMixLease!!)
        assertEquals(0, bridge.uiChimeAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Noisy disconnect pauses 3D world audio; UI chimes continue working independently via external focus.
        bridge.dispatchAudioBecomingNoisy()
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)

        val externalLease = coordinator.acquireUiChimeLease()
        assertTrue(externalLease != null)
        assertEquals(1, bridge.uiChimeRequestCount)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)

        coordinator.releaseUiChimeLease(externalLease!!)
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
    }

    @Test
    fun coMixedUiChimeStopsOnExternalMediaFocusLossTransientAndPermanent() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        coordinator.registerUiChimeStopCallback { stopCount++ }

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)
        assertFalse(bridge.isNoisyReceiverRegistered)

        val lease1 = coordinator.acquireUiChimeLease()
        assertTrue(lease1 != null && !lease1.externalFocus)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)
        assertTrue(bridge.isNoisyReceiverRegistered)

        // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK preserves active co-mixed chimes and allows new co-mix leases.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(0, stopCount)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)
        assertTrue(bridge.isNoisyReceiverRegistered)

        val lease2 = coordinator.acquireUiChimeLease()
        assertTrue(lease2 != null && !lease2.externalFocus)
        assertEquals(0, bridge.uiChimeRequestCount)
        assertEquals(2, coordinator.activeUiChimeLeases)

        // AUDIOFOCUS_LOSS_TRANSIENT stops active co-mixed chimes, clears leases, and unregisters noisy receiver.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)

        // Late releases of preempted co-mix leases are idempotent.
        coordinator.releaseUiChimeLease(lease1!!)
        coordinator.releaseUiChimeLease(lease2!!)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertEquals(1, stopCount)

        // External AUDIOFOCUS_GAIN restores media focus and allows new co-mix chimes.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        val lease3 = coordinator.acquireUiChimeLease()
        assertTrue(lease3 != null && !lease3.externalFocus)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)
        assertTrue(bridge.isNoisyReceiverRegistered)

        // External permanent AUDIOFOCUS_LOSS stops active co-mixed chimes, clears leases, and unregisters noisy receiver.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(2, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.mediaAbandonCount)

        coordinator.releaseUiChimeLease(lease3!!)
        assertEquals(0, coordinator.activeUiChimeLeases)
    }

    @Test
    fun acquireUiChimeLeaseDeniedDuringTransientMediaPauseOnFastPathAndPostRequestReCheck() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // Fast path: media held and transiently paused denies new UI chime leases.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isMediaFocusHeld)

        val deniedFastPath = coordinator.acquireUiChimeLease()
        assertEquals(null, deniedFastPath)
        assertEquals(0, bridge.uiChimeRequestCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)

        // Once media regains focus, co-mix acquisition succeeds again.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        val resumedLease = coordinator.acquireUiChimeLease()
        assertTrue(resumedLease != null && !resumedLease.externalFocus)
        coordinator.releaseUiChimeLease(resumedLease!!)
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))
        assertFalse(coordinator.isMediaFocusHeld)

        // Post-request re-check path: media acquires focus and enters transient pause while chime request is in flight.
        bridge.onUiChimeRequest = {
            bridge.onUiChimeRequest = null
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
            bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        }
        val deniedPostRequest = coordinator.acquireUiChimeLease()
        assertEquals(null, deniedPostRequest)
        assertEquals(1, bridge.uiChimeRequestCount)
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
    }

    @Test
    fun midChimeHandoffToMediaPreservesTrackingForReleaseNoisyVoiceAndExternalLoss() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        coordinator.registerUiChimeStopCallback { stopCount++ }

        // 1. External chime migrates to parcel media, ignores stale external callbacks, and releases cleanly.
        val parcelLease = coordinator.acquireUiChimeLease()
        assertTrue(parcelLease != null && parcelLease.externalFocus)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.uiChimeRequestCount)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(0, stopCount)

        // Stale callback from abandoned external chime OS token must be ignored.
        bridge.dispatchUiChimeFocusChangeAt(0, AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, stopCount)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)

        // Releasing migrated lease decrements active count to zero and unregisters noisy receiver.
        coordinator.releaseUiChimeLease(parcelLease!!)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))

        // 2. External chime migrates to world audio and stops on noisy disconnect.
        val worldLease = coordinator.acquireUiChimeLease()
        assertTrue(worldLease != null && worldLease.externalFocus)
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        assertEquals(2, bridge.uiChimeAbandonCount)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)

        bridge.dispatchAudioBecomingNoisy()
        assertEquals(1, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        coordinator.releaseUiChimeLease(worldLease!!)
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(false))

        // 3. External chime migrates to overlay media and stops on voice preemption.
        val overlayChimeLease = coordinator.acquireUiChimeLease()
        assertTrue(overlayChimeLease != null && overlayChimeLease.externalFocus)
        val overlayLease = coordinator.acquireOverlayMediaLease()
        assertEquals(3, bridge.uiChimeAbandonCount)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)

        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        assertEquals(2, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        coordinator.abandonVoiceFocus(voiceOwner)
        coordinator.releaseOverlayMediaLease(overlayLease)
        coordinator.releaseUiChimeLease(overlayChimeLease!!)

        // 4. External chime migrates to parcel media and stops on external media focus loss.
        val lossLease = coordinator.acquireUiChimeLease()
        assertTrue(lossLease != null && lossLease.externalFocus)
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(4, bridge.uiChimeAbandonCount)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)
        assertTrue(bridge.isNoisyReceiverRegistered)

        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(3, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
        coordinator.releaseUiChimeLease(lossLease!!)
    }

    @Test
    fun midChimeHandoffFailureOrSupersessionPreemptsMigratedChime() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        coordinator.registerUiChimeStopCallback { stopCount++ }

        // Media focus request failure preempts the migrated chime, clears leases, and unregisters noisy receiver.
        val lease1 = coordinator.acquireUiChimeLease()
        assertTrue(lease1 != null && lease1.externalFocus)
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(1, coordinator.activeUiChimeLeases)

        bridge.nextMediaResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertEquals(1, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
        coordinator.releaseUiChimeLease(lease1!!)
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))

        // Supersession without media focus held (media becomes unwanted while requestMediaFocus is in flight)
        // also preempts the migrated chime.
        bridge.nextMediaResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val lease2 = coordinator.acquireUiChimeLease()
        assertTrue(lease2 != null && lease2.externalFocus)
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(1, coordinator.activeUiChimeLeases)

        bridge.onMediaRequest = {
            bridge.onMediaRequest = null
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))
        }
        val _ = coordinator.setMediaPlaybackWanted(true)
        assertEquals(2, bridge.uiChimeAbandonCount)
        assertEquals(2, stopCount)
        assertFalse(coordinator.isUiChimeFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
        coordinator.releaseUiChimeLease(lease2!!)
    }

    @Test
    fun concurrentExternalUiChimeSurvivesMediaFocusFailureAndSupersession() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        coordinator.registerUiChimeStopCallback { stopCount++ }

        // 1. Media focus failure must not preempt a fresh external chime acquired while unlocked.
        var failureChimeLease: AppAudioFocusCoordinator.UiChimeFocusLease? = null
        bridge.nextMediaResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        bridge.onMediaRequest = {
            bridge.onMediaRequest = null
            failureChimeLease = coordinator.acquireUiChimeLease()
        }
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(failureChimeLease != null && failureChimeLease!!.externalFocus)
        assertEquals(0, stopCount)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)
        assertEquals(1, bridge.activeUiChimeTokens.size)
        assertEquals(0, bridge.uiChimeAbandonCount)
        assertTrue(bridge.isNoisyReceiverRegistered)

        coordinator.releaseUiChimeLease(failureChimeLease!!)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertTrue(bridge.activeUiChimeTokens.isEmpty())
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))

        // 2. Media focus supersession (media becomes unwanted while in flight) must not preempt
        // a fresh external chime acquired while unlocked.
        var supersededChimeLease: AppAudioFocusCoordinator.UiChimeFocusLease? = null
        bridge.nextMediaResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        bridge.onMediaRequest = {
            bridge.onMediaRequest = null
            supersededChimeLease = coordinator.acquireUiChimeLease()
            assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))
        }
        val _ = coordinator.setMediaPlaybackWanted(true)
        assertTrue(supersededChimeLease != null && supersededChimeLease!!.externalFocus)
        assertEquals(0, stopCount)
        assertTrue(coordinator.isUiChimeExternalFocusHeld)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)
        assertEquals(1, bridge.activeUiChimeTokens.size)
        assertEquals(1, bridge.uiChimeAbandonCount)
        assertTrue(bridge.isNoisyReceiverRegistered)

        coordinator.releaseUiChimeLease(supersededChimeLease!!)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertTrue(bridge.activeUiChimeTokens.isEmpty())
        assertEquals(2, bridge.uiChimeAbandonCount)
    }

    @Test
    fun supersededIdleMediaRequestDoesNotPreemptNewerMigratingChime() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        coordinator.registerUiChimeStopCallback { stopCount++ }

        // Request 1 starts while idle (no chime migrated). While unlocked:
        // - a chime acquires external focus,
        // - Request 2 (triggered by world audio on a second thread) strips the chime's external
        //   token to migrate it and pauses inside bridge.requestMediaFocus,
        // - Request 1 returns superseded while Request 2 is still in flight
        //   (mediaFocusHeld == false, uiChimeExternalFocusHeld == false, activeUiChimeLeaseCount == 1,
        //   anyMediaLaneRecoverableLocked() == true).
        // Request 1 must NOT preempt the chime that Request 2 is actively migrating.
        var chimeLease: AppAudioFocusCoordinator.UiChimeFocusLease? = null
        val request2InFlight = CountDownLatch(1)
        val allowRequest2Finish = CountDownLatch(1)
        var request2Thread: Thread? = null
        var request2Error: Throwable? = null
        bridge.nextMediaResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        bridge.onMediaRequest = { firstToken ->
            chimeLease = coordinator.acquireUiChimeLease()
            assertTrue(chimeLease != null && chimeLease!!.externalFocus)
            bridge.onMediaRequest = {
                bridge.onMediaRequest = null
                request2InFlight.countDown()
                assertTrue(allowRequest2Finish.await(5, TimeUnit.SECONDS))
            }
            request2Thread = Thread {
                try {
                    assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
                } catch (t: Throwable) {
                    request2Error = t
                }
            }.also { it.start() }
            assertTrue(request2InFlight.await(5, TimeUnit.SECONDS))
            assertTrue(firstToken > 0L)
        }

        try {
            val _ = coordinator.setMediaPlaybackWanted(true)
            assertEquals(0, stopCount)
            assertFalse(coordinator.isMediaFocusHeld)
            assertFalse(coordinator.isUiChimeExternalFocusHeld)
            assertTrue(coordinator.isUiChimeFocusHeld)
            assertEquals(1, coordinator.activeUiChimeLeases)
        } finally {
            allowRequest2Finish.countDown()
            request2Thread?.join(5_000)
        }
        if (request2Error != null) {
            throw AssertionError("Request 2 thread failed", request2Error)
        }
        assertEquals(0, stopCount)
        assertTrue(coordinator.isMediaFocusHeld)
        assertTrue(coordinator.isUiChimeFocusHeld)
        assertEquals(1, coordinator.activeUiChimeLeases)

        coordinator.releaseUiChimeLease(chimeLease!!)
        val _ = coordinator.setMediaPlaybackWanted(false)
        val _ = coordinator.setWorldAudioWanted(false)
    }

    @Test
    fun externalMediaFocusPausedTracksTransientLossAndIncrementsFocusRevision() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertFalse(coordinator.isExternalMediaFocusPaused)
        assertEquals(0L, coordinator.voiceOrRingtoneFocusRevision.value)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.isMediaFocusHeld)
        assertFalse(coordinator.isExternalMediaFocusPaused)

        // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK keeps external media focus ducked (not paused)
        // and does not bump the interruption revision.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isExternalMediaFocusPaused)
        assertEquals(0L, coordinator.voiceOrRingtoneFocusRevision.value)

        // AUDIOFOCUS_LOSS_TRANSIENT marks external media focus paused and increments revision.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertTrue(coordinator.isExternalMediaFocusPaused)
        assertEquals(1L, coordinator.voiceOrRingtoneFocusRevision.value)

        // AUDIOFOCUS_GAIN restores external media focus to GAINED.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.isExternalMediaFocusPaused)
        assertEquals(1L, coordinator.voiceOrRingtoneFocusRevision.value)

        // Permanent AUDIOFOCUS_LOSS drops mediaFocusHeld and does not leave paused flag stuck.
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(coordinator.isMediaFocusHeld)
        assertFalse(coordinator.isExternalMediaFocusPaused)
    }

    @Test
    fun externalMediaLossStopsLeaseFreeInteractionPlaybackButDuckingDoesNot() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stops = 0
        coordinator.registerUiChimeStopCallback { stops++ }
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(0, coordinator.activeUiChimeLeases)

        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(0, stops)
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(1, stops)
        assertTrue(coordinator.isExternalMediaFocusPaused)
        assertEquals(1L, coordinator.voiceOrRingtoneFocusRevision.value)

        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(1, stops)
        assertFalse(coordinator.isExternalMediaFocusPaused)
        bridge.dispatchMediaFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(2, stops)
        assertEquals(2L, coordinator.voiceOrRingtoneFocusRevision.value)
        assertFalse(coordinator.isMediaFocusHeld)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertEquals(0, bridge.uiChimeAbandonCount)
    }

    @Test
    fun leaseFreeUiInteractionPreemptionInvokesStopCallbackOutsideLockAcrossVoiceAndTransientLanes() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        var sawClearedStateInsideCallback = false
        var crossThreadQuerySucceeded = false
        coordinator.registerUiChimeStopCallback {
            stopCount++
            sawClearedStateInsideCallback = !coordinator.isUiChimeFocusHeld &&
                !coordinator.isUiChimeExternalFocusHeld &&
                coordinator.activeUiChimeLeases == 0
            var queried = false
            val t = Thread {
                val _ = coordinator.isUiChimeFocusHeld
                queried = true
            }
            t.start()
            t.join(2_000L)
            crossThreadQuerySucceeded = queried && !t.isAlive
        }

        fun verifyLeaseFreePreemption(
            label: String,
            preempt: () -> Unit,
            release: () -> Unit,
        ) {
            assertEquals(0, coordinator.activeUiChimeLeases)
            assertFalse(coordinator.isUiChimeExternalFocusHeld)
            val beforeStops = stopCount
            sawClearedStateInsideCallback = false
            crossThreadQuerySucceeded = false

            preempt()

            assertEquals("Expected lease-free stop callback for $label", beforeStops + 1, stopCount)
            assertTrue("Expected cleared UI chime state in callback for $label", sawClearedStateInsideCallback)
            assertTrue("Expected callback invoked outside lock for $label", crossThreadQuerySucceeded)
            assertEquals("Unexpected OS chime abandon for $label", 0, bridge.uiChimeAbandonCount)
            assertEquals(0, coordinator.activeUiChimeLeases)
            assertFalse(coordinator.isUiChimeExternalFocusHeld)

            release()
        }

        val voiceOwner = Any()
        verifyLeaseFreePreemption(
            label = "VOICE",
            preempt = {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
            },
            release = { coordinator.abandonVoiceFocus(voiceOwner) },
        )

        verifyLeaseFreePreemption(
            label = "TELECOM_VOICE",
            preempt = { coordinator.setTelecomVoiceActive(true) },
            release = { coordinator.setTelecomVoiceActive(false) },
        )

        val ringtoneOwner = Any()
        verifyLeaseFreePreemption(
            label = "RINGTONE",
            preempt = {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestRingtoneFocus(ringtoneOwner) {})
            },
            release = { coordinator.abandonRingtoneFocus(ringtoneOwner) },
        )

        val micOwner = Any()
        verifyLeaseFreePreemption(
            label = "MIC_CAPTURE",
            preempt = {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestMicCaptureFocus(micOwner) {})
            },
            release = { coordinator.abandonMicCaptureFocus(micOwner) },
        )

        val dictationOwner = Any()
        verifyLeaseFreePreemption(
            label = "DICTATION",
            preempt = {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestDictationFocus(dictationOwner) {})
            },
            release = { coordinator.abandonDictationFocus(dictationOwner) },
        )

        val tonePreviewOwner = Any()
        verifyLeaseFreePreemption(
            label = "TONE_PREVIEW",
            preempt = {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestTonePreviewFocus(tonePreviewOwner) {})
            },
            release = { coordinator.abandonTonePreviewFocus(tonePreviewOwner) },
        )

        val spokenOwner = Any()
        verifyLeaseFreePreemption(
            label = "SPOKEN_READOUT",
            preempt = {
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestSpokenReadoutFocus(spokenOwner) {})
            },
            release = { coordinator.abandonSpokenReadoutFocus(spokenOwner) },
        )

        assertEquals(7, stopCount)
        assertEquals(0, bridge.uiChimeAbandonCount)
    }

    @Test
    fun audioBecomingNoisyStopsLeaseFreeUiInteractionsWithoutAbandoningExternalChimeFocus() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        var stopCount = 0
        var crossThreadQuerySucceeded = false
        coordinator.registerUiChimeStopCallback {
            stopCount++
            var queried = false
            val t = Thread {
                val _ = coordinator.isUiChimeFocusHeld
                queried = true
            }
            t.start()
            t.join(2_000L)
            crossThreadQuerySucceeded = queried && !t.isAlive
        }

        // Idle audio lanes must not permanently register the becoming-noisy receiver.
        assertFalse(bridge.isNoisyReceiverRegistered)

        // Media focus failure with zero chime leases must not stop lease-free UI cues.
        bridge.nextMediaResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(0, stopCount)
        val _ = coordinator.setMediaPlaybackWanted(false)
        bridge.nextMediaResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        // World audio registers the becoming-noisy receiver with zero UI chime leases.
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)

        bridge.dispatchAudioBecomingNoisy()
        assertEquals(1, stopCount)
        assertTrue(crossThreadQuerySucceeded)
        assertEquals(0, bridge.uiChimeAbandonCount)
        assertEquals(0, coordinator.activeUiChimeLeases)
        assertFalse(coordinator.isUiChimeExternalFocusHeld)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        val _ = coordinator.setWorldAudioWanted(false)
        assertFalse(bridge.isNoisyReceiverRegistered)
    }

    @Test
    fun mediaFocusLostPermanentlyMirrorsPermanentLossAndRecoveryPaths() {
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertFalse(coordinator.mediaFocusLostPermanently.value)

        // Acquiring media focus keeps permanent loss false.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        // Transient external focus losses never mark permanent loss.
        val mediaToken1 = bridge.activeMediaTokens.keys.single()
        bridge.activeMediaTokens.getValue(mediaToken1).invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        bridge.activeMediaTokens.getValue(mediaToken1).invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        bridge.activeMediaTokens.getValue(mediaToken1).invoke(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        // Higher-priority app lanes (voice, mic capture, dictation, overlay media) never mark permanent loss.
        val voiceOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestVoiceFocus(voiceOwner) {})
        assertFalse(coordinator.mediaFocusLostPermanently.value)
        coordinator.abandonVoiceFocus(voiceOwner)
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        val micOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestMicCaptureFocus(micOwner) {})
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.mediaFocusLostPermanently.value)
        coordinator.abandonMicCaptureFocus(micOwner)
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        val dictationOwner = Any()
        assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, coordinator.requestDictationFocus(dictationOwner) {})
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.mediaFocusLostPermanently.value)
        coordinator.abandonDictationFocus(dictationOwner)
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        val overlayLease = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.mediaFocusLostPermanently.value)
        coordinator.releaseOverlayMediaLease(overlayLease)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        // Noisy disconnect marks permanent loss and suppresses implicit re-acquisition.
        val requestsBeforeNoisy = bridge.mediaRequestCount
        coordinator.onMediaAudioBecomingNoisy()
        assertTrue(coordinator.mediaFocusLostPermanently.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.setMediaPlaybackWanted(true))
        assertTrue(coordinator.mediaFocusLostPermanently.value)
        assertEquals(requestsBeforeNoisy, bridge.mediaRequestCount)

        // Explicit recovery resets permanent loss and re-acquires focus.
        assertEquals(MediaFocusState.GAINED, coordinator.requestMediaFocusRecovery())
        assertFalse(coordinator.mediaFocusLostPermanently.value)
        assertEquals(requestsBeforeNoisy + 1, bridge.mediaRequestCount)

        // External AUDIOFOCUS_LOSS marks permanent loss; setMediaPlaybackWanted(false) resets it.
        val mediaToken2 = bridge.activeMediaTokens.keys.single()
        bridge.activeMediaTokens.getValue(mediaToken2).invoke(AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(coordinator.mediaFocusLostPermanently.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(false))
        assertFalse(coordinator.mediaFocusLostPermanently.value)

        // Remote casting handoff resets permanent loss.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val mediaToken3 = bridge.activeMediaTokens.keys.single()
        bridge.activeMediaTokens.getValue(mediaToken3).invoke(AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(coordinator.mediaFocusLostPermanently.value)

        coordinator.setRemoteCastingActive(true)
        assertFalse(coordinator.mediaFocusLostPermanently.value)
        coordinator.setRemoteCastingActive(false)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // Coordinator release() resets permanent loss.
        val mediaToken4 = bridge.activeMediaTokens.keys.single()
        bridge.activeMediaTokens.getValue(mediaToken4).invoke(AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(coordinator.mediaFocusLostPermanently.value)

        coordinator.release()
        assertFalse(coordinator.mediaFocusLostPermanently.value)
    }
}
