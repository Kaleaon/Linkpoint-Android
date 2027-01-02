package app.linkpoint.viewer.audio

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.viewer.AlertEventClassifier
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.toNotificationChannel
import app.linkpoint.viewer.ui.components.UiAudioProfile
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
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class LocalUiSoundsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class PlayCall(
        val sampleId: Int,
        val leftVolume: Float,
        val rightVolume: Float,
        val streamId: Int,
    )

    private class FakeUiSoundPoolHandle(
        var autoCompleteOnLoad: Boolean = true,
        var loadStatus: Int = 0,
        var failLoadWithZero: Boolean = false,
        var throwOnLoad: Exception? = null,
        var onLoad: (() -> Unit)? = null,
    ) : UiSoundPoolHandle {
        private var listener: ((sampleId: Int, status: Int) -> Unit)? = null
        private val nextSampleId = AtomicInteger(1)
        private val nextStreamId = AtomicInteger(100)

        val loadedPaths = CopyOnWriteArrayList<String>()
        val loadedSampleIds = CopyOnWriteArrayList<Int>()
        val unloadedSampleIds = CopyOnWriteArrayList<Int>()
        val playCalls = CopyOnWriteArrayList<PlayCall>()
        val stoppedStreams = CopyOnWriteArrayList<Int>()
        val releaseCount = AtomicInteger(0)

        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
            this.listener = listener
        }

        override fun load(path: String): Int {
            throwOnLoad?.let { throw it }
            loadedPaths += path
            onLoad?.invoke()
            if (failLoadWithZero) return 0
            val id = nextSampleId.getAndIncrement()
            loadedSampleIds += id
            if (autoCompleteOnLoad) {
                listener?.invoke(id, loadStatus)
            }
            return id
        }

        override fun unload(sampleId: Int): Boolean {
            unloadedSampleIds += sampleId
            return true
        }

        fun completeLoad(sampleId: Int, status: Int = 0) {
            listener?.invoke(sampleId, status)
        }

        override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int {
            val streamId = nextStreamId.getAndIncrement()
            playCalls += PlayCall(sampleId, leftVolume, rightVolume, streamId)
            return streamId
        }

        override fun stop(streamId: Int) {
            stoppedStreams += streamId
        }

        override fun release() {
            val _ = releaseCount.incrementAndGet()
        }
    }

    private class FakeUiCustomTonePlayer(
        private val throwOnPrepare: Exception? = null,
        private val throwOnStart: Exception? = null,
        private val onPrepare: ((FakeUiCustomTonePlayer, String) -> Unit)? = null,
    ) : UiCustomTonePlayer {
        var preparedUri: String? = null
        var startCount: Int = 0
        var leftVolume: Float = -1f
        var rightVolume: Float = -1f
        var stopCount: Int = 0
        var releaseCount: Int = 0
        private var completionListener: (() -> Unit)? = null
        private var errorListener: ((what: Int, extra: Int) -> Boolean)? = null

        override fun setVolume(leftVolume: Float, rightVolume: Float) {
            this.leftVolume = leftVolume
            this.rightVolume = rightVolume
        }

        override fun setOnCompletionListener(listener: () -> Unit) {
            completionListener = listener
        }

        override fun setOnErrorListener(listener: (what: Int, extra: Int) -> Boolean) {
            errorListener = listener
        }

        override fun prepare(uri: String) {
            preparedUri = uri
            onPrepare?.invoke(this, uri)
            throwOnPrepare?.let { throw it }
        }

        override fun start() {
            throwOnStart?.let { throw it }
            startCount++
        }

        override fun stop() {
            stopCount++
        }

        override fun release() {
            releaseCount++
        }

        fun simulateCompletion() {
            completionListener?.invoke()
        }

        fun simulateError(what: Int = 1, extra: Int = -1004) {
            val _ = errorListener?.invoke(what, extra)
        }
    }

    private class FakeSystemAudioBridge(
        var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
        var currentRingerMode: Int = AudioManager.RINGER_MODE_NORMAL,
        var currentAudioMode: Int = AudioManager.MODE_NORMAL,
        var soundEffectsOn: Boolean = true,
    ) : SystemAudioPolicyGate.PolicyBridge,
        AppAudioFocusCoordinator.FocusBridge {
        var focusRequestCount = 0
        var focusAbandonCount = 0
        var invalidateCachedStateCount = 0
        var isNoisyReceiverRegistered = false
        private var onNoisyCallback: (() -> Unit)? = null
        private val activeUiChimeTokens = LinkedHashMap<Long, (Int) -> Unit>()

        override fun getAudioMode(): Int = currentAudioMode
        override fun getRingerMode(): Int = currentRingerMode
        override fun getCurrentInterruptionFilter(): Int = interruptionFilter
        override fun isSoundEffectsEnabled(): Boolean = soundEffectsOn
        override fun invalidateCachedState() {
            invalidateCachedStateCount++
        }
        override fun requestVoiceFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonVoiceFocus(token: Long) = Unit
        override fun requestRingtoneFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonRingtoneFocus(token: Long) = Unit
        override fun requestMediaFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonMediaFocus(token: Long) = Unit
        override fun requestUiChimeFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            focusRequestCount++
            val _ = activeUiChimeTokens.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonUiChimeFocus(token: Long) {
            if (activeUiChimeTokens.remove(token) != null) {
                focusAbandonCount++
            }
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            isNoisyReceiverRegistered = true
            onNoisyCallback = onNoisy
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            isNoisyReceiverRegistered = false
            onNoisyCallback = null
        }

        fun dispatchUiChimeFocusChange(change: Int) {
            activeUiChimeTokens.values.lastOrNull()?.invoke(change)
        }

        fun dispatchAudioBecomingNoisy() {
            onNoisyCallback?.invoke()
        }
    }

    private class FakeClock(var nowMs: Long = 1_000L) {
        fun advance(deltaMs: Long) {
            nowMs += deltaMs
        }
    }

    private fun resolveFile(appRel: String, rootRel: String): File = listOf(File(appRel), File(rootRel)).first { it.exists() }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("local_ui_sounds_test").toFile()
        try {
            block(dir)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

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

    @Test
    fun `custom tone load or playback failure releases player and focus lease and falls back to procedural chime`() = withTempDir { dir ->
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
        var failPrepare = true

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { "content://media/external/deleted_ringtone" },
            customTonePlayerFactory = {
                val player = FakeUiCustomTonePlayer(
                    throwOnPrepare = if (failPrepare) IllegalStateException("File missing") else null,
                )
                createdPlayers += player
                player
            },
        )

        // 1) Prepare failure releases player + focus lease and falls back to SoundPool chime.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.advanceUntilIdle()
        assertEquals(1, createdPlayers.size)
        assertEquals(1, createdPlayers[0].releaseCount)
        assertEquals(1, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)

        // 2) Asynchronous MediaPlayer error releases player + focus lease and falls back to SoundPool chime.
        failPrepare = false
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        testScope.runCurrent()
        assertEquals(2, createdPlayers.size)
        assertTrue(coordinator.isFocusHeld)

        createdPlayers[1].simulateError()
        testScope.advanceUntilIdle()
        assertEquals(1, createdPlayers[1].releaseCount)
        assertEquals(2, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
        sounds.release()
    }

    @Test
    fun `early onError during prepare releases once, skips start, and runs procedural fallback`() = withTempDir { dir ->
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
            notificationToneProvider = { "content://media/external/broken_tone" },
            customTonePlayerFactory = {
                FakeUiCustomTonePlayer(
                    onPrepare = { player, _ -> player.simulateError() },
                ).also { createdPlayers += it }
            },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.advanceUntilIdle()

        assertEquals(1, createdPlayers.size)
        assertEquals("start() must not be called after early onError", 0, createdPlayers[0].startCount)
        assertEquals("Player must be released exactly once", 1, createdPlayers[0].releaseCount)
        assertEquals("Procedural fallback must play once", 1, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
        sounds.release()
    }

    @Test
    fun `backgrounding during prepare aborts before start and releases player and focus without fallback`() = withTempDir { dir ->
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
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()
        lateinit var sounds: LocalUiSounds

        sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { "content://media/external/slow_tone" },
            customTonePlayerFactory = {
                FakeUiCustomTonePlayer(
                    onPrepare = { _, _ -> sounds.onAppBackgrounded() },
                ).also { createdPlayers += it }
            },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.advanceUntilIdle()

        assertEquals(1, createdPlayers.size)
        assertEquals("start() must not be called after backgrounding during prepare()", 0, createdPlayers[0].startCount)
        assertEquals("Player must be released exactly once", 1, createdPlayers[0].releaseCount)
        assertEquals("No procedural fallback should play after backgrounding", 0, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
        sounds.release()
    }

    @Test
    fun `exception from start clears active tone, releases once, and runs procedural fallback`() = withTempDir { dir ->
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
            notificationToneProvider = { "content://media/external/start_fail_tone" },
            customTonePlayerFactory = {
                FakeUiCustomTonePlayer(
                    throwOnStart = IllegalStateException("AudioTrack init failed"),
                ).also { createdPlayers += it }
            },
        )

        assertTrue(sounds.play(UiSoundEffect.ALERT))
        testScope.advanceUntilIdle()

        assertEquals(1, createdPlayers.size)
        assertEquals(0, createdPlayers[0].startCount)
        assertEquals(1, createdPlayers[0].releaseCount)
        assertEquals(1, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
        sounds.release()
    }

    @Test
    fun keywordAlertPlaysAtEffectiveUiVolumeWhenWorldEventsCategoryIsMuted() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val dir = Files.createTempDirectory("ui-sounds-keyword-test").toFile()
        val pool = FakeUiSoundPoolHandle()
        val settings = MutableStateFlow(
            AudioSettings(
                uiSoundsOn = true,
                uiSoundsVolume = 0.65f,
                worldEventSoundsOn = false,
            ),
        )
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        // Regular WORLD_EVENTS chime stays muted when worldEventSoundsOn = false.
        assertFalse(sounds.play(UiSoundEffect.FRIEND_ONLINE))
        testScope.advanceUntilIdle()
        assertTrue(pool.playCalls.isEmpty())

        // KEYWORD_ALERT bypasses WORLD_EVENTS mute and uses effectiveUiVolume.
        assertTrue(sounds.play(UiSoundEffect.KEYWORD_ALERT))
        testScope.advanceUntilIdle()
        assertEquals(1, pool.playCalls.size)
        assertEquals(0.65f, pool.playCalls.single().leftVolume, 0.001f)
        assertEquals(0.65f, pool.playCalls.single().rightVolume, 0.001f)

        // Turning off global uiSoundsOn still silences KEYWORD_ALERT.
        settings.value = settings.value.copy(uiSoundsOn = false)
        assertFalse(sounds.play(UiSoundEffect.KEYWORD_ALERT))
        testScope.advanceUntilIdle()
        assertEquals(1, pool.playCalls.size)

        sounds.release()
    }

    @Test
    fun `cold start concurrent synthesis serializes cache pruning before temp file writes`() = withTempDir { dir ->
        val staleTmpFiles = (1..24).map { idx ->
            File(dir, "stale_$idx.tmp").apply { writeText("stale-$idx") }
        }
        val staleOldWav = File(dir, "legacy_v1.wav").apply { writeBytes(ByteArray(16)) }

        val effectCount = UiSoundEffect.entries.size
        val loadedLatch = CountDownLatch(effectCount)
        val pool = FakeUiSoundPoolHandle(
            autoCompleteOnLoad = true,
            onLoad = { loadedLatch.countDown() },
        )
        val scope = liveIoTestScope()
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.7f))
        // Advancing clock: every read moves 1s past the previous one, beyond the
        // longest per-effect cooldown (300ms), so no concurrent worker can be
        // cooldown-rejected by a bucket-mate that synthesized and played first.
        val advancingClockMs = AtomicLong(1_000L)
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { advancingClockMs.addAndGet(1_000L) },
            ioDispatcher = liveIoTestDispatcher(),
            synthesizer = LocalUiSounds::synthesize,
        )

        // Spread effects across every cooldown bucket. There are more effects
        // than buckets, so a few bucket-mates are unavoidable; the advancing
        // clock above keeps a delayed worker from being cooldown-rejected by a
        // bucket-mate that synthesized, loaded, and played first, which would
        // stop it staging its own synthesis so its sample never loads. That
        // coupling is not what this test measures (cache pruning versus temp
        // file writes), and cooldown behaviour is covered by its own tests.
        val isolatedBuckets = mapOf(
            UiSoundEffect.IM_RECEIVED to UiSoundCooldownBucket.PRIVATE_IM,
            UiSoundEffect.VIP_FRIEND_IM to UiSoundCooldownBucket.VIP_FRIEND_IM,
            UiSoundEffect.GROUP_CHAT_MESSAGE to UiSoundCooldownBucket.IM_AND_GROUPS,
            UiSoundEffect.CONFERENCE_CHAT_MESSAGE to UiSoundCooldownBucket.PRIVATE_IM,
            UiSoundEffect.CHAT_MESSAGE to UiSoundCooldownBucket.LOCAL_CHAT,
            UiSoundEffect.GROUP_NOTICE to UiSoundCooldownBucket.IM_AND_GROUPS,
            UiSoundEffect.OFFER_RECEIVED to UiSoundCooldownBucket.INVENTORY_AND_COMMERCE,
            UiSoundEffect.MONEY_INCREASE to UiSoundCooldownBucket.DEBIT_ALERT,
            UiSoundEffect.MONEY_DECREASE to UiSoundCooldownBucket.INVENTORY_AND_COMMERCE,
            UiSoundEffect.INVENTORY_UNPACKED to UiSoundCooldownBucket.EVENT_REMINDER,
            UiSoundEffect.TELEPORT to UiSoundCooldownBucket.WORLD_EVENTS,
            UiSoundEffect.SNAPSHOT_SHUTTER to UiSoundCooldownBucket.CAMERA_AND_UI,
            UiSoundEffect.FRIEND_ONLINE to UiSoundCooldownBucket.MCP_APPROVAL,
            UiSoundEffect.FRIEND_OFFLINE to UiSoundCooldownBucket.WORLD_EVENTS,
            UiSoundEffect.RADAR_ALERT to UiSoundCooldownBucket.RADAR_ALERT,
            UiSoundEffect.ALERT to UiSoundCooldownBucket.ALERT,
            UiSoundEffect.KEYWORD_ALERT to UiSoundCooldownBucket.KEYWORD_ALERT,
            UiSoundEffect.HEALTH_REDUCTION to UiSoundCooldownBucket.COMBAT_DAMAGE,
            UiSoundEffect.CHAT_TYPING to UiSoundCooldownBucket.CHAT_TYPING,
        )
        assertEquals(UiSoundEffect.entries.toSet(), isolatedBuckets.keys)
        assertEquals(UiSoundCooldownBucket.entries.toSet(), isolatedBuckets.values.toSet())

        try {
            val startGate = CountDownLatch(1)
            val playResults = ConcurrentHashMap<UiSoundEffect, Boolean>()
            val workers = UiSoundEffect.entries.map { effect ->
                Thread {
                    val _ = startGate.await(5, TimeUnit.SECONDS)
                    playResults[effect] = sounds.play(
                        effect,
                        userInitiated = true,
                        cooldownBucket = isolatedBuckets.getValue(effect),
                    )
                }.apply { start() }
            }
            startGate.countDown()
            for (worker in workers) {
                worker.join(15_000L)
            }

            val allLoaded = loadedLatch.await(30, TimeUnit.SECONDS)
            val loadedNames = pool.loadedPaths.map { File(it).name }
            val missingEffects = UiSoundEffect.entries.filter { effect ->
                loadedNames.none { name -> name.startsWith("${effect.name.lowercase(Locale.US)}_v") }
            }
            val dirListing = dir.listFiles()?.map { it.name }?.sorted().orEmpty()
            assertTrue(
                "All $effectCount concurrent effects must synthesize, rename, and load without losing .tmp files; " +
                    "missing=$missingEffects playResults=$playResults loaded=$loadedNames " +
                    "latchRemaining=${loadedLatch.count} dir=$dirListing",
                allLoaded,
            )
            assertEquals(
                "Every concurrent play() must be accepted for staging; playResults=$playResults",
                UiSoundEffect.entries.associateWith { true },
                playResults.toMap(),
            )
            assertEquals(effectCount, pool.loadedPaths.size)
            for (path in pool.loadedPaths) {
                assertTrue("Loaded WAV file must exist: $path", File(path).isFile)
            }
            for (stale in staleTmpFiles) {
                assertFalse("Stale temp file ${stale.name} should be pruned", stale.exists())
            }
            assertFalse("Stale versioned WAV should be pruned", staleOldWav.exists())
            val remainingTmp = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue("No .tmp files should remain after synthesis, found $remainingTmp", remainingTmp.isEmpty())
        } finally {
            sounds.release()
            scope.cancel()
        }
    }

    @Test
    fun `cooldown buckets isolate GROUP_CHAT from PRIVATE_IM and RADAR_ALERTS from high-priority alerts`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.7f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 10_000L)
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        // Warm up IM_RECEIVED and ALERT samples so subsequent plays hit the immediate SoundPool path.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, cooldownBucket = UiSoundCooldownBucket.IM_AND_GROUPS))
        testScope.advanceUntilIdle()
        assertTrue(sounds.play(UiSoundEffect.ALERT, cooldownBucket = UiSoundCooldownBucket.RADAR_ALERT))
        testScope.advanceUntilIdle()
        assertEquals(2, pool.playCalls.size)

        // Advance past warmup stream durations and cooldowns before testing isolated buckets.
        clock.advance(500L)

        // Same-bucket GROUP_CHAT is throttled within 200ms, while PRIVATE_IM plays immediately.
        assertTrue(
            sounds.play(
                UiSoundEffect.IM_RECEIVED,
                channel = BackgroundNotificationChannel.GROUP_CHAT,
                cooldownBucket = UiSoundCooldownBucket.IM_AND_GROUPS,
            ),
        )
        clock.advance(50L)
        assertFalse(
            sounds.play(
                UiSoundEffect.IM_RECEIVED,
                channel = BackgroundNotificationChannel.GROUP_CHAT,
                cooldownBucket = UiSoundCooldownBucket.IM_AND_GROUPS,
            ),
        )
        assertTrue(
            sounds.play(
                UiSoundEffect.IM_RECEIVED,
                channel = BackgroundNotificationChannel.PRIVATE_IM,
                cooldownBucket = UiSoundCooldownBucket.PRIVATE_IM,
            ),
        )
        testScope.runCurrent()
        assertEquals(4, pool.playCalls.size)

        // Advance past IM stream durations before testing 4 concurrent ALERT-family buckets (<= MAX_UI_STREAMS).
        clock.advance(500L)

        // Same-bucket RADAR_ALERTS is throttled within 250ms, while DEBIT_ALERT, MCP_APPROVAL,
        // and WORLD_ALERTS (ALERT) all play immediately.
        assertTrue(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.RADAR_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.RADAR_ALERT,
            ),
        )
        clock.advance(50L)
        assertFalse(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.RADAR_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.RADAR_ALERT,
            ),
        )
        assertTrue(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.WORLD_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.DEBIT_ALERT,
            ),
        )
        assertTrue(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.MCP_APPROVALS,
                cooldownBucket = UiSoundCooldownBucket.MCP_APPROVAL,
            ),
        )
        testScope.runCurrent()
        // Advance past the 160ms RADAR_ALERT stream duration while staying within its 250ms cooldown.
        clock.advance(120L)
        assertFalse(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.RADAR_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.RADAR_ALERT,
            ),
        )
        assertTrue(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.WORLD_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.ALERT,
            ),
        )
        testScope.runCurrent()
        assertEquals(8, pool.playCalls.size)

        sounds.release()
    }

    @Test
    fun `custom notification tones honor isolated cooldown buckets without cross-channel suppression`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.7f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 20_000L)
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        val toneUris = mapOf(
            BackgroundNotificationChannel.RADAR_ALERTS to "content://tones/radar",
            BackgroundNotificationChannel.WORLD_ALERTS to "content://tones/world",
            BackgroundNotificationChannel.MCP_APPROVALS to "content://tones/mcp",
        )
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { channel -> toneUris[channel] },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        assertTrue(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.RADAR_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.RADAR_ALERT,
            ),
        )
        testScope.advanceUntilIdle()
        assertEquals(1, createdPlayers.size)
        assertEquals("content://tones/radar", createdPlayers.last().preparedUri)

        // Rapid second RADAR_ALERTS tone within 250ms is debounced.
        clock.advance(50L)
        assertFalse(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.RADAR_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.RADAR_ALERT,
            ),
        )

        // DEBIT_ALERT, MCP_APPROVAL, and WORLD_ALERTS custom tones all play immediately within 250ms.
        assertTrue(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.WORLD_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.DEBIT_ALERT,
            ),
        )
        testScope.advanceUntilIdle()
        assertEquals(2, createdPlayers.size)
        assertEquals("content://tones/world", createdPlayers.last().preparedUri)

        assertTrue(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.MCP_APPROVALS,
                cooldownBucket = UiSoundCooldownBucket.MCP_APPROVAL,
            ),
        )
        testScope.advanceUntilIdle()
        assertEquals(3, createdPlayers.size)
        assertEquals("content://tones/mcp", createdPlayers.last().preparedUri)

        assertTrue(
            sounds.play(
                UiSoundEffect.ALERT,
                channel = BackgroundNotificationChannel.WORLD_ALERTS,
                cooldownBucket = UiSoundCooldownBucket.ALERT,
            ),
        )
        testScope.advanceUntilIdle()
        assertEquals(4, createdPlayers.size)
        assertEquals("content://tones/world", createdPlayers.last().preparedUri)

        sounds.release()
    }

    @Test
    fun `stop halts active streams cancels pending loads releases custom tones and clears focus without invalidating policy cache`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
        val clock = FakeClock(nowMs = 30_000L)
        val bridge = FakeSystemAudioBridge()
        val policyGate = SystemAudioPolicyGate(bridge)
        val focusCoordinator = AppAudioFocusCoordinator(bridge)
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = policyGate,
            audioFocusCoordinator = focusCoordinator,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            policyCoordinator = policyCoordinator,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.PRIVATE_IM) "content://tones/im" else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // Start an active SoundPool stream (TELEPORT) plus a pending load (SNAPSHOT_SHUTTER).
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.runCurrent()
        assertEquals(1, pool.loadedSampleIds.size)
        pool.completeLoad(pool.loadedSampleIds[0])
        testScope.runCurrent()
        assertEquals(1, pool.playCalls.size)
        val activeStreamId = pool.playCalls.single().streamId

        assertTrue(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER))
        testScope.runCurrent()
        assertEquals(2, pool.loadedSampleIds.size)
        val pendingSampleId = pool.loadedSampleIds[1]

        // Start an active custom tone (PRIVATE_IM) with a held UI chime focus lease.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
        testScope.runCurrent()
        assertEquals(1, createdPlayers.size)
        val customPlayer = createdPlayers.single()
        assertEquals(1, customPlayer.startCount)
        assertTrue(policyCoordinator.isFocusHeld)
        assertTrue(policyCoordinator.activeLeases > 0)

        // Preempt via stop() (as on voice CONNECTING/CONNECTED or FOREGROUND_RINGTONE).
        sounds.stop()
        testScope.runCurrent()

        assertTrue(activeStreamId in pool.stoppedStreams)
        assertEquals(1, customPlayer.stopCount)
        assertEquals(1, customPlayer.releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(0, policyCoordinator.activeLeases)
        // Policy cache MUST NOT be invalidated during foreground call/ringtone preemption.
        assertEquals(0, bridge.invalidateCachedStateCount)

        // Late SoundPool load completion after stop() must not play.
        pool.completeLoad(pendingSampleId)
        testScope.runCurrent()
        assertEquals(1, pool.playCalls.size)

        // Background transition abandons UI chime focus without invalidating shared OS policy cache.
        sounds.onAppBackgrounded()
        testScope.runCurrent()
        assertEquals(0, bridge.invalidateCachedStateCount)

        sounds.release()
    }

    @Test
    fun `custom tone teardown is idempotent under concurrent completion error backgrounding stop and release`() = withTempDir { dir ->
        fun verifySingleTeardown(teardown: (LocalUiSounds, FakeUiCustomTonePlayer) -> Unit) {
            val dispatcher = StandardTestDispatcher()
            val testScope = TestScope(dispatcher)
            val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
            val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
            val clock = FakeClock(nowMs = 40_000L)
            val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
            val sounds = LocalUiSounds(
                scope = testScope,
                settings = settings,
                cacheDir = dir,
                poolFactory = { pool },
                clockMs = { clock.nowMs },
                ioDispatcher = dispatcher,
                synthesizer = LocalUiSounds::synthesize,
                notificationToneProvider = { "content://tones/im" },
                customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
            )

            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
            testScope.runCurrent()
            val player = createdPlayers.single()
            assertEquals(1, player.startCount)

            teardown(sounds, player)
            testScope.runCurrent()
            assertEquals(1, player.stopCount)
            assertEquals(1, player.releaseCount)

            sounds.release()
            testScope.runCurrent()
            assertEquals(1, player.stopCount)
            assertEquals(1, player.releaseCount)
        }

        // onAppBackgrounded racing with onCompletion and onError
        verifySingleTeardown { sounds, player ->
            sounds.onAppBackgrounded()
            player.simulateCompletion()
            player.simulateError()
        }

        // onCompletion racing with onAppBackgrounded
        verifySingleTeardown { sounds, player ->
            player.simulateCompletion()
            sounds.onAppBackgrounded()
        }

        // stop() racing with onCompletion and onError
        verifySingleTeardown { sounds, player ->
            sounds.stop()
            player.simulateCompletion()
            player.simulateError()
        }

        // release() racing with onCompletion and onError
        verifySingleTeardown { sounds, player ->
            sounds.release()
            player.simulateCompletion()
            player.simulateError()
        }
    }

    @Test
    fun `focus preemption stops active custom tone cancels in-flight load and stops SoundPool streams without redundant abandon`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 50_000L)
        val bridge = FakeSystemAudioBridge()
        val policyGate = SystemAudioPolicyGate(bridge)
        val focusCoordinator = AppAudioFocusCoordinator(bridge)
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = policyGate,
            audioFocusCoordinator = focusCoordinator,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        var onPrepareHook: ((FakeUiCustomTonePlayer, String) -> Unit)? = null
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            policyCoordinator = policyCoordinator,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.PRIVATE_IM) "content://tones/im" else null
            },
            customTonePlayerFactory = {
                FakeUiCustomTonePlayer(onPrepare = { player, uri -> onPrepareHook?.invoke(player, uri) }).also {
                    createdPlayers += it
                }
            },
        )

        // Start a SoundPool stream and a custom MediaPlayer tone concurrently.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
        testScope.runCurrent()
        assertEquals(1, pool.playCalls.size)
        val activeStreamId = pool.playCalls.single().streamId
        assertEquals(1, createdPlayers.size)
        val firstPlayer = createdPlayers.single()
        assertEquals(1, firstPlayer.startCount)
        assertTrue(policyCoordinator.isFocusHeld)
        assertTrue(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(0, bridge.focusAbandonCount)

        // SPOKEN_READOUT focus preempts UI_CHIME: stops both SoundPool stream and custom MediaPlayer tone.
        val spokenOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            focusCoordinator.requestSpokenReadoutFocus(spokenOwner) {},
        )
        testScope.runCurrent()
        assertTrue(activeStreamId in pool.stoppedStreams)
        assertEquals(1, firstPlayer.stopCount)
        assertEquals(1, firstPlayer.releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(0, policyCoordinator.activeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.focusAbandonCount)
        focusCoordinator.abandonSpokenReadoutFocus(spokenOwner)
        testScope.advanceUntilIdle()
        // Cancelled focusReleaseJobs must not double-abandon focus.
        assertEquals(1, bridge.focusAbandonCount)

        // Preemption while customToneLoadJob is in-flight during prepare() aborts start and releases player cleanly.
        clock.advance(500L)
        val tonePreviewOwner = Any()
        onPrepareHook = { _, _ ->
            assertEquals(
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                focusCoordinator.requestTonePreviewFocus(tonePreviewOwner) {},
            )
        }
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
        testScope.runCurrent()
        onPrepareHook = null
        assertEquals(2, createdPlayers.size)
        val abortedPlayer = createdPlayers[1]
        assertEquals(0, abortedPlayer.startCount)
        assertEquals(1, abortedPlayer.stopCount)
        assertEquals(1, abortedPlayer.releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(2, bridge.focusAbandonCount)
        focusCoordinator.abandonTonePreviewFocus(tonePreviewOwner)

        // Voice focus preemption also halts an active custom tone cleanly.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
        testScope.runCurrent()
        assertEquals(3, createdPlayers.size)
        val thirdPlayer = createdPlayers[2]
        assertEquals(1, thirdPlayer.startCount)
        val voiceOwner = Any()
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            focusCoordinator.requestVoiceFocus(voiceOwner) {},
        )
        testScope.runCurrent()
        assertEquals(1, thirdPlayer.stopCount)
        assertEquals(1, thirdPlayer.releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(3, bridge.focusAbandonCount)
        focusCoordinator.abandonVoiceFocus(voiceOwner)

        sounds.release()
    }

    @Test
    fun `external focus loss and noisy disconnect stop active custom tone and SoundPool streams cleanly`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 60_000L)
        val bridge = FakeSystemAudioBridge()
        val policyGate = SystemAudioPolicyGate(bridge)
        val focusCoordinator = AppAudioFocusCoordinator(bridge)
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = policyGate,
            audioFocusCoordinator = focusCoordinator,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            policyCoordinator = policyCoordinator,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.PRIVATE_IM) "content://tones/im" else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // External AUDIOFOCUS_LOSS stops active custom tone and SoundPool stream.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
        testScope.runCurrent()
        val stream1 = pool.playCalls.last().streamId
        val player1 = createdPlayers.last()
        assertEquals(1, player1.startCount)
        assertTrue(bridge.isNoisyReceiverRegistered)

        bridge.dispatchUiChimeFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        testScope.runCurrent()
        assertTrue(stream1 in pool.stoppedStreams)
        assertEquals(1, player1.stopCount)
        assertEquals(1, player1.releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(0, policyCoordinator.activeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, bridge.focusAbandonCount)

        // External AUDIOFOCUS_LOSS_TRANSIENT stops active custom tone cleanly.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
        testScope.runCurrent()
        val player2 = createdPlayers.last()
        assertEquals(1, player2.startCount)
        assertTrue(bridge.isNoisyReceiverRegistered)

        bridge.dispatchUiChimeFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        testScope.runCurrent()
        assertEquals(1, player2.stopCount)
        assertEquals(1, player2.releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(2, bridge.focusAbandonCount)

        // ACTION_AUDIO_BECOMING_NOISY disconnect stops active custom tone and SoundPool stream cleanly.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
        testScope.runCurrent()
        val stream3 = pool.playCalls.last().streamId
        val player3 = createdPlayers.last()
        assertEquals(1, player3.startCount)
        assertTrue(bridge.isNoisyReceiverRegistered)

        bridge.dispatchAudioBecomingNoisy()
        testScope.runCurrent()
        assertTrue(stream3 in pool.stoppedStreams)
        assertEquals(1, player3.stopCount)
        assertEquals(1, player3.releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(0, policyCoordinator.activeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(3, bridge.focusAbandonCount)

        // release() unregisters the stop callback cleanly.
        sounds.release()
        testScope.runCurrent()
        val lease = focusCoordinator.acquireUiChimeLease()
        assertTrue(lease != null)
        bridge.dispatchAudioBecomingNoisy()
        assertFalse(focusCoordinator.isUiChimeFocusHeld)
        focusCoordinator.releaseUiChimeLease(lease!!)
    }

    @Test
    fun `onSystemAudioPolicyChanged stops active chimes and custom tones without invalidating policy cache`() = withTempDir { dir ->
        val blockedTransitions: List<Pair<String, (FakeSystemAudioBridge) -> Unit>> = listOf(
            "silent" to { it.currentRingerMode = AudioManager.RINGER_MODE_SILENT },
            "vibrate" to { it.currentRingerMode = AudioManager.RINGER_MODE_VIBRATE },
            "dnd" to { it.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE },
            "in_call" to { it.currentAudioMode = AudioManager.MODE_IN_CALL },
        )

        for ((label, applyBlock) in blockedTransitions) {
            val dispatcher = StandardTestDispatcher()
            val testScope = TestScope(dispatcher)
            val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
            val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
            val clock = FakeClock(nowMs = 50_000L)
            val bridge = FakeSystemAudioBridge()
            val policyGate = SystemAudioPolicyGate(bridge)
            val focusCoordinator = AppAudioFocusCoordinator(bridge)
            val policyCoordinator = UiAudioPolicyCoordinator(
                policyGate = policyGate,
                audioFocusCoordinator = focusCoordinator,
                isAppInForeground = { true },
                isVoiceActive = { false },
            )
            val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
            val sounds = LocalUiSounds(
                scope = testScope,
                settings = settings,
                cacheDir = dir,
                poolFactory = { pool },
                clockMs = { clock.nowMs },
                ioDispatcher = dispatcher,
                synthesizer = LocalUiSounds::synthesize,
                policyCoordinator = policyCoordinator,
                notificationToneProvider = { channel ->
                    if (channel == BackgroundNotificationChannel.PRIVATE_IM) "content://tones/im-$label" else null
                },
                customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
            )

            // Start an active SoundPool stream plus a pending load and an active custom tone.
            assertTrue(sounds.play(UiSoundEffect.TELEPORT))
            testScope.runCurrent()
            pool.completeLoad(pool.loadedSampleIds[0])
            testScope.runCurrent()
            val activeStreamId = pool.playCalls.single().streamId

            assertTrue(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER))
            testScope.runCurrent()
            val pendingSampleId = pool.loadedSampleIds[1]

            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM))
            testScope.runCurrent()
            val customPlayer = createdPlayers.single()
            assertEquals(1, customPlayer.startCount)
            assertTrue(policyCoordinator.isFocusHeld)
            assertTrue(policyCoordinator.activeLeases > 0)

            // Toggling Android touch sound effects off must NOT interrupt active custom chimes or streams.
            bridge.soundEffectsOn = false
            sounds.onSystemAudioPolicyChanged()
            testScope.runCurrent()
            assertTrue("touch sound toggle must not stop stream for $label", pool.stoppedStreams.isEmpty())
            assertEquals(0, customPlayer.stopCount)
            assertEquals(0, customPlayer.releaseCount)
            assertTrue(policyCoordinator.isFocusHeld)

            // Transition to blocked OS policy stops streams, pending loads, and custom tones without cache invalidation.
            applyBlock(bridge)
            sounds.onSystemAudioPolicyChanged()
            testScope.runCurrent()
            assertTrue("active stream should stop on $label", activeStreamId in pool.stoppedStreams)
            assertEquals(1, customPlayer.stopCount)
            assertEquals(1, customPlayer.releaseCount)
            assertFalse(policyCoordinator.isFocusHeld)
            assertEquals(0, policyCoordinator.activeLeases)
            assertEquals(1, bridge.focusAbandonCount)
            assertEquals(0, bridge.invalidateCachedStateCount)

            // Pending load completing after policy stop must not play.
            pool.completeLoad(pendingSampleId)
            testScope.runCurrent()
            assertEquals(1, pool.playCalls.size)

            // Repeat policy callback while idle must remain idempotent.
            sounds.onSystemAudioPolicyChanged()
            testScope.runCurrent()
            assertEquals(1, customPlayer.stopCount)
            assertEquals(1, customPlayer.releaseCount)
            assertEquals(1, bridge.focusAbandonCount)
            assertEquals(0, bridge.invalidateCachedStateCount)

            sounds.release()
        }
    }

    @Test
    fun `VIP_FRIEND_IM custom tone and procedural fallback bypass OS DND while still respecting Silent channel, ringer Silent-Vibrate, and active calls`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 60_000L)
        val bridge = FakeSystemAudioBridge()
        val policyGate = SystemAudioPolicyGate(bridge)
        val focusCoordinator = AppAudioFocusCoordinator(bridge)
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = policyGate,
            audioFocusCoordinator = focusCoordinator,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        var vipToneUri: String? = "content://tones/vip-chime"
        var privateImToneUri: String? = Prefs.NOTIFICATION_TONE_SILENT
        var failNextCustomTone = false
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            policyCoordinator = policyCoordinator,
            notificationToneProvider = { channel ->
                when (channel) {
                    BackgroundNotificationChannel.VIP_FRIEND_IM -> vipToneUri
                    BackgroundNotificationChannel.PRIVATE_IM -> privateImToneUri
                    else -> null
                }
            },
            customTonePlayerFactory = {
                FakeUiCustomTonePlayer(
                    throwOnPrepare = if (failNextCustomTone) IllegalStateException("broken tone") else null,
                ).also { createdPlayers += it }
            },
        )

        // Under Android OS DND, non-VIP IM is blocked while VIP_FRIEND_IM custom tone plays even though PRIVATE_IM is Silent.
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM, bypassDnd = false))
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        testScope.runCurrent()
        assertEquals(1, createdPlayers.size)
        assertEquals("content://tones/vip-chime", createdPlayers[0].preparedUri)
        assertEquals(1, createdPlayers[0].startCount)

        // Repeating OS DND policy callback must NOT interrupt an active bypassDnd custom tone.
        sounds.onSystemAudioPolicyChanged()
        assertEquals(0, createdPlayers[0].stopCount)
        assertEquals(0, createdPlayers[0].releaseCount)

        // Switching to OS Silent ringer mode immediately stops the active VIP custom tone.
        bridge.currentRingerMode = AudioManager.RINGER_MODE_SILENT
        sounds.onSystemAudioPolicyChanged()
        testScope.runCurrent()
        assertEquals(1, createdPlayers[0].stopCount)
        assertEquals(1, createdPlayers[0].releaseCount)

        // Silent/Vibrate ringer and active call modes block VIP bypassDnd playback.
        clock.advance(5_000L)
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        bridge.currentRingerMode = AudioManager.RINGER_MODE_VIBRATE
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        bridge.currentRingerMode = AudioManager.RINGER_MODE_NORMAL
        bridge.currentAudioMode = AudioManager.MODE_IN_CALL
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        bridge.currentAudioMode = AudioManager.MODE_NORMAL

        // When VIP_FRIEND_IM is explicitly set to Silent, it stays silent (neither custom tone nor procedural fallback plays).
        vipToneUri = Prefs.NOTIFICATION_TONE_SILENT
        privateImToneUri = "content://tones/private-im"
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        testScope.runCurrent()
        assertEquals(1, createdPlayers.size)
        assertEquals(0, pool.playCalls.size)

        // When VIP custom tone fails to prepare under OS DND, procedural fallback still plays with bypassDnd = true.
        clock.advance(5_000L)
        vipToneUri = "content://tones/broken-vip"
        failNextCustomTone = true
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        testScope.advanceUntilIdle()
        assertEquals(1, pool.playCalls.size)

        sounds.release()
    }

    @Test
    fun `onSystemAudioPolicyChanged selectively stops non-bypass streams, pending effects, and leases on DND while preserving VIP playback`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
        val clock = FakeClock(nowMs = 70_000L)
        val bridge = FakeSystemAudioBridge()
        val policyGate = SystemAudioPolicyGate(bridge)
        val focusCoordinator = AppAudioFocusCoordinator(bridge)
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = policyGate,
            audioFocusCoordinator = focusCoordinator,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            policyCoordinator = policyCoordinator,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.VIP_FRIEND_IM) "content://tones/vip-im" else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // Start active VIP and non-bypass SoundPool streams, pending VIP and non-bypass effects, and an active VIP custom tone.
        assertTrue(sounds.play(UiSoundEffect.ALERT, bypassDnd = true))
        testScope.runCurrent()
        pool.completeLoad(pool.loadedSampleIds[0])
        testScope.runCurrent()
        val vipStreamId = pool.playCalls[0].streamId

        assertTrue(sounds.play(UiSoundEffect.TELEPORT, bypassDnd = false))
        testScope.runCurrent()
        pool.completeLoad(pool.loadedSampleIds[1])
        testScope.runCurrent()
        val nonBypassStreamId = pool.playCalls[1].streamId

        assertTrue(sounds.play(UiSoundEffect.KEYWORD_ALERT, bypassDnd = true))
        testScope.runCurrent()
        val pendingVipSampleId = pool.loadedSampleIds[2]

        assertTrue(sounds.play(UiSoundEffect.SNAPSHOT_SHUTTER, bypassDnd = false))
        testScope.runCurrent()
        val pendingNonBypassSampleId = pool.loadedSampleIds[3]

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        testScope.runCurrent()
        val vipCustomPlayer = createdPlayers.single()
        assertEquals(1, vipCustomPlayer.startCount)
        assertTrue(policyCoordinator.isFocusHeld)
        assertEquals(3, policyCoordinator.activeLeases)
        assertEquals(0, bridge.focusAbandonCount)

        // Entering OS DND stops only the non-bypass stream, pending effect, and lease while preserving all VIP playback.
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        sounds.onSystemAudioPolicyChanged()
        testScope.runCurrent()

        assertTrue(nonBypassStreamId in pool.stoppedStreams)
        assertFalse(vipStreamId in pool.stoppedStreams)
        assertEquals(0, vipCustomPlayer.stopCount)
        assertEquals(0, vipCustomPlayer.releaseCount)
        assertTrue(policyCoordinator.isFocusHeld)
        assertEquals(2, policyCoordinator.activeLeases)
        assertEquals(0, bridge.focusAbandonCount)
        assertEquals(0, bridge.invalidateCachedStateCount)

        // Completing pending loads after DND entry drops the non-bypass effect but still plays the pending VIP effect.
        pool.completeLoad(pendingNonBypassSampleId)
        testScope.runCurrent()
        assertEquals(2, pool.playCalls.size)

        pool.completeLoad(pendingVipSampleId)
        testScope.runCurrent()
        assertEquals(3, pool.playCalls.size)
        assertEquals(pendingVipSampleId, pool.playCalls[2].sampleId)
        assertEquals(3, policyCoordinator.activeLeases)

        // Completing VIP custom tone and letting VIP SoundPool streams finish releases focus cleanly.
        vipCustomPlayer.simulateCompletion()
        testScope.runCurrent()
        assertEquals(2, policyCoordinator.activeLeases)
        testScope.advanceUntilIdle()
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(0, policyCoordinator.activeLeases)
        assertEquals(1, bridge.focusAbandonCount)

        sounds.release()
    }

    @Test
    fun `onSystemAudioPolicyChanged cancels queued and in-flight non-bypass custom tones on DND while preserving active VIP stream`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 80_000L)
        val bridge = FakeSystemAudioBridge()
        val policyGate = SystemAudioPolicyGate(bridge)
        val focusCoordinator = AppAudioFocusCoordinator(bridge)
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = policyGate,
            audioFocusCoordinator = focusCoordinator,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        lateinit var sounds: LocalUiSounds
        var enterDndDuringPrepare = true
        sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            policyCoordinator = policyCoordinator,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.PRIVATE_IM) "content://tones/non-bypass-im" else null
            },
            customTonePlayerFactory = {
                FakeUiCustomTonePlayer(
                    onPrepare = { _, _ ->
                        if (enterDndDuringPrepare) {
                            enterDndDuringPrepare = false
                            bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
                            sounds.onSystemAudioPolicyChanged()
                        }
                    },
                ).also { createdPlayers += it }
            },
        )

        // Start an active VIP SoundPool stream.
        assertTrue(sounds.play(UiSoundEffect.ALERT, bypassDnd = true))
        testScope.runCurrent()
        val vipStreamId = pool.playCalls.single().streamId
        assertEquals(1, policyCoordinator.activeLeases)

        // Start a non-bypass custom tone that hits a DND transition mid-prepare().
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM, bypassDnd = false))
        testScope.runCurrent()

        val abortedPlayer = createdPlayers.single()
        assertEquals(0, abortedPlayer.startCount)
        assertEquals(1, abortedPlayer.stopCount)
        assertEquals(1, abortedPlayer.releaseCount)
        assertEquals(1, pool.playCalls.size)
        assertFalse(vipStreamId in pool.stoppedStreams)
        assertTrue(policyCoordinator.isFocusHeld)
        assertEquals(1, policyCoordinator.activeLeases)
        assertEquals(0, bridge.focusAbandonCount)

        // Also verify a queued (not yet started) non-bypass custom tone load is canceled on DND without touching VIP playback.
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL
        clock.advance(5_000L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.PRIVATE_IM, bypassDnd = false))
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        sounds.onSystemAudioPolicyChanged()
        testScope.runCurrent()

        assertEquals(1, createdPlayers.size)
        assertFalse(vipStreamId in pool.stoppedStreams)
        assertTrue(policyCoordinator.isFocusHeld)
        assertEquals(1, policyCoordinator.activeLeases)
        assertEquals(0, bridge.focusAbandonCount)

        sounds.release()
    }

    @Test
    fun `onSystemAudioPolicyChanged clears queued pendingInteractions on DND even when only VIP playback is active`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(
            AudioSettings(
                masterVolume = 1.0f,
                uiSoundsVolume = 0.8f,
                uiInteractionSoundsOn = true,
            ),
        )
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
        val clock = FakeClock(nowMs = 90_000L)
        val bridge = FakeSystemAudioBridge()
        val policyGate = SystemAudioPolicyGate(bridge)
        val focusCoordinator = AppAudioFocusCoordinator(bridge)
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = policyGate,
            audioFocusCoordinator = focusCoordinator,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            policyCoordinator = policyCoordinator,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.VIP_FRIEND_IM) "content://tones/vip-im" else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // Start only a VIP custom tone plus a queued interaction cue awaiting SoundPool load completion.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        testScope.runCurrent()
        val vipPlayer = createdPlayers.single()
        assertEquals(1, vipPlayer.startCount)
        assertEquals(1, policyCoordinator.activeLeases)

        sounds.playInteraction(UiInteractionSound.BUTTON_TAP, NavChrome.PIP_BOY, userInitiated = false)
        testScope.runCurrent()
        val interactionSampleId = pool.loadedSampleIds.single()

        // Entering DND preserves the VIP custom tone while clearing pendingInteractions.
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        sounds.onSystemAudioPolicyChanged()
        assertEquals(0, vipPlayer.stopCount)
        assertEquals(0, vipPlayer.releaseCount)
        assertTrue(policyCoordinator.isFocusHeld)
        assertEquals(1, policyCoordinator.activeLeases)

        // Even after DND is lifted, completing the stale interaction sample load must not play the cleared cue.
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL
        pool.completeLoad(interactionSampleId)
        assertTrue(pool.playCalls.isEmpty())

        sounds.release()
    }

    @Test
    fun `trimMemory and reclaimCachedWavs safely clear WAV cache and re-synthesize cleanly on next play`() {
        val tempDir = Files.createTempDirectory("local-ui-sounds-trim").toFile()
        try {
            val dispatcher = StandardTestDispatcher()
            val testScope = TestScope(dispatcher)
            var nowMs = 1_000L
            val createdPools = mutableListOf<FakeUiSoundPoolHandle>()
            val settings = MutableStateFlow(AudioSettings())
            val sounds = LocalUiSounds(
                scope = testScope,
                settings = settings,
                cacheDir = tempDir,
                poolFactory = { FakeUiSoundPoolHandle().also { createdPools += it } },
                clockMs = { nowMs },
                ioDispatcher = dispatcher,
            )

            // Play a sound so its WAV is synthesized and loaded into the SoundPool.
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true))
            testScope.advanceUntilIdle()
            assertEquals(1, createdPools.size)
            assertEquals(1, createdPools[0].playCalls.size)
            assertTrue("Expected synthesized WAV bytes > 0", sounds.cachedWavBytesUsed() > 0L)

            // Populate in-memory interaction PCM cache.
            val _ = sounds.getOrSynthesizeInteractionPcm(UiInteractionSound.BUTTON_TAP, UiAudioProfile.entries.first())
            assertTrue(sounds.interactionCueCacheSize() > 0)

            // Advance clock past stream end so pool is idle, then run normal trimMemory:
            // clears cueCache immediately and serializes idle pool release onto audioWorkQueue,
            // preserving WAV files on disk.
            nowMs += 5_000L
            sounds.trimMemory(aggressive = false)
            assertEquals(0, sounds.interactionCueCacheSize())
            assertEquals(
                "trimMemory() must not call SoundPool.release() synchronously on caller thread",
                0,
                createdPools[0].releaseCount.get(),
            )
            testScope.runCurrent()
            assertEquals(1, createdPools[0].releaseCount.get())
            assertTrue("Normal trim must keep cached WAVs on disk", sounds.cachedWavBytesUsed() > 0L)

            // Aggressive trimMemory releases idle pool and clears cached WAVs on ioDispatcher.
            sounds.trimMemory(aggressive = true)
            testScope.advanceUntilIdle()
            assertEquals(0L, sounds.cachedWavBytesUsed())

            // Subsequent playback must cleanly create a fresh SoundPool, re-synthesize WAV, and play.
            nowMs += 5_000L
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true))
            testScope.advanceUntilIdle()
            assertEquals(2, createdPools.size)
            assertEquals(1, createdPools[1].playCalls.size)
            assertTrue("Re-synthesized WAV must be recreated", sounds.cachedWavBytesUsed() > 0L)

            // Contributor reclamation clears WAVs and schedules SoundPool reset on audioWorkQueue,
            // and next play still succeeds.
            val bytesBeforeReclaim = sounds.cachedWavBytesUsed()
            val purged = sounds.reclaimCachedWavs(bytesBeforeReclaim)
            assertEquals(1, purged.filesRemoved)
            assertEquals(bytesBeforeReclaim, purged.bytesFreed)
            assertEquals(0L, sounds.cachedWavBytesUsed())
            assertEquals(
                "reclaimCachedWavs() must not call SoundPool.release() synchronously on caller thread",
                0,
                createdPools[1].releaseCount.get(),
            )
            testScope.runCurrent()
            assertEquals(1, createdPools[1].releaseCount.get())

            nowMs += 5_000L
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, userInitiated = true))
            testScope.advanceUntilIdle()
            assertEquals(3, createdPools.size)
            assertEquals(1, createdPools[2].playCalls.size)

            sounds.release()
            testScope.runCurrent()
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `reclaimCachedWavs during active playback serializes pool stop and release without disrupting custom tone`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(
            AudioSettings(
                masterVolume = 1.0f,
                uiSoundsVolume = 0.8f,
                uiInteractionSoundsOn = true,
            ),
        )
        val createdPools = mutableListOf<FakeUiSoundPoolHandle>()
        val createdPlayers = mutableListOf<FakeUiCustomTonePlayer>()
        val clock = FakeClock(nowMs = 150_000L)
        val bridge = FakeSystemAudioBridge()
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = policyCoordinator,
            poolFactory = { FakeUiSoundPoolHandle(autoCompleteOnLoad = true).also { createdPools += it } },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { channel ->
                if (channel == BackgroundNotificationChannel.VIP_FRIEND_IM) "content://tones/vip-im" else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // Start a custom MediaPlayer tone so it holds its own focus lease.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, channel = BackgroundNotificationChannel.VIP_FRIEND_IM, bypassDnd = true))
        testScope.runCurrent()
        val customPlayer = createdPlayers.single()
        assertEquals(1, customPlayer.startCount)
        assertEquals(1, policyCoordinator.activeLeases)

        // Start an active SoundPool stream (with a pending focus release job) and keep it active.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT, userInitiated = true))
        testScope.runCurrent()
        val firstPool = createdPools.single()
        assertEquals(1, firstPool.playCalls.size)
        val activeStreamId = firstPool.playCalls.single().streamId
        assertEquals(2, policyCoordinator.activeLeases)
        assertTrue(sounds.cachedWavBytesUsed() > 0L)

        // Enqueue a second ready-sample SoundPool play (in-flight on audioWorkQueue, not yet executed)
        // without advancing the clock past TELEPORT's 420 ms duration so activeStreamId remains active.
        val focusRequestsBeforeQueuedPlay = bridge.focusRequestCount
        sounds.playPreview(UiSoundEffect.TELEPORT)

        // Reclaim cached WAVs while the first stream is active and the second play is queued in-flight.
        val bytesBeforeReclaim = sounds.cachedWavBytesUsed()
        val purged = sounds.reclaimCachedWavs(bytesBeforeReclaim)
        assertEquals(1, purged.filesRemoved)
        assertEquals(bytesBeforeReclaim, purged.bytesFreed)
        assertEquals(0L, sounds.cachedWavBytesUsed())

        // Neither SoundPool.stop() nor SoundPool.release() may run synchronously on the caller thread.
        assertTrue("reclaimCachedWavs() must not call SoundPool.stop() synchronously", firstPool.stoppedStreams.isEmpty())
        assertEquals("reclaimCachedWavs() must not call SoundPool.release() synchronously", 0, firstPool.releaseCount.get())

        // Drain audioWorkQueue: queued in-flight play is invalidated, active stream is stopped,
        // pool is released, and only the SoundPool focus lease is released.
        testScope.runCurrent()
        assertEquals(
            "In-flight SoundPool play queued before reclaimCachedWavs() must be invalidated",
            1,
            firstPool.playCalls.size,
        )
        assertEquals(
            "Invalidated in-flight play must not acquire focus",
            focusRequestsBeforeQueuedPlay,
            bridge.focusRequestCount,
        )
        assertEquals(listOf(activeStreamId), firstPool.stoppedStreams)
        assertEquals(1, firstPool.releaseCount.get())

        // Custom MediaPlayer tone must remain undisturbed with its focus lease intact.
        assertEquals(0, customPlayer.stopCount)
        assertEquals(0, customPlayer.releaseCount)
        assertTrue(policyCoordinator.isFocusHeld)
        assertEquals(1, policyCoordinator.activeLeases)
        assertEquals(0, bridge.focusAbandonCount)

        // Subsequent SoundPool playback cleanly recreates a new pool and plays.
        clock.advance(500L)
        assertTrue(sounds.play(UiSoundEffect.TELEPORT, userInitiated = true))
        testScope.runCurrent()
        assertEquals(2, createdPools.size)
        assertEquals(1, createdPools[1].playCalls.size)

        sounds.release()
        testScope.advanceUntilIdle()
    }

    @Test
    fun `defers latest cold-start UI chime or interaction cue and replays when cache warms within window`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val pendingRefreshTasks = ArrayList<Runnable>()
        val policyBridge = SystemAudioPolicyGate.AndroidPolicyBridge(
            audioModeProvider = { AudioManager.MODE_NORMAL },
            ringerModeProvider = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilterProvider = { NotificationManager.INTERRUPTION_FILTER_ALL },
            soundEffectsEnabledProvider = { true },
            clockMs = { testScope.testScheduler.currentTime },
            ttlMs = 2_000L,
            refreshExecutor = Executor { runnable ->
                val _ = pendingRefreshTasks.add(runnable)
            },
            sdkInt = Build.VERSION_CODES.S,
        )
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val focusBridge = FakeSystemAudioBridge()
        val focusCoordinator = AppAudioFocusCoordinator(focusBridge)
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = policyGate,
            audioFocusCoordinator = focusCoordinator,
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val playedEffects = mutableListOf<UiSoundEffect>()
        val playedInteractions = mutableListOf<Int>()
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = MutableStateFlow(
                AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f, uiInteractionSoundsOn = true),
            ),
            cacheDir = dir,
            policyCoordinator = policyCoordinator,
            clockMs = { testScope.testScheduler.currentTime },
            ioDispatcher = dispatcher,
            eventSink = { effect, _ -> playedEffects += effect },
            interactionSink = { pcm, _ -> playedInteractions += pcm.size },
        )

        // While policy cache is cold, buffer at most one latest cue (interaction replaces earlier chime).
        assertFalse(policyGate.policyState.value.isCacheWarm)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        sounds.playInteraction(UiInteractionSound.BUTTON_TAP, NavChrome.PIP_BOY)
        testScope.runCurrent()

        assertTrue(playedEffects.isEmpty())
        assertTrue(playedInteractions.isEmpty())
        assertEquals(1, pendingRefreshTasks.size)

        // Warmup completes within the bounded window -> only the latest interaction replays.
        testScope.advanceTimeBy(100L)
        pendingRefreshTasks.removeAt(0).run()
        testScope.runCurrent()

        assertTrue(playedEffects.isEmpty())
        assertEquals(1, playedInteractions.size)

        // Invalidate cache (not observing -> stays cold), trigger a chime, then warm up -> chime replays.
        policyGate.invalidateCachedState()
        assertFalse(policyGate.policyState.value.isCacheWarm)
        assertTrue(sounds.play(UiSoundEffect.TELEPORT, userInitiated = true))
        testScope.runCurrent()
        assertTrue(playedEffects.isEmpty())
        assertEquals(1, pendingRefreshTasks.size)

        pendingRefreshTasks.removeAt(0).run()
        testScope.runCurrent()
        assertEquals(listOf(UiSoundEffect.TELEPORT), playedEffects)

        sounds.release()
    }

    @Test
    fun `cold replay remains invalidatable during tone lookup and never opens a new window`() = withTempDir { dir ->
        for (scenario in listOf("stop", "replace", "cold again", "expired")) {
            val dispatcher = StandardTestDispatcher()
            val testScope = TestScope(dispatcher)
            val tasks = ArrayList<Runnable>()
            val policyGate = SystemAudioPolicyGate(
                SystemAudioPolicyGate.AndroidPolicyBridge(
                    audioModeProvider = { AudioManager.MODE_NORMAL },
                    ringerModeProvider = { AudioManager.RINGER_MODE_NORMAL },
                    interruptionFilterProvider = { NotificationManager.INTERRUPTION_FILTER_ALL },
                    soundEffectsEnabledProvider = { true },
                    clockMs = { testScope.testScheduler.currentTime },
                    ttlMs = 2_000L,
                    refreshExecutor = Executor { runnable ->
                        val _ = tasks.add(runnable)
                    },
                    sdkInt = Build.VERSION_CODES.S,
                ),
            )
            val coordinator = UiAudioPolicyCoordinator(
                policyGate = policyGate,
                audioFocusCoordinator = AppAudioFocusCoordinator(FakeSystemAudioBridge()),
                isAppInForeground = { true },
                isVoiceActive = { false },
            )
            val effects = mutableListOf<UiSoundEffect>()
            var lookups = 0
            var elapsedOffsetMs = 0L
            lateinit var sounds: LocalUiSounds
            sounds = LocalUiSounds(
                scope = testScope,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)),
                cacheDir = dir,
                policyCoordinator = coordinator,
                clockMs = { testScope.testScheduler.currentTime + elapsedOffsetMs },
                ioDispatcher = dispatcher,
                eventSink = { effect, _ -> effects += effect },
                notificationToneProvider = {
                    lookups++
                    if (lookups == 2) {
                        when (scenario) {
                            "stop" -> sounds.stop()

                            "replace" -> {
                                val _ = sounds.play(UiSoundEffect.TELEPORT, userInitiated = true)
                            }

                            "cold again" -> policyGate.invalidateCachedState()

                            "expired" -> elapsedOffsetMs = LocalUiSounds.DEFAULT_COLD_START_REPLAY_WINDOW_MS + 1L
                        }
                    }
                    null
                },
            )
            try {
                assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
                testScope.runCurrent()
                assertEquals(1, tasks.size)
                testScope.advanceTimeBy(100L)
                tasks.removeAt(0).run()
                testScope.runCurrent()
                // A second policy refresh may happen, but the old cue must not replay again.
                for (task in tasks.toList()) task.run()
                testScope.runCurrent()
                assertEquals(scenario, 2, lookups)
                assertEquals(
                    scenario,
                    if (scenario == "replace") listOf(UiSoundEffect.TELEPORT) else emptyList<UiSoundEffect>(),
                    effects,
                )
            } finally {
                sounds.release()
                testScope.runCurrent()
            }
        }
    }

    @Test
    fun `cancels deferred cold-start cue on timeout background stop voice focus or blocked OS policy`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)

        fun createColdSounds(
            ringerMode: () -> Int = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilter: () -> Int = { NotificationManager.INTERRUPTION_FILTER_ALL },
            audioMode: () -> Int = { AudioManager.MODE_NORMAL },
            soundEffects: () -> Boolean = { true },
            inForeground: () -> Boolean = { true },
        ): Triple<ArrayList<Runnable>, MutableList<UiSoundEffect>, Triple<AppAudioFocusCoordinator, LocalUiSounds, MutableList<Int>>> {
            val tasks = ArrayList<Runnable>()
            val policyBridge = SystemAudioPolicyGate.AndroidPolicyBridge(
                audioModeProvider = audioMode,
                ringerModeProvider = ringerMode,
                interruptionFilterProvider = interruptionFilter,
                soundEffectsEnabledProvider = soundEffects,
                clockMs = { testScope.testScheduler.currentTime },
                ttlMs = 2_000L,
                refreshExecutor = Executor { runnable ->
                    val _ = tasks.add(runnable)
                },
                sdkInt = Build.VERSION_CODES.S,
            )
            val focusCoordinator = AppAudioFocusCoordinator(FakeSystemAudioBridge())
            val policyCoordinator = UiAudioPolicyCoordinator(
                policyGate = SystemAudioPolicyGate(policyBridge),
                audioFocusCoordinator = focusCoordinator,
                isAppInForeground = inForeground,
                isVoiceActive = { false },
            )
            val playedEffects = mutableListOf<UiSoundEffect>()
            val playedInteractions = mutableListOf<Int>()
            val sounds = LocalUiSounds(
                scope = testScope,
                settings = MutableStateFlow(
                    AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f, uiInteractionSoundsOn = true),
                ),
                cacheDir = dir,
                policyCoordinator = policyCoordinator,
                clockMs = { testScope.testScheduler.currentTime },
                ioDispatcher = dispatcher,
                eventSink = { effect, _ -> playedEffects += effect },
                interactionSink = { pcm, _ -> playedInteractions += pcm.size },
            )
            return Triple(tasks, playedEffects, Triple(focusCoordinator, sounds, playedInteractions))
        }

        // 1. OS warms up to Silent, Vibrate, DND, or Call mode -> suppressed.
        for ((ringer, filter, mode) in listOf(
            Triple(AudioManager.RINGER_MODE_SILENT, NotificationManager.INTERRUPTION_FILTER_ALL, AudioManager.MODE_NORMAL),
            Triple(AudioManager.RINGER_MODE_VIBRATE, NotificationManager.INTERRUPTION_FILTER_ALL, AudioManager.MODE_NORMAL),
            Triple(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_PRIORITY, AudioManager.MODE_NORMAL),
            Triple(AudioManager.RINGER_MODE_NORMAL, NotificationManager.INTERRUPTION_FILTER_ALL, AudioManager.MODE_IN_CALL),
        )) {
            val (tasks, effects, triple) = createColdSounds(
                ringerMode = { ringer },
                interruptionFilter = { filter },
                audioMode = { mode },
            )
            val sounds = triple.second
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
            testScope.runCurrent()
            tasks.removeAt(0).run()
            testScope.runCurrent()
            assertTrue(effects.isEmpty())
            sounds.release()
        }

        // 2. Passive interaction deferred while cold is suppressed when OS warms with soundEffectsEnabled = false.
        run {
            val (tasks, _, triple) = createColdSounds(soundEffects = { false })
            val sounds = triple.second
            val interactions = triple.third
            sounds.playInteraction(UiInteractionSound.BUTTON_TAP, NavChrome.PIP_BOY, userInitiated = false)
            testScope.runCurrent()
            tasks.removeAt(0).run()
            testScope.runCurrent()
            assertTrue(interactions.isEmpty())
            sounds.release()
        }

        // 3. Replay window expires before warmup -> suppressed.
        run {
            val (tasks, effects, triple) = createColdSounds()
            val sounds = triple.second
            assertTrue(sounds.play(UiSoundEffect.ALERT))
            testScope.advanceTimeBy(LocalUiSounds.DEFAULT_COLD_START_REPLAY_WINDOW_MS + 10L)
            testScope.runCurrent()
            tasks.removeAt(0).run()
            testScope.runCurrent()
            assertTrue(effects.isEmpty())
            sounds.release()
        }

        // 4. App backgrounds before warmup -> canceled immediately.
        run {
            var inForeground = true
            val (tasks, effects, triple) = createColdSounds(inForeground = { inForeground })
            val sounds = triple.second
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
            testScope.runCurrent()
            inForeground = false
            sounds.onAppBackgrounded()
            tasks.removeAt(0).run()
            testScope.runCurrent()
            assertTrue(effects.isEmpty())
            sounds.release()
        }

        // 5. Voice focus activates (and even abandons) before warmup -> canceled immediately.
        run {
            val (tasks, effects, triple) = createColdSounds()
            val focusCoordinator = triple.first
            val sounds = triple.second
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
            testScope.runCurrent()
            val voiceOwner = Any()
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, focusCoordinator.requestVoiceFocus(voiceOwner) {})
            testScope.runCurrent()
            focusCoordinator.abandonVoiceFocus(voiceOwner)
            tasks.removeAt(0).run()
            testScope.runCurrent()
            assertTrue(effects.isEmpty())
            sounds.release()
        }
    }

    @Test
    fun `play, playPreview, onLoadComplete, stop, and onAppBackgrounded execute zero audio focus or noisy receiver IPC on caller thread`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
        val clock = FakeClock(nowMs = 100_000L)
        val bridge = FakeSystemAudioBridge()
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = policyCoordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        // 1) First-load onLoadComplete must NOT call focus acquisition or SoundPool.play on the callback thread.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.runCurrent()
        assertEquals(1, pool.loadedSampleIds.size)
        assertEquals(0, bridge.focusRequestCount)
        assertEquals(0, pool.playCalls.size)

        pool.completeLoad(pool.loadedSampleIds[0], status = 0)
        assertEquals("onLoadComplete must not run focus IPC synchronously on callback thread", 0, bridge.focusRequestCount)
        assertEquals("onLoadComplete must not run SoundPool.play synchronously on callback thread", 0, pool.playCalls.size)
        assertFalse("onLoadComplete must not register noisy receiver synchronously", bridge.isNoisyReceiverRegistered)

        testScope.runCurrent()
        assertEquals(1, bridge.focusRequestCount)
        assertEquals(1, pool.playCalls.size)
        assertTrue(bridge.isNoisyReceiverRegistered)

        // 2) stop() must invalidate synchronously without running focus abandon IPC on caller thread.
        sounds.stop()
        assertEquals("stop() must not run focus abandon IPC synchronously on caller thread", 0, bridge.focusAbandonCount)
        assertTrue("stop() must not unregister noisy receiver synchronously on caller thread", bridge.isNoisyReceiverRegistered)
        testScope.runCurrent()
        assertEquals(1, bridge.focusAbandonCount)
        assertFalse(bridge.isNoisyReceiverRegistered)
        assertEquals(1, pool.stoppedStreams.size)

        // 3) Ready-sample playPreview() must NOT run focus IPC or SoundPool.play synchronously on caller thread.
        clock.advance(500L)
        sounds.playPreview(UiSoundEffect.TELEPORT)
        assertEquals("playPreview() must not run focus IPC synchronously on caller thread", 1, bridge.focusRequestCount)
        assertEquals("playPreview() must not run SoundPool.play synchronously on caller thread", 1, pool.playCalls.size)
        testScope.runCurrent()
        assertEquals(2, bridge.focusRequestCount)
        assertEquals(2, pool.playCalls.size)

        // 4) onAppBackgrounded() must NOT run focus abandon IPC synchronously on caller thread,
        // and must leave the shared observer-owned policy cache intact.
        sounds.onAppBackgrounded()
        assertEquals("onAppBackgrounded() must not run focus abandon IPC synchronously", 1, bridge.focusAbandonCount)
        assertEquals("onAppBackgrounded() must not invalidate shared policy cache", 0, bridge.invalidateCachedStateCount)
        testScope.runCurrent()
        assertEquals(2, bridge.focusAbandonCount)
        assertEquals(0, bridge.invalidateCachedStateCount)
        assertFalse(bridge.isNoisyReceiverRegistered)

        sounds.release()
        testScope.runCurrent()
    }

    @Test
    fun `rapid play and onAppBackgrounded preserves FIFO order and never leaks focus leases or orphan streams`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterVolume = 1.0f, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 200_000L)
        val bridge = FakeSystemAudioBridge()
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = policyCoordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        // Pre-warm TELEPORT sample so subsequent plays enqueue directly onto the serialized worker.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.advanceUntilIdle()
        assertEquals(1, pool.playCalls.size)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(0, policyCoordinator.activeLeases)

        // Rapid alternating play() + onAppBackgrounded() before the worker runs must skip stale plays and leak nothing.
        val playsBeforeBurst = pool.playCalls.size
        val requestsBeforeBurst = bridge.focusRequestCount
        repeat(8) {
            clock.advance(500L)
            assertTrue(sounds.play(UiSoundEffect.TELEPORT))
            sounds.onAppBackgrounded()
        }
        testScope.advanceUntilIdle()

        assertEquals("Superseded plays queued before onAppBackgrounded must not start orphan streams", playsBeforeBurst, pool.playCalls.size)
        assertEquals("Superseded plays must be skipped before acquiring focus", requestsBeforeBurst, bridge.focusRequestCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(0, policyCoordinator.activeLeases)
        assertFalse(bridge.isNoisyReceiverRegistered)

        sounds.release()
        testScope.advanceUntilIdle()
    }

    @Test
    fun `rapid taps across three distinct interaction cues cap at MAX_INTERACTION_STREAMS and reserve capacity for urgent alerts`() = withTempDir { dir ->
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

        val interactions = listOf(
            UiInteractionSound.BUTTON_TAP,
            UiInteractionSound.TAB_SWITCH,
            UiInteractionSound.DRAWER_OPEN,
        )
        for (cue in interactions) {
            sounds.playInteraction(cue, NavChrome.PIP_BOY)
            testScope.advanceUntilIdle()
            clock.advance(1_000L)
        }
        assertTrue(sounds.play(UiSoundEffect.KEYWORD_ALERT))
        testScope.advanceUntilIdle()
        clock.advance(1_000L)
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.advanceUntilIdle()
        clock.advance(1_000L)
        val keywordSampleId = pool.playCalls[pool.playCalls.size - 2].sampleId
        val imSampleId = pool.playCalls.last().sampleId
        pool.playCalls.clear()
        pool.stoppedStreams.clear()

        // Three distinct rapid taps fill at most MAX_INTERACTION_STREAMS = 2 slots.
        for (cue in interactions) {
            sounds.playInteraction(cue, NavChrome.PIP_BOY)
        }
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_INTERACTION_STREAMS, pool.playCalls.size)
        val oldestInteractionStreamId = pool.playCalls[0].streamId

        // Reserved 3rd slot immediately accepts KEYWORD_ALERT without evicting an interaction.
        assertTrue(sounds.play(UiSoundEffect.KEYWORD_ALERT))
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS, pool.playCalls.size)
        assertEquals(keywordSampleId, pool.playCalls.last().sampleId)
        assertTrue(pool.stoppedStreams.isEmpty())

        // A second urgent alert (IM_RECEIVED) preempts the oldest active interaction stream.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS + 1, pool.playCalls.size)
        assertEquals(imSampleId, pool.playCalls.last().sampleId)
        assertEquals(listOf(oldestInteractionStreamId), pool.stoppedStreams)

        sounds.release()
    }

    @Test
    fun `active interaction cue is preempted when two alerts and one interaction occupy all streams`() = withTempDir { dir ->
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

        val alerts = listOf(
            UiSoundEffect.TELEPORT,
            UiSoundEffect.ALERT,
            UiSoundEffect.KEYWORD_ALERT,
            UiSoundEffect.IM_RECEIVED,
        )
        for (effect in alerts) {
            assertTrue(sounds.play(effect))
            testScope.advanceUntilIdle()
            clock.advance(1_000L)
        }
        val keywordSampleId = pool.playCalls[2].sampleId
        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        testScope.advanceUntilIdle()
        clock.advance(1_000L)
        pool.playCalls.clear()
        pool.stoppedStreams.clear()

        // Occupy all 3 streams with 2 alerts + 1 interaction.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS, pool.playCalls.size)
        val interactionStreamId = pool.playCalls.last().streamId

        // Incoming alert preempts the active interaction stream.
        assertTrue(sounds.play(UiSoundEffect.KEYWORD_ALERT))
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS + 1, pool.playCalls.size)
        assertEquals(keywordSampleId, pool.playCalls.last().sampleId)
        assertEquals(listOf(interactionStreamId), pool.stoppedStreams)

        // All 3 slots are now held by alerts, so a 4th alert is still capped.
        assertFalse(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS + 1, pool.playCalls.size)

        sounds.release()
    }

    @Test
    fun `in-flight interaction cue is cancelled when an alert arrives at capacity`() = withTempDir { dir ->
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

        for (effect in listOf(UiSoundEffect.TELEPORT, UiSoundEffect.ALERT, UiSoundEffect.KEYWORD_ALERT)) {
            assertTrue(sounds.play(effect))
            testScope.advanceUntilIdle()
            clock.advance(1_000L)
        }
        val keywordSampleId = pool.playCalls.last().sampleId
        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        testScope.advanceUntilIdle()
        clock.advance(1_000L)
        pool.playCalls.clear()
        pool.stoppedStreams.clear()

        // Start 2 alerts so 2 active streams exist.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        testScope.runCurrent()
        assertEquals(2, pool.playCalls.size)

        // Queue an interaction cue (in-flight, not yet executed) to fill the 3rd slot.
        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        assertEquals(2, pool.playCalls.size)

        // Incoming alert cancels the in-flight interaction token and takes its slot.
        assertTrue(sounds.play(UiSoundEffect.KEYWORD_ALERT))
        testScope.runCurrent()

        assertEquals(LocalUiSounds.MAX_UI_STREAMS, pool.playCalls.size)
        assertEquals(keywordSampleId, pool.playCalls.last().sampleId)
        assertTrue(pool.stoppedStreams.isEmpty())

        sounds.release()
    }

    @Test
    fun `pending alert completing sample load preempts active interaction cue at capacity`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings())
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = false)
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

        // Pre-warm 2 alerts and 1 interaction cue.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.runCurrent()
        pool.completeLoad(pool.loadedSampleIds.last(), status = 0)
        testScope.runCurrent()
        clock.advance(1_000L)

        assertTrue(sounds.play(UiSoundEffect.ALERT))
        testScope.runCurrent()
        pool.completeLoad(pool.loadedSampleIds.last(), status = 0)
        testScope.runCurrent()
        clock.advance(1_000L)

        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        testScope.runCurrent()
        pool.completeLoad(pool.loadedSampleIds.last(), status = 0)
        testScope.runCurrent()
        clock.advance(1_000L)

        pool.playCalls.clear()
        pool.stoppedStreams.clear()

        // Fill all 3 slots with 2 alerts + 1 active interaction.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        testScope.runCurrent()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS, pool.playCalls.size)
        val interactionStreamId = pool.playCalls.last().streamId

        // Trigger a new alert whose sample is not yet loaded.
        assertTrue(sounds.play(UiSoundEffect.KEYWORD_ALERT))
        testScope.runCurrent()
        val keywordSampleId = pool.loadedSampleIds.last()
        assertEquals(LocalUiSounds.MAX_UI_STREAMS, pool.playCalls.size)

        // When sample load completes while at capacity, pending alert preempts the interaction cue.
        pool.completeLoad(keywordSampleId, status = 0)
        testScope.runCurrent()

        assertEquals(LocalUiSounds.MAX_UI_STREAMS + 1, pool.playCalls.size)
        assertEquals(keywordSampleId, pool.playCalls.last().sampleId)
        assertEquals(listOf(interactionStreamId), pool.stoppedStreams)

        sounds.release()
    }

    @Test
    fun `onSettingsChanged stops active SoundPool streams and abandons focus when UI audio becomes disabled or inaudible`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 300_000L)
        val bridge = FakeSystemAudioBridge()
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = policyCoordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        // Start a SoundPool chime and verify it is active with focus held.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.runCurrent()
        assertEquals(1, pool.playCalls.size)
        val firstStreamId = pool.playCalls[0].streamId
        assertTrue(policyCoordinator.isFocusHeld)
        assertTrue(pool.stoppedStreams.isEmpty())

        // Disabling uiSoundsOn stops the active stream and abandons focus immediately.
        val disabled = settings.value.copy(uiSoundsOn = false)
        settings.value = disabled
        sounds.onSettingsChanged(disabled)
        testScope.runCurrent()
        assertEquals(listOf(firstStreamId), pool.stoppedStreams)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(1, bridge.focusAbandonCount)

        // Re-enable and start a second SoundPool chime, then drop uiSoundsVolume to 0f.
        clock.advance(1_000L)
        val reEnabled = settings.value.copy(uiSoundsOn = true, uiSoundsVolume = 0.7f)
        settings.value = reEnabled
        sounds.onSettingsChanged(reEnabled)
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.runCurrent()
        assertEquals(2, pool.playCalls.size)
        val secondStreamId = pool.playCalls[1].streamId
        assertTrue(policyCoordinator.isFocusHeld)

        val zeroVolume = reEnabled.copy(uiSoundsVolume = 0f)
        settings.value = zeroVolume
        sounds.onSettingsChanged(zeroVolume)
        testScope.runCurrent()
        assertEquals(listOf(firstStreamId, secondStreamId), pool.stoppedStreams)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(2, bridge.focusAbandonCount)

        // Volume at MIN_AUDIBLE_VOLUME boundary also stops active playback.
        clock.advance(1_000L)
        val audible = zeroVolume.copy(uiSoundsVolume = 0.5f)
        settings.value = audible
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        testScope.runCurrent()
        assertEquals(3, pool.playCalls.size)
        val thirdStreamId = pool.playCalls[2].streamId
        assertTrue(policyCoordinator.isFocusHeld)

        val atThreshold = audible.copy(uiSoundsVolume = LocalUiSounds.MIN_AUDIBLE_VOLUME)
        settings.value = atThreshold
        sounds.onSettingsChanged(atThreshold)
        testScope.runCurrent()
        assertEquals(listOf(firstStreamId, secondStreamId, thirdStreamId), pool.stoppedStreams)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(3, bridge.focusAbandonCount)

        sounds.release()
        testScope.advanceUntilIdle()
    }

    @Test
    fun `onSettingsChanged stops active custom tones and abandons focus when UI audio becomes disabled or inaudible`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.75f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 400_000L)
        val bridge = FakeSystemAudioBridge()
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = policyCoordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { ch ->
                if (ch == BackgroundNotificationChannel.PRIVATE_IM) "content://media/internal/audio/media/99" else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // Start a custom notification tone and disable uiSoundsOn mid-playback.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, createdPlayers.size)
        assertEquals(1, createdPlayers[0].startCount)
        assertEquals(0, createdPlayers[0].stopCount)
        assertEquals(0, createdPlayers[0].releaseCount)
        assertTrue(policyCoordinator.isFocusHeld)

        val disabled = settings.value.copy(uiSoundsOn = false)
        settings.value = disabled
        sounds.onSettingsChanged(disabled)
        testScope.runCurrent()
        assertEquals(1, createdPlayers[0].stopCount)
        assertEquals(1, createdPlayers[0].releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(1, bridge.focusAbandonCount)

        // Re-enable, start a second custom tone, and mute via uiSoundsVolume = 0f.
        clock.advance(1_000L)
        val reEnabled = disabled.copy(uiSoundsOn = true, uiSoundsVolume = 0.6f)
        settings.value = reEnabled
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(2, createdPlayers.size)
        assertEquals(1, createdPlayers[1].startCount)
        assertTrue(policyCoordinator.isFocusHeld)

        val mutedVolume = reEnabled.copy(uiSoundsVolume = 0f)
        settings.value = mutedVolume
        sounds.onSettingsChanged(mutedVolume)
        testScope.runCurrent()
        assertEquals(1, createdPlayers[1].stopCount)
        assertEquals(1, createdPlayers[1].releaseCount)
        assertFalse(policyCoordinator.isFocusHeld)
        assertEquals(2, bridge.focusAbandonCount)

        sounds.release()
        testScope.advanceUntilIdle()
    }

    @Test
    fun `onSettingsChanged is a no-op when masterMuted toggles, volume stays audible, or player is released`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(masterMuted = false, uiSoundsOn = true, uiSoundsVolume = 0.7f))
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(nowMs = 500_000L)
        val bridge = FakeSystemAudioBridge()
        val policyCoordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val createdPlayers = CopyOnWriteArrayList<FakeUiCustomTonePlayer>()
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = policyCoordinator,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { ch ->
                if (ch == BackgroundNotificationChannel.PRIVATE_IM) "content://media/internal/audio/media/42" else null
            },
            customTonePlayerFactory = { FakeUiCustomTonePlayer().also { createdPlayers += it } },
        )

        // Start both a SoundPool chime and a custom notification tone.
        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, pool.playCalls.size)
        assertEquals(1, createdPlayers.size)
        assertTrue(policyCoordinator.isFocusHeld)

        // Toggling masterMuted does not stop UI sounds or abandon focus (world audio is decoupled).
        val worldMuted = settings.value.copy(masterMuted = true)
        settings.value = worldMuted
        sounds.onSettingsChanged(worldMuted)
        testScope.runCurrent()
        assertTrue(pool.stoppedStreams.isEmpty())
        assertEquals(0, createdPlayers[0].stopCount)
        assertEquals(0, createdPlayers[0].releaseCount)
        assertTrue(policyCoordinator.isFocusHeld)
        assertEquals(0, bridge.focusAbandonCount)

        // Dragging uiSoundsVolume between audible nonzero values does not stop active playback.
        val lowerAudible = worldMuted.copy(uiSoundsVolume = 0.25f)
        settings.value = lowerAudible
        sounds.onSettingsChanged(lowerAudible)
        val slightlyAboveThreshold = lowerAudible.copy(uiSoundsVolume = 0.01f)
        settings.value = slightlyAboveThreshold
        sounds.onSettingsChanged(slightlyAboveThreshold)
        testScope.runCurrent()
        assertTrue(pool.stoppedStreams.isEmpty())
        assertEquals(0, createdPlayers[0].stopCount)
        assertEquals(0, createdPlayers[0].releaseCount)
        assertTrue(policyCoordinator.isFocusHeld)
        assertEquals(0, bridge.focusAbandonCount)

        // Calling onSettingsChanged after release() is a safe no-op.
        sounds.release()
        testScope.runCurrent()
        val stopsAfterRelease = pool.stoppedStreams.size
        val abandonsAfterRelease = bridge.focusAbandonCount
        sounds.onSettingsChanged(slightlyAboveThreshold.copy(uiSoundsOn = false))
        sounds.onSettingsChanged(slightlyAboveThreshold.copy(uiSoundsVolume = 0f))
        testScope.runCurrent()
        assertEquals(stopsAfterRelease, pool.stoppedStreams.size)
        assertEquals(abandonsAfterRelease, bridge.focusAbandonCount)
    }

    @Test
    fun `background before queued alert playback stops its evicted interaction stream too`() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val pool = FakeUiSoundPoolHandle(autoCompleteOnLoad = true)
        val clock = FakeClock(1_000L)
        val sounds = LocalUiSounds(
            scope = testScope,
            settings = MutableStateFlow(AudioSettings()),
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { clock.nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
        )

        for (effect in listOf(UiSoundEffect.TELEPORT, UiSoundEffect.ALERT, UiSoundEffect.KEYWORD_ALERT)) {
            assertTrue(sounds.play(effect))
            testScope.advanceUntilIdle()
            clock.advance(1_000L)
        }
        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        testScope.advanceUntilIdle()
        clock.advance(1_000L)
        pool.playCalls.clear()
        pool.stoppedStreams.clear()

        assertTrue(sounds.play(UiSoundEffect.TELEPORT))
        assertTrue(sounds.play(UiSoundEffect.ALERT))
        sounds.playInteraction(UiInteractionSound.DRAWER_OPEN, NavChrome.PIP_BOY)
        testScope.runCurrent()
        assertEquals(3, pool.playCalls.size)
        val allActiveStreamIds = pool.playCalls.map { it.streamId }

        // The urgent alert reserves the interaction slot, but no native stop or play has run.
        assertTrue(sounds.play(UiSoundEffect.KEYWORD_ALERT))
        assertTrue(pool.stoppedStreams.isEmpty())
        sounds.onAppBackgrounded()
        testScope.runCurrent()

        assertEquals(3, pool.playCalls.size)
        assertEquals(allActiveStreamIds.sorted(), pool.stoppedStreams.sorted())
        sounds.release()
        testScope.runCurrent()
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
