package app.linkpoint.wear

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.ui.LocalWearFeedback
import app.linkpoint.wear.ui.LocalWearUiAudioFeedback
import app.linkpoint.wear.ui.WearAudioButton
import app.linkpoint.wear.ui.WearAudioCompactButton
import app.linkpoint.wear.ui.WearAudioTitleCard
import app.linkpoint.wear.ui.WearCameraScreen
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import app.linkpoint.wear.ui.WearFeedbackCue
import app.linkpoint.wear.ui.resolveWearHapticConstant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WearUiAudioComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun wearAudioPrimitivesEmitClickAudioOnceWhenEnabledAndNeverWhenDisabled() {
        var audioCount = 0
        var buttonClicks = 0
        var compactClicks = 0
        var cardClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { audioCount++ }) {
                Column {
                    WearAudioButton(
                        onClick = { buttonClicks++ },
                        label = { Text("Primary") },
                        modifier = Modifier.testTag("wear_audio_btn"),
                    )
                    WearAudioButton(
                        onClick = { buttonClicks++ },
                        enabled = false,
                        label = { Text("Disabled") },
                        modifier = Modifier.testTag("wear_audio_btn_disabled"),
                    )
                    WearAudioCompactButton(
                        onClick = { compactClicks++ },
                        label = { Text("Compact") },
                        modifier = Modifier.testTag("wear_audio_compact"),
                    )
                    WearAudioTitleCard(
                        onClick = { cardClicks++ },
                        title = { Text("Card") },
                        modifier = Modifier.testTag("wear_audio_card"),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("wear_audio_btn").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("wear_audio_btn_disabled").assertIsNotEnabled()
        composeRule.onNodeWithTag("wear_audio_compact").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("wear_audio_card").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, buttonClicks)
        assertEquals(1, compactClicks)
        assertEquals(1, cardClicks)
        assertEquals(3, audioCount)
    }

    @Test
    fun wearOverviewScreenControlsEmitClickAudioOnTap() {
        var audioCount = 0
        val commands = mutableListOf<WearCommand>()
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            unreadImCount = 1,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { audioCount++ }) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    onCommand = { cmd ->
                        commands += cmd
                        WearCommandResult.Sent
                    },
                )
            }
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(1, audioCount)
        assertEquals(listOf<WearCommand>(WearCommand.RequestSync), commands)

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.VOICE_MUTE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.VOICE_MUTE_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(2, audioCount)
        assertEquals(
            listOf<WearCommand>(WearCommand.RequestSync, WearCommand.ToggleVoiceMute),
            commands,
        )
    }

    @Test
    fun wearAudioPrimitivesAcceptSurfaceTransformationInsideTransformingLazyColumn() {
        var audioCount = 0
        var buttonClicks = 0
        var compactClicks = 0
        var cardClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { audioCount++ }) {
                val transformationSpec = rememberTransformationSpec()
                TransformingLazyColumn {
                    item {
                        WearAudioButton(
                            onClick = { buttonClicks++ },
                            transformation = SurfaceTransformation(transformationSpec),
                            label = { Text("Transforming Primary") },
                            modifier = Modifier
                                .transformedHeight(this, transformationSpec)
                                .testTag("wear_transform_btn"),
                        )
                    }
                    item {
                        WearAudioCompactButton(
                            onClick = { compactClicks++ },
                            transformation = SurfaceTransformation(transformationSpec),
                            label = { Text("Transforming Compact") },
                            modifier = Modifier
                                .transformedHeight(this, transformationSpec)
                                .testTag("wear_transform_compact"),
                        )
                    }
                    item {
                        WearAudioTitleCard(
                            onClick = { cardClicks++ },
                            transformation = SurfaceTransformation(transformationSpec),
                            title = { Text("Transforming Card") },
                            modifier = Modifier
                                .transformedHeight(this, transformationSpec)
                                .testTag("wear_transform_card"),
                        )
                    }
                }
            }
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("wear_transform_btn"))
        composeRule.onNodeWithTag("wear_transform_btn").assertIsEnabled().performClick()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("wear_transform_compact"))
        composeRule.onNodeWithTag("wear_transform_compact").assertIsEnabled().performClick()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("wear_transform_card"))
        composeRule.onNodeWithTag("wear_transform_card").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, buttonClicks)
        assertEquals(1, compactClicks)
        assertEquals(1, cardClicks)
        assertEquals(3, audioCount)
    }

    @Test
    fun wearCameraScreenEmitsCountdownTicksAndOutcomeCuesWithoutReplayingInitialStatus() {
        val emittedCues = mutableListOf<WearFeedbackCue>()
        var cameraStatus by mutableStateOf(
            WearCameraStatusSnapshot(
                state = WearCameraCaptureState.SAVED,
                fileName = "stale_snapshot.jpg",
                updatedAtMs = 1_000L,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearFeedback provides { cue -> emittedCues += cue }) {
                WearCameraScreen(
                    cameraStatus = cameraStatus,
                    listState = rememberTransformingLazyColumnState(),
                    isSending = false,
                    feedbackBanner = null,
                    onCapture = {},
                    onBack = {},
                )
            }
        }

        // Opening the screen on an already-SAVED state must not replay a SUCCESS cue.
        composeRule.waitForIdle()
        assertEquals(emptyList<WearFeedbackCue>(), emittedCues)

        // Triggering the 3s timer emits three COUNTDOWN_TICK cues as the countdown completes.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_TIMER_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_TIMER_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(3_500L)
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                WearFeedbackCue.COUNTDOWN_TICK,
                WearFeedbackCue.COUNTDOWN_TICK,
                WearFeedbackCue.COUNTDOWN_TICK,
            ),
            emittedCues,
        )

        // Transitioning to CAPTURING emits no cue; transitioning to SAVED emits SUCCESS; ERROR emits ERROR.
        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.CAPTURING,
                updatedAtMs = 2_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(3, emittedCues.size)

        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.SAVED,
                fileName = "new_snapshot.jpg",
                updatedAtMs = 3_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(WearFeedbackCue.SUCCESS, emittedCues.last())
        assertEquals(4, emittedCues.size)

        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.ERROR,
                errorMessage = "Viewport inactive",
                updatedAtMs = 4_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(WearFeedbackCue.ERROR, emittedCues.last())
        assertEquals(5, emittedCues.size)
    }

    @Test
    fun wearCompanionScreenEmitsSuccessAndErrorCuesForCommandResults() {
        val emittedCues = mutableListOf<WearFeedbackCue>()
        val results = ArrayDeque<WearCommandResult>(
            listOf(
                WearCommandResult.Sent,
                WearCommandResult.NoConnectedPhone,
                WearCommandResult.Failed("timeout"),
            ),
        )
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 2,
            unreadImCount = 0,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearFeedback provides { cue -> emittedCues += cue }) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    onCommand = { results.removeFirst() },
                )
            }
        }

        // 1. Sent -> SUCCESS
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearFeedbackCue.SUCCESS), emittedCues)

        // 2. NoConnectedPhone -> ERROR
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(WearFeedbackCue.SUCCESS, WearFeedbackCue.ERROR),
            emittedCues,
        )

        // 3. Failed -> ERROR
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(WearFeedbackCue.SUCCESS, WearFeedbackCue.ERROR, WearFeedbackCue.ERROR),
            emittedCues,
        )
    }

    @Test
    fun resolveWearHapticConstantMapsCuesAcrossApiLevels() {
        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            resolveWearHapticConstant(WearFeedbackCue.COUNTDOWN_TICK, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.CONFIRM,
            resolveWearHapticConstant(WearFeedbackCue.SUCCESS, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.REJECT,
            resolveWearHapticConstant(WearFeedbackCue.ERROR, Build.VERSION_CODES.R),
        )

        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            resolveWearHapticConstant(WearFeedbackCue.COUNTDOWN_TICK, Build.VERSION_CODES.Q),
        )
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            resolveWearHapticConstant(WearFeedbackCue.SUCCESS, Build.VERSION_CODES.Q),
        )
        assertEquals(
            HapticFeedbackConstants.LONG_PRESS,
            resolveWearHapticConstant(WearFeedbackCue.ERROR, Build.VERSION_CODES.Q),
        )
    }
}
