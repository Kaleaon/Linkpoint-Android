package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.AudioManager
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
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
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LocalUiSoundsSlAssetLifecycleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeSystemBridge :
        SystemAudioPolicyGate.PolicyBridge,
        AppAudioFocusCoordinator.FocusBridge {
        var currentAudioMode: Int = AudioManager.MODE_NORMAL
        var currentRingerMode: Int = AudioManager.RINGER_MODE_NORMAL
        var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL
        var soundEffectsEnabled: Boolean = true
        var uiChimeFocusResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        val focusRequestCount = AtomicInteger(0)
        val focusAbandonCount = AtomicInteger(0)
        val focusRequestThreads = mutableListOf<String>()
        private val activeUiChimeTokens = LinkedHashMap<Long, (Int) -> Unit>()

        override fun getAudioMode(): Int = currentAudioMode
        override fun getRingerMode(): Int = currentRingerMode
        override fun getCurrentInterruptionFilter(): Int = interruptionFilter
        override fun isSoundEffectsEnabled(): Boolean = soundEffectsEnabled
        override fun invalidateCachedState() = Unit

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonVoiceFocus(token: Long) = Unit
        override fun requestRingtoneFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonRingtoneFocus(token: Long) = Unit
        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonMediaFocus(token: Long) = Unit

        @Synchronized
        override fun requestUiChimeFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            val _ = focusRequestCount.incrementAndGet()
            val _ = focusRequestThreads.add(Thread.currentThread().name)
            if (uiChimeFocusResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeUiChimeTokens.put(token, onFocusChange)
            }
            return uiChimeFocusResult
        }

        @Synchronized
        override fun abandonUiChimeFocus(token: Long) {
            if (activeUiChimeTokens.remove(token) != null) {
                val _ = focusAbandonCount.incrementAndGet()
            }
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) = Unit
        override fun unregisterAudioBecomingNoisyReceiver() = Unit
    }

    private class FakeSoundPool : UiSoundPoolHandle {
        private val nextSampleId = AtomicInteger(1)
        private val nextStreamId = AtomicInteger(1)
        private var onLoadComplete: ((Int, Int) -> Unit)? = null
        val playCalls = mutableListOf<Int>()
        val releaseCalls = AtomicInteger(0)

        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
            onLoadComplete = listener
        }

        override fun load(path: String): Int {
            val id = nextSampleId.getAndIncrement()
            onLoadComplete?.invoke(id, 0)
            return id
        }

        override fun unload(sampleId: Int): Boolean = true

        override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int {
            val streamId = nextStreamId.getAndIncrement()
            val _ = playCalls.add(streamId)
            return streamId
        }

        override fun stop(streamId: Int) = Unit

        override fun release() {
            val _ = releaseCalls.incrementAndGet()
        }
    }

    private class RecordingAssetPlayer(
        val readyIds: MutableSet<UUID> = mutableSetOf(),
        private val onIsReady: ((UUID) -> Unit)? = null,
    ) : UiSoundAssetPlayer {
        val preloadedIds = mutableListOf<UUID>()
        val playedIds = mutableListOf<Pair<UUID, Float>>()
        val isReadyThreads = mutableListOf<String>()
        val playThreads = mutableListOf<String>()
        val stopCount = AtomicInteger(0)
        var lastOnCompleted: (() -> Unit)? = null
        var lastOnFailed: (() -> Unit)? = null
        var playResult: Boolean = true

        override fun preload(soundIds: Collection<UUID>): List<UUID> {
            val _ = preloadedIds.addAll(soundIds)
            return soundIds.toList()
        }

        override fun isAssetReady(soundId: UUID): Boolean {
            val _ = isReadyThreads.add(Thread.currentThread().name)
            onIsReady?.invoke(soundId)
            return soundId in readyIds
        }

        override fun play(
            soundId: UUID,
            volume: Float,
            onCompleted: () -> Unit,
            onFailed: () -> Unit,
        ): Boolean {
            val _ = playThreads.add(Thread.currentThread().name)
            val _ = playedIds.add(soundId to volume)
            lastOnCompleted = onCompleted
            lastOnFailed = onFailed
            return playResult
        }

        override fun stop() {
            val _ = stopCount.incrementAndGet()
        }
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("local_ui_sounds_sl_lifecycle_test").toFile()
        try {
            block(dir)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun overlappingCustomSlSoundsReleaseDisplacedFocusLeaseOnceWithZeroLeaks() = withTempDir { dir ->
        val idA = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val idB = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val stagedA = File(dir, "$idA.ogg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val stagedB = File(dir, "$idB.ogg").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

        val firstWriteEntered = CountDownLatch(1)
        val firstWriteUnblock = CountDownLatch(1)
        val secondReleased = CountDownLatch(1)
        val trackIndex = AtomicInteger(0)

        val executor = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "sl-overlap-worker")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
        try {
            val bridge = InventorySoundPreviewController.AndroidSoundPreviewPlayerBridge(
                scope = scope,
                stagedFileProvider = { id ->
                    when (id) {
                        idA -> stagedA
                        idB -> stagedB
                        else -> null
                    }
                },
                ioDispatcher = ioDispatcher,
                pcmDecoder = { _, _, _ -> FloatArray(2048) { 0.25f } },
                audioUsage = AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
                maxDurationMs = LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS,
                trackFactory = {
                    val idx = trackIndex.getAndIncrement()
                    object : InventorySoundPreviewController.PcmAudioTrack {
                        override fun setVolume(gain: Float): Int = 0
                        override fun play() = Unit
                        override fun write(
                            audioData: ShortArray,
                            offsetInShorts: Int,
                            sizeInShorts: Int,
                            writeMode: Int,
                        ): Int {
                            if (idx == 0) {
                                firstWriteEntered.countDown()
                                val _ = firstWriteUnblock.await(5, TimeUnit.SECONDS)
                            }
                            return sizeInShorts
                        }

                        override fun pause() = Unit
                        override fun flush() = Unit
                        override fun stop() {
                            if (idx == 0) {
                                firstWriteUnblock.countDown()
                            }
                        }

                        override fun release() {
                            if (idx == 1) {
                                secondReleased.countDown()
                            }
                        }
                    }
                },
                minBufferBytesProvider = { 8192 },
            )
            val secondCompleted = CountDownLatch(1)
            val baseAssetPlayer = AndroidUiSoundAssetPlayer(
                sounds = null,
                stagedFileProvider = { id ->
                    when (id) {
                        idA -> stagedA
                        idB -> stagedB
                        else -> null
                    }
                },
                bridge = bridge,
            )
            val assetPlayer = object : UiSoundAssetPlayer by baseAssetPlayer {
                override fun play(
                    soundId: UUID,
                    volume: Float,
                    onCompleted: () -> Unit,
                    onFailed: () -> Unit,
                ): Boolean = baseAssetPlayer.play(
                    soundId = soundId,
                    volume = volume,
                    onCompleted = {
                        onCompleted()
                        if (soundId == idB) {
                            secondCompleted.countDown()
                        }
                    },
                    onFailed = onFailed,
                )
            }
            val systemBridge = FakeSystemBridge()
            val coordinator = UiAudioPolicyCoordinator(
                policyGate = SystemAudioPolicyGate(systemBridge),
                audioFocusCoordinator = AppAudioFocusCoordinator(systemBridge),
                isAppInForeground = { true },
                isVoiceActive = { false },
            )
            val settings = MutableStateFlow(
                AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)
                    .withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, idA)
                    .withCustomSoundUuid(UiSoundEffect.FRIEND_ONLINE, idB),
            )
            var now = 10_000L
            val sounds = LocalUiSounds(
                scope = scope,
                settings = settings,
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { FakeSoundPool() },
                clockMs = { now },
                ioDispatcher = ioDispatcher,
                soundAssetPlayer = assetPlayer,
            )

            assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
            assertTrue("First SL asset should start writing PCM", firstWriteEntered.await(5, TimeUnit.SECONDS))
            assertTrue(coordinator.isFocusHeld)

            // Preempt first asset with second asset; bridge.stop() suppresses first callback,
            // so LocalUiSounds must release the displaced FocusLease itself without leaking.
            now += 100L
            assertTrue(sounds.play(UiSoundEffect.FRIEND_ONLINE))
            assertTrue("Second SL asset should finish and release AudioTrack", secondReleased.await(5, TimeUnit.SECONDS))
            assertTrue("Second SL asset completion callback should enqueue lease release", secondCompleted.await(5, TimeUnit.SECONDS))

            kotlinx.coroutines.runBlocking {
                sounds.awaitQueuedAudioWork()
            }

            assertFalse("No FocusLease may leak after overlapping playback completes", coordinator.isFocusHeld)
            assertEquals(
                "Every acquired focus grant must be abandoned",
                systemBridge.focusRequestCount.get(),
                systemBridge.focusAbandonCount.get(),
            )
            sounds.release()
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun dndActivationStopsNonBypassSlAssetAndPreservesBypassDndAsset() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val nonBypassId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val bypassId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val systemBridge = FakeSystemBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(systemBridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(systemBridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val assetPlayer = RecordingAssetPlayer(readyIds = mutableSetOf(nonBypassId, bypassId))
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)
                .withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, nonBypassId)
                .withCustomSoundUuid(UiSoundEffect.TELEPORT, bypassId),
        )
        var now = 20_000L
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { FakeSoundPool() },
            clockMs = { now },
            ioDispatcher = dispatcher,
            soundAssetPlayer = assetPlayer,
        )

        // 1. Non-bypass SL asset stops and releases focus immediately on DND activation.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED, bypassDnd = false))
        scope.runCurrent()
        assertEquals(1, assetPlayer.playedIds.size)
        assertTrue(coordinator.isFocusHeld)

        systemBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        sounds.onSystemAudioPolicyChanged()
        scope.runCurrent()

        assertEquals(1, assetPlayer.stopCount.get())
        assertFalse(coordinator.isFocusHeld)

        // 2. Bypass-DND SL asset keeps playing across DND activation.
        systemBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL
        now += 5_000L
        assertTrue(sounds.play(UiSoundEffect.TELEPORT, bypassDnd = true))
        scope.runCurrent()
        assertEquals(2, assetPlayer.playedIds.size)
        assertTrue(coordinator.isFocusHeld)

        systemBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        sounds.onSystemAudioPolicyChanged()
        scope.runCurrent()

        assertEquals("bypassDnd asset must not be stopped by DND", 1, assetPlayer.stopCount.get())
        assertTrue("bypassDnd asset must retain focus", coordinator.isFocusHeld)

        sounds.release()
        scope.runCurrent()
        assertEquals(2, assetPlayer.stopCount.get())
        assertFalse(coordinator.isFocusHeld)
    }

    @Test
    fun releaseAndForcedCacheResetStopActiveCustomSlAssetAndReleaseFocus() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val customId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val systemBridge = FakeSystemBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(systemBridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(systemBridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val assetPlayer = RecordingAssetPlayer(readyIds = mutableSetOf(customId))
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)
                .withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, customId),
        )
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { FakeSoundPool() },
            clockMs = { 30_000L },
            ioDispatcher = dispatcher,
            soundAssetPlayer = assetPlayer,
        )

        // Forced resetSoundPoolAndMemoryCaches(onlyWhenIdle = false) preserves active custom SL asset and focus.
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        scope.runCurrent()
        assertTrue(coordinator.isFocusHeld)
        assertTrue(sounds.resetSoundPoolAndMemoryCaches(onlyWhenIdle = false))
        scope.runCurrent()
        assertEquals(0, assetPlayer.stopCount.get())
        assertTrue(coordinator.isFocusHeld)

        // release() stops active asset and releases focus.
        sounds.release()
        scope.runCurrent()
        assertEquals(1, assetPlayer.stopCount.get())
        assertFalse(coordinator.isFocusHeld)
    }

    @Test
    fun trimMemoryTreatsActiveSlAssetLoadAndPlaybackAsBusy() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val customId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val pool = FakeSoundPool()
        val assetPlayer = RecordingAssetPlayer(readyIds = mutableSetOf(customId))
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.7f)
                .withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, customId),
        )
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            poolFactory = { pool },
            clockMs = { 40_000L },
            ioDispatcher = dispatcher,
            soundAssetPlayer = assetPlayer,
        )

        // 1. While custom SL asset load job is pending (before runCurrent), onlyWhenIdle sees busy.
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        assertFalse(
            "Pending custom SL asset load must be treated as busy by resetSoundPoolAndMemoryCaches(onlyWhenIdle = true)",
            sounds.resetSoundPoolAndMemoryCaches(onlyWhenIdle = true),
        )

        // 2. While custom SL asset is actively playing, onlyWhenIdle still sees busy.
        scope.runCurrent()
        assertEquals(1, assetPlayer.playedIds.size)
        assertFalse(
            "Active custom SL asset playback must be treated as busy by trimMemory/resetSoundPoolAndMemoryCaches",
            sounds.resetSoundPoolAndMemoryCaches(onlyWhenIdle = true),
        )

        // 3. Once completed, resetSoundPoolAndMemoryCaches(onlyWhenIdle = true) succeeds.
        assetPlayer.lastOnCompleted?.invoke()
        scope.runCurrent()
        assertTrue(sounds.resetSoundPoolAndMemoryCaches(onlyWhenIdle = true))
        sounds.release()
    }

    @Test
    fun playAndPlayPreviewPerformNoSynchronousDiskOrFocusWorkOnCallerThread() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val customId = UUID.fromString("77777777-7777-4777-8777-777777777777")
        val systemBridge = FakeSystemBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(systemBridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(systemBridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val assetPlayer = RecordingAssetPlayer(readyIds = mutableSetOf(customId))
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)
                .withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, customId),
        )
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { FakeSoundPool() },
            clockMs = { 50_000L },
            ioDispatcher = dispatcher,
            soundAssetPlayer = assetPlayer,
        )

        // Calling playPreview() must not execute isAssetReady, play, or focus acquisition synchronously.
        sounds.playPreview(UiSoundEffect.MONEY_INCREASE)
        assertTrue("isAssetReady must not run synchronously on caller thread", assetPlayer.isReadyThreads.isEmpty())
        assertTrue("play must not run synchronously on caller thread", assetPlayer.playThreads.isEmpty())
        assertEquals("Focus IPC must not run synchronously on caller thread", 0, systemBridge.focusRequestCount.get())

        // Once ioDispatcher drains, asset check, focus acquisition, and play execute off-caller.
        scope.runCurrent()
        assertEquals(1, assetPlayer.isReadyThreads.size)
        assertEquals(1, assetPlayer.playedIds.size)
        assertEquals(1, systemBridge.focusRequestCount.get())
        assertTrue(coordinator.isFocusHeld)

        sounds.release()
        scope.runCurrent()
        assertFalse(coordinator.isFocusHeld)
    }

    @Test
    fun asyncDecodeFailureAfterBackgroundDndPreemptionOrReleaseDoesNotFallback() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val idA = UUID.fromString("88888888-8888-4888-8888-888888888881")
        val idB = UUID.fromString("88888888-8888-4888-8888-888888888882")
        val systemBridge = FakeSystemBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(systemBridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(systemBridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeSoundPool()
        val assetPlayer = RecordingAssetPlayer(readyIds = mutableSetOf(idA, idB))
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)
                .withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, idA)
                .withCustomSoundUuid(UiSoundEffect.FRIEND_ONLINE, idB),
        )
        var now = 60_000L
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { now },
            ioDispatcher = dispatcher,
            soundAssetPlayer = assetPlayer,
        )

        // 1. Backgrounding before async onFailed suppresses fallback.
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        scope.runCurrent()
        val failAfterBg = assetPlayer.lastOnFailed
        sounds.onAppBackgrounded()
        scope.runCurrent()
        failAfterBg?.invoke()
        scope.advanceUntilIdle()
        assertTrue("No fallback after backgrounding", pool.playCalls.isEmpty())

        // 2. DND activation before async onFailed suppresses fallback.
        now += 5_000L
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE, bypassDnd = false))
        scope.runCurrent()
        val failAfterDnd = assetPlayer.lastOnFailed
        systemBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        sounds.onSystemAudioPolicyChanged()
        scope.runCurrent()
        failAfterDnd?.invoke()
        scope.advanceUntilIdle()
        assertTrue("No fallback after DND activation", pool.playCalls.isEmpty())
        systemBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL

        // 3. Preemption by a newer cue before async onFailed suppresses fallback.
        now += 5_000L
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        scope.runCurrent()
        val failAfterPreempt = assetPlayer.lastOnFailed
        now += 500L
        assertTrue(sounds.play(UiSoundEffect.FRIEND_ONLINE))
        scope.runCurrent()
        failAfterPreempt?.invoke()
        scope.runCurrent()
        assertTrue("No fallback after preemption", pool.playCalls.isEmpty())

        // 4. release() before async onFailed suppresses fallback.
        val failAfterRelease = assetPlayer.lastOnFailed
        sounds.release()
        scope.runCurrent()
        failAfterRelease?.invoke()
        scope.advanceUntilIdle()
        assertTrue("No fallback after release()", pool.playCalls.isEmpty())
        assertFalse(coordinator.isFocusHeld)
    }

    @Test
    fun androidUiSoundAssetPlayerUsesAssistanceSonificationAnd4sCapWhileInventoryPreviewUsesMediaUncapped() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val noopHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val fetcher = SoundFetcher(
            http = noopHttp,
            scope = scope,
            capability = { null },
        )

        // 1. AndroidUiSoundAssetPlayer configures USAGE_ASSISTANCE_SONIFICATION and 4000ms cap.
        val uiAssetPlayer = AndroidUiSoundAssetPlayer(
            scope = scope,
            sounds = fetcher,
            stagedDirProvider = { dir },
            ioDispatcher = dispatcher,
        )
        val uiBridge = uiAssetPlayer.bridge as InventorySoundPreviewController.AndroidSoundPreviewPlayerBridge
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, uiBridge.audioUsage)
        assertEquals(LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS, uiBridge.maxDurationMs)

        // 2. InventorySoundPreviewController default bridge preserves USAGE_MEDIA and uncapped duration.
        val inventoryBridge = InventorySoundPreviewController.AndroidSoundPreviewPlayerBridge(
            scope = scope,
            sounds = fetcher,
            ioDispatcher = dispatcher,
        )
        assertEquals(AudioAttributes.USAGE_MEDIA, inventoryBridge.audioUsage)
        assertNull(inventoryBridge.maxDurationMs)

        // 3. Verify PCM truncation at maxDurationMs = 4000ms vs full-length when maxDurationMs = null.
        val soundId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val stagedFile = File(dir, "$soundId.ogg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val sixSecondsMono = FloatArray(BinauralHrtfMixer.SAMPLE_RATE_HZ * 6) { 0.1f }
        val expectedCapFrames = (LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS * BinauralHrtfMixer.SAMPLE_RATE_HZ) / 1000L

        val cappedFramesWritten = AtomicInteger(0)
        val cappedCompleted = AtomicBoolean(false)
        val cappedBridge = InventorySoundPreviewController.AndroidSoundPreviewPlayerBridge(
            scope = scope,
            stagedFileProvider = { if (it == soundId) stagedFile else null },
            ioDispatcher = dispatcher,
            pcmDecoder = { _, _, _ -> sixSecondsMono },
            audioUsage = AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
            maxDurationMs = LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS,
            trackFactory = {
                object : InventorySoundPreviewController.PcmAudioTrack {
                    override fun setVolume(gain: Float): Int = 0
                    override fun play() = Unit
                    override fun write(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int, writeMode: Int): Int {
                        val _ = cappedFramesWritten.addAndGet(sizeInShorts / 2)
                        return sizeInShorts
                    }

                    override fun pause() = Unit
                    override fun flush() = Unit
                    override fun stop() = Unit
                    override fun release() = Unit
                }
            },
            minBufferBytesProvider = { 8192 },
        )
        assertTrue(
            cappedBridge.play(
                token = 1L,
                soundId = soundId,
                volume = 1f,
                onCompleted = { cappedCompleted.set(true) },
                onFailed = {},
            ),
        )
        scope.advanceUntilIdle()
        assertTrue(cappedCompleted.get())
        assertEquals(expectedCapFrames.toInt(), cappedFramesWritten.get())

        val uncappedFramesWritten = AtomicInteger(0)
        val uncappedCompleted = AtomicBoolean(false)
        val uncappedBridge = InventorySoundPreviewController.AndroidSoundPreviewPlayerBridge(
            scope = scope,
            stagedFileProvider = { if (it == soundId) stagedFile else null },
            ioDispatcher = dispatcher,
            pcmDecoder = { _, _, _ -> sixSecondsMono },
            audioUsage = AudioAttributes.USAGE_MEDIA,
            maxDurationMs = null,
            trackFactory = {
                object : InventorySoundPreviewController.PcmAudioTrack {
                    override fun setVolume(gain: Float): Int = 0
                    override fun play() = Unit
                    override fun write(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int, writeMode: Int): Int {
                        val _ = uncappedFramesWritten.addAndGet(sizeInShorts / 2)
                        return sizeInShorts
                    }

                    override fun pause() = Unit
                    override fun flush() = Unit
                    override fun stop() = Unit
                    override fun release() = Unit
                }
            },
            minBufferBytesProvider = { 8192 },
        )
        assertTrue(
            uncappedBridge.play(
                token = 2L,
                soundId = soundId,
                volume = 1f,
                onCompleted = { uncappedCompleted.set(true) },
                onFailed = {},
            ),
        )
        scope.advanceUntilIdle()
        assertTrue(uncappedCompleted.get())
        assertEquals(sixSecondsMono.size, uncappedFramesWritten.get())

        // 4. Verify LocalUiSounds 4-second safety timeout stops hanging SL assets and releases focus.
        val systemBridge = FakeSystemBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(systemBridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(systemBridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val hangingAssetPlayer = RecordingAssetPlayer(readyIds = mutableSetOf(soundId))
        val settings = MutableStateFlow(
            AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f)
                .withCustomSoundUuid(UiSoundEffect.MONEY_INCREASE, soundId),
        )
        val sounds = LocalUiSounds(
            scope = scope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { FakeSoundPool() },
            clockMs = { 70_000L },
            ioDispatcher = dispatcher,
            soundAssetPlayer = hangingAssetPlayer,
        )
        assertTrue(sounds.play(UiSoundEffect.MONEY_INCREASE))
        scope.runCurrent()
        assertTrue(coordinator.isFocusHeld)
        assertEquals(0, hangingAssetPlayer.stopCount.get())

        scope.advanceTimeBy(LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS)
        scope.runCurrent()
        assertEquals(1, hangingAssetPlayer.stopCount.get())
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }
}
