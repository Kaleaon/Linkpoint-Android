package app.linkpoint.viewer.audio

import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SoundControllerLocalPreviewTest {
    private data class PlayCall(
        val channel: Int,
        val soundId: UUID,
        val loop: Boolean,
        val left: Float,
        val right: Float,
    )

    private data class VolumeCall(
        val channel: Int,
        val left: Float,
        val right: Float,
    )

    private class RecordingSoundBackend : SoundBackend {
        val plays = mutableListOf<PlayCall>()
        val volumes = mutableListOf<VolumeCall>()
        val stops = mutableListOf<Int>()

        override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) {
            plays += PlayCall(channel, soundId, loop, left, right)
        }

        override fun setVolume(channel: Int, left: Float, right: Float) {
            volumes += VolumeCall(channel, left, right)
        }

        override fun stop(channel: Int) {
            stops += channel
        }
    }

    private class ReadySoundAssets(private val readyIds: MutableSet<UUID> = mutableSetOf()) : SoundAssets {
        override fun request(soundId: UUID) = Unit

        override fun isReady(soundId: UUID): Boolean = soundId in readyIds
    }

    @Test
    fun playLocalPreviewRespectsEffectiveVolumeAndEmitsZeroSimulatorTraffic() {
        val soundId = UUID.randomUUID()
        val backend = RecordingSoundBackend()
        val assets = ReadySoundAssets(mutableSetOf(soundId))
        val settings = MutableStateFlow(AudioSettings(masterVolume = 0.8f, soundVolume = 0.5f, soundOn = true))
        val channel = LocalSoundPreviewChannel(backend, assets, settings)

        assertTrue(channel.play(soundId))
        assertEquals(soundId, channel.playingSoundId.value)
        assertEquals(1, backend.plays.size)
        val call = backend.plays.single()
        assertEquals(SoundController.LOCAL_PREVIEW_CHANNEL, call.channel)
        assertEquals(soundId, call.soundId)
        assertFalse(call.loop)
        assertEquals(0.4f, call.left, 0.001f)
        assertEquals(0.4f, call.right, 0.001f)

        // Updating settings live adjusts volume on the active preview channel.
        val louder = settings.value.copy(soundVolume = 1.0f)
        settings.value = louder
        channel.onSettingsChanged(louder)
        assertEquals(1, backend.volumes.size)
        assertEquals(0.8f, backend.volumes.single().left, 0.001f)
        assertEquals(0.8f, backend.volumes.single().right, 0.001f)

        // Explicit stop halts playback and clears active sound id.
        channel.stop()
        assertNull(channel.playingSoundId.value)
        assertEquals(listOf(SoundController.LOCAL_PREVIEW_CHANNEL), backend.stops)
    }

    @Test
    fun localPreviewAutoStopsWhenMutedOrSuspendedAndBlocksUntilResumed() {
        val soundId = UUID.randomUUID()
        val backend = RecordingSoundBackend()
        val assets = ReadySoundAssets(mutableSetOf(soundId))
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, soundVolume = 0.75f, soundOn = true))
        val channel = LocalSoundPreviewChannel(backend, assets, settings)

        assertTrue(channel.play(soundId))
        assertEquals(soundId, channel.playingSoundId.value)

        // Turning off soundOn immediately stops active local preview.
        val muted = settings.value.copy(soundOn = false)
        settings.value = muted
        channel.onSettingsChanged(muted)
        assertNull(channel.playingSoundId.value)
        assertEquals(1, backend.stops.size)
        assertFalse("muted audio must reject new local previews", channel.play(soundId))

        // Re-enable sound, play again, then suspend to background.
        val unmuted = settings.value.copy(soundOn = true)
        settings.value = unmuted
        channel.onSettingsChanged(unmuted)
        assertTrue(channel.play(soundId))
        channel.onSuspend()
        assertNull(channel.playingSoundId.value)
        assertEquals(2, backend.stops.size)
        assertFalse("suspended app must reject new local previews", channel.play(soundId))

        // Resuming allows playback again.
        channel.onResume()
        assertTrue(channel.play(soundId))
        assertEquals(soundId, channel.playingSoundId.value)
    }

    @Test
    fun channelFinishedClearsOnlyLocalPreviewChannelAndRejectsUnreadyOrNullSounds() {
        val readyId = UUID.randomUUID()
        val unreadyId = UUID.randomUUID()
        val backend = RecordingSoundBackend()
        val assets = ReadySoundAssets(mutableSetOf(readyId))
        val settings = MutableStateFlow(AudioSettings())
        val channel = LocalSoundPreviewChannel(backend, assets, settings)

        assertFalse(channel.play(Messages.NULL_UUID))
        assertFalse(channel.play(unreadyId))
        assertTrue(channel.play(readyId))

        // Finishing an unrelated 3D SoundScene channel does not clear local preview.
        assertFalse(channel.onChannelFinished(1))
        assertEquals(readyId, channel.playingSoundId.value)

        // Finishing the local preview channel clears active state and returns true.
        assertTrue(channel.onChannelFinished(SoundController.LOCAL_PREVIEW_CHANNEL))
        assertNull(channel.playingSoundId.value)
    }
}
