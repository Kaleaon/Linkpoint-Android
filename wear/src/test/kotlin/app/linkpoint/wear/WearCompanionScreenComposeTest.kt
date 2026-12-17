package app.linkpoint.wear

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
                onCommand = { commands += it },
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
        assertEquals(listOf<WearCommand>(WearCommand.ToggleVoiceMute), commands)

        // Tap Away chip
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.AWAY_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.AWAY_CHIP)
            .performClick()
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
        assertEquals(WearCommand.TeleportHome, commands.last())
    }

    @Test
    @Config(qualifiers = "w210dp-h210dp-notround")
    fun `square viewport renders disconnected state and dispatches sync request`() {
        val commands = mutableListOf<WearCommand>()

        composeRule.setContent {
            WearCompanionScreen(
                snapshot = WearPresenceSnapshot.OFFLINE,
                onCommand = { commands += it },
            )
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.SYNC_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.SYNC_CHIP)
            .assertIsDisplayed()
            .performClick()
        assertTrue(commands.contains(WearCommand.RequestSync))
    }
}
