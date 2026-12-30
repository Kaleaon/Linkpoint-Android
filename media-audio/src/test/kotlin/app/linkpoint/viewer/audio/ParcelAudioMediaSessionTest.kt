package app.linkpoint.viewer.audio

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.Proxy

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class ParcelAudioMediaSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeManagedSession(
        val boundPlayer: Player,
    ) : ManagedMediaSession {
        var releaseCount: Int = 0
            private set

        override val mediaSession: MediaSession? = null

        override fun release() {
            releaseCount++
        }
    }

    /** Lightweight JVM-safe [Player] proxy for testing [MetadataForwardingPlayer] and session lifecycle. */
    private fun createStubPlayer(): Player {
        val listeners = mutableSetOf<Player.Listener>()
        val emptyCommands = Player.Commands.Builder().build()
        return Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
        ) { _, method, args ->
            when (method.name) {
                "addListener" -> {
                    val listener = args?.firstOrNull() as? Player.Listener
                    if (listener != null) {
                        val _ = listeners.add(listener)
                    }
                    null
                }

                "removeListener" -> {
                    val listener = args?.firstOrNull() as? Player.Listener
                    if (listener != null) {
                        val _ = listeners.remove(listener)
                    }
                    null
                }

                "getAvailableCommands" -> emptyCommands

                "getMediaMetadata" -> MediaMetadata.EMPTY

                "getCurrentMediaItem" -> null

                "equals" -> false

                "hashCode" -> System.identityHashCode(listeners)

                "toString" -> "StubPlayer"

                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Float::class.javaPrimitiveType -> 0f
                    Double::class.javaPrimitiveType -> 0.0
                    else -> null
                }
            }
        } as Player
    }

    @Test
    fun `maps full ICY track, station, parcel, and region into MediaMetadata`() {
        val meta = StreamMeta(
            nowPlaying = "Daft Punk - Around the World",
            station = "Club Neon Radio",
            resolvedUrl = "https://stream.example/club.mp3",
            bitrateKbps = 128,
        )

        val mapped = ParcelAudioMediaMetadataMapper.toMediaMetadata(
            meta = meta,
            parcelName = "Club Neon",
            regionName = "CyberCity",
            fallbackTitle = "Parcel audio",
        )

        assertEquals("Daft Punk - Around the World", mapped.title?.toString())
        assertEquals("Daft Punk - Around the World", mapped.displayTitle?.toString())
        assertEquals("Club Neon Radio", mapped.artist?.toString())
        assertEquals("Club Neon Radio", mapped.station?.toString())
        assertEquals("Club Neon · CyberCity", mapped.subtitle?.toString())
    }

    @Test
    fun `maps station-only StreamMeta with parcel and region subtitle without duplicating title`() {
        val meta = StreamMeta(
            nowPlaying = null,
            station = "SomaFM Groove Salad",
        )

        val mapped = ParcelAudioMediaMetadataMapper.toMediaMetadata(
            meta = meta,
            parcelName = "Chill Lounge",
            regionName = "Serenity",
            fallbackTitle = "Parcel audio",
        )

        assertEquals("SomaFM Groove Salad", mapped.title?.toString())
        assertEquals("Chill Lounge · Serenity", mapped.artist?.toString())
        assertEquals("SomaFM Groove Salad", mapped.station?.toString())
        assertEquals("Chill Lounge · Serenity", mapped.subtitle?.toString())
    }

    @Test
    fun `maps parcel and region when StreamMeta has no ICY fields and deduplicates identical names`() {
        val distinct = ParcelAudioMediaMetadataMapper.toMediaMetadata(
            meta = StreamMeta(),
            parcelName = "Jazz Beach",
            regionName = "Sunset Isle",
            fallbackTitle = "Parcel audio",
        )
        assertEquals("Jazz Beach", distinct.title?.toString())
        assertEquals("Sunset Isle", distinct.artist?.toString())
        assertNull(distinct.station)
        assertEquals("Jazz Beach · Sunset Isle", distinct.subtitle?.toString())

        val sameName = ParcelAudioMediaMetadataMapper.toMediaMetadata(
            meta = StreamMeta(),
            parcelName = "Sandbox",
            regionName = "sandbox",
            fallbackTitle = "Parcel audio",
        )
        assertEquals("Sandbox", sameName.title?.toString())
        assertNull(sameName.artist)
        assertEquals("Sandbox", sameName.subtitle?.toString())
    }

    @Test
    fun `falls back cleanly when offline custom stream has no metadata or parcel`() {
        val mapped = ParcelAudioMediaMetadataMapper.toMediaMetadata(
            meta = StreamMeta(resolvedUrl = "https://radio.example/live.mp3"),
            parcelName = null,
            regionName = null,
            fallbackTitle = "Parcel audio",
        )

        assertEquals("Parcel audio", mapped.title?.toString())
        assertNull(mapped.artist)
        assertNull(mapped.station)
        assertNull(mapped.subtitle)
    }

    @Test
    fun `controller creates session, updates metadata in place, swaps on new player, and releases cleanly`() {
        val createdSessions = mutableListOf<FakeManagedSession>()
        val controller = ParcelAudioMediaSessionController(
            sessionFactory = { player ->
                FakeManagedSession(player).also { createdSessions += it }
            },
            onPlayCommand = {},
            onPauseCommand = {},
            onStopCommand = {},
        )

        val player1 = createStubPlayer()
        controller.sync(
            player = player1,
            active = true,
            meta = StreamMeta(nowPlaying = "Track 1", station = "DJ Stream"),
            parcelName = "Club Alpha",
            regionName = "Nightfall",
            fallbackTitle = "Parcel audio",
            isPlaying = true,
        )

        assertTrue(controller.isSessionActive)
        assertEquals(1, createdSessions.size)
        assertEquals("Track 1", controller.currentMediaMetadata?.title?.toString())
        assertEquals("Club Alpha · Nightfall", controller.currentMediaMetadata?.subtitle?.toString())
        assertTrue(controller.notificationState.value.active)
        assertTrue(controller.notificationState.value.isPlaying)

        // Observe metadata updates pushed to the forwarding player's listeners.
        val observedTitles = mutableListOf<String?>()
        createdSessions.first().boundPlayer.addListener(object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                observedTitles += mediaMetadata.title?.toString()
            }
        })

        // Updating StreamMeta updates metadata in place without recreating the MediaSession.
        controller.sync(
            player = player1,
            active = true,
            meta = StreamMeta(nowPlaying = "Track 2", station = "DJ Stream"),
            parcelName = "Club Alpha",
            regionName = "Nightfall",
            fallbackTitle = "Parcel audio",
            isPlaying = true,
        )
        assertEquals(1, createdSessions.size)
        assertEquals(0, createdSessions[0].releaseCount)
        assertEquals("Track 2", controller.currentMediaMetadata?.title?.toString())
        assertEquals(listOf("Track 2"), observedTitles)

        // Swapping to a new ExoPlayer instance releases the previous MediaSession first.
        val player2 = createStubPlayer()
        controller.sync(
            player = player2,
            active = true,
            meta = StreamMeta(nowPlaying = "Track 3", station = "DJ Stream"),
            parcelName = "Club Beta",
            regionName = "Daybreak",
            fallbackTitle = "Parcel audio",
            isPlaying = false,
        )
        assertEquals(2, createdSessions.size)
        assertEquals(1, createdSessions[0].releaseCount)
        assertEquals(0, createdSessions[1].releaseCount)
        assertFalse(controller.notificationState.value.isPlaying)

        // Stopping / disconnecting releases the active MediaSession and clears notification state.
        controller.sync(
            player = player2,
            active = false,
            meta = StreamMeta(),
            parcelName = null,
            regionName = null,
            fallbackTitle = "Parcel audio",
            isPlaying = false,
        )
        assertFalse(controller.isSessionActive)
        assertEquals(1, createdSessions[1].releaseCount)
        assertFalse(controller.notificationState.value.active)
        assertNull(controller.notificationState.value.metadata)

        // Idempotent release does not double-release.
        controller.release()
        assertEquals(1, createdSessions[0].releaseCount)
        assertEquals(1, createdSessions[1].releaseCount)
    }

    @Test
    fun `forwarding player routes Bluetooth and lock-screen transport commands to callbacks`() {
        var playCalls = 0
        var pauseCalls = 0
        var stopCalls = 0
        val forwarding = MetadataForwardingPlayer(
            wrapped = createStubPlayer(),
            initialMetadata = MediaMetadata.EMPTY,
            onPlayCommand = { playCalls++ },
            onPauseCommand = { pauseCalls++ },
            onStopCommand = { stopCalls++ },
        )

        forwarding.play()
        forwarding.setPlayWhenReady(true)
        forwarding.pause()
        forwarding.setPlayWhenReady(false)
        forwarding.stop()

        assertEquals(2, playCalls)
        assertEquals(2, pauseCalls)
        assertEquals(1, stopCalls)
        assertTrue(forwarding.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
        assertTrue(forwarding.isCommandAvailable(Player.COMMAND_STOP))
        assertTrue(forwarding.isCommandAvailable(Player.COMMAND_GET_METADATA))
        assertTrue(forwarding.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM))
    }

    @Test
    fun `playback control logic respects mute state and user-stopped URL`() {
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldPlayMusic(
                allowMusicHere = true,
                effectiveMusicOn = true,
                effectiveMusicUrl = "https://stream.example/a.mp3",
                stoppedMusicUrl = null,
            ),
        )
        // Stopped URL blocks playback for that same stream until URL changes.
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldPlayMusic(
                allowMusicHere = true,
                effectiveMusicOn = true,
                effectiveMusicUrl = "https://stream.example/a.mp3",
                stoppedMusicUrl = "https://stream.example/a.mp3",
            ),
        )
        // Teleporting to a new parcel with a different URL resumes naturally.
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldPlayMusic(
                allowMusicHere = true,
                effectiveMusicOn = true,
                effectiveMusicUrl = "https://stream.example/b.mp3",
                stoppedMusicUrl = "https://stream.example/a.mp3",
            ),
        )
        // Master mute blocks resume and deactivates the session.
        assertFalse(ParcelAudioPlaybackControlLogic.canResumeFromMediaControls(masterMuted = true))
        assertTrue(ParcelAudioPlaybackControlLogic.canResumeFromMediaControls(masterMuted = false))
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldKeepSessionActive(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = true,
            ),
        )
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldKeepSessionActive(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
            ),
        )
    }

    @Test
    fun `reconnect continuity retains FGS media state across reconnect until parcel arrives or reconnect ends`() {
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = false,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = true,
                connectionState = ConnectionState.DISCONNECTED,
                hasParcelData = false,
            ),
        )
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = false,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = true,
                connectionState = ConnectionState.CONNECTED,
                hasParcelData = false,
            ),
        )
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = false,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = true,
                connectionState = ConnectionState.CONNECTED,
                hasParcelData = true,
            ),
        )
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = false,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.DISCONNECTED,
                hasParcelData = false,
            ),
        )
    }

    @Test
    fun `headset PTT standby keeps MediaSession active when parcel audio is stopped and swaps cleanly`() {
        val createdSessions = mutableListOf<FakeManagedSession>()
        val standbyPlayer = createStubPlayer()
        val controller = ParcelAudioMediaSessionController(
            sessionFactory = { player ->
                FakeManagedSession(player).also { createdSessions += it }
            },
            onPlayCommand = {},
            onPauseCommand = {},
            onStopCommand = {},
            standbyPlayerFactory = { standbyPlayer },
        )

        // Parcel audio stopped, but background headset PTT standby is active.
        controller.sync(
            player = null,
            active = false,
            meta = StreamMeta(),
            parcelName = null,
            regionName = null,
            fallbackTitle = "Parcel audio",
            isPlaying = false,
            headsetPttStandby = true,
        )

        assertTrue(controller.isSessionActive)
        assertTrue(controller.isStandbySessionActive)
        assertEquals(1, createdSessions.size)
        assertFalse(controller.notificationState.value.active)
        assertNull(controller.notificationState.value.metadata)

        // Repeated standby sync reuses the existing standby session without recreating it.
        controller.sync(
            player = null,
            active = false,
            meta = StreamMeta(),
            parcelName = null,
            regionName = null,
            fallbackTitle = "Parcel audio",
            isPlaying = false,
            headsetPttStandby = true,
        )
        assertEquals(1, createdSessions.size)
        assertEquals(0, createdSessions[0].releaseCount)

        // Starting parcel audio replaces the standby session cleanly.
        val realPlayer = createStubPlayer()
        controller.sync(
            player = realPlayer,
            active = true,
            meta = StreamMeta(nowPlaying = "Track A"),
            parcelName = "Club",
            regionName = "Grid",
            fallbackTitle = "Parcel audio",
            isPlaying = true,
            headsetPttStandby = true,
        )
        assertTrue(controller.isSessionActive)
        assertFalse(controller.isStandbySessionActive)
        assertEquals(2, createdSessions.size)
        assertEquals(1, createdSessions[0].releaseCount)
        assertTrue(controller.notificationState.value.active)

        // Stopping parcel audio while standby remains true transitions back to standby without notification.
        controller.sync(
            player = null,
            active = false,
            meta = StreamMeta(),
            parcelName = null,
            regionName = null,
            fallbackTitle = "Parcel audio",
            isPlaying = false,
            headsetPttStandby = true,
        )
        assertTrue(controller.isSessionActive)
        assertTrue(controller.isStandbySessionActive)
        assertEquals(3, createdSessions.size)
        assertEquals(1, createdSessions[1].releaseCount)
        assertFalse(controller.notificationState.value.active)

        // Ending headset PTT standby releases the standby session cleanly.
        controller.sync(
            player = null,
            active = false,
            meta = StreamMeta(),
            parcelName = null,
            regionName = null,
            fallbackTitle = "Parcel audio",
            isPlaying = false,
            headsetPttStandby = false,
        )
        assertFalse(controller.isSessionActive)
        assertFalse(controller.isStandbySessionActive)
        assertEquals(1, createdSessions[2].releaseCount)
    }

    @Test
    fun `external session standby keeps ParcelAudioBridgePlayer ready without notification and returns to idle when standby ends`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val router = ParcelAudioAutoCommandRouter(
            isMasterMuted = { false },
            isMeteredBlocked = { false },
            onPlayDefault = {},
            onPlayParcelMusic = { true },
            onPlayParcelMedia = { true },
            onPlayCustomStream = { true },
            onPause = {},
            onStop = {},
        )
        val bridgePlayer = ParcelAudioBridgePlayer(Looper.getMainLooper(), router)
        val externalSession = MediaSession.Builder(context, bridgePlayer)
            .setId("test_external_headset_ptt_standby")
            .build()
        val controller = ParcelAudioMediaSessionController(
            sessionFactory = { FakeManagedSession(it) },
            onPlayCommand = {},
            onPauseCommand = {},
            onStopCommand = {},
        )

        try {
            controller.attachExternalSession(externalSession) { active, isPlaying, metadata, standby ->
                bridgePlayer.updatePlaybackState(
                    isActive = active,
                    isPlaying = isPlaying,
                    metadata = metadata,
                    standby = standby,
                )
            }

            // 1. Active playback populates bridge player metadata, playlist, and notification state.
            controller.sync(
                player = createStubPlayer(),
                active = true,
                meta = StreamMeta(nowPlaying = "Track A"),
                parcelName = "Club",
                regionName = "Grid",
                fallbackTitle = "Parcel audio",
                isPlaying = true,
                headsetPttStandby = true,
            )
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(Player.STATE_READY, bridgePlayer.playbackState)
            assertTrue(bridgePlayer.playWhenReady)
            assertEquals("Track A", bridgePlayer.mediaMetadata.title?.toString())
            assertEquals(1, bridgePlayer.mediaItemCount)
            assertTrue(controller.isSessionActive)
            assertFalse(controller.isStandbySessionActive)
            assertTrue(controller.notificationState.value.active)

            // 2. Stopping playback while headsetPttStandby is true keeps bridge player STATE_READY
            // with playWhenReady=false, cleared metadata/playlist, and inactive notificationState.
            controller.sync(
                player = null,
                active = false,
                meta = StreamMeta(),
                parcelName = null,
                regionName = null,
                fallbackTitle = "Parcel audio",
                isPlaying = false,
                headsetPttStandby = true,
            )
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(Player.STATE_READY, bridgePlayer.playbackState)
            assertFalse(bridgePlayer.playWhenReady)
            assertEquals(MediaMetadata.EMPTY, bridgePlayer.mediaMetadata)
            assertNull(bridgePlayer.mediaMetadata.title)
            assertEquals(MEDIA_ID_HEADSET_PTT_STANDBY, bridgePlayer.currentMediaItem?.mediaId)
            assertEquals(MediaMetadata.EMPTY, bridgePlayer.currentMediaItem?.mediaMetadata)
            assertTrue(controller.isSessionActive)
            assertTrue(controller.isStandbySessionActive)
            assertFalse(controller.notificationState.value.active)
            assertNull(controller.notificationState.value.mediaSession)

            // 3. Ending headsetPttStandby returns bridge player to STATE_IDLE.
            controller.sync(
                player = null,
                active = false,
                meta = StreamMeta(),
                parcelName = null,
                regionName = null,
                fallbackTitle = "Parcel audio",
                isPlaying = false,
                headsetPttStandby = false,
            )
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(Player.STATE_IDLE, bridgePlayer.playbackState)
            assertFalse(bridgePlayer.playWhenReady)
            assertEquals(0, bridgePlayer.mediaItemCount)
            assertFalse(controller.isStandbySessionActive)
            assertFalse(controller.notificationState.value.active)

            // 4. release() and detachExternalSession() both clear standbySessionActive.
            controller.sync(
                player = null,
                active = false,
                meta = StreamMeta(),
                parcelName = null,
                regionName = null,
                fallbackTitle = "Parcel audio",
                isPlaying = false,
                headsetPttStandby = true,
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(controller.isStandbySessionActive)
            assertEquals(Player.STATE_READY, bridgePlayer.playbackState)

            controller.release()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(controller.isStandbySessionActive)
            assertEquals(Player.STATE_IDLE, bridgePlayer.playbackState)

            controller.sync(
                player = null,
                active = false,
                meta = StreamMeta(),
                parcelName = null,
                regionName = null,
                fallbackTitle = "Parcel audio",
                isPlaying = false,
                headsetPttStandby = true,
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(controller.isStandbySessionActive)

            controller.detachExternalSession(externalSession)
            assertFalse(controller.isStandbySessionActive)
            assertFalse(controller.hasExternalSession)
        } finally {
            externalSession.release()
            bridgePlayer.release()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
