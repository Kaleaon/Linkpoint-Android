package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import android.os.Build
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.UiAudioProfile
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
class LocalUiSoundsPart3Test : LocalUiSoundsTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
