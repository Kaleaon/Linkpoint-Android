package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class LocalUiSoundsSilentPrecedenceTest {

    private class FakeBridge :
        SystemAudioPolicyGate.PolicyBridge,
        AppAudioFocusCoordinator.FocusBridge {
        override fun getAudioMode(): Int = AudioManager.MODE_NORMAL
        override fun getRingerMode(): Int = AudioManager.RINGER_MODE_NORMAL
        override fun getCurrentInterruptionFilter(): Int = NotificationManager.INTERRUPTION_FILTER_ALL
        override fun isSoundEffectsEnabled(): Boolean = true
        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonVoiceFocus(token: Long) = Unit
        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonMediaFocus(token: Long) = Unit
    }

    private class FakeSoundPool : UiSoundPoolHandle {
        private var nextId = 1
        private var loadListener: ((Int, Int) -> Unit)? = null
        val playCalls = mutableListOf<Int>()

        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
            loadListener = listener
        }

        override fun load(path: String): Int {
            val id = nextId++
            loadListener?.invoke(id, 0)
            return id
        }

        override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int {
            playCalls += sampleId
            return playCalls.size
        }

        override fun stop(streamId: Int) = Unit
        override fun unload(sampleId: Int): Boolean = true
        override fun release() = Unit
    }

    private class FakeAssetPlayer(
        val readyIds: MutableSet<UUID> = mutableSetOf(),
        var failNextPlay: Boolean = false,
    ) : UiSoundAssetPlayer {
        val preloadedIds = mutableListOf<UUID>()
        val playedIds = mutableListOf<Pair<UUID, Float>>()

        override fun isAssetReady(soundId: UUID): Boolean = soundId in readyIds

        override fun preload(soundIds: Collection<UUID>): List<UUID> {
            preloadedIds += soundIds
            return soundIds.toList()
        }

        override fun play(
            soundId: UUID,
            volume: Float,
            onCompleted: () -> Unit,
            onFailed: () -> Unit,
        ): Boolean {
            playedIds += soundId to volume
            if (failNextPlay) {
                failNextPlay = false
                onFailed()
            } else {
                onCompleted()
            }
            return true
        }

        override fun stop() = Unit
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("local_ui_sounds_silent_precedence_test").toFile()
        try {
            block(dir)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun validCustomUuidOverridesSilentNotificationToneForForegroundAndPreview() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val customId = UUID.fromString("66666666-7777-4888-8999-aaaaaaaaaaaa")
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)
                .withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, customId),
        )
        val bridge = FakeBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeSoundPool()
        val assetPlayer = FakeAssetPlayer(readyIds = mutableSetOf(customId))
        var nowMs = 5_000L
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.PRIVATE_IM) Prefs.NOTIFICATION_TONE_SILENT else null
            },
            soundAssetPlayer = assetPlayer,
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        scope.runCurrent()
        assertEquals(listOf(customId to 0.7f), assetPlayer.playedIds)
        assertTrue(pool.playCalls.isEmpty())

        nowMs += 1_000L
        sounds.playPreview(UiSoundEffect.IM_RECEIVED)
        scope.runCurrent()
        assertEquals(2, assetPlayer.playedIds.size)
        assertTrue(pool.playCalls.isEmpty())
        sounds.release()
    }

    @Test
    fun silentToneSuppressesPlaybackAndCustomAssetFallback() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val customId = UUID.fromString("77777777-8888-4999-8aaa-bbbbbbbbbbbb")
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f),
        )
        val bridge = FakeBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeSoundPool()
        val assetPlayer = FakeAssetPlayer(readyIds = mutableSetOf(customId), failNextPlay = true)
        var nowMs = 5_000L
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.PRIVATE_IM) Prefs.NOTIFICATION_TONE_SILENT else null
            },
            soundAssetPlayer = assetPlayer,
        )

        // 1. Silent channel without custom UUID suppresses playback and preview.
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED))
        sounds.playPreview(UiSoundEffect.IM_RECEIVED)
        scope.advanceUntilIdle()
        assertTrue(assetPlayer.playedIds.isEmpty())
        assertTrue(pool.playCalls.isEmpty())

        // 2. Silent channel with custom UUID whose playback fails must NOT fall back to procedural chime.
        settings.value = settings.value.withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, customId)
        nowMs += 1_000L
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        scope.advanceUntilIdle()
        assertEquals(1, assetPlayer.playedIds.size)
        assertTrue(pool.playCalls.isEmpty())

        // 3. Silent channel with uncached custom UUID preloads but does NOT fall back to procedural chime.
        assetPlayer.readyIds.clear()
        nowMs += 1_000L
        // Admission is synchronous. The IO dispatcher checks readiness afterwards.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        scope.advanceUntilIdle()
        assertEquals(1, assetPlayer.playedIds.size)
        assertEquals(listOf(customId), assetPlayer.preloadedIds)
        assertTrue(pool.playCalls.isEmpty())
        sounds.release()
    }
}
