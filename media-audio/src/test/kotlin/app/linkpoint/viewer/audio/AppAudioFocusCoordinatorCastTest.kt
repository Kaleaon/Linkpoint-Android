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
        val activeUiChimeTokens = LinkedHashSet<Long>()
        var mediaRequestCount = 0
        var mediaAbandonCount = 0
        var voiceRequestCount = 0
        var voiceAbandonCount = 0
        var uiChimeRequestCount = 0
        var uiChimeAbandonCount = 0

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            voiceRequestCount++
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

        override fun requestTonePreviewFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonTonePreviewFocus(token: Long) = Unit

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
        assertEquals(1, bridge.mediaRequestCount)
        assertEquals(1, bridge.activeMediaTokens.size)

        // Start active voice call on phone.
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            coordinator.requestVoiceFocus(owner = voiceOwner, onFocusChange = {}),
        )
        assertEquals(1, bridge.voiceRequestCount)
        assertEquals(1, bridge.activeVoiceTokens.size)

        // Begin remote casting -> local media AUDIOFOCUS_GAIN is abandoned, voice remains active.
        coordinator.setRemoteCastingActive(true)
        assertTrue(coordinator.isRemoteCastingActive)
        assertEquals(1, bridge.mediaAbandonCount)
        assertTrue(bridge.activeMediaTokens.isEmpty())
        assertEquals(0, bridge.voiceAbandonCount)
        assertEquals(1, bridge.activeVoiceTokens.size)

        // Overlay media lease while casting does not re-acquire local AUDIOFOCUS_GAIN.
        val overlayLease = coordinator.acquireOverlayMediaLease()
        assertNotNull(overlayLease)
        assertEquals(1, bridge.mediaRequestCount)
        assertTrue(bridge.activeMediaTokens.isEmpty())
        coordinator.releaseOverlayMediaLease(overlayLease)

        // Ending voice call while still casting allows UI chimes to play locally on phone.
        coordinator.abandonVoiceFocus(owner = voiceOwner)
        assertEquals(1, bridge.voiceAbandonCount)

        val chimeLease = coordinator.acquireUiChimeLease()
        assertNotNull(chimeLease)
        coordinator.releaseUiChimeLease(chimeLease!!)

        // Ending remote casting restores clean state.
        coordinator.setRemoteCastingActive(false)
        assertFalse(coordinator.isRemoteCastingActive)
    }
}
