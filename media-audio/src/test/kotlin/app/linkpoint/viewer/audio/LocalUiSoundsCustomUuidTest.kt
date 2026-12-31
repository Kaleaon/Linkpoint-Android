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
class LocalUiSoundsCustomUuidTest {

    private class FakeBridge :
        SystemAudioPolicyGate.PolicyBridge,
        AppAudioFocusCoordinator.FocusBridge {
        var focusRequestCount = 0
        var focusAbandonCount = 0
        override fun getAudioMode(): Int = AudioManager.MODE_NORMAL
        override fun getRingerMode(): Int = AudioManager.RINGER_MODE_NORMAL
        override fun getCurrentInterruptionFilter(): Int = NotificationManager.INTERRUPTION_FILTER_ALL
        override fun isSoundEffectsEnabled(): Boolean = true
        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            focusRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonVoiceFocus(token: Long) {
            focusAbandonCount++
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            focusRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMediaFocus(token: Long) {
            focusAbandonCount++
        }
    }

    private class FakeSoundPool : UiSoundPoolHandle {
        private var nextId = 1
        var loadListener: ((Int, Int) -> Unit)? = null
        val playCalls = mutableListOf<Int>()

        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
            loadListener = listener
        }

        override fun load(path: String): Int {
            val id = nextId++
            loadListener?.invoke(id, 0)
            return id
        }

        override fun play(
            sampleId: Int,
            leftVolume: Float,
            rightVolume: Float,
        ): Int {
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
        var stopCount = 0
        var lastOnCompleted: (() -> Unit)? = null
        var lastOnFailed: (() -> Unit)? = null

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
            lastOnCompleted = onCompleted
            lastOnFailed = onFailed
            if (failNextPlay) {
                failNextPlay = false
                onFailed()
            }
            return true
        }

        override fun stop() {
            stopCount++
        }
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("ui_sounds_custom_uuid_test").toFile()
        try {
            block(dir)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun cachedCustomSlSoundUuidPlaysViaAssetPlayerAndReleasesFocusOnCompletion() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val customId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.75f)
                .withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, customId),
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
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 5_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            soundAssetPlayer = assetPlayer,
        )

        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        scope.runCurrent()

        assertEquals(listOf(customId to 0.75f), assetPlayer.playedIds)
        assertTrue(pool.playCalls.isEmpty())
        assertTrue(coordinator.isFocusHeld)

        assetPlayer.lastOnCompleted?.invoke()
        scope.runCurrent()
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }

    @Test
    fun uncachedCustomUuidPreloadsAndFallsBackToProceduralChime() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val customId = UUID.fromString("22222222-3333-4444-8555-666666666666")
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)
                .withCustomSoundUuid(UiSoundEffect.MONEY_DECREASE, customId),
        )
        val bridge = FakeBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeSoundPool()
        val assetPlayer = FakeAssetPlayer(readyIds = mutableSetOf())
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 5_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            soundAssetPlayer = assetPlayer,
        )

        assertTrue(sounds.play(UiSoundEffect.MONEY_DECREASE))
        scope.advanceUntilIdle()

        assertEquals(listOf(customId), assetPlayer.preloadedIds)
        assertTrue(assetPlayer.playedIds.isEmpty())
        assertEquals(1, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun decodeFailureOnCustomUuidFallsBackToProceduralChimeWithoutLeakingFocus() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val customId = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)
                .withCustomSoundUuid(UiSoundEffect.TELEPORT, customId),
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
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 5_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            soundAssetPlayer = assetPlayer,
        )

        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        scope.advanceUntilIdle()

        assertEquals(1, assetPlayer.playedIds.size)
        assertEquals(1, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }

    @Test
    fun perEventMuteSilencesFriendOfflineWhileFriendOnlineStillPlays() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)
                .withEffectMuted(UiSoundEffect.FRIEND_OFFLINE, true),
        )
        val bridge = FakeBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeSoundPool()
        val assetPlayer = FakeAssetPlayer()
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 5_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            soundAssetPlayer = assetPlayer,
        )

        assertFalse(sounds.play(UiSoundEffect.FRIEND_OFFLINE))
        assertTrue(sounds.play(UiSoundEffect.FRIEND_ONLINE))
        scope.advanceUntilIdle()

        assertEquals(1, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun preloadConfiguredSoundsForwardsAllConfiguredUuidsToAssetPlayer() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val idA = UUID.fromString("44444444-5555-4666-8777-888888888888")
        val idB = UUID.fromString("55555555-6666-4777-8888-999999999999")
        val settings = MutableStateFlow(
            AudioSettings()
                .withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, idA)
                .withCustomSoundUuid(UiSoundEffect.FRIEND_ONLINE, idB),
        )
        val bridge = FakeBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val assetPlayer = FakeAssetPlayer()
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { FakeSoundPool() },
            clockMs = { 5_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            soundAssetPlayer = assetPlayer,
        )

        sounds.preloadConfiguredSounds()
        assertEquals(setOf(idA, idB), assetPlayer.preloadedIds.toSet())
        sounds.release()
    }

    @Test
    fun validCustomUuidOverridesSilentNotificationToneForPlaybackAndPreview() = withTempDir { dir ->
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
    fun silentNotificationToneSuppressesPlaybackAndFallbackWhenCustomAssetFailsOrMissing() = withTempDir { dir ->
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

        // 1. Silent channel with no custom UUID suppresses playback completely.
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED))
        scope.advanceUntilIdle()
        assertTrue(assetPlayer.playedIds.isEmpty())
        assertTrue(pool.playCalls.isEmpty())

        // 2. Silent channel with custom UUID whose asset fails must NOT fall back to procedural chime.
        settings.value = settings.value.withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, customId)
        nowMs += 1_000L
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        scope.advanceUntilIdle()
        assertEquals(1, assetPlayer.playedIds.size)
        assertTrue("Fallback must remain silent when channel tone is Silent", pool.playCalls.isEmpty())

        // 3. Silent channel with uncached custom UUID is admitted async,
        // preloads, and does NOT fall back to procedural chime.
        assetPlayer.readyIds.clear()
        nowMs += 1_000L
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        scope.advanceUntilIdle()
        assertEquals(listOf(customId), assetPlayer.preloadedIds)
        assertTrue("Uncached custom UUID must not fall back to default chime on Silent channel", pool.playCalls.isEmpty())
        sounds.release()
    }
}
