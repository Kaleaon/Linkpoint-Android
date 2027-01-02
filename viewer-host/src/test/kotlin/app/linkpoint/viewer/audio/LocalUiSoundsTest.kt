package app.linkpoint.viewer.audio

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.viewer.AlertEventClassifier
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.toNotificationChannel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LocalUiSoundsTest : LocalUiSoundsTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `each UiSoundEffect is synthesized and loaded once across repeated plays`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.7f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock()
        val synthCounts = HashMap<UiSoundEffect, Int>()

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = { effect ->
                synthCounts[effect] = (synthCounts[effect] ?: 0) + 1
                LocalUiSounds.synthesize(effect)
            },
        )

        for (effect in UiSoundEffect.entries) {
            assertTrue(sounds.play(effect))
            testScope.advanceUntilIdle()
            clock.advance(1_000L)
            assertTrue(sounds.play(effect))
            testScope.advanceUntilIdle()
            clock.advance(1_000L)
        }

        assertEquals(UiSoundEffect.entries.size, pool.loadedPaths.size)
        for (effect in UiSoundEffect.entries) {
            assertEquals("Effect $effect should synthesize only once", 1, synthCounts[effect])
        }
        assertEquals(UiSoundEffect.entries.size * 2, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun `encodeMonoWav writes valid 44-byte RIFF WAVE mono PCM header and samples`() {
        val pcm = shortArrayOf(0, 1234, -5678, 32767, -32767, 42)
        val wav = LocalUiSounds.encodeMonoWav(pcm)

        assertEquals(LocalUiSounds.WAV_HEADER_BYTES + pcm.size * 2, wav.size)
        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + pcm.size * 2, buf.getInt(4))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals(16, buf.getInt(16))
        assertEquals(1.toShort(), buf.getShort(20)) // PCM
        assertEquals(1.toShort(), buf.getShort(22)) // mono
        assertEquals(44_100, buf.getInt(24))
        assertEquals(44_100 * 1 * 2, buf.getInt(28))
        assertEquals(2.toShort(), buf.getShort(32))
        assertEquals(16.toShort(), buf.getShort(34))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(pcm.size * 2, buf.getInt(40))

        for (i in pcm.indices) {
            assertEquals(pcm[i], buf.getShort(LocalUiSounds.WAV_HEADER_BYTES + i * 2))
        }
    }

    @Test
    fun `per-effect cooldown drops rapid duplicates and allows playback once elapsed`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings())
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)

        for (effect in UiSoundEffect.entries) {
            val cd = LocalUiSounds.cooldownMsFor(effect)
            assertTrue("Cooldown for $effect ($cd ms) must be in 150..300 ms", cd in 150L..300L)
        }

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        val cooldown = LocalUiSounds.cooldownMsFor(UiSoundEffect.IM_RECEIVED)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.advanceUntilIdle()
        assertEquals(1, pool.playCalls.size)

        // Inside cooldown window -> dropped
        clock.advance(cooldown - 1L)
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED))
        assertEquals(1, pool.playCalls.size)

        // Different effect has independent cooldown -> allowed
        assertTrue(sounds.play(UiSoundEffect.CHAT_MESSAGE))
        testScope.advanceUntilIdle()
        assertEquals(2, pool.playCalls.size)

        // Exact cooldown boundary -> allowed
        clock.advance(1L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(3, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun `concurrent streams are capped at MAX_UI_STREAMS and recover after stream end time`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings())
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        // Pre-warm 4 effects cleanly spaced out so all are loaded in SoundPool.
        val effects = listOf(
            UiSoundEffect.CHAT_MESSAGE, // 45 ms
            UiSoundEffect.ALERT, // 160 ms
            UiSoundEffect.TELEPORT, // 420 ms
            UiSoundEffect.IM_RECEIVED, // 290 ms
        )
        for (effect in effects) {
            assertTrue(sounds.play(effect))
            testScope.advanceUntilIdle()
            clock.advance(1_000L)
        }
        pool.playCalls.clear()

        // Trigger all 4 at the same timestamp -> only first 3 play.
        val results = effects.map { sounds.play(it) }
        assertEquals(listOf(true, true, true, false), results)
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS, pool.playCalls.size)

        // Before shortest stream (CHAT_MESSAGE = 45 ms) finishes -> still capped.
        clock.advance(44L)
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS, pool.playCalls.size)

        // At 45 ms CHAT_MESSAGE ends -> slot opens and IM_RECEIVED plays.
        clock.advance(1L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS + 1, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun `calls during initial load coalesce into one playback and respect mute or release`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
        val clock = FakeClock(1_000L)
        val synthCount = AtomicInteger(0)

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = { effect ->
                val _ = synthCount.incrementAndGet()
                LocalUiSounds.synthesize(effect)
            },
        )

        // Burst of 5 calls while IM_RECEIVED is still loading -> coalesced into 1 synthesis & 1 play.
        repeat(5) { assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED)) }
        testScope.advanceUntilIdle()
        assertEquals(1, synthCount.get())
        assertEquals(1, pool.loadedSampleIds.size)
        assertEquals(0, pool.playCalls.size)

        pool.completeLoad(pool.loadedSampleIds[0], status = 0)
        testScope.runCurrent()
        assertEquals(1, pool.playCalls.size)

        // Mute UI sounds while TELEPORT is loading -> pending playback is cancelled on load complete.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.advanceUntilIdle()
        assertEquals(2, pool.loadedSampleIds.size)
        settings.value = settings.value.copy(uiSoundsOn = false)
        pool.completeLoad(pool.loadedSampleIds[1], status = 0)
        testScope.runCurrent()
        assertEquals(1, pool.playCalls.size)

        // Re-enable UI sounds and release while ALERT is loading -> pending playback is cancelled.
        settings.value = settings.value.copy(uiSoundsOn = true)
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        testScope.advanceUntilIdle()
        assertEquals(3, pool.loadedSampleIds.size)
        sounds.release()
        pool.completeLoad(pool.loadedSampleIds[2], status = 0)
        testScope.runCurrent()
        assertEquals(1, pool.playCalls.size)
    }

    @Test
    fun `volume changes scale SoundPool playback without re-synthesizing and mute drops calls`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 0.5f, uiSoundsVolume = 0.4f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)
        val synthCount = AtomicInteger(0)

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = { effect ->
                val _ = synthCount.incrementAndGet()
                LocalUiSounds.synthesize(effect)
            },
        )

        assertTrue(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER))
        testScope.advanceUntilIdle()
        assertEquals(1, pool.playCalls.size)
        assertEquals(0.4f, pool.playCalls[0].leftVolume, 0.001f)
        assertEquals(0.4f, pool.playCalls[0].rightVolume, 0.001f)

        // Change UI volume without re-synthesizing (independent of masterVolume).
        clock.advance(500L)
        settings.value = AudioSettings(masterVolume = 0.2f, uiSoundsVolume = 0.9f)
        assertTrue(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER))
        testScope.runCurrent()
        assertEquals(1, synthCount.get())
        assertEquals(2, pool.playCalls.size)
        assertEquals(0.9f, pool.playCalls[1].leftVolume, 0.001f)
        assertEquals(0.9f, pool.playCalls[1].rightVolume, 0.001f)

        // Mute via uiSoundsOn = false and zero UI volume drops calls; world masterMuted does not.
        clock.advance(500L)
        settings.value = settings.value.copy(masterMuted = false, uiSoundsOn = false)
        assertFalse(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER))
        settings.value = settings.value.copy(uiSoundsOn = true, uiSoundsVolume = 0f)
        assertFalse(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER))
        testScope.runCurrent()
        assertEquals(2, pool.playCalls.size)

        clock.advance(500L)
        settings.value = settings.value.copy(masterMuted = true, uiSoundsOn = true, uiSoundsVolume = 0.6f)
        assertTrue(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER))
        testScope.runCurrent()
        assertEquals(3, pool.playCalls.size)
        assertEquals(0.6f, pool.playCalls[2].leftVolume, 0.001f)
        assertEquals(0.6f, pool.playCalls[2].rightVolume, 0.001f)
        sounds.release()
    }

    @Test
    fun `disk write and SoundPool load failures fail safely and clear pending state`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings())

        // 1) Cache path is an existing regular file so mkdirs fails.
        val blockedDir = File(dir, "not_a_dir").apply { writeText("occupied") }
        val poolForDiskErr = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val diskErrSounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = blockedDir,
            poolFactory = { poolForDiskErr },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )
        assertTrue(diskErrSounds.play(UiSoundEffect.ALERT))
        testScope.advanceUntilIdle()
        assertEquals(0, poolForDiskErr.playCalls.size)
        diskErrSounds.release()

        // 2) SoundPool.load returns error status != 0, then succeeds on retry.
        val poolForLoadErr = FakeUiSoundPoolHandle(autoCompleteOnLoad = true, loadStatus = -1)
        val loadErrSounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = File(dir, "valid_cache"),
            poolFactory = { poolForLoadErr },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )
        assertTrue(loadErrSounds.play(UiSoundEffect.FRIEND_ONLINE))
        testScope.advanceUntilIdle()
        assertEquals(0, poolForLoadErr.playCalls.size)

        // Retry after load failure succeeds cleanly because pending/loading state was cleared.
        poolForLoadErr.loadStatus = 0
        assertTrue(loadErrSounds.play(UiSoundEffect.FRIEND_ONLINE))
        testScope.advanceUntilIdle()
        assertEquals(1, poolForLoadErr.playCalls.size)
        loadErrSounds.release()
    }

    @Test
    fun `release is idempotent, stops active streams, and ignores later plays`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings())
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.advanceUntilIdle()
        assertEquals(2, pool.playCalls.size)
        val activeStreamIds = pool.playCalls.map { it.streamId }

        sounds.release()
        sounds.release()
        testScope.runCurrent()

        assertEquals(1, pool.releaseCount.get())
        assertEquals(activeStreamIds, pool.stoppedStreams)

        clock.advance(5_000L)
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED))
        assertFalse(sounds.play(UiSoundEffect.ALERT))
        testScope.advanceUntilIdle()
        assertEquals(2, pool.playCalls.size)
    }

    @Test
    fun `scope completion invokes release when wired via invokeOnCompletion`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val settings = MutableStateFlow(AudioSettings())
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )
        val _ = scope.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion {
            sounds.release()
        }

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, pool.playCalls.size)

        scope.cancel()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, pool.releaseCount.get())
    }

    @Test
    fun `playInteraction routes pack-aware cues through SoundPool with caching and dynamic volume`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                uiSoundsOn = true,
                uiSoundsVolume = 0.8f,
                uiInteractionSoundsOn = true,
                uiPackAudioThemeEnabled = true,
            ),
        )
        var now = 1_000L
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { now },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        sounds.playInteraction(UiInteractionSound.BUTTON_TAP, NavChrome.PIP_BOY)
        scope.advanceUntilIdle()
        assertEquals(1, pool.loadedPaths.size)
        assertTrue(
            pool.loadedPaths.single().endsWith(
                "interaction_retro_console_button_tap_v${LocalUiSounds.SYNTH_CACHE_VERSION}.wav",
            ),
        )
        assertEquals(0, sounds.interactionCueCacheSize())
        assertEquals(1, pool.playCalls.size)
        assertEquals(0.8f, pool.playCalls.last().leftVolume, 0.001f)

        // Second tap after rate-limit interval reuses loaded SoundPool sample with updated volume.
        now += 100L
        settings.value = settings.value.copy(uiSoundsVolume = 0.4f)
        sounds.playInteraction(UiInteractionSound.BUTTON_TAP, NavChrome.PIP_BOY)
        scope.runCurrent()
        assertEquals(1, pool.loadedPaths.size)
        assertEquals(2, pool.playCalls.size)
        assertEquals(0.4f, pool.playCalls.last().leftVolume, 0.001f)

        // Release stops active streams and ignores subsequent interaction cues.
        sounds.release()
        now += 100L
        sounds.playInteraction(UiInteractionSound.TAB_SWITCH, NavChrome.LCARS_SPLIT_FRAME)
        scope.advanceUntilIdle()
        assertEquals(1, pool.loadedPaths.size)
        assertEquals(2, pool.playCalls.size)
    }

    @Test
    fun `playInteraction rate-limits rapid slider ticks before querying policy bridge`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiInteractionSoundsOn = true))
        var now = 1_000L
        val bridgeQueries = AtomicInteger(0)
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(
                object : SystemAudioPolicyGate.PolicyBridge {
                    override fun getAudioMode(): Int {
                        val _ = bridgeQueries.incrementAndGet()
                        return AudioManager.MODE_NORMAL
                    }

                    override fun getRingerMode(): Int = AudioManager.RINGER_MODE_NORMAL
                    override fun getCurrentInterruptionFilter(): Int = NotificationManager.INTERRUPTION_FILTER_ALL
                    override fun isSoundEffectsEnabled(): Boolean = true
                },
            ),
            audioFocusCoordinator = AppAudioFocusCoordinator(FakeSystemAudioBridge()),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { now },
            ioDispatcher = dispatcher,
        )

        // First tick passes rate limiter and stages/loads sample.
        sounds.playInteraction(UiInteractionSound.SLIDER_DETENT, NavChrome.PIP_BOY)
        scope.advanceUntilIdle()
        val queriesAfterFirst = bridgeQueries.get()
        assertTrue(queriesAfterFirst > 0)

        // Rapid slider ticks within 35 ms window exit before touching policyCoordinator / bridge.
        repeat(10) { step ->
            now = 1_000L + step + 1L
            sounds.playInteraction(UiInteractionSound.SLIDER_DETENT, NavChrome.PIP_BOY)
        }
        assertEquals(queriesAfterFirst, bridgeQueries.get())
        assertEquals(1, pool.playCalls.size)

        // After the 35 ms window elapses, dispatch checks policy before queueing playback.
        now = 1_035L
        sounds.playInteraction(UiInteractionSound.SLIDER_DETENT, NavChrome.PIP_BOY)
        assertEquals(queriesAfterFirst + 1, bridgeQueries.get())
        assertEquals(1, pool.playCalls.size)

        // Queued playback rechecks policy before emitting the second cue.
        scope.runCurrent()
        assertEquals(queriesAfterFirst + 2, bridgeQueries.get())
        assertEquals(2, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun `pending interaction policy check runs outside lock and releases inFlightPlays when rejected`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiInteractionSoundsOn = true))
        var now = 1_000L
        var soundEffectsEnabled = true
        var reentrantCallSucceeded = false
        var soundsRef: LocalUiSounds? = null
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(
                object : SystemAudioPolicyGate.PolicyBridge {
                    override fun getAudioMode(): Int = AudioManager.MODE_NORMAL
                    override fun getRingerMode(): Int = AudioManager.RINGER_MODE_NORMAL
                    override fun getCurrentInterruptionFilter(): Int = NotificationManager.INTERRUPTION_FILTER_ALL
                    override fun isSoundEffectsEnabled(): Boolean {
                        // Verify LocalUiSounds.lock is NOT held during policy check by re-entering on a background thread.
                        if (!soundEffectsEnabled) {
                            val t = Thread {
                                val _ = soundsRef?.play(UiSoundEffect.CHAT_MESSAGE)
                                reentrantCallSucceeded = true
                            }
                            t.start()
                            t.join(2_000L)
                        }
                        return soundEffectsEnabled
                    }
                },
            ),
            audioFocusCoordinator = AppAudioFocusCoordinator(FakeSystemAudioBridge()),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { now },
            ioDispatcher = dispatcher,
        )
        soundsRef = sounds

        // Queue interaction load while sound effects are enabled.
        sounds.playInteraction(UiInteractionSound.BUTTON_TAP, NavChrome.PIP_BOY)
        scope.advanceUntilIdle()
        assertEquals(1, pool.loadedSampleIds.size)

        // Disable sound effects before load completes -> unlocked policy check rejects and releases inFlightPlays.
        soundEffectsEnabled = false
        pool.completeLoad(pool.loadedSampleIds.single(), status = 0)
        scope.runCurrent()
        assertTrue("Policy check during pending load must run outside LocalUiSounds.lock", reentrantCallSucceeded)
        assertEquals(0, pool.playCalls.size)

        // Re-enable sound effects and verify MAX_UI_STREAMS capacity was not leaked by the rejected play.
        soundEffectsEnabled = true
        now += 100L
        repeat(LocalUiSounds.MAX_UI_STREAMS) { idx ->
            now += 20L
            sounds.playInteraction(UiInteractionSound.BUTTON_TAP, NavChrome.PIP_BOY)
            scope.runCurrent()
            assertEquals(idx + 1, pool.playCalls.size)
        }
        sounds.release()
    }

    @Test
    fun `switching active UiAudioProfile unloads ready samples immediately and defers still-loading samples`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiInteractionSoundsOn = true, uiPackAudioThemeEnabled = true),
        )
        var now = 1_000L
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { now },
            ioDispatcher = dispatcher,
        )

        // Load two cues in RETRO_CONSOLE: BUTTON_TAP finishes loading, DRAWER_OPEN stays in-flight.
        sounds.playInteraction(UiInteractionSound.BUTTON_TAP, NavChrome.PIP_BOY)
        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        scope.advanceUntilIdle()
        assertEquals(2, pool.loadedSampleIds.size)
        val readyRetroId = pool.loadedSampleIds[0]
        val loadingRetroId = pool.loadedSampleIds[1]
        pool.completeLoad(readyRetroId, status = 0)
        scope.runCurrent()
        assertEquals(1, pool.playCalls.size)

        // Switch active profile to TACTICAL_SCIFI: ready RETRO sample unloads immediately, loading one waits.
        now += 100L
        sounds.playInteraction(UiInteractionSound.TAB_SWITCH, NavChrome.LCARS_SPLIT_FRAME)
        scope.runCurrent()
        assertEquals(listOf(readyRetroId), pool.unloadedSampleIds.toList())

        // Once the deferred RETRO sample finishes loading, it unloads cleanly without playing.
        pool.completeLoad(loadingRetroId, status = 0)
        scope.runCurrent()
        assertEquals(listOf(readyRetroId, loadingRetroId), pool.unloadedSampleIds.toList())
        assertEquals(1, pool.playCalls.size)

        // New TACTICAL_SCIFI sample loads and plays normally.
        scope.advanceUntilIdle()
        assertEquals(3, pool.loadedSampleIds.size)
        pool.completeLoad(pool.loadedSampleIds[2], status = 0)
        scope.runCurrent()
        assertEquals(2, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun `reuses valid mono WAV files on disk and prunes stale tmp and legacy stereo WAVs once`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings())

        // Seed cacheDir with a stale .tmp file, an unversioned valid mono WAV, an outdated
        // versioned WAV, and a legacy 2-channel stereo WAV.
        val staleTmp = File(dir, "im_received.wav.12345.tmp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val unversionedMonoWav = File(dir, "chat_message.wav").apply {
            writeBytes(LocalUiSounds.encodeMonoWav(shortArrayOf(100, -100, 200, -200)))
        }
        val outdatedVersionWav = File(dir, "teleport_v0.wav").apply {
            writeBytes(LocalUiSounds.encodeMonoWav(shortArrayOf(100, -100, 200, -200)))
        }
        val legacyStereoWav = File(dir, "alert_v${LocalUiSounds.SYNTH_CACHE_VERSION}.wav").apply {
            val monoWav = LocalUiSounds.encodeMonoWav(shortArrayOf(100, -100, 200, -200))
            // Patch channel count at offset 22 to 2 (stereo) and blockAlign/byteRate accordingly.
            val buf = ByteBuffer.wrap(monoWav).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(22, 2.toShort())
            buf.putInt(28, LocalUiSounds.SAMPLE_RATE * 2 * 2)
            buf.putShort(32, 4.toShort())
            writeBytes(monoWav)
        }
        assertTrue(LocalUiSounds.isValidMonoWavFile(unversionedMonoWav))
        assertTrue(LocalUiSounds.isValidMonoWavFile(outdatedVersionWav))
        assertFalse(LocalUiSounds.isValidMonoWavFile(legacyStereoWav))

        // First instance prunes stale files and writes valid mono WAV for IM_RECEIVED.
        val pool1 = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val synthCount1 = AtomicInteger(0)
        val sounds1 = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool1 },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = { effect ->
                val _ = synthCount1.incrementAndGet()
                LocalUiSounds.synthesize(effect)
            },
        )
        assertTrue(sounds1.play(UiSoundEffect.IM_RECEIVED))
        scope.advanceUntilIdle()
        assertEquals(1, synthCount1.get())
        assertFalse("Stale .tmp file must be pruned", staleTmp.exists())
        assertFalse("Unversioned WAV must be pruned", unversionedMonoWav.exists())
        assertFalse("Outdated versioned WAV must be pruned", outdatedVersionWav.exists())
        assertFalse("Legacy stereo WAV must be pruned", legacyStereoWav.exists())
        val cachedMonoWav = File(dir, "im_received_v${LocalUiSounds.SYNTH_CACHE_VERSION}.wav")
        assertTrue(LocalUiSounds.isValidMonoWavFile(cachedMonoWav))
        val originalBytes = cachedMonoWav.readBytes()
        sounds1.release()

        // Second instance on the same cacheDir reuses cached mono WAV without re-synthesizing.
        val pool2 = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val synthCount2 = AtomicInteger(0)
        val sounds2 = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool2 },
            clockMs = { 2_000L },
            ioDispatcher = dispatcher,
            synthesizer = { effect ->
                val _ = synthCount2.incrementAndGet()
                LocalUiSounds.synthesize(effect)
            },
        )
        assertTrue(sounds2.play(UiSoundEffect.IM_RECEIVED))
        scope.advanceUntilIdle()
        assertEquals("Valid mono WAV on disk must be reused without synthesis", 0, synthCount2.get())
        assertEquals(1, pool2.playCalls.size)
        assertTrue(originalBytes.contentEquals(cachedMonoWav.readBytes()))
        sounds2.release()
    }

    @Test
    fun `LocalUiSounds avoids AudioTrack and Thread sleep and ViewerHost wires cacheDir and release`() {
        val localUiSoundsSrc = listOf(
            "LocalUiSounds.kt",
            "LocalUiSoundSynthesizer.kt",
            "LocalUiCustomToneController.kt",
            "LocalUiSoundCacheStore.kt",
        ).joinToString("\n") { fileName ->
            resolveFile(
                "../media-audio/src/main/kotlin/app/linkpoint/viewer/audio/$fileName",
                "media-audio/src/main/kotlin/app/linkpoint/viewer/audio/$fileName",
            ).readText()
        }

        assertFalse("LocalUiSounds must not use AudioTrack", localUiSoundsSrc.contains("AudioTrack"))
        assertFalse("LocalUiSounds must not call Thread.sleep", localUiSoundsSrc.contains("Thread.sleep"))
        assertTrue(
            "LocalUiSounds must configure USAGE_ASSISTANCE_SONIFICATION",
            localUiSoundsSrc.contains("USAGE_ASSISTANCE_SONIFICATION"),
        )
        assertTrue(
            "LocalUiSounds must configure CONTENT_TYPE_SONIFICATION",
            localUiSoundsSrc.contains("CONTENT_TYPE_SONIFICATION"),
        )

        val viewerHostSrc = KotlinPackageSourceLookup.readPackageSource("viewer-host", "app.linkpoint.viewer")

        assertTrue(
            "ViewerHost must pass ui_sounds cache directory to LocalUiSounds",
            viewerHostSrc.contains("\"ui_sounds\""),
        )
        assertTrue(
            "ViewerHost must release uiSounds on scope completion",
            viewerHostSrc.contains("uiSounds.release()"),
        )
        val groupChatClassification = AlertEventClassifier.classifyGroupChat(
            GroupChatEntry(
                id = 1L,
                groupId = UUID.randomUUID(),
                fromId = UUID.randomUUID(),
                fromName = "Member",
                text = "Hello group",
                outgoing = false,
                timestampMs = 1_000L,
            ),
        )
        assertEquals(
            BackgroundNotificationChannel.GROUP_CHAT,
            groupChatClassification?.backgroundChannel?.toNotificationChannel(),
        )
    }

    @Test
    fun `notificationChannelFor maps all notification effects and leaves non-notification effects procedural`() {
        assertEquals(BackgroundNotificationChannel.PRIVATE_IM, LocalUiSounds.notificationChannelFor(UiSoundEffect.IM_RECEIVED))
        assertEquals(BackgroundNotificationChannel.VIP_FRIEND_IM, LocalUiSounds.notificationChannelFor(UiSoundEffect.VIP_FRIEND_IM))
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, LocalUiSounds.notificationChannelFor(UiSoundEffect.GROUP_CHAT_MESSAGE))
        assertEquals(BackgroundNotificationChannel.PRIVATE_IM, LocalUiSounds.notificationChannelFor(UiSoundEffect.CONFERENCE_CHAT_MESSAGE))
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, LocalUiSounds.notificationChannelFor(UiSoundEffect.GROUP_NOTICE))
        assertEquals(BackgroundNotificationChannel.LOCAL_CHAT, LocalUiSounds.notificationChannelFor(UiSoundEffect.CHAT_MESSAGE))
        assertEquals(BackgroundNotificationChannel.INVENTORY_OFFERS, LocalUiSounds.notificationChannelFor(UiSoundEffect.OFFER_RECEIVED))
        assertEquals(BackgroundNotificationChannel.WORLD_ALERTS, LocalUiSounds.notificationChannelFor(UiSoundEffect.ALERT))
        assertEquals(BackgroundNotificationChannel.LINDEN_SALES, LocalUiSounds.notificationChannelFor(UiSoundEffect.MONEY_INCREASE))
        assertNull(LocalUiSounds.notificationChannelFor(UiSoundEffect.FRIEND_ONLINE))
        assertNull(LocalUiSounds.notificationChannelFor(UiSoundEffect.FRIEND_OFFLINE))
        assertNull(LocalUiSounds.notificationChannelFor(UiSoundEffect.MONEY_DECREASE))
        assertNull(LocalUiSounds.notificationChannelFor(UiSoundEffect.INVENTORY_UNPACKED))
        assertNull(LocalUiSounds.notificationChannelFor(UiSoundEffect.TELEPORT))
        assertNull(LocalUiSounds.notificationChannelFor(UiSoundEffect.SNAPSHOT_SHUTTER))
    }

    @Test
    fun `custom tones play via MediaPlayer adapter with category volume, focus lease, DND gate, and channel override`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.65f))
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()
        val tones = mutableMapOf<BackgroundNotificationChannel, String?>(
            BackgroundNotificationChannel.PRIVATE_IM to "content://media/internal/audio/media/10",
            BackgroundNotificationChannel.GROUP_CHAT to "content://media/internal/audio/media/20",
            BackgroundNotificationChannel.LOCAL_CHAT to "content://media/internal/audio/media/30",
            BackgroundNotificationChannel.INVENTORY_OFFERS to "content://media/internal/audio/media/40",
            BackgroundNotificationChannel.WORLD_ALERTS to "content://media/internal/audio/media/50",
        )

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { ch -> tones[ch] },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // Private IM uses PRIVATE_IM custom URI and acquires focus.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, createdPlayers.size)
        assertEquals("content://media/internal/audio/media/10", createdPlayers[0].preparedUri)
        assertEquals(0.65f, createdPlayers[0].leftVolume, 0.001f)
        assertEquals(0.65f, createdPlayers[0].rightVolume, 0.001f)
        assertTrue(coordinator.isFocusHeld)
        assertEquals(0, pool.playCalls.size)

        // Completion releases player and abandons focus.
        createdPlayers[0].simulateCompletion()
        testScope.runCurrent()
        assertEquals(1, createdPlayers[0].releaseCount)
        assertFalse(coordinator.isFocusHeld)

        // Group chat message overrides IM_RECEIVED onto GROUP_CHAT custom URI.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.GROUP_CHAT))
        testScope.runCurrent()
        assertEquals(2, createdPlayers.size)
        assertEquals("content://media/internal/audio/media/20", createdPlayers[1].preparedUri)
        createdPlayers[1].simulateCompletion()

        // Remaining categories play their configured custom URIs.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.CHAT_MESSAGE))
        testScope.runCurrent()
        assertEquals("content://media/internal/audio/media/30", createdPlayers.last().preparedUri)
        createdPlayers.last().simulateCompletion()

        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.OFFER_RECEIVED))
        testScope.runCurrent()
        assertEquals("content://media/internal/audio/media/40", createdPlayers.last().preparedUri)
        createdPlayers.last().simulateCompletion()

        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        testScope.runCurrent()
        assertEquals("content://media/internal/audio/media/50", createdPlayers.last().preparedUri)
        createdPlayers.last().simulateCompletion()

        // OS DND suppresses custom tone without creating a player or acquiring focus.
        clock.advance(500L)
        val playersBeforeDnd = createdPlayers.size
        val focusBeforeDnd = bridge.focusRequestCount
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(playersBeforeDnd, createdPlayers.size)
        assertEquals(focusBeforeDnd, bridge.focusRequestCount)

        // Non-notification effects stay on procedural SoundPool even when all 5 channels have custom URIs.
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER))
        testScope.advanceUntilIdle()
        assertEquals(playersBeforeDnd, createdPlayers.size)
        assertEquals(3, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun `LINDEN_SALES custom tone applies to MONEY_INCREASE, explicit SL UUID overrides Silent, and MONEY_DECREASE is isolated`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val slSoundUuid = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.75f))
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()
        val slPlayedUuids = CopyOnWriteArrayList<UUID>()
        val tones = mutableMapOf<BackgroundNotificationChannel, String?>(
            BackgroundNotificationChannel.LINDEN_SALES to "content://media/internal/audio/media/77",
            BackgroundNotificationChannel.INVENTORY_OFFERS to "content://media/internal/audio/media/88",
        )

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { ch -> tones[ch] },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
            soundAssetPlayer = object : UiSoundAssetPlayer {
                override fun preload(soundIds: Collection<UUID>): List<UUID> = soundIds.toList()

                override fun isAssetReady(soundId: UUID): Boolean = true

                override fun play(
                    soundId: UUID,
                    volume: Float,
                    onCompleted: () -> Unit,
                    onFailed: () -> Unit,
                ): Boolean {
                    slPlayedUuids += soundId
                    onCompleted()
                    return true
                }

                override fun stop() = Unit
            },
        )

        // 1. Custom Android tone on LINDEN_SALES plays for MONEY_INCREASE when no SL UUID is set.
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        testScope.runCurrent()
        assertEquals(1, createdPlayers.size)
        assertEquals("content://media/internal/audio/media/77", createdPlayers[0].preparedUri)
        assertTrue(slPlayedUuids.isEmpty())
        createdPlayers[0].simulateCompletion()
        testScope.runCurrent()

        // 2. Explicit SL sound UUID takes priority over custom Android tone on LINDEN_SALES.
        clock.advance(500L)
        settings.value = settings.value.withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, slSoundUuid)
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        testScope.runCurrent()
        assertEquals(listOf(slSoundUuid), slPlayedUuids)
        assertEquals(1, createdPlayers.size)

        // 3. Explicit SL sound UUID overrides a Silent LINDEN_SALES tone
        // (UiSoundRowEffectiveState precedence): the SL asset plays again
        // and no Android tone player is created.
        clock.advance(500L)
        tones[BackgroundNotificationChannel.LINDEN_SALES] = Prefs.NOTIFICATION_TONE_SILENT
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        testScope.runCurrent()
        assertEquals(listOf(slSoundUuid, slSoundUuid), slPlayedUuids)
        assertEquals(1, createdPlayers.size)

        // 4. MONEY_DECREASE remains unaffected by LINDEN_SALES Silent and INVENTORY_OFFERS custom tone.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.MONEY_DECREASE))
        testScope.advanceUntilIdle()
        assertEquals(1, createdPlayers.size)
        assertEquals(1, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun `silent channel suppresses foreground playback without acquiring audio focus or touching players`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f))
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { ch ->
                if (ch == BackgroundNotificationChannel.LOCAL_CHAT) Prefs.NOTIFICATION_TONE_SILENT else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        assertFalse(sounds.play(UiSoundEffect.CHAT_MESSAGE))
        testScope.advanceUntilIdle()

        assertEquals(0, bridge.focusRequestCount)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, createdPlayers.size)
        assertEquals(0, pool.playCalls.size)

        // Default channel (PRIVATE_IM -> null) still plays procedural SoundPool chime.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.advanceUntilIdle()
        assertEquals(1, pool.playCalls.size)
        assertEquals(0, createdPlayers.size)
        sounds.release()
    }

    @Test
    fun `silent WORLD_ALERTS tone silences ALERT without silencing FRIEND_ONLINE or FRIEND_OFFLINE`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f))
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { ch ->
                if (ch == BackgroundNotificationChannel.WORLD_ALERTS) Prefs.NOTIFICATION_TONE_SILENT else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // ALERT remains mapped to WORLD_ALERTS and is silenced without acquiring focus or touching players.
        assertFalse(sounds.play(UiSoundEffect.ALERT))
        testScope.advanceUntilIdle()
        assertEquals(0, bridge.focusRequestCount)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, createdPlayers.size)
        assertEquals(0, pool.playCalls.size)

        // FRIEND_ONLINE and FRIEND_OFFLINE are decoupled from WORLD_ALERTS and still play procedural chimes.
        assertTrue(sounds.play(UiSoundEffect.FRIEND_ONLINE))
        testScope.advanceUntilIdle()
        assertEquals(0, createdPlayers.size)
        assertEquals(1, pool.playCalls.size)

        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.FRIEND_OFFLINE))
        testScope.advanceUntilIdle()
        assertEquals(0, createdPlayers.size)
        assertEquals(2, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun `custom WORLD_ALERTS tone overrides ALERT without overriding FRIEND_ONLINE or FRIEND_OFFLINE procedural chimes`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.75f))
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()
        val worldAlertsUri = "content://media/internal/audio/media/50"

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { ch ->
                if (ch == BackgroundNotificationChannel.WORLD_ALERTS) worldAlertsUri else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // FRIEND_ONLINE and FRIEND_OFFLINE play procedural chimes via SoundPool instead of the WORLD_ALERTS ringtone.
        assertTrue(sounds.play(UiSoundEffect.FRIEND_ONLINE))
        testScope.advanceUntilIdle()
        assertEquals(0, createdPlayers.size)
        assertEquals(1, pool.playCalls.size)

        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.FRIEND_OFFLINE))
        testScope.advanceUntilIdle()
        assertEquals(0, createdPlayers.size)
        assertEquals(2, pool.playCalls.size)

        // ALERT still follows the custom WORLD_ALERTS ringtone.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        testScope.runCurrent()
        assertEquals(1, createdPlayers.size)
        assertEquals(worldAlertsUri, createdPlayers[0].preparedUri)
        assertEquals(2, pool.playCalls.size)
        createdPlayers[0].simulateCompletion()
        testScope.runCurrent()

        // An explicit channel argument still takes precedence over notificationChannelFor(effect).
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.FRIEND_ONLINE, channel = BackgroundNotificationChannel.WORLD_ALERTS))
        testScope.runCurrent()
        assertEquals(2, createdPlayers.size)
        assertEquals(worldAlertsUri, createdPlayers[1].preparedUri)
        assertEquals(2, pool.playCalls.size)
        createdPlayers[1].simulateCompletion()
        testScope.advanceUntilIdle()
        sounds.release()
    }

    @Test
    fun `custom tone caps concurrency to one, enforces 4s timeout, and releases on background or release`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f))
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { "content://media/internal/audio/media/99" },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // 1) Concurrency cap: second alert stops and releases first player before starting.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, createdPlayers.size)
        assertEquals(0, createdPlayers[0].releaseCount)

        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        testScope.runCurrent()
        assertEquals(2, createdPlayers.size)
        assertEquals(1, createdPlayers[0].stopCount)
        assertEquals(1, createdPlayers[0].releaseCount)
        assertEquals(0, createdPlayers[1].releaseCount)
        assertTrue(coordinator.isFocusHeld)

        // 2) 4-second timeout stops and releases long custom tone and abandons focus.
        testScope.advanceTimeBy(LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS - 1L)
        testScope.runCurrent()
        assertEquals(0, createdPlayers[1].releaseCount)
        assertTrue(coordinator.isFocusHeld)

        testScope.advanceTimeBy(1L)
        testScope.runCurrent()
        assertEquals(1, createdPlayers[1].stopCount)
        assertEquals(1, createdPlayers[1].releaseCount)
        assertFalse(coordinator.isFocusHeld)

        // 3) onAppBackgrounded stops and releases active custom player immediately.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(3, createdPlayers.size)
        assertTrue(coordinator.isFocusHeld)

        sounds.onAppBackgrounded()
        testScope.runCurrent()
        assertEquals(1, createdPlayers[2].stopCount)
        assertEquals(1, createdPlayers[2].releaseCount)
        assertFalse(coordinator.isFocusHeld)

        // 4) release() stops and releases active custom player immediately.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(4, createdPlayers.size)
        sounds.release()
        testScope.runCurrent()
        assertEquals(1, createdPlayers[3].stopCount)
        assertEquals(1, createdPlayers[3].releaseCount)
        assertFalse(coordinator.isFocusHeld)
    }
}

