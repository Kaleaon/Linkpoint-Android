package app.linkpoint.viewer.audio

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MediaState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelAudioPlayerOverrideTest {

    @Test
    fun simulatorPlayingStopsInOneTapAndResumesOnNextTap() {
        // Simulator commands PLAY while override is FOLLOW_SIMULATOR -> playing
        assertTrue(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = true,
                mediaOn = true,
                hasAudioMedia = true,
                simulatorState = MediaState.PLAYING,
                override = MediaUserOverride.FOLLOW_SIMULATOR,
            ),
        )

        // One tap on "Stop Media" transitions to FORCE_STOP and halts playback
        val stoppedOverride = ParcelMediaOverrideLogic.nextOverrideForToggle(
            currentlyPlaying = true,
            simulatorState = MediaState.PLAYING,
        )
        assertEquals(MediaUserOverride.FORCE_STOP, stoppedOverride)
        assertFalse(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = true,
                mediaOn = true,
                hasAudioMedia = true,
                simulatorState = MediaState.PLAYING,
                override = stoppedOverride,
            ),
        )

        // Next tap on "Play Media" transitions back to FOLLOW_SIMULATOR and resumes playback
        val resumedOverride = ParcelMediaOverrideLogic.nextOverrideForToggle(
            currentlyPlaying = false,
            simulatorState = MediaState.PLAYING,
        )
        assertEquals(MediaUserOverride.FOLLOW_SIMULATOR, resumedOverride)
        assertTrue(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = true,
                mediaOn = true,
                hasAudioMedia = true,
                simulatorState = MediaState.PLAYING,
                override = resumedOverride,
            ),
        )
    }

    @Test
    fun residentManualPlayWhileSimulatorStoppedAndSubsequentStop() {
        val playOverride = ParcelMediaOverrideLogic.nextOverrideForToggle(
            currentlyPlaying = false,
            simulatorState = MediaState.STOPPED,
        )
        assertEquals(MediaUserOverride.FORCE_PLAY, playOverride)
        assertTrue(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = true,
                mediaOn = true,
                hasAudioMedia = true,
                simulatorState = MediaState.STOPPED,
                override = playOverride,
            ),
        )

        // Reconciling while simulator stays STOPPED on the same URL preserves FORCE_PLAY
        assertEquals(
            MediaUserOverride.FORCE_PLAY,
            ParcelMediaOverrideLogic.reconcileOverride(
                currentOverride = MediaUserOverride.FORCE_PLAY,
                previousMediaUrl = "https://stream.example/a.mp3",
                currentMediaUrl = "https://stream.example/a.mp3",
                simulatorState = MediaState.STOPPED,
            ),
        )

        // Tapping Stop while simulator is STOPPED returns to FOLLOW_SIMULATOR and stops playback
        val stopOverride = ParcelMediaOverrideLogic.nextOverrideForToggle(
            currentlyPlaying = true,
            simulatorState = MediaState.STOPPED,
        )
        assertEquals(MediaUserOverride.FOLLOW_SIMULATOR, stopOverride)
        assertFalse(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = true,
                mediaOn = true,
                hasAudioMedia = true,
                simulatorState = MediaState.STOPPED,
                override = stopOverride,
            ),
        )
    }

    @Test
    fun forceStopResetsOnUrlChangeAndOnSimulatorStopOrUnload() {
        // URL change resets FORCE_STOP to FOLLOW_SIMULATOR
        assertEquals(
            MediaUserOverride.FOLLOW_SIMULATOR,
            ParcelMediaOverrideLogic.reconcileOverride(
                currentOverride = MediaUserOverride.FORCE_STOP,
                previousMediaUrl = "https://stream.example/a.mp3",
                currentMediaUrl = "https://stream.example/b.mp3",
                simulatorState = MediaState.PLAYING,
            ),
        )

        // Simulator STOP command resets FORCE_STOP to FOLLOW_SIMULATOR
        assertEquals(
            MediaUserOverride.FOLLOW_SIMULATOR,
            ParcelMediaOverrideLogic.reconcileOverride(
                currentOverride = MediaUserOverride.FORCE_STOP,
                previousMediaUrl = "https://stream.example/a.mp3",
                currentMediaUrl = "https://stream.example/a.mp3",
                simulatorState = MediaState.STOPPED,
            ),
        )

        // Simulator UNLOAD command (URL cleared + STOPPED) resets FORCE_STOP to FOLLOW_SIMULATOR
        assertEquals(
            MediaUserOverride.FOLLOW_SIMULATOR,
            ParcelMediaOverrideLogic.reconcileOverride(
                currentOverride = MediaUserOverride.FORCE_STOP,
                previousMediaUrl = "https://stream.example/a.mp3",
                currentMediaUrl = null,
                simulatorState = MediaState.STOPPED,
            ),
        )

        // FORCE_STOP persists while simulator stays PLAYING on the same URL
        assertEquals(
            MediaUserOverride.FORCE_STOP,
            ParcelMediaOverrideLogic.reconcileOverride(
                currentOverride = MediaUserOverride.FORCE_STOP,
                previousMediaUrl = "https://stream.example/a.mp3",
                currentMediaUrl = "https://stream.example/a.mp3",
                simulatorState = MediaState.PLAYING,
            ),
        )
    }

    @Test
    fun masterMuteOrDisconnectedBlocksMediaRegardlessOfOverride() {
        assertFalse(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = true,
                mediaOn = false, // effectiveMediaOn is false when masterMuted is true
                hasAudioMedia = true,
                simulatorState = MediaState.PLAYING,
                override = MediaUserOverride.FORCE_PLAY,
            ),
        )
        assertFalse(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = false,
                mediaOn = true,
                hasAudioMedia = true,
                simulatorState = MediaState.PLAYING,
                override = MediaUserOverride.FORCE_PLAY,
            ),
        )
    }

    @Test
    fun parcelAudioStateIsMediaPlayingReflectsLivePlayback() {
        assertFalse(ParcelAudioState().isMediaPlaying)
        assertTrue(ParcelAudioState(mediaWanted = true).isMediaPlaying)
        assertTrue(ParcelAudioState(mediaStatus = StreamStatus.PLAYING).isMediaPlaying)
        assertTrue(ParcelAudioState(mediaStatus = StreamStatus.PREPARING).isMediaPlaying)
        assertFalse(ParcelAudioState(mediaWanted = false, mediaStatus = StreamStatus.PAUSED).isMediaPlaying)
    }

    @Test
    fun meteredGatePausesParcelMusicAndMediaUntilUserOverrides() {
        // Data saver active with no user override -> gate blocks both music and audio media
        val blocked = ParcelAudioPlaybackControlLogic.isMeteredGateBlocking(
            dataSaverActive = true,
            meteredOverrideActive = false,
        )
        assertTrue(blocked)
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldPlayMusic(
                allowMusicHere = true,
                effectiveMusicOn = true,
                effectiveMusicUrl = "https://radio.example/stream.mp3",
                stoppedMusicUrl = null,
                meteredBlocked = blocked,
            ),
        )
        assertFalse(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = true,
                mediaOn = true,
                hasAudioMedia = true,
                simulatorState = MediaState.PLAYING,
                override = MediaUserOverride.FOLLOW_SIMULATOR,
                meteredBlocked = blocked,
            ),
        )

        // User taps "Play anyway" (session-scoped override) -> gate lifts for both music and media
        val unblockedByOverride = ParcelAudioPlaybackControlLogic.isMeteredGateBlocking(
            dataSaverActive = true,
            meteredOverrideActive = true,
        )
        assertFalse(unblockedByOverride)
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldPlayMusic(
                allowMusicHere = true,
                effectiveMusicOn = true,
                effectiveMusicUrl = "https://radio.example/stream.mp3",
                stoppedMusicUrl = null,
                meteredBlocked = unblockedByOverride,
            ),
        )
        assertTrue(
            ParcelMediaOverrideLogic.shouldPlayMedia(
                connected = true,
                mediaOn = true,
                hasAudioMedia = true,
                simulatorState = MediaState.PLAYING,
                override = MediaUserOverride.FOLLOW_SIMULATOR,
                meteredBlocked = unblockedByOverride,
            ),
        )

        // Returning to Wi-Fi (dataSaverActive = false) -> gate lifts even without override
        assertFalse(
            ParcelAudioPlaybackControlLogic.isMeteredGateBlocking(
                dataSaverActive = false,
                meteredOverrideActive = false,
            ),
        )
    }

    @Test
    fun allowsParcelStreamsPreservesReconnectingAndTearsDownDisconnected() {
        assertTrue(ParcelAudioPlaybackControlLogic.allowsParcelStreams(ConnectionState.CONNECTED))
        assertTrue(ParcelAudioPlaybackControlLogic.allowsParcelStreams(ConnectionState.RECONNECTING))
        assertFalse(ParcelAudioPlaybackControlLogic.allowsParcelStreams(ConnectionState.DISCONNECTED))
        assertFalse(ParcelAudioPlaybackControlLogic.allowsParcelStreams(ConnectionState.CONNECTING))
        assertFalse(ParcelAudioPlaybackControlLogic.allowsParcelStreams(ConnectionState.LOGGING_OUT))

        // During RECONNECTING, parcel music and audio media remain configured so handover reconnects work.
        val reconnectingAllowed = ParcelAudioPlaybackControlLogic.allowsParcelStreams(ConnectionState.RECONNECTING)
        val musicDuringReconnect = ParcelAudioPlaybackControlLogic.shouldPlayMusic(
            allowMusicHere = reconnectingAllowed,
            effectiveMusicOn = true,
            effectiveMusicUrl = "https://parcel.example/music.mp3",
            stoppedMusicUrl = null,
        )
        val mediaDuringReconnect = ParcelMediaOverrideLogic.shouldPlayMedia(
            connected = reconnectingAllowed,
            mediaOn = true,
            hasAudioMedia = true,
            simulatorState = MediaState.PLAYING,
            override = MediaUserOverride.FOLLOW_SIMULATOR,
        )
        assertTrue(musicDuringReconnect)
        assertTrue(mediaDuringReconnect)
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldKeepSessionActive(
                musicConfigured = musicDuringReconnect,
                mediaConfigured = mediaDuringReconnect,
                masterMuted = false,
            ),
        )

        // When RECONNECTING fails and enters DISCONNECTED, parcel streams tear down and continuity clears.
        val disconnectedAllowed = ParcelAudioPlaybackControlLogic.allowsParcelStreams(ConnectionState.DISCONNECTED)
        val musicAfterDisconnect = ParcelAudioPlaybackControlLogic.shouldPlayMusic(
            allowMusicHere = disconnectedAllowed,
            effectiveMusicOn = true,
            effectiveMusicUrl = "https://parcel.example/music.mp3",
            stoppedMusicUrl = null,
        )
        val mediaAfterDisconnect = ParcelMediaOverrideLogic.shouldPlayMedia(
            connected = disconnectedAllowed,
            mediaOn = true,
            hasAudioMedia = true,
            simulatorState = MediaState.PLAYING,
            override = MediaUserOverride.FOLLOW_SIMULATOR,
        )
        assertFalse(musicAfterDisconnect)
        assertFalse(mediaAfterDisconnect)
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldKeepSessionActive(
                musicConfigured = musicAfterDisconnect,
                mediaConfigured = mediaAfterDisconnect,
                masterMuted = false,
            ),
        )
    }

    @Test
    fun parcelAudioStateMediaContinuityActiveDecouplesFromTransientPauseAndError() {
        // Transient pause or reconnect error drops isAnyStreamActive to false while continuity stays true.
        val pausedState = ParcelAudioState(
            music = StreamStatus.PAUSED,
            mediaStatus = StreamStatus.IDLE,
            mediaContinuityActive = true,
        )
        assertFalse(pausedState.isAnyStreamActive)
        assertTrue(pausedState.mediaContinuityActive)

        val errorReconnectState = ParcelAudioState(
            music = StreamStatus.ERROR,
            mediaStatus = StreamStatus.IDLE,
            mediaContinuityActive = true,
        )
        assertFalse(errorReconnectState.isAnyStreamActive)
        assertTrue(errorReconnectState.mediaContinuityActive)

        // Explicit stop, mute, or disconnect clears both active playback and continuity.
        val stoppedState = ParcelAudioState(
            music = StreamStatus.IDLE,
            mediaStatus = StreamStatus.IDLE,
            mediaContinuityActive = false,
        )
        assertFalse(stoppedState.isAnyStreamActive)
        assertFalse(stoppedState.mediaContinuityActive)
    }

    @Test
    fun shouldRetainMediaContinuityAcrossFullAutoReconnectAndPreParcelConnected() {
        // Active continuity before disconnect stays true across DISCONNECTED and CONNECTING while auto-reconnect is active.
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
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = true,
                connectionState = ConnectionState.CONNECTING,
                hasParcelData = false,
            ),
        )

        // Once CONNECTED, continuity remains latched while awaiting the first ParcelProperties packet
        // even after reconnectSnapshotActive and autoReconnectActive have flipped back to false.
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

        // When ParcelProperties arrives for a parcel without audio, continuity clears.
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

        // When ParcelProperties arrives with a music stream, continuity stays true.
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.CONNECTED,
                hasParcelData = true,
            ),
        )
    }

    @Test
    fun shouldRetainMediaContinuityClearsOnMuteStopLogoutAbortAndWithoutPriorAudio() {
        // Master mute always clears continuity even during auto-reconnect.
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = false,
                mediaConfigured = false,
                masterMuted = true,
                wasContinuityActive = true,
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = true,
                connectionState = ConnectionState.DISCONNECTED,
                hasParcelData = false,
            ),
        )

        // Explicit user stop (or never having active audio) does not retain continuity during auto-reconnect.
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = false,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = false,
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.DISCONNECTED,
                hasParcelData = false,
            ),
        )

        // Explicit logout never retains continuity.
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = false,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = true,
                connectionState = ConnectionState.LOGGING_OUT,
                hasParcelData = false,
            ),
        )

        // Reconnect abort or exhaustion while DISCONNECTED clears continuity once reconnectContinuityActive drops.
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = false,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = true,
                connectionState = ConnectionState.DISCONNECTED,
                hasParcelData = false,
            ),
        )
    }

    @Test
    fun muteWhenMinimizedDefaultsTrueAndImmediatelyMutesLocalParcelPlaybackInBackground() {
        val defaultCfg = AudioSettings()
        assertTrue("muteWhenMinimized must default to true", defaultCfg.muteWhenMinimized)
        assertFalse(defaultCfg.isMutedForForegroundState(appInForeground = true))
        assertTrue(defaultCfg.isMutedForForegroundState(appInForeground = false))

        // Foreground: music and media play at configured volumes and want media focus.
        val fgOutput = ParcelAudioPlaybackControlLogic.resolveLocalPlaybackOutput(
            musicWanted = true,
            mediaWanted = true,
            cfg = defaultCfg,
            appInForeground = true,
            focusState = MediaFocusState.GAINED,
        )
        assertTrue(fgOutput.musicWanted)
        assertTrue(fgOutput.mediaWanted)
        assertTrue(fgOutput.focusWanted)
        assertTrue(fgOutput.allowAudioOutput)
        assertEquals(defaultCfg.effectiveMusicVolume, fgOutput.musicVolume, 0.0001f)
        assertEquals(defaultCfg.effectiveMediaVolume, fgOutput.mediaVolume, 0.0001f)

        // Backgrounded with muteWhenMinimized = true: immediately pause local streams, zero volumes, release focus.
        val bgOutput = ParcelAudioPlaybackControlLogic.resolveLocalPlaybackOutput(
            musicWanted = true,
            mediaWanted = true,
            cfg = defaultCfg,
            appInForeground = false,
            focusState = MediaFocusState.GAINED,
        )
        assertFalse(bgOutput.musicWanted)
        assertFalse(bgOutput.mediaWanted)
        assertFalse(bgOutput.focusWanted)
        assertFalse(bgOutput.allowAudioOutput)
        assertEquals(0f, bgOutput.musicVolume, 0.0001f)
        assertEquals(0f, bgOutput.mediaVolume, 0.0001f)

        // Return to foreground: streams automatically resume at full configured volumes.
        val resumedOutput = ParcelAudioPlaybackControlLogic.resolveLocalPlaybackOutput(
            musicWanted = true,
            mediaWanted = true,
            cfg = defaultCfg,
            appInForeground = true,
            focusState = MediaFocusState.GAINED,
        )
        assertTrue(resumedOutput.musicWanted)
        assertTrue(resumedOutput.mediaWanted)
        assertTrue(resumedOutput.focusWanted)
        assertTrue(resumedOutput.allowAudioOutput)
        assertEquals(defaultCfg.effectiveMusicVolume, resumedOutput.musicVolume, 0.0001f)
        assertEquals(defaultCfg.effectiveMediaVolume, resumedOutput.mediaVolume, 0.0001f)
    }

    @Test
    fun muteWhenMinimizedDisabledAllowsBackgroundLocalPlayback() {
        val bgAllowedCfg = AudioSettings(muteWhenMinimized = false)
        assertFalse(bgAllowedCfg.isMutedForForegroundState(appInForeground = false))

        val bgOutput = ParcelAudioPlaybackControlLogic.resolveLocalPlaybackOutput(
            musicWanted = true,
            mediaWanted = true,
            cfg = bgAllowedCfg,
            appInForeground = false,
            focusState = MediaFocusState.GAINED,
        )
        assertTrue(bgOutput.musicWanted)
        assertTrue(bgOutput.mediaWanted)
        assertTrue(bgOutput.focusWanted)
        assertTrue(bgOutput.allowAudioOutput)
        assertEquals(bgAllowedCfg.effectiveMusicVolume, bgOutput.musicVolume, 0.0001f)
        assertEquals(bgAllowedCfg.effectiveMediaVolume, bgOutput.mediaVolume, 0.0001f)
    }

    @Test
    fun muteWhenMinimizedPreservesManualPauseAndMediaOverrideAcrossForegroundResume() {
        val cfg = AudioSettings(muteWhenMinimized = true)

        // Manual pause (musicWanted = false) and FORCE_STOP (mediaWanted = false) stay stopped on foreground resume.
        val mediaWantedWithForceStop = ParcelMediaOverrideLogic.shouldPlayMedia(
            connected = true,
            mediaOn = cfg.effectiveMediaOn,
            hasAudioMedia = true,
            simulatorState = MediaState.PLAYING,
            override = MediaUserOverride.FORCE_STOP,
        )
        assertFalse(mediaWantedWithForceStop)

        val bgOutput = ParcelAudioPlaybackControlLogic.resolveLocalPlaybackOutput(
            musicWanted = false,
            mediaWanted = mediaWantedWithForceStop,
            cfg = cfg,
            appInForeground = false,
            focusState = MediaFocusState.GAINED,
        )
        assertFalse(bgOutput.musicWanted)
        assertFalse(bgOutput.mediaWanted)

        val resumedOutput = ParcelAudioPlaybackControlLogic.resolveLocalPlaybackOutput(
            musicWanted = false,
            mediaWanted = mediaWantedWithForceStop,
            cfg = cfg,
            appInForeground = true,
            focusState = MediaFocusState.GAINED,
        )
        assertFalse("Manually paused music must stay paused on resume", resumedOutput.musicWanted)
        assertFalse("FORCE_STOP media override must stay stopped on resume", resumedOutput.mediaWanted)
    }

    @Test
    fun resolveLocalPlaybackOutputAllowsBackgroundPlaybackWhenMutedForBackgroundOverridden() {
        val cfg = AudioSettings(muteWhenMinimized = true)
        assertTrue(cfg.isMutedForForegroundState(appInForeground = false))

        // Sleep timer or media-control override passes mutedForBackground = false while appInForeground = false.
        val overriddenOutput = ParcelAudioPlaybackControlLogic.resolveLocalPlaybackOutput(
            musicWanted = true,
            mediaWanted = true,
            cfg = cfg,
            appInForeground = false,
            focusState = MediaFocusState.GAINED,
            sleepFadeMultiplier = 0.5f,
            mutedForBackground = false,
        )
        assertTrue(overriddenOutput.musicWanted)
        assertTrue(overriddenOutput.mediaWanted)
        assertTrue(overriddenOutput.focusWanted)
        assertTrue(overriddenOutput.allowAudioOutput)
        assertEquals(cfg.effectiveMusicVolume * 0.5f, overriddenOutput.musicVolume, 0.0001f)
        assertEquals(cfg.effectiveMediaVolume * 0.5f, overriddenOutput.mediaVolume, 0.0001f)
    }

    @Test
    fun shouldKeepSessionActiveAndShouldRetainMediaContinuityReturnFalseWhenBackgroundMuted() {
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldKeepSessionActive(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                mutedForBackground = true,
            ),
        )
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldKeepSessionActive(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                mutedForBackground = false,
            ),
        )

        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = true,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = true,
                connectionState = ConnectionState.CONNECTED,
                hasParcelData = true,
                mutedForBackground = true,
            ),
        )
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = false,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.CONNECTED,
                hasParcelData = true,
                mutedForBackground = false,
            ),
        )
    }

    @Test
    fun shouldRetainMediaContinuityGatesPausedStreamsOnActiveSessionOrReconnectContinuity() {
        // Paused custom radio stream must NOT retain continuity on LOGGING_OUT (even if reconnect continuity was latched).
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.LOGGING_OUT,
                hasParcelData = false,
                userPaused = true,
            ),
        )

        // Paused custom radio stream must NOT retain continuity on terminal DISCONNECTED.
        assertFalse(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.DISCONNECTED,
                hasParcelData = false,
                userPaused = true,
            ),
        )

        // Paused stream DOES retain continuity during active CONNECTED and RECONNECTING sessions.
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.CONNECTED,
                hasParcelData = true,
                userPaused = true,
            ),
        )
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.RECONNECTING,
                hasParcelData = false,
                userPaused = true,
            ),
        )

        // Paused stream DOES retain continuity across auto-reconnect DISCONNECTED/CONNECTING while reconnectContinuityActive is true.
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.DISCONNECTED,
                hasParcelData = false,
                userPaused = true,
            ),
        )
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = true,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.CONNECTING,
                hasParcelData = false,
                userPaused = true,
            ),
        )

        // Actively playing offline custom radio stream (userPaused = false) still retains continuity while DISCONNECTED.
        assertTrue(
            ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
                musicConfigured = true,
                mediaConfigured = false,
                masterMuted = false,
                wasContinuityActive = true,
                reconnectContinuityActive = false,
                awaitingPostReconnectParcel = false,
                connectionState = ConnectionState.DISCONNECTED,
                hasParcelData = false,
                userPaused = false,
            ),
        )
    }
}
