package app.linkpoint.viewer.audio

import android.app.Application
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BackgroundNotificationChannel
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LocalUiSoundsCustomToneRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("local_ui_sounds_custom_tone_test").toFile()
        try {
            block(dir)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    private fun createTestRingtone(): Ringtone = ReflectionHelpers.callConstructor(
        Ringtone::class.java,
        ClassParameter.from(android.content.Context::class.java, app),
        ClassParameter.from(Boolean::class.javaPrimitiveType, false),
    )

    private fun createTempToneFile(name: String): File {
        val file = File(app.cacheDir, name)
        file.writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        return file
    }

    private fun registerProvider(
        authority: String,
        queryHandler: (Uri) -> Cursor? = { null },
        typeHandler: (Uri) -> String? = { "audio/ogg" },
        openAssetHandler: (Uri) -> AssetFileDescriptor?,
    ) {
        val provider = FakeToneContentProvider(openAssetHandler, queryHandler, typeHandler)
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    private fun titleCursor(title: String): Cursor = MatrixCursor(arrayOf(MediaStore.Audio.Media.TITLE)).apply {
        addRow(arrayOf(title))
    }

    private class FakeToneContentProvider(
        private val openAssetHandler: (Uri) -> AssetFileDescriptor?,
        private val queryHandler: (Uri) -> Cursor? = { null },
        private val typeHandler: (Uri) -> String? = { "audio/ogg" },
    ) : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = queryHandler(uri)

        override fun getType(uri: Uri): String? = typeHandler(uri)
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? = openAssetHandler(uri)
    }

    private class FakeUiSoundPoolHandle : UiSoundPoolHandle {
        private val nextSampleId = AtomicInteger(1)
        private val nextStreamId = AtomicInteger(1)
        private var onLoadComplete: ((Int, Int) -> Unit)? = null
        val playCalls = CopyOnWriteArrayList<Int>()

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
        override fun release() = Unit
    }

    private class FakeSystemAudioBridge(
        var uiChimeFocusResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
    ) : SystemAudioPolicyGate.PolicyBridge,
        AppAudioFocusCoordinator.FocusBridge {
        var focusRequestCount = 0
        var focusAbandonCount = 0
        private val activeUiChimeTokens = LinkedHashMap<Long, (Int) -> Unit>()

        override fun getAudioMode(): Int = AudioManager.MODE_NORMAL
        override fun getRingerMode(): Int = AudioManager.RINGER_MODE_NORMAL
        override fun getCurrentInterruptionFilter(): Int = NotificationManager.INTERRUPTION_FILTER_ALL
        override fun isSoundEffectsEnabled(): Boolean = true
        override fun invalidateCachedState() = Unit
        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonVoiceFocus(token: Long) = Unit
        override fun requestRingtoneFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonRingtoneFocus(token: Long) = Unit
        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonMediaFocus(token: Long) = Unit

        override fun requestUiChimeFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            focusRequestCount++
            if (uiChimeFocusResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeUiChimeTokens.put(token, onFocusChange)
            }
            return uiChimeFocusResult
        }

        override fun abandonUiChimeFocus(token: Long) {
            if (activeUiChimeTokens.remove(token) != null) {
                focusAbandonCount++
            }
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) = Unit
        override fun unregisterAudioBecomingNoisyReceiver() = Unit
    }

    private class PollingFakeCustomTonePlayer(
        var playing: Boolean = true,
        private val onPrepare: ((String) -> Unit)? = null,
        private val onStart: (() -> Unit)? = null,
    ) : UiCustomTonePlayer {
        var preparedUri: String? = null
        var startCount = 0
        var stopCount = 0
        var releaseCount = 0
        var pollCount = 0

        override fun setVolume(leftVolume: Float, rightVolume: Float) = Unit
        override fun setOnCompletionListener(listener: () -> Unit) = Unit
        override fun setOnErrorListener(listener: (what: Int, extra: Int) -> Boolean) = Unit

        override fun prepare(uri: String) {
            preparedUri = uri
            onPrepare?.invoke(uri)
        }

        override fun start() {
            startCount++
            onStart?.invoke()
            playing = true
        }

        override fun isPlaying(): Boolean {
            pollCount++
            return playing
        }

        override fun stop() {
            stopCount++
            playing = false
        }

        override fun release() {
            releaseCount++
            playing = false
        }
    }

    @Test
    fun externalMediaStoreUriUnderScopedStoragePlaysViaRingtoneManagerWithoutFallback() = withTempDir { dir ->
        val externalUri = "content://media/external/audio/media/88".toUri()
        registerProvider(
            authority = MediaStore.AUTHORITY,
            queryHandler = { uri -> if (uri == externalUri) titleCursor("Scoped Storage Chime") else null },
            typeHandler = { uri -> if (uri == externalUri) "audio/ogg" else null },
        ) {
            throw SecurityException("Scoped Storage denies direct open without READ_MEDIA_AUDIO")
        }

        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(
            AudioSettings(
                uiSoundsOn = true,
                uiSoundsVolume = 0.65f,
            ),
        )
        val bridge = FakeSystemAudioBridge()
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle()
        val resolvedUris = CopyOnWriteArrayList<Uri>()
        val createdRingtones = CopyOnWriteArrayList<Ringtone>()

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
                if (ch == BackgroundNotificationChannel.PRIVATE_IM) externalUri.toString() else null
            },
            customTonePlayerFactory = {
                AndroidUiCustomTonePlayer(
                    context = app,
                    ringtoneLookup = { _, uri ->
                        val _ = resolvedUris.add(uri)
                        createTestRingtone().also { createdRingtones.add(it) }
                    },
                )
            },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()

        assertEquals(listOf(externalUri), resolvedUris)
        assertEquals(1, createdRingtones.size)
        val ringtone = createdRingtones.single()
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, ringtone.audioAttributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SONIFICATION, ringtone.audioAttributes.contentType)
        assertFalse(ringtone.isLooping)
        assertEquals(
            settings.value.effectiveCategoryVolume(UiSoundCategory.IM_AND_GROUPS),
            ringtone.volume,
            0.001f,
        )

        testScope.advanceUntilIdle()
        assertEquals("Scoped Storage MediaStore URI must not fall back to procedural chime", 0, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }

    @Test
    fun defaultRingtoneAndReadableContentUrisDelegateToRingtoneManagerWithoutFallback() = withTempDir { dir ->
        val file = createTempToneFile("foreground_readable_tone.ogg")
        val readableAuthority = "app.linkpoint.test.foreground.valid"
        val readableUri = "content://$readableAuthority/valid".toUri()
        registerProvider(readableAuthority) { uri ->
            if (uri != readableUri) return@registerProvider null
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
        }
        registerProvider(Settings.AUTHORITY) {
            throw SecurityException("Scoped Storage denies direct open on default settings ringtone URI")
        }

        try {
            val defaultUri = Settings.System.DEFAULT_NOTIFICATION_URI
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
            val pool = FakeUiSoundPoolHandle()
            val resolvedUris = CopyOnWriteArrayList<Uri>()
            var currentUri = defaultUri.toString()
            var nowMs = 1_000L

            val sounds = LocalUiSounds(
                scope = testScope,
                settings = settings,
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { nowMs },
                ioDispatcher = dispatcher,
                synthesizer = LocalUiSounds::synthesize,
                notificationToneProvider = { currentUri },
                customTonePlayerFactory = {
                    AndroidUiCustomTonePlayer(
                        context = app,
                        ringtoneLookup = { _, uri ->
                            val _ = resolvedUris.add(uri)
                            createTestRingtone()
                        },
                    )
                },
            )

            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
            testScope.advanceUntilIdle()

            nowMs += 500L
            currentUri = readableUri.toString()
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
            testScope.advanceUntilIdle()

            assertEquals(listOf(defaultUri, readableUri), resolvedUris)
            assertEquals(0, pool.playCalls.size)
            assertFalse(coordinator.isFocusHeld)
            sounds.release()
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun unreadableMalformedOrNullRingtoneUrisFallBackToProceduralChime() = withTempDir { dir ->
        val missingAuthority = "app.linkpoint.test.foreground.missing"
        val missingUri = "content://$missingAuthority/deleted"
        registerProvider(missingAuthority) { throw FileNotFoundException("deleted") }

        val validFile = createTempToneFile("foreground_null_ringtone.ogg")
        val validAuthority = "app.linkpoint.test.foreground.nullringtone"
        val nullRingtoneUri = "content://$validAuthority/valid".toUri()
        registerProvider(validAuthority) { uri ->
            if (uri != nullRingtoneUri) return@registerProvider null
            val pfd = ParcelFileDescriptor.open(validFile, ParcelFileDescriptor.MODE_READ_ONLY)
            AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
        }

        try {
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
            val pool = FakeUiSoundPoolHandle()
            val lookupCalls = CopyOnWriteArrayList<Uri>()
            var activeToneUri = missingUri
            var nowMs = 1_000L

            val sounds = LocalUiSounds(
                scope = testScope,
                settings = settings,
                cacheDir = dir,
                policyCoordinator = coordinator,
                poolFactory = { pool },
                clockMs = { nowMs },
                ioDispatcher = dispatcher,
                synthesizer = LocalUiSounds::synthesize,
                notificationToneProvider = { activeToneUri },
                customTonePlayerFactory = {
                    AndroidUiCustomTonePlayer(
                        context = app,
                        ringtoneLookup = { _, uri ->
                            val _ = lookupCalls.add(uri)
                            null
                        },
                    )
                },
            )

            // 1) Deleted content URI fails NotificationToneUriValidator.isReadable -> procedural fallback without lookup.
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
            testScope.advanceUntilIdle()
            assertEquals(1, pool.playCalls.size)
            assertTrue("Unreadable URI should fail before RingtoneManager lookup", lookupCalls.isEmpty())

            // 2) Malformed URI fails validation -> procedural fallback without lookup.
            nowMs += 500L
            activeToneUri = "not-a-valid-scheme"
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
            testScope.advanceUntilIdle()
            assertEquals(2, pool.playCalls.size)
            assertTrue(lookupCalls.isEmpty())

            // 3) Readable URI where RingtoneManager.getRingtone returns null -> procedural fallback.
            nowMs += 500L
            activeToneUri = nullRingtoneUri.toString()
            assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
            testScope.advanceUntilIdle()
            assertEquals(3, pool.playCalls.size)
            assertEquals(listOf(nullRingtoneUri), lookupCalls)
            assertFalse(coordinator.isFocusHeld)
            sounds.release()
        } finally {
            val _ = validFile.delete()
        }
    }

    @Test
    fun completionPollingStopsRingtoneAndReleasesFocusPromptlyWhenPlaybackEnds() = withTempDir { dir ->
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
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { "content://media/external/audio/media/99" },
            customTonePlayerFactory = { PollingFakeCustomTonePlayer(playing = true).also { players.add(it) } },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)
        val player = players.single()
        assertEquals(1, player.startCount)
        assertTrue(coordinator.isFocusHeld)

        // Still playing after one poll interval -> stays active and retains focus.
        testScope.advanceTimeBy(LocalUiSounds.CUSTOM_TONE_COMPLETION_POLL_INTERVAL_MS)
        testScope.runCurrent()
        assertEquals(1, player.pollCount)
        assertEquals(0, player.releaseCount)
        assertTrue(coordinator.isFocusHeld)

        // Ringtone finishes playing -> next poll promptly stops, releases, and abandons focus well before 4s cap.
        player.playing = false
        testScope.advanceTimeBy(LocalUiSounds.CUSTOM_TONE_COMPLETION_POLL_INTERVAL_MS)
        testScope.runCurrent()
        assertEquals(1, player.stopCount)
        assertEquals(1, player.releaseCount)
        assertFalse(coordinator.isFocusHeld)
        assertEquals(0, coordinator.activeLeases)
        sounds.release()
    }

    @Test
    fun focusDenialRollsBackCooldownSoImmediateRetrySucceedsOnceFocusIsGranted() = withTempDir { dir ->
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val settings = MutableStateFlow(AudioSettings(uiSoundsOn = true, uiSoundsVolume = 0.8f))
        val bridge = FakeSystemAudioBridge(uiChimeFocusResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val coordinator = UiAudioPolicyCoordinator(
            policyGate = SystemAudioPolicyGate(bridge),
            audioFocusCoordinator = AppAudioFocusCoordinator(bridge),
            isAppInForeground = { true },
            isVoiceActive = { false },
        )
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()
        var nowMs = 1_000L

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { nowMs },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { "content://media/external/audio/media/55" },
            customTonePlayerFactory = { PollingFakeCustomTonePlayer(playing = true).also { players.add(it) } },
        )

        // 1) First alert with no prior cooldown: focus is denied -> cooldown entry must be removed.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(0, players.size)
        assertFalse(coordinator.isFocusHeld)

        // Immediate retry at the exact same timestamp once focus is granted succeeds instead of being suppressed.
        bridge.uiChimeFocusResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)
        assertEquals(1, players[0].startCount)
        players[0].playing = false
        testScope.advanceTimeBy(LocalUiSounds.CUSTOM_TONE_COMPLETION_POLL_INTERVAL_MS)
        testScope.runCurrent()
        assertFalse(coordinator.isFocusHeld)

        // 2) After cooldown elapses, a second alert encounters focus denial -> lastPlayedMs restores to 1_000L.
        nowMs = 1_000L + LocalUiSounds.cooldownMsFor(UiSoundEffect.IM_RECEIVED)
        bridge.uiChimeFocusResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)

        // Immediate retry at the same timestamp once focus is available succeeds because cooldown rolled back.
        bridge.uiChimeFocusResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(2, players.size)
        assertEquals(1, players[1].startCount)
        assertEquals(0, pool.playCalls.size)
        sounds.release()
    }

    @Test
    fun longPlayingCustomToneIsCappedAtMaxCustomToneDurationMs() = withTempDir { dir ->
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
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { "content://media/external/audio/media/101" },
            customTonePlayerFactory = { PollingFakeCustomTonePlayer(playing = true).also { players.add(it) } },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)
        val player = players.single()

        testScope.advanceTimeBy(LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS - 1L)
        testScope.runCurrent()
        assertEquals(0, player.releaseCount)
        assertTrue(coordinator.isFocusHeld)

        testScope.advanceTimeBy(1L)
        testScope.runCurrent()
        assertEquals(1, player.stopCount)
        assertEquals(1, player.releaseCount)
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }

    @Test
    fun staleDispatchDuringPrepareRollsBackCooldownWithoutFallback() = withTempDir { dir ->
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
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()
        var backgroundDuringPrepare = true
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
            notificationToneProvider = { "content://media/external/audio/media/102" },
            customTonePlayerFactory = {
                PollingFakeCustomTonePlayer(
                    playing = true,
                    onPrepare = {
                        if (backgroundDuringPrepare) {
                            backgroundDuringPrepare = false
                            sounds.onAppBackgrounded()
                        }
                    },
                ).also { players.add(it) }
            },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)
        assertEquals(0, players[0].startCount)
        assertEquals(1, players[0].releaseCount)
        assertEquals(0, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)

        // Returning to foreground at the same timestamp can immediately play because cooldown rolled back.
        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(2, players.size)
        assertEquals(1, players[1].startCount)
        sounds.release()
    }

    @Test
    fun trimMemoryDuringActiveCustomTonePreservesPlaybackAndEnforcesDurationCap() = withTempDir { dir ->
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
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { "content://media/external/audio/media/103" },
            customTonePlayerFactory = { PollingFakeCustomTonePlayer(playing = true).also { players.add(it) } },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)
        val player = players.single()
        assertEquals(1, player.startCount)
        assertTrue(coordinator.isFocusHeld)

        sounds.trimMemory(aggressive = true)
        testScope.runCurrent()
        assertEquals(0, player.stopCount)
        assertEquals(0, player.releaseCount)
        assertTrue(coordinator.isFocusHeld)

        testScope.advanceTimeBy(LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS - 1L)
        testScope.runCurrent()
        assertEquals(0, player.releaseCount)
        assertTrue(coordinator.isFocusHeld)

        testScope.advanceTimeBy(1L)
        testScope.runCurrent()
        assertEquals(1, player.stopCount)
        assertEquals(1, player.releaseCount)
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }

    @Test
    fun trimMemoryDuringCustomTonePreparePreservesPlaybackAndEnforcesDurationCap() = withTempDir { dir ->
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
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()
        var trimDuringPrepare = true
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
            notificationToneProvider = { "content://media/external/audio/media/104" },
            customTonePlayerFactory = {
                PollingFakeCustomTonePlayer(
                    playing = true,
                    onPrepare = {
                        if (trimDuringPrepare) {
                            trimDuringPrepare = false
                            sounds.trimMemory(aggressive = true)
                        }
                    },
                ).also { players.add(it) }
            },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)
        val player = players.single()
        assertEquals(1, player.startCount)
        assertEquals(0, player.stopCount)
        assertEquals(0, player.releaseCount)
        assertEquals(0, pool.playCalls.size)
        assertTrue(coordinator.isFocusHeld)

        testScope.advanceTimeBy(LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS - 1L)
        testScope.runCurrent()
        assertEquals(0, player.releaseCount)
        assertTrue(coordinator.isFocusHeld)

        testScope.advanceTimeBy(1L)
        testScope.runCurrent()
        assertEquals(1, player.stopCount)
        assertEquals(1, player.releaseCount)
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }

    @Test
    fun reclaimCachedWavsDuringActiveCustomToneStopsPlayerAndReleasesFocusImmediately() = withTempDir { dir ->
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
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()

        val sounds = LocalUiSounds(
            scope = testScope,
            settings = settings,
            cacheDir = dir,
            policyCoordinator = coordinator,
            poolFactory = { pool },
            clockMs = { 1_000L },
            ioDispatcher = dispatcher,
            synthesizer = LocalUiSounds::synthesize,
            notificationToneProvider = { "content://media/external/audio/media/105" },
            customTonePlayerFactory = { PollingFakeCustomTonePlayer(playing = true).also { players.add(it) } },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)
        val player = players.single()
        assertEquals(1, player.startCount)
        assertTrue(coordinator.isFocusHeld)

        val _ = sounds.reclaimCachedWavs(Long.MAX_VALUE)
        testScope.runCurrent()
        assertEquals(1, player.stopCount)
        assertEquals(1, player.releaseCount)
        assertFalse(coordinator.isFocusHeld)

        testScope.advanceTimeBy(LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS)
        testScope.runCurrent()
        assertEquals(1, player.stopCount)
        assertEquals(1, player.releaseCount)
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }

    @Test
    fun reclaimCachedWavsDuringCustomTonePrepareCancelsLoadAndReleasesFocus() = withTempDir { dir ->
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
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()
        var reclaimDuringPrepare = true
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
            notificationToneProvider = { "content://media/external/audio/media/106" },
            customTonePlayerFactory = {
                PollingFakeCustomTonePlayer(
                    playing = true,
                    onPrepare = {
                        if (reclaimDuringPrepare) {
                            reclaimDuringPrepare = false
                            val _ = sounds.reclaimCachedWavs(Long.MAX_VALUE)
                        }
                    },
                ).also { players.add(it) }
            },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()
        assertEquals(1, players.size)
        assertEquals(0, players[0].startCount)
        assertEquals(1, players[0].releaseCount)
        assertEquals(0, pool.playCalls.size)
        assertFalse(coordinator.isFocusHeld)
        sounds.release()
    }

    private class RecordingRingtoneHandle(
        private val delegate: Ringtone,
        private val onPlay: ((RecordingRingtoneHandle) -> Unit)? = null,
        private val onStop: ((RecordingRingtoneHandle) -> Unit)? = null,
    ) : AndroidUiCustomTonePlayer.RingtoneHandle {
        @Volatile
        var playingState: Boolean = false
        val playCalls = AtomicInteger(0)
        val stopCalls = AtomicInteger(0)

        override var audioAttributes: AudioAttributes
            get() = delegate.audioAttributes
            set(value) {
                delegate.audioAttributes = value
            }

        override var isLooping: Boolean
            get() = delegate.isLooping
            set(value) {
                delegate.isLooping = value
            }

        override var volume: Float
            get() = delegate.volume
            set(value) {
                delegate.volume = value
            }

        override val isPlaying: Boolean
            get() = playingState

        override fun play() {
            val _ = playCalls.incrementAndGet()
            onPlay?.invoke(this)
            playingState = true
        }

        override fun stop() {
            val _ = stopCalls.incrementAndGet()
            playingState = false
            onStop?.invoke(this)
        }
    }

    @Test
    fun androidUiCustomTonePlayerReleaseBeforeStartReturnsCleanlyWithoutPlaying() {
        val handles = CopyOnWriteArrayList<RecordingRingtoneHandle>()
        val player = AndroidUiCustomTonePlayer(
            context = app,
            isUriReadable = { _, _ -> true },
            ringtoneLookup = { _, _ -> createTestRingtone() },
            handleAdapter = { ringtone ->
                RecordingRingtoneHandle(ringtone).also { handles.add(it) }
            },
        )

        player.prepare("content://media/external/audio/media/201")
        assertEquals(1, handles.size)
        val handle = handles.single()

        player.release()
        player.start()

        assertEquals(0, handle.playCalls.get())
        assertEquals(1, handle.stopCalls.get())
        assertFalse(handle.playingState)
        assertFalse(player.isPlaying())
    }

    @Test
    fun androidUiCustomTonePlayerReleaseDuringPrepareStopsResolvedRingtoneAndSkipsStart() {
        val handles = CopyOnWriteArrayList<RecordingRingtoneHandle>()
        lateinit var player: AndroidUiCustomTonePlayer
        player = AndroidUiCustomTonePlayer(
            context = app,
            isUriReadable = { _, _ -> true },
            ringtoneLookup = { _, _ ->
                // Simulate concurrent release() arriving while RingtoneManager.getRingtone() is running.
                player.release()
                createTestRingtone()
            },
            handleAdapter = { ringtone ->
                RecordingRingtoneHandle(ringtone).also { handles.add(it) }
            },
        )

        player.prepare("content://media/external/audio/media/202")
        player.start()

        assertEquals(1, handles.size)
        val handle = handles.single()
        assertEquals(0, handle.playCalls.get())
        assertEquals(1, handle.stopCalls.get())
        assertFalse(handle.playingState)
        assertFalse(player.isPlaying())
    }

    @Test
    fun androidUiCustomTonePlayerReleaseInsideRingtonePlayStopsPlaybackOutsideLock() {
        val executor = Executors.newSingleThreadExecutor()
        val playCrossThreadCheckPassed = AtomicBoolean(false)
        val stopCrossThreadCheckPassed = AtomicBoolean(false)
        val handles = CopyOnWriteArrayList<RecordingRingtoneHandle>()
        lateinit var player: AndroidUiCustomTonePlayer
        player = AndroidUiCustomTonePlayer(
            context = app,
            isUriReadable = { _, _ -> true },
            ringtoneLookup = { _, _ -> createTestRingtone() },
            handleAdapter = { ringtone ->
                RecordingRingtoneHandle(
                    delegate = ringtone,
                    onPlay = {
                        // Verify play() executes outside stateLock, then simulate a concurrent release()
                        // racing before play() finishes marking playback active.
                        val done = CountDownLatch(1)
                        val _ = executor.submit {
                            val _ = player.isPlaying()
                            playCrossThreadCheckPassed.set(true)
                            done.countDown()
                        }
                        assertTrue(
                            "Ringtone.play() must execute outside stateLock",
                            done.await(5, TimeUnit.SECONDS),
                        )
                        player.release()
                    },
                    onStop = {
                        val done = CountDownLatch(1)
                        val _ = executor.submit {
                            val _ = player.isPlaying()
                            stopCrossThreadCheckPassed.set(true)
                            done.countDown()
                        }
                        assertTrue(
                            "Ringtone.stop() must execute outside stateLock",
                            done.await(5, TimeUnit.SECONDS),
                        )
                    },
                ).also { handles.add(it) }
            },
        )

        try {
            player.prepare("content://media/external/audio/media/203")
            player.start()

            assertEquals(1, handles.size)
            val handle = handles.single()
            assertEquals(1, handle.playCalls.get())
            // release() inside onPlay stopped once before playingState became true, and start()'s
            // post-play() re-check must stop it again so playback does not remain running untracked.
            assertEquals(2, handle.stopCalls.get())
            assertFalse(handle.playingState)
            assertFalse(player.isPlaying())
            assertTrue(playCrossThreadCheckPassed.get())
            assertTrue(stopCrossThreadCheckPassed.get())
        } finally {
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun localUiSoundsStopDuringCustomToneStartStopsPlayerAndSkipsTimeoutJob() = withTempDir { dir ->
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
        val pool = FakeUiSoundPoolHandle()
        val players = CopyOnWriteArrayList<PollingFakeCustomTonePlayer>()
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
            notificationToneProvider = { "content://media/external/audio/media/204" },
            customTonePlayerFactory = {
                PollingFakeCustomTonePlayer(
                    playing = false,
                    onStart = {
                        // Simulate stop() detaching activeCustomTone while player.start() is running.
                        sounds.stop()
                    },
                ).also { players.add(it) }
            },
        )

        assertTrue(sounds.play(UiSoundEffect.IM_RECEIVED))
        testScope.runCurrent()

        assertEquals(1, players.size)
        val player = players.single()
        assertEquals(1, player.startCount)
        assertTrue("Raced custom tone must be stopped after start()", player.stopCount >= 1)
        assertTrue("Raced custom tone must be released after start()", player.releaseCount >= 1)
        assertFalse("Raced custom tone must not remain playing after start()", player.playing)
        assertEquals("Raced stop must not trigger procedural fallback", 0, pool.playCalls.size)
        assertFalse("Focus lease must be abandoned after raced stop", coordinator.isFocusHeld)

        // Advance past MAX_CUSTOM_TONE_DURATION_MS and verify timeoutJob was never launched.
        testScope.advanceTimeBy(LocalUiSounds.MAX_CUSTOM_TONE_DURATION_MS + 500L)
        testScope.runCurrent()
        assertEquals(0, player.pollCount)
        sounds.release()
    }
}
