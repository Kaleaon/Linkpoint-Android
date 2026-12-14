package app.linkpoint.viewer.audio

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppAudioFocusCoordinatorTest {

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var voiceRequestCount: Int = 0
        var voiceAbandonCount: Int = 0
        var ringtoneRequestCount: Int = 0
        var ringtoneAbandonCount: Int = 0
        var tonePreviewRequestCount: Int = 0
        var tonePreviewAbandonCount: Int = 0
        var uiChimeRequestCount: Int = 0
        var uiChimeAbandonCount: Int = 0
        var mediaRequestCount: Int = 0
        var mediaAbandonCount: Int = 0
        var nextVoiceResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextRingtoneResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextTonePreviewResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextUiChimeResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextMediaResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val callLog: MutableList<String> = mutableListOf()

        private var voiceListener: ((Int) -> Unit)? = null
        private var ringtoneListener: ((Int) -> Unit)? = null
        private var tonePreviewListener: ((Int) -> Unit)? = null
        private var mediaListener: ((Int) -> Unit)? = null

        override fun requestVoiceFocus(onFocusChange: (Int) -> Unit): Int {
            voiceRequestCount++
            callLog += "requestVoice"
            if (nextVoiceResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                voiceListener = onFocusChange
            }
            return nextVoiceResult
        }

        override fun abandonVoiceFocus() {
            voiceAbandonCount++
            callLog += "abandonVoice"
            voiceListener = null
        }

        override fun requestRingtoneFocus(onFocusChange: (Int) -> Unit): Int {
            ringtoneRequestCount++
            callLog += "requestRingtone"
            if (nextRingtoneResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                ringtoneListener = onFocusChange
            }
            return nextRingtoneResult
        }

        override fun abandonRingtoneFocus() {
            ringtoneAbandonCount++
            callLog += "abandonRingtone"
            ringtoneListener = null
        }

        override fun requestTonePreviewFocus(onFocusChange: (Int) -> Unit): Int {
            tonePreviewRequestCount++
            callLog += "requestTonePreview"
            if (nextTonePreviewResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                tonePreviewListener = onFocusChange
            }
            return nextTonePreviewResult
        }

        override fun abandonTonePreviewFocus() {
            tonePreviewAbandonCount++
            callLog += "abandonTonePreview"
            tonePreviewListener = null
        }

        override fun requestUiChimeFocus(): Int {
            uiChimeRequestCount++
            callLog += "requestUiChime"
            return nextUiChimeResult
        }

        override fun abandonUiChimeFocus() {
            uiChimeAbandonCount++
            callLog += "abandonUiChime"
        }

        override fun requestMediaFocus(onFocusChange: (Int) -> Unit): Int {
            mediaRequestCount++
            callLog += "requestMedia"
            if (nextMediaResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                mediaListener = onFocusChange
            }
            return nextMediaResult
        }

        override fun abandonMediaFocus() {
            mediaAbandonCount++
            callLog += "abandonMedia"
            mediaListener = null
        }

        fun dispatchVoiceFocusChange(change: Int) {
            voiceListener?.invoke(change)
        }

        fun dispatchTonePreviewFocusChange(change: Int) {
            tonePreviewListener?.invoke(change)
        }

        fun dispatchMediaFocusChange(change: Int) {
            mediaListener?.invoke(change)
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
            File(it, "app/src/main/kotlin/app/linkpoint/viewer/audio/StreamPlayer.kt").exists()
        }
        val src = File(rootDir, "app/src/main/kotlin/app/linkpoint/viewer/audio/StreamPlayer.kt").readText()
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
}
