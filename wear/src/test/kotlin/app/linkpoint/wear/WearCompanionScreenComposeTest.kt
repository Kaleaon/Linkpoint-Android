package app.linkpoint.wear

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.text.BidiFormatter
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WearCompanionScreenComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w227dp-h227dp-round")
    fun `round viewport renders connected muted state and requires confirmation before teleport home`() {
        val commands = mutableListOf<WearCommand>()
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 5,
            unreadImCount = 2,
            voiceActive = true,
            voiceMuted = true,
            presenceStatus = PresenceStatus.ONLINE,
        )

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
        composeRule.onNodeWithText("Ahern").assertIsDisplayed()

        // Tap Voice Mute chip
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.VOICE_MUTE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.VOICE_MUTE_CHIP)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<WearCommand>(WearCommand.ToggleVoiceMute), commands)

        // Tap Away chip
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.AWAY_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.AWAY_CHIP)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.SetPresence(PresenceStatus.AWAY), commands.last())

        // Tap Teleport Home -> must NOT send command until explicitly confirmed
        val countBeforeTpTap = commands.size
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.TELEPORT_HOME_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_HOME_CHIP)
            .performClick()
        assertEquals(countBeforeTpTap, commands.size)
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_DIALOG).assertIsDisplayed()

        // Cancel dismisses dialog without sending TeleportHome
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_CANCEL).performClick()
        assertEquals(countBeforeTpTap, commands.size)

        // Open confirmation again and confirm -> sends TeleportHome
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.TELEPORT_HOME_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_HOME_CHIP)
            .performClick()
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_YES).performClick()
        composeRule.waitForIdle()
        assertEquals(WearCommand.TeleportHome, commands.last())
    }

    @Test
    @Config(qualifiers = "w210dp-h210dp-notround")
    fun `square viewport renders disconnected state and dispatches sync request`() {
        val commands = mutableListOf<WearCommand>()

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                onCommand = { command ->
                    commands += command
                    WearCommandResult.Sent
                },
            )
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SYNC_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.SYNC_CHIP)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(commands.contains(WearCommand.RequestSync))
    }

    @Test
    @Config(qualifiers = "w227dp-h227dp-round")
    fun `command tap shows in-flight sending state, failure retry chip, and retries successfully`() {
        val commands = mutableListOf<WearCommand>()
        val firstResult = CompletableDeferred<WearCommandResult>()
        var attempts = 0

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                onCommand = { command ->
                    commands += command
                    attempts++
                    if (attempts == 1) {
                        firstResult.await()
                    } else {
                        WearCommandResult.Sent
                    }
                },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SYNC_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.SYNC_CHIP).performClick()

        // While deferred is incomplete, sending feedback is shown.
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER).assertIsDisplayed()

        // Complete with NoConnectedPhone -> actionable retry chip is shown.
        val _ = firstResult.complete(WearCommandResult.NoConnectedPhone)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_RETRY_CHIP).assertIsDisplayed()
        composeRule.onNodeWithText("No phone connected").assertIsDisplayed()
        composeRule.onNodeWithText("Tap to retry").assertIsDisplayed()

        // Tapping retry dispatches the same command again and shows Sent feedback.
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_RETRY_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<WearCommand>(WearCommand.RequestSync, WearCommand.RequestSync), commands)
        composeRule.onNodeWithTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER).assertIsDisplayed()
        composeRule.onNodeWithText("Sent to phone").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w227dp-h227dp-round")
    fun `teleport confirmation dialog survives state restoration`() {
        val restorationTester = StateRestorationTester(composeRule)
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            unreadImCount = 0,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )

        restorationTester.setContent {
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { WearCommandResult.Sent },
            )
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.TELEPORT_HOME_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_HOME_CHIP).performClick()
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_DIALOG).assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_DIALOG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ar-w227dp-h227dp-round")
    fun `arabic rtl companion screen isolates dynamic region name with BidiFormatter`() {
        val ar = Locale.forLanguageTag("ar")
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(ar)
            val expectedRegion = BidiFormatter.getInstance(ar).unicodeWrap("Ahern")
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
                WearCompanionScreen(
                    snapshot = snapshot,
                    onCommand = { WearCommandResult.Sent },
                )
            }

            composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
            composeRule.onNodeWithText(expectedRegion).assertIsDisplayed()
        } finally {
            Locale.setDefault(previous)
        }
    }
}