@RunWith(RobolectricTestRunner::class)

class LocalUiSoundsViewerHostWiringTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Suppress("UNCHECKED_CAST")
    private fun readNotificationToneProvider(sounds: LocalUiSounds): (BackgroundNotificationChannel) -> String? {
        val field = sounds.javaClass.getDeclaredField("notificationToneProvider").apply { isAccessible = true }
        return checkNotNull(field.get(sounds)) as (BackgroundNotificationChannel) -> String?
    }

    @Test
    fun `ViewerHost wires notificationToneProvider into LocalUiSounds and reads live per-channel URIs`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("local_ui_sounds_wiring_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        try {
            val provider = readNotificationToneProvider(host.uiSounds)
            val customUri = "content://settings/system/notification_sound/custom_im"
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, customUri)
            assertEquals(
                "LocalUiSounds notificationToneProvider must read live URI from ViewerHost.notificationToneUris",
                customUri,
                provider(BackgroundNotificationChannel.PRIVATE_IM),
            )

            host.setNotificationTone(BackgroundNotificationChannel.GROUP_CHAT, Prefs.NOTIFICATION_TONE_SILENT)
            assertEquals(
                "LocalUiSounds notificationToneProvider must reflect silent channel overrides",
                Prefs.NOTIFICATION_TONE_SILENT,
                provider(BackgroundNotificationChannel.GROUP_CHAT),
            )
        } finally {
            host.close()
        }
    }
}
