package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class LocalUiSoundsPart2Test : LocalUiSoundsTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
}
