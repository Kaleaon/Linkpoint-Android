package app.linkpoint.wear

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.wear.compose.material3.Text
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.ui.LocalWearUiAudioFeedback
import app.linkpoint.wear.ui.WearAudioButton
import app.linkpoint.wear.ui.WearAudioCompactButton
import app.linkpoint.wear.ui.WearAudioTitleCard
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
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
}
