package app.linkpoint.viewer.ui

import android.app.Activity
import android.net.Uri
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.SkyHyperlapsePreset
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRailDirection
import app.linkpoint.core.scene.CameraRailPreset
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.SavedVideoClip
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoRecordingState
import app.linkpoint.viewer.world.VideoResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhototoolsVideoUiComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun modeSwitchTogglesBetweenPhotoAndVideoControlsAndTriggersCallbacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var captureMode by mutableStateOf(PhototoolsCaptureMode.PHOTO)
        var selectedResolution by mutableStateOf(VideoResolution.HD_720P)
        var videoState by mutableStateOf(VideoRecordingSnapshot())
        var startClicks = 0
        var stopClicks = 0
        var sharedClip: SavedVideoClip? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    captureMode = captureMode,
                    onSelectCaptureMode = { captureMode = it },
                    videoRecordingSupported = true,
                    videoRecordingState = videoState,
                    selectedVideoResolution = selectedResolution,
                    onSelectVideoResolution = { selectedResolution = it },
                    onStartVideoRecording = {
                        startClicks++
                        videoState = videoState.copy(
                            state = VideoRecordingState.RECORDING,
                            resolution = selectedResolution,
                            elapsedMs = 12_000L,
                        )
                    },
                    onStopVideoRecording = {
                        stopClicks++
                        videoState = videoState.copy(
                            state = VideoRecordingState.IDLE,
                            elapsedMs = 0L,
                            lastSavedClip = SavedVideoClip(
                                uri = Uri.parse("content://media/external/video/media/42"),
                                displayName = "Linkpoint_Ahern_20261215.mp4",
                                durationMs = 12_000L,
                                resolution = selectedResolution,
                                shareCaption = "Ahern\nhttps://maps.secondlife.com/secondlife/Ahern/128/128/25",
                            ),
                        )
                    },
                    onShareVideoClip = { sharedClip = it },
                )
            }
        }

        // Initially in Photo mode
        composeRule.onNodeWithTag("phototools_capture_2d").assertIsDisplayed()

        // Switch to Video mode and expand Video & Replay accordion
        composeRule.onNodeWithTag("phototools_mode_video").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(PhototoolsCaptureMode.VIDEO, captureMode)
        composeRule.onNodeWithTag("phototools_accordion_capture_video").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phototools_video_res_720p").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_video_res_1080p").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_video_timer", useUnmergedTree = true).assertIsDisplayed()

        // Select 1080p resolution
        composeRule.onNodeWithTag("phototools_video_res_1080p").performClick()
        composeRule.waitForIdle()
        assertEquals(VideoResolution.FHD_1080P, selectedResolution)

        // Start recording
        composeRule.onNodeWithTag("phototools_video_record_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, startClicks)
        composeRule.onNodeWithTag("phototools_video_timer", useUnmergedTree = true)
            .assertTextEquals("00:12")

        // Stop recording -> Share button appears
        composeRule.onNodeWithTag("phototools_video_record_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, stopClicks)
        composeRule.onNodeWithTag("phototools_video_share").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_video_share").performClick()
        composeRule.waitForIdle()
        assertEquals("Linkpoint_Ahern_20261215.mp4", sharedClip?.displayName)
    }

    @Test
    fun unsupportedBackendDisablesVideoRecordingControlsAndShowsNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    captureMode = PhototoolsCaptureMode.VIDEO,
                    videoRecordingSupported = false,
                )
            }
        }

        composeRule.onNodeWithTag("phototools_accordion_capture_video").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phototools_video_unsupported").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_video_record_toggle").assertIsNotEnabled()
        composeRule.onNodeWithTag("phototools_video_res_720p").assertIsNotEnabled()
        composeRule.onNodeWithTag("phototools_video_res_1080p").assertIsNotEnabled()
        composeRule.onNodeWithTag("phototools_video_audio_world").assertIsNotEnabled()
        composeRule.onNodeWithTag("phototools_video_audio_mute").assertIsNotEnabled()
    }

    @Test
    fun worldAudioAndMuteToggleUpdatesSelectionCaptionAndDisablesWhileRecording() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var audioMode by mutableStateOf(VideoAudioMode.WORLD_AUDIO)
        var videoState by mutableStateOf(VideoRecordingSnapshot())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    captureMode = PhototoolsCaptureMode.VIDEO,
                    videoRecordingSupported = true,
                    videoRecordingState = videoState,
                    selectedVideoAudioMode = audioMode,
                    onSelectVideoAudioMode = { audioMode = it },
                )
            }
        }

        composeRule.onNodeWithTag("phototools_accordion_capture_video").performScrollTo().performClick()
        composeRule.waitForIdle()
        // Default is World Audio with World Audio caption
        composeRule.onNodeWithTag("phototools_video_audio_world").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_video_audio_mute").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_video_caption")
            .assertTextEquals("HUD-free H.264 MP4 · 30 fps max · World Audio")

        // Tap Mute -> mode and caption update
        composeRule.onNodeWithTag("phototools_video_audio_mute").performClick()
        composeRule.waitForIdle()
        assertEquals(VideoAudioMode.MUTE, audioMode)
        composeRule.onNodeWithTag("phototools_video_caption")
            .assertTextEquals("HUD-free H.264 MP4 · 30 fps max · Muted")

        // Tap World Audio -> switches back
        composeRule.onNodeWithTag("phototools_video_audio_world").performClick()
        composeRule.waitForIdle()
        assertEquals(VideoAudioMode.WORLD_AUDIO, audioMode)
        assertTrue(audioMode == VideoAudioMode.WORLD_AUDIO)
        composeRule.onNodeWithTag("phototools_video_caption")
            .assertTextEquals("HUD-free H.264 MP4 · 30 fps max · World Audio")

        // While recording, audio toggle chips are disabled
        videoState = videoState.copy(state = VideoRecordingState.RECORDING)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phototools_video_audio_world").assertIsNotEnabled()
        composeRule.onNodeWithTag("phototools_video_audio_mute").assertIsNotEnabled()
    }

    @Test
    fun instantReplayControlsToggleArmingSaveReplayAndSelectWindow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var videoState by mutableStateOf(VideoRecordingSnapshot())
        var replayWindowSeconds by mutableIntStateOf(15)
        var armClicks = 0
        var disarmClicks = 0
        var saveReplayClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    captureMode = PhototoolsCaptureMode.VIDEO,
                    videoRecordingSupported = true,
                    videoRecordingState = videoState,
                    selectedReplayWindowSeconds = replayWindowSeconds,
                    onSelectReplayWindowSeconds = { replayWindowSeconds = it },
                    onArmReplayBuffer = {
                        armClicks++
                        videoState = videoState.copy(
                            state = VideoRecordingState.ARMED_REPLAY,
                            replayWindowSeconds = replayWindowSeconds,
                            replayBufferedMs = 8_000L,
                            replayBufferedBytes = 1_024_000L,
                        )
                    },
                    onDisarmReplayBuffer = {
                        disarmClicks++
                        videoState = videoState.copy(
                            state = VideoRecordingState.IDLE,
                            replayBufferedMs = 0L,
                            replayBufferedBytes = 0L,
                        )
                    },
                    onSaveReplayClip = { saveReplayClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("phototools_accordion_capture_video").performScrollTo().performClick()
        composeRule.waitForIdle()
        // Select 30s replay window
        composeRule.onNodeWithTag("phototools_video_replay_window_30s").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(30, replayWindowSeconds)

        // Arm instant replay
        composeRule.onNodeWithTag("phototools_video_replay_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, armClicks)
        composeRule.onNodeWithTag("phototools_video_replay_status").performScrollTo().assertIsDisplayed()

        // Save replay clip while armed
        composeRule.onNodeWithTag("phototools_video_replay_save").assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_video_replay_save").performClick()
        composeRule.waitForIdle()
        assertEquals(1, saveReplayClicks)

        // Disarm instant replay
        composeRule.onNodeWithTag("phototools_video_replay_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, disarmClicks)
    }

    @Test
    fun proceduralPresetsCacheAnchorAcrossPreviewRecordAndSaveWithoutDrift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.cameraRails.value) {
            host.removeCameraRail(existing.id)
        }

        val presetsToVerify = listOf(
            CameraRailPreset.ARC_180 to "phototools_rail_preset_arc_180",
            CameraRailPreset.PEDESTAL_RISE to "phototools_rail_preset_pedestal_rise",
            CameraRailPreset.DOLLY_PUSH_IN to "phototools_rail_preset_dolly_push_in",
        )
        val rig = CameraRig().apply {
            yaw = 0.7f
            pitch = 0.28f
            distance = 4.2f
            fovDegrees = 56f
            rollDegrees = -4f
        }
        var previewedRail: CameraRail? = null
        var recordedRail: CameraRail? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = rig,
                    videoRecordingSupported = true,
                    onPreviewCameraRail = { previewedRail = it },
                    onRecordCameraRail = { recordedRail = it },
                )
            }
        }

        composeRule.onNodeWithTag("phototools_tab_camera").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phototools_accordion_camera_rail").performScrollTo().performClick()
        composeRule.waitForIdle()

        for ((preset, presetTag) in presetsToVerify) {
            for (existing in host.cameraRails.value) {
                host.removeCameraRail(existing.id)
            }
            previewedRail = null
            recordedRail = null

            composeRule.onNodeWithTag(presetTag).performScrollTo().performClick()
            composeRule.waitForIdle()

            // Preview and advance the rail so the live camera rig moves away from the anchor
            composeRule.onNodeWithTag("phototools_rail_preview").performScrollTo().performClick()
            composeRule.waitForIdle()
            val preview = requireNotNull(previewedRail) { "Preview rail must be built for ${preset.name}" }
            assertTrue(rig.stepCameraRail(2.5f))

            // Simulate additional live camera drift even if stop/restore didn't run yet
            composeRule.onNodeWithTag("phototools_rail_stop").performScrollTo().performClick()
            composeRule.waitForIdle()
            rig.yaw = -1.4f
            rig.pitch = 0.9f
            rig.distance = 9.5f

            // Record and Save must reuse the cached draft anchor rather than the drifted live pose
            composeRule.onNodeWithTag("phototools_rail_record").performScrollTo().performClick()
            composeRule.waitForIdle()
            val recorded = requireNotNull(recordedRail) { "Recorded rail must be built for ${preset.name}" }

            composeRule.onNodeWithTag("phototools_rail_save").performScrollTo().performClick()
            composeRule.waitForIdle()
            val saved = host.cameraRails.value.single()

            val previewStart = preview.keyframes.first()
            val recordStart = recorded.keyframes.first()
            val saveStart = saved.keyframes.first()
            assertEquals("${preset.name} record start yaw must match preview", previewStart.yaw, recordStart.yaw, 1e-4f)
            assertEquals("${preset.name} record start pitch must match preview", previewStart.pitch, recordStart.pitch, 1e-4f)
            assertEquals("${preset.name} record start distance must match preview", previewStart.distance, recordStart.distance, 1e-4f)
            assertEquals("${preset.name} save start yaw must match preview", previewStart.yaw, saveStart.yaw, 1e-4f)
            assertEquals("${preset.name} save start pitch must match preview", previewStart.pitch, saveStart.pitch, 1e-4f)
            assertEquals("${preset.name} save start distance must match preview", previewStart.distance, saveStart.distance, 1e-4f)

            // Clear selection before next preset
            composeRule.onNodeWithTag("phototools_rail_clear").performScrollTo().performClick()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun savingCwCcwAndDuplicatePresetRailsRetainsAllWithUniqueNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.cameraRails.value) {
            host.removeCameraRail(existing.id)
        }
        val rig = CameraRig()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = rig,
                    videoRecordingSupported = true,
                )
            }
        }

        composeRule.onNodeWithTag("phototools_tab_camera").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phototools_accordion_camera_rail").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Select 360° Orbit (default CW) and save once
        composeRule.onNodeWithTag("phototools_rail_preset_orbit_360").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phototools_rail_save").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Switch to CCW with same duration and save
        composeRule.onNodeWithTag("phototools_rail_direction_ccw").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phototools_rail_save").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Save CCW again to trigger numeric suffix disambiguation
        composeRule.onNodeWithTag("phototools_rail_save").performScrollTo().performClick()
        composeRule.waitForIdle()

        val saved = host.cameraRails.value
        assertEquals(3, saved.size)
        val names = saved.map { it.name }
        assertEquals(3, names.toSet().size)
        assertTrue("First rail should include CW: ${names[0]}", names[0].contains("CW"))
        assertTrue("Second rail should include CCW: ${names[1]}", names[1].contains("CCW"))
        assertTrue("Third rail should include #2 suffix: ${names[2]}", names[2].endsWith("#2"))
    }

    @Test
    fun viewerHostAddCameraRailDeduplicatesByIdOnlyAndEnforcesMaxCap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.cameraRails.value) {
            host.removeCameraRail(existing.id)
        }

        val kfs = listOf(
            CameraBookmark(id = "k1", name = "A", yaw = 0f, pitch = 0.2f, distance = 4f),
            CameraBookmark(id = "k2", name = "B", yaw = 1f, pitch = 0.2f, distance = 4f),
        )
        val railA = CameraRail(id = "id-a", name = "360° Orbit CW (8s)", keyframes = kfs)
        val railB = CameraRail(id = "id-b", name = "360° Orbit CW (8s)", keyframes = kfs)
        host.addCameraRail(railA)
        host.addCameraRail(railB)
        assertEquals(2, host.cameraRails.value.size)

        // Updating an existing ID replaces that entry in place without dropping the other rail
        host.addCameraRail(railA.copy(durationSeconds = 12f))
        assertEquals(2, host.cameraRails.value.size)
        assertEquals(12f, host.cameraRails.value.first { it.id == "id-a" }.durationSeconds, 1e-4f)

        // Adding beyond MAX_SAVED_RAILS enforces the cap
        for (i in 1..(CameraRail.MAX_SAVED_RAILS + 4)) {
            host.addCameraRail(
                CameraRail(
                    id = "cap-$i",
                    name = CameraRailPreset.ORBIT_360.defaultRailName(8f, CameraRailDirection.CLOCKWISE),
                    keyframes = kfs,
                ),
            )
        }
        assertEquals(CameraRail.MAX_SAVED_RAILS, host.cameraRails.value.size)
    }

    @Test
    fun timelapseAndSkyHyperlapseModeSelectorsAndControlsWork() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var videoCaptureMode by mutableStateOf(VideoCaptureMode.VIDEO)
        var intervalMs by mutableStateOf(TimelapseConfig.DEFAULT_INTERVAL_MS)
        var outputFps by mutableIntStateOf(TimelapseConfig.DEFAULT_OUTPUT_FPS)
        var dimScreen by mutableStateOf(false)
        var startPreset by mutableStateOf(SkyHyperlapsePreset.SUNSET)
        var endPreset by mutableStateOf(SkyHyperlapsePreset.MIDNIGHT)
        var durationSeconds by mutableIntStateOf(10)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    captureMode = PhototoolsCaptureMode.VIDEO,
                    videoRecordingSupported = true,
                    videoCaptureMode = videoCaptureMode,
                    onSelectVideoCaptureMode = { videoCaptureMode = it },
                    selectedTimelapseIntervalMs = intervalMs,
                    onSelectTimelapseIntervalMs = { intervalMs = it },
                    selectedTimelapseOutputFps = outputFps,
                    onSelectTimelapseOutputFps = { outputFps = it },
                    dimScreenDuringTimelapse = dimScreen,
                    onToggleDimScreenDuringTimelapse = { dimScreen = it },
                    skyHyperlapseStartPreset = startPreset,
                    onSelectSkyHyperlapseStartPreset = { startPreset = it },
                    skyHyperlapseEndPreset = endPreset,
                    onSelectSkyHyperlapseEndPreset = { endPreset = it },
                    skyHyperlapseDurationSeconds = durationSeconds,
                    onSelectSkyHyperlapseDurationSeconds = { durationSeconds = it },
                )
            }
        }

        // Expand Video & Replay accordion
        composeRule.onNodeWithTag("phototools_accordion_capture_video").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Switch to Time-lapse mode via capture bar selector
        composeRule.onNodeWithTag("phototools_video_mode_timelapse").performClick()
        composeRule.waitForIdle()
        assertEquals(VideoCaptureMode.TIMELAPSE, videoCaptureMode)

        // Instant Replay chip is hidden in Time-lapse mode
        composeRule.onNodeWithTag("phototools_video_replay_toggle").assertDoesNotExist()

        // Select 5s interval, 24 fps, and toggle dim-screen switch
        composeRule.onNodeWithTag("phototools_timelapse_interval_5000ms").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(5_000L, intervalMs)

        // Advanced timelapse/hyperlapse settings start collapsed by default.
        composeRule.onNodeWithTag("phototools_timelapse_fps_24").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("phototools_video_advanced_accordion")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phototools_timelapse_fps_24").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(24, outputFps)
        val _ = composeRule.onNodeWithTag("phototools_video_advanced_accordion_override_badge", useUnmergedTree = true)
            .assertIsDisplayed()

        composeRule.onNodeWithTag("phototools_timelapse_dim_screen_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(dimScreen)

        // Switch to Sky Hyperlapse mode -> duration and start/end sky preset chips appear
        composeRule.onNodeWithTag("phototools_video_mode_sky_hyperlapse").performClick()
        composeRule.waitForIdle()
        assertEquals(VideoCaptureMode.SKY_HYPERLAPSE, videoCaptureMode)

        composeRule.onNodeWithTag("phototools_hyperlapse_duration_15s").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(15, durationSeconds)

        composeRule.onNodeWithTag("phototools_hyperlapse_start_dawn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(SkyHyperlapsePreset.DAWN, startPreset)

        composeRule.onNodeWithTag("phototools_hyperlapse_end_golden_hour").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(SkyHyperlapsePreset.GOLDEN_HOUR, endPreset)
    }

    @Test
    fun rlvaEnvironmentLockDisablesSkyHyperlapseWhileKeepingTimelapseAvailable() {
        var mode by mutableStateOf(VideoCaptureMode.SKY_HYPERLAPSE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    PhototoolsVideoCaptureBarRow(
                        videoRecordingSupported = true,
                        videoRecordingState = VideoRecordingSnapshot(),
                        videoRecordingStateFlow = null,
                        onStartVideoRecording = {},
                        onStopVideoRecording = {},
                        onArmReplayBuffer = {},
                        onDisarmReplayBuffer = {},
                        onSaveReplayClip = {},
                        onHideHud = {},
                        videoCaptureMode = mode,
                        onSelectVideoCaptureMode = { mode = it },
                        envLockedByRlva = true,
                    )
                    PhototoolsVideoSettingsSection(
                        videoRecordingSupported = true,
                        videoRecordingState = VideoRecordingSnapshot(),
                        videoRecordingStateFlow = null,
                        allowedVideoResolutions = listOf(VideoResolution.HD_720P),
                        effectiveVideoResolution = VideoResolution.HD_720P,
                        onSelectVideoResolution = {},
                        selectedVideoAudioMode = VideoAudioMode.MUTE,
                        onSelectVideoAudioMode = {},
                        selectedReplayWindowSeconds = 15,
                        onSelectReplayWindowSeconds = {},
                        onShareVideoClip = {},
                        videoCaptureMode = mode,
                        envLockedByRlva = true,
                    )
                }
            }
        }

        // Sky Hyperlapse chip and record button are disabled under RLVa @setenv=n, with clear notice
        composeRule.onNodeWithTag("phototools_video_mode_sky_hyperlapse").assertIsNotEnabled()
        composeRule.onNodeWithTag("phototools_video_record_toggle").assertIsNotEnabled()
        composeRule.onNodeWithTag("phototools_sky_hyperlapse_rlva_locked").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_video_advanced_accordion_header").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phototools_hyperlapse_start_dawn").assertIsNotEnabled()

        // Plain Time-lapse remains enabled and selectable
        composeRule.onNodeWithTag("phototools_video_mode_timelapse").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(VideoCaptureMode.TIMELAPSE, mode)
        composeRule.onNodeWithTag("phototools_video_record_toggle").assertIsEnabled()
        composeRule.onNodeWithTag("phototools_timelapse_interval_2000ms").assertIsEnabled()
    }

    @Test
    fun timelapseDimScreenOverlayDisplaysStatsAndHandlesWakeAndStop() {
        var wakeClicks = 0
        var stopClicks = 0
        val recordingSnapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 65_000L,
            encodedFrames = 30,
            captureMode = VideoCaptureMode.SKY_HYPERLAPSE,
            timelapseIntervalMs = 2_000L,
            timelapseOutputFps = 30,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TimelapseDimScreenOverlay(
                    videoRecordingState = recordingSnapshot,
                    onWakeScreen = { wakeClicks++ },
                    onStopCapture = { stopClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("timelapse_dim_screen_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("timelapse_dim_overlay_elapsed").assertTextEquals("Elapsed: 01:05")
        composeRule.onNodeWithTag("timelapse_dim_overlay_frames").assertTextEquals("Frames: 30")
        composeRule.onNodeWithTag("timelapse_dim_overlay_output_duration").assertTextEquals("Est. output: 00:01")

        composeRule.onNodeWithTag("timelapse_dim_overlay_wake").performClick()
        composeRule.waitForIdle()
        assertEquals(1, wakeClicks)

        composeRule.onNodeWithTag("timelapse_dim_overlay_stop").performClick()
        composeRule.waitForIdle()
        assertEquals(1, stopClicks)
    }

    @Test
    fun timelapseDimScreenOverlayRendersMetroViewportOverlayBorderInStandardAndHighContrastModes() {
        var highContrast by mutableStateOf(false)
        var observedLook: ResolvedLook? = null
        val recordingSnapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 15_000L,
            encodedFrames = 10,
            captureMode = VideoCaptureMode.TIMELAPSE,
            timelapseIntervalMs = 2_000L,
            timelapseOutputFps = 30,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast,
            ) {
                observedLook = LocalLinkpointLook.current
                TimelapseDimScreenOverlay(
                    videoRecordingState = recordingSnapshot,
                    onWakeScreen = {},
                    onStopCapture = {},
                )
            }
        }

        composeRule.waitForIdle()
        val stdLook = requireNotNull(observedLook)
        val stdExpectedBorder = requireNotNull(stdLook.viewportOverlayBorder)
        val stdCardNode = composeRule.onNodeWithTag("timelapse_dim_overlay_card").fetchSemanticsNode()
        val stdBorders = stdCardNode.observedBorders()
        assertTrue("Metro TimelapseDimScreenOverlay must render a non-null viewport overlay border", stdBorders.isNotEmpty())
        assertEquals(1.dp, stdExpectedBorder.width)
        assertEquals(stdExpectedBorder.width, stdBorders.first().width)
        assertNotNull(stdBorders.first().color)
        val stdBackgrounds = stdCardNode.observedBackgroundColors()
        assertTrue("Metro TimelapseDimScreenOverlay must render a surface fill", stdBackgrounds.isNotEmpty())
        assertNotEquals(
            "Metro TimelapseDimScreenOverlay must use hudOverlaySurface instead of void #000000",
            Color.Black,
            stdBackgrounds.first(),
        )

        highContrast = true
        composeRule.waitForIdle()
        val hcLook = requireNotNull(observedLook)
        val hcExpectedBorder = requireNotNull(hcLook.viewportOverlayBorder)
        val hcBorders = composeRule.onNodeWithTag("timelapse_dim_overlay_card").fetchSemanticsNode().observedBorders()
        assertTrue("High-contrast Metro TimelapseDimScreenOverlay must render a viewport overlay border", hcBorders.isNotEmpty())
        assertEquals(2.dp, hcExpectedBorder.width)
        assertEquals(hcExpectedBorder.width, hcBorders.first().width)
        assertNotNull(hcBorders.first().color)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land", fontScale = 2.0f)
    fun timelapseDimScreenOverlayHonorsLocalShellOverlayInsetsAndKeepsButtonsClickableAt640x360dp2x() {
        var wakeClicks = 0
        var stopClicks = 0
        val insetStart = 28.dp
        val insetTop = 24.dp
        val insetEnd = 28.dp
        val insetBottom = 32.dp
        val recordingSnapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 125_000L,
            encodedFrames = 60,
            timelapseTargetFrames = 120,
            captureMode = VideoCaptureMode.SKY_HYPERLAPSE,
            timelapseIntervalMs = 2_000L,
            timelapseOutputFps = 30,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalShellOverlayInsets provides PaddingValues(
                        start = insetStart,
                        top = insetTop,
                        end = insetEnd,
                        bottom = insetBottom,
                    ),
                ) {
                    TimelapseDimScreenOverlay(
                        videoRecordingState = recordingSnapshot,
                        onWakeScreen = { wakeClicks++ },
                        onStopCapture = { stopClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("timelapse_dim_screen_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val cardBounds = composeRule.onNodeWithTag("timelapse_dim_overlay_card")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected card left (${cardBounds.left}) >= root left + insetStart (${rootBounds.left + insetStart})",
            cardBounds.left >= rootBounds.left + insetStart - 1.dp,
        )
        assertTrue(
            "Expected card top (${cardBounds.top}) >= root top + insetTop (${rootBounds.top + insetTop})",
            cardBounds.top >= rootBounds.top + insetTop - 1.dp,
        )
        assertTrue(
            "Expected card right (${cardBounds.right}) <= root right - insetEnd (${rootBounds.right - insetEnd})",
            cardBounds.right <= rootBounds.right - insetEnd + 1.dp,
        )
        assertTrue(
            "Expected card bottom (${cardBounds.bottom}) <= root bottom - insetBottom (${rootBounds.bottom - insetBottom})",
            cardBounds.bottom <= rootBounds.bottom - insetBottom + 1.dp,
        )

        val wakeNode = composeRule.onNodeWithTag("timelapse_dim_overlay_wake")
        wakeNode.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        val stopNode = composeRule.onNodeWithTag("timelapse_dim_overlay_stop")
        stopNode.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals(1, wakeClicks)
        assertEquals(1, stopClicks)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp", fontScale = 2.0f)
    fun timelapseDimScreenOverlayClearsPolishedBottomDockAtCompactHeight2x() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
        var wakeClicks = 0
        var stopClicks = 0
        val recordingSnapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 125_000L,
            encodedFrames = 60,
            timelapseTargetFrames = 120,
            captureMode = VideoCaptureMode.SKY_HYPERLAPSE,
            timelapseIntervalMs = 2_000L,
            timelapseOutputFps = 30,
        )

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_DOCK,
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern · 128,128",
                        balance = "L$1,250",
                        isWide = false,
                        viewportWidthDp = 320.dp,
                        snack = snack,
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
                    ),
                ) {
                    TimelapseDimScreenOverlay(
                        videoRecordingState = recordingSnapshot,
                        onWakeScreen = { wakeClicks++ },
                        onStopCapture = { stopClicks++ },
                        shellOverlayInsets = LocalShellOverlayInsets.current,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val wakeNode = composeRule.onNodeWithTag("timelapse_dim_overlay_wake")
        val wakeBounds = wakeNode.performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Wake button bottom (${wakeBounds.bottom}) <= polished dock top (${dockBounds.top})",
            wakeBounds.bottom <= dockBounds.top + 1.dp,
        )
        wakeNode.performClick()

        val stopNode = composeRule.onNodeWithTag("timelapse_dim_overlay_stop")
        val stopBounds = stopNode.performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Stop button bottom (${stopBounds.bottom}) <= polished dock top (${dockBounds.top})",
            stopBounds.bottom <= dockBounds.top + 1.dp,
        )
        stopNode.performClick()
        composeRule.waitForIdle()

        assertEquals(1, wakeClicks)
        assertEquals(1, stopClicks)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun timelapseDimScreenOverlayHandlesSoftKeysBackEscapeAndDpadFocusNavigation() {
        val backOwner = object : OnBackPressedDispatcherOwner {
            private val registry = LifecycleRegistry(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
            override val lifecycle: Lifecycle get() = registry
            override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
        }
        val softKeyHost = SoftKeyHost()
        var inputModeManager: InputModeManager? = null
        var showOverlay by mutableStateOf(false)
        var parentRightInvocations = 0
        var wakeClicks = 0
        var stopClicks = 0
        val recordingSnapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 45_000L,
            encodedFrames = 22,
            captureMode = VideoCaptureMode.TIMELAPSE,
            timelapseIntervalMs = 2_000L,
            timelapseOutputFps = 30,
        )

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalOnBackPressedDispatcherOwner provides backOwner,
                    LocalSoftKeyRegistry provides softKeyHost,
                ) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("HUD") {},
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back") { parentRightInvocations++ },
                    )
                    if (showOverlay) {
                        TimelapseDimScreenOverlay(
                            videoRecordingState = recordingSnapshot,
                            onWakeScreen = { wakeClicks++ },
                            onStopCapture = { stopClicks++ },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
            showOverlay = true
        }
        composeRule.waitForIdle()

        // Soft key bar exposes legend-only Select + Wake Screen right action above underlying SCREEN soft keys
        val activeSoftKeys = softKeyHost.activeEntry.value
        assertNull(activeSoftKeys?.left)
        assertEquals("Select", activeSoftKeys?.center?.label)
        assertTrue(activeSoftKeys?.center?.legendOnly == true)
        assertEquals("Wake Screen", activeSoftKeys?.right?.label)
        assertEquals(SoftKeyPriority.TOP_OVERLAY, activeSoftKeys?.priority)

        // Initial focus lands on the Wake Screen chip
        val wakeNode = composeRule.onNodeWithTag("timelapse_dim_overlay_wake")
        val stopNode = composeRule.onNodeWithTag("timelapse_dim_overlay_stop")
        val _ = wakeNode.assertIsFocused()

        // D-pad center on initial focus invokes Wake Screen
        val _ = wakeNode.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(1, wakeClicks)

        // Right Soft Key invokes Wake Screen without invoking underlying SCREEN right soft key
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(2, wakeClicks)
        assertEquals(0, parentRightInvocations)

        // Hardware Back invokes Wake Screen
        composeRule.runOnUiThread {
            backOwner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(3, wakeClicks)

        // Hardware keyboard Escape invokes Wake Screen
        val _ = wakeNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(4, wakeClicks)

        // D-pad navigation moves focus from Wake Screen to Stop Capture and D-pad center invokes Stop
        val _ = wakeNode.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = stopNode.assertIsFocused()
        val _ = stopNode.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(1, stopClicks)
    }

    @Test
    fun timelapseDimScreenOverlayDimsAndRestoresDefaultAndCustomWindowBrightness() {
        var hostActivity: Activity? = null
        var showOverlay by mutableStateOf(false)
        val recordingSnapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 45_000L,
            encodedFrames = 20,
            captureMode = VideoCaptureMode.TIMELAPSE,
            timelapseIntervalMs = 2_000L,
            timelapseOutputFps = 30,
        )

        composeRule.setContent {
            hostActivity = LocalActivity.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showOverlay) {
                    TimelapseDimScreenOverlay(
                        videoRecordingState = recordingSnapshot,
                        onWakeScreen = { showOverlay = false },
                        onStopCapture = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val window = requireNotNull(hostActivity?.window)
        assertEquals(
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE,
            window.attributes.screenBrightness,
            0.0001f,
        )

        // Showing the overlay dims from default BRIGHTNESS_OVERRIDE_NONE to TIMELAPSE_DIM_SCREEN_BRIGHTNESS.
        composeRule.runOnIdle { showOverlay = true }
        composeRule.waitForIdle()
        assertEquals(TIMELAPSE_DIM_SCREEN_BRIGHTNESS, window.attributes.screenBrightness, 0.0001f)

        // Dismissing via Wake Screen restores BRIGHTNESS_OVERRIDE_NONE.
        val _ = composeRule.onNodeWithTag("timelapse_dim_overlay_wake").performClick()
        composeRule.waitForIdle()
        assertEquals(
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE,
            window.attributes.screenBrightness,
            0.0001f,
        )

        // Custom prior brightness (0.75f) is dimmed while active and restored verbatim on disposal.
        composeRule.runOnUiThread {
            window.attributes = WindowManager.LayoutParams().apply {
                val _ = copyFrom(window.attributes)
                screenBrightness = 0.75f
            }
        }
        composeRule.runOnIdle { showOverlay = true }
        composeRule.waitForIdle()
        assertEquals(TIMELAPSE_DIM_SCREEN_BRIGHTNESS, window.attributes.screenBrightness, 0.0001f)

        composeRule.runOnIdle { showOverlay = false }
        composeRule.waitForIdle()
        assertEquals(0.75f, window.attributes.screenBrightness, 0.0001f)

        // Already-dimmer prior brightness (0.02f) is never brightened and is restored on disposal.
        composeRule.runOnUiThread {
            window.attributes = WindowManager.LayoutParams().apply {
                val _ = copyFrom(window.attributes)
                screenBrightness = 0.02f
            }
        }
        composeRule.runOnIdle { showOverlay = true }
        composeRule.waitForIdle()
        assertEquals(0.02f, window.attributes.screenBrightness, 0.0001f)

        composeRule.runOnIdle { showOverlay = false }
        composeRule.waitForIdle()
        assertEquals(0.02f, window.attributes.screenBrightness, 0.0001f)
    }

    @Test
    fun timelapseDimScreenOverlayHandlesNullLocalActivitySafely() {
        var showOverlay by mutableStateOf(true)
        val recordingSnapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 10_000L,
            encodedFrames = 5,
            captureMode = VideoCaptureMode.TIMELAPSE,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalActivity provides null) {
                    if (showOverlay) {
                        TimelapseDimScreenOverlay(
                            videoRecordingState = recordingSnapshot,
                            onWakeScreen = { showOverlay = false },
                            onStopCapture = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("timelapse_dim_screen_overlay").assertIsDisplayed()

        composeRule.runOnIdle { showOverlay = false }
        composeRule.waitForIdle()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun timelapseDimScreenOverlayEmitsConsistentAudioForWakeBackEscapeSoftKeyAndStop() {
        val backOwner = object : OnBackPressedDispatcherOwner {
            private val registry = LifecycleRegistry(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
            override val lifecycle: Lifecycle get() = registry
            override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
        }
        val softKeyHost = SoftKeyHost()
        var inputModeManager: InputModeManager? = null
        var showOverlay by mutableStateOf(false)
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var wakeClicks = 0
        var stopClicks = 0
        val recordingSnapshot = VideoRecordingSnapshot(
            state = VideoRecordingState.RECORDING,
            elapsedMs = 45_000L,
            encodedFrames = 22,
            captureMode = VideoCaptureMode.TIMELAPSE,
            timelapseIntervalMs = 2_000L,
            timelapseOutputFps = 30,
        )

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalOnBackPressedDispatcherOwner provides backOwner,
                    LocalSoftKeyRegistry provides softKeyHost,
                    LocalUiAudioFeedback provides { sound -> capturedSounds += sound },
                ) {
                    if (showOverlay) {
                        TimelapseDimScreenOverlay(
                            videoRecordingState = recordingSnapshot,
                            onWakeScreen = { wakeClicks++ },
                            onStopCapture = { stopClicks++ },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
            showOverlay = true
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // Hardware Escape KeyDown emits exactly one DRAWER_CLOSE; KeyUp stays silent.
        val wakeNode = composeRule.onNodeWithTag("timelapse_dim_overlay_wake")
        val _ = wakeNode.assertIsFocused()
        val _ = wakeNode.performKeyInput { keyDown(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, wakeClicks)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)

        capturedSounds.clear()
        val _ = wakeNode.performKeyInput { keyUp(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, wakeClicks)
        assertTrue("Escape KeyUp must remain quiet: $capturedSounds", capturedSounds.isEmpty())

        // System Back emits exactly one DRAWER_CLOSE.
        capturedSounds.clear()
        composeRule.runOnUiThread {
            backOwner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, wakeClicks)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)

        // Right Soft Key emits exactly one DRAWER_CLOSE (no double-firing with BUTTON_TAP).
        capturedSounds.clear()
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(3, wakeClicks)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)

        // Wake chip emits BUTTON_TAP once.
        capturedSounds.clear()
        val _ = wakeNode.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(4, wakeClicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // Stop chip uses active=true (not checked=true) and emits BUTTON_TAP rather than TOGGLE_OFF.
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("timelapse_dim_overlay_stop").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, stopClicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)
    }
}
