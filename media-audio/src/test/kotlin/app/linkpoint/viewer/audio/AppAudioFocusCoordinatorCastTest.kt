package app.linkpoint.viewer.audio

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAudioFocusCoordinatorCastTest {

    private class RecordingFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        val activeMediaTokens = LinkedHashSet<Long>()
        val activeVoiceTokens = LinkedHashSet<Long>()
        val activeTonePreviewTokens = LinkedHashSet<Long>()
        val activeUiChimeTokens = LinkedHashSet<Long>()
        var lastMediaFocusChange: ((Int) -> Unit)? = null
        var lastVoiceFocusChange: ((Int) -> Unit)? = null
        var lastTonePreviewFocusChange: ((Int) -> Unit)? = null
        var mediaRequestCount = 0
        var mediaAbandonCount = 0
        var voiceRequestCount = 0
        var voiceAbandonCount = 0
        var tonePreviewRequestCount = 0
        var tonePreviewAbandonCount = 0
        var uiChimeRequestCount = 0
        var uiChimeAbandonCount = 0

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            voiceRequestCount++
            lastVoiceFocusChange = onFocusChange
            val _ = activeVoiceTokens.add(token)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonVoiceFocus(token: Long) {
            if (activeVoiceTokens.remove(token)) {
                voiceAbandonCount++
            }
        }

        override fun requestRingtoneFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonRingtoneFocus(token: Long) = Unit

        override fun requestMicCaptureFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMicCaptureFocus(token: Long) = Unit

        override fun requestDictationFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonDictationFocus(token: Long) = Unit

        override fun requestTonePreviewFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            tonePreviewRequestCount++
            lastTonePreviewFocusChange = onFocusChange
            val _ = activeTonePreviewTokens.add(token)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonTonePreviewFocus(token: Long) {
            if (activeTonePreviewTokens.remove(token)) {
                tonePreviewAbandonCount++
            }
        }

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonSpokenReadoutFocus(token: Long) = Unit

        override fun requestUiChimeFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            uiChimeRequestCount++
            val _ = activeUiChimeTokens.add(token)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonUiChimeFocus(token: Long) {
            if (activeUiChimeTokens.remove(token)) {
                uiChimeAbandonCount++
            }
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            mediaRequestCount++
            lastMediaFocusChange = onFocusChange
            val _ = activeMediaTokens.add(token)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMediaFocus(token: Long) {
            if (activeMediaTokens.remove(token)) {
                mediaAbandonCount++
            }
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) = Unit

        override fun unregisterAudioBecomingNoisyReceiver() = Unit
    }

    @Test
    fun remoteCastingReleasesLocalMediaFocusWithoutMovingVoiceOrUiChimes() {
        val bridge = RecordingFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        // Start local parcel media playback -> acquires local AUDIOFOCUS_GAIN.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(1, bridge.activeMediaTokens.size)

        // Start active voice call on phone -> parcel media ducks locally.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(owner = voiceOwner, onFocusChange = {}),
        )
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.voiceRequestCount)
        assertEquals(1, bridge.activeVoiceTokens.size)

        // Begin remote casting -> local media AUDIOFOCUS_GAIN is abandoned, voice remains active,
        // and Cast parcel media resets to GAINED.
        coordinator.setRemoteCastingActive(true)
        assertTrue(coordinator.isRemoteCastingActive)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(1, bridge.mediaAbandonCount)
        assertTrue(bridge.activeMediaTokens.isEmpty())
        assertEquals(0, bridge.voiceAbandonCount)
        assertEquals(1, bridge.activeVoiceTokens.size)

        // Overlay media lease while casting does not re-acquire local AUDIOFOCUS_GAIN, pauses
        // parcel media while active, and restores parcel media to GAINED upon release.
        val overlayLease = coordinator.acquireOverlayMediaLease()
        assertNotNull(overlayLease)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.mediaRequestCount)
        assertTrue(bridge.activeMediaTokens.isEmpty())
        coordinator.releaseOverlayMediaLease(overlayLease)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // Ending voice call while still casting allows UI chimes to play locally on phone.
        coordinator.abandonVoiceFocus(owner = voiceOwner)
        assertEquals(1, bridge.voiceAbandonCount)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        val chimeLease = coordinator.acquireUiChimeLease()
        assertNotNull(chimeLease)
        coordinator.releaseUiChimeLease(chimeLease!!)

        // Ending remote casting restores local media focus cleanly.
        coordinator.setRemoteCastingActive(false)
        assertFalse(coordinator.isRemoteCastingActive)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(2, bridge.mediaRequestCount)
        assertEquals(1, bridge.activeMediaTokens.size)
    }

    @Test
    fun voiceAndTonePreviewDuringCastLeaveCastLanesGainedWhileDuckingWorldAudio() {
        val bridge = RecordingFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        val overlayLease = coordinator.acquireOverlayMediaLease()
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)

        // Start Cast while overlay and 3D world audio are both active.
        coordinator.setRemoteCastingActive(true)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
        // World audio still holds local AUDIOFOCUS_GAIN.
        assertEquals(1, bridge.activeMediaTokens.size)

        // Voice call during Cast ducks world audio locally, but leaves Cast overlay GAINED.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(owner = voiceOwner, onFocusChange = {}),
        )
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)

        coordinator.abandonVoiceFocus(owner = voiceOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Releasing overlay lease during Cast restores parcel media to GAINED even when world audio is active.
        coordinator.releaseOverlayMediaLease(overlayLease)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)

        // Tone preview during Cast ducks world audio locally, but keeps Cast parcel media GAINED.
        val toneOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(owner = toneOwner),
        )
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)

        coordinator.abandonTonePreviewFocus(owner = toneOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
    }

    @Test
    fun audioFocusLossDuringCastDoesNotMarkCastLanesLostOrBlockPostCastRecovery() {
        val bridge = RecordingFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        coordinator.setRemoteCastingActive(true)

        // External AUDIOFOCUS_LOSS on the shared media grant held for 3D world audio during Cast.
        bridge.lastMediaFocusChange!!.invoke(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertTrue(bridge.activeMediaTokens.isEmpty())

        // External AUDIOFOCUS_LOSS on a phone voice call during Cast also must not poison Cast lanes.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(owner = voiceOwner, onFocusChange = {}),
        )
        bridge.lastVoiceFocusChange!!.invoke(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.abandonVoiceFocus(owner = voiceOwner, externalLoss = true)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // Ending Cast recovers local parcel media focus without resurrecting lost world audio.
        coordinator.setRemoteCastingActive(false)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.worldAudioFocusState.value)
        assertEquals(1, bridge.activeMediaTokens.size)

        // Subsequent setMediaPlaybackWanted(true) must stay GAINED, not PAUSED.
        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun endingCastWhileVoiceOrTonePreviewActiveImmediatelySyncsParcelAndOverlayStates() {
        val bridge = RecordingFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        coordinator.setRemoteCastingActive(true)

        // Case 1: Voice call still active when Cast ends -> parcel media immediately ducks.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(owner = voiceOwner, onFocusChange = {}),
        )
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        coordinator.setRemoteCastingActive(false)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertTrue(bridge.activeMediaTokens.isEmpty())

        coordinator.abandonVoiceFocus(owner = voiceOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.activeMediaTokens.size)

        // Case 2: Tone preview + overlay lease active when Cast ends -> overlay ducks, parcel stays paused.
        coordinator.setRemoteCastingActive(true)
        val overlayLease = coordinator.acquireOverlayMediaLease()
        val toneOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestTonePreviewFocus(owner = toneOwner),
        )
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        coordinator.setRemoteCastingActive(false)
        assertEquals(MediaFocusState.DUCKED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        coordinator.abandonTonePreviewFocus(owner = toneOwner)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        coordinator.releaseOverlayMediaLease(overlayLease)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
    }

    @Test
    fun endingCastWhileWorldAudioHoldsExternallyDuckedFocusSyncsExternalState() {
        val bridge = RecordingFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        assertEquals(MediaFocusState.GAINED, coordinator.setWorldAudioWanted(true))
        coordinator.setRemoteCastingActive(true)

        // External app transiently ducks the shared media grant held for world audio during Cast.
        bridge.lastMediaFocusChange!!.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(MediaFocusState.DUCKED, coordinator.worldAudioFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        val requestsBeforeDisconnect = bridge.mediaRequestCount
        coordinator.setRemoteCastingActive(false)
        assertEquals(MediaFocusState.DUCKED, coordinator.mediaFocusState.value)
        assertEquals(requestsBeforeDisconnect, bridge.mediaRequestCount)

        // External AUDIOFOCUS_GAIN restores both parcel media and world audio.
        bridge.lastMediaFocusChange!!.invoke(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(MediaFocusState.GAINED, coordinator.worldAudioFocusState.value)
    }

    @Test
    fun startingCastClearsPriorPermanentLossAndRespectsActiveOverlayLease() {
        val bridge = RecordingFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)

        assertEquals(MediaFocusState.GAINED, coordinator.setMediaPlaybackWanted(true))
        val overlayLease = coordinator.acquireOverlayMediaLease()

        // Permanent loss before Cast starts pauses both overlay and parcel media.
        bridge.lastMediaFocusChange!!.invoke(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(MediaFocusState.PAUSED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Starting Cast clears permanent loss, restores overlay to GAINED, and keeps parcel PAUSED
        // while the overlay lease remains active.
        coordinator.setRemoteCastingActive(true)
        assertEquals(MediaFocusState.GAINED, coordinator.overlayMediaFocusState.value)
        assertEquals(MediaFocusState.PAUSED, coordinator.mediaFocusState.value)

        // Releasing overlay lease during Cast restores parcel media to GAINED.
        coordinator.releaseOverlayMediaLease(overlayLease)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)

        // Disconnecting Cast re-acquires local focus cleanly without permanent-loss residue.
        coordinator.setRemoteCastingActive(false)
        assertEquals(MediaFocusState.GAINED, coordinator.mediaFocusState.value)
        assertEquals(1, bridge.activeMediaTokens.size)
    }
}
