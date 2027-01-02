package app.linkpoint.viewer.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.feature.social.TestFeatureSocialApp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ChatGestureTriggerAutocompleteComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun typingSlashInWorldChatBarSurfacesActiveGestureTriggersAndInsertsOnTap() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val waveId = UUID.randomUUID()
        val danceId = UUID.randomUUID()
        val accountScope = app.host.activeAccountKey()
        val _ = app.host.gestureSoundboardStore.clearAccount(accountScope)
        val _ = app.host.gestureSoundboardStore.setFavorite(accountScope, danceId, true)

        seedActiveGestures(
            app.host.session,
            listOf(
                ActiveGesture(
                    itemId = waveId,
                    assetId = UUID.randomUUID(),
                    name = "Friendly Wave",
                    trigger = "/wave",
                    steps = listOf(GestureStep.Chat("Hello!")),
                    loaded = true,
                ),
                ActiveGesture(
                    itemId = danceId,
                    assetId = UUID.randomUUID(),
                    name = "Club Dance",
                    trigger = "/dance",
                    steps = listOf(GestureStep.Chat("Dancing!")),
                    loaded = true,
                ),
            ),
        )

        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        input.performTextInput("/")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_gesture_trigger_strip").assertIsDisplayed()
        val danceChip = composeRule.onNodeWithTag("chat_gesture_chip_$danceId")
        val _ = danceChip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText("/dance").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Club Dance").assertIsDisplayed()

        // Tapping chip inserts trigger text and records recent usage.
        val _ = danceChip.performClick()
        composeRule.waitForIdle()

        val _ = input.assertTextContains("/dance ")
        composeRule.onNodeWithTag("chat_gesture_trigger_strip").assertDoesNotExist()
        assertTrue(
            "Expected recent usage timestamp to be recorded for selected gesture",
            (app.host.gestureSoundboardStore.load(accountScope).recentUsedAtMs[danceId] ?: 0L) > 0L,
        )
    }

    @Test
    fun playButtonOnGestureSuggestionRemovesPartialTokenAndRecordsUsage() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val waveId = UUID.randomUUID()
        val accountScope = app.host.activeAccountKey()
        val _ = app.host.gestureSoundboardStore.clearAccount(accountScope)

        seedActiveGestures(
            app.host.session,
            listOf(
                ActiveGesture(
                    itemId = waveId,
                    assetId = UUID.randomUUID(),
                    name = "Friendly Wave",
                    trigger = "/wave",
                    steps = listOf(GestureStep.Chat("Hello!")),
                    loaded = true,
                ),
            ),
        )

        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        input.performTextInput("Hi /wa")
        composeRule.waitForIdle()

        val playBtn = composeRule.onNodeWithTag("chat_gesture_play_$waveId")
        val _ = playBtn
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = input.assertTextContains("Hi ")
        assertTrue(
            "Expected recent usage timestamp to be recorded on direct play",
            (app.host.gestureSoundboardStore.load(accountScope).recentUsedAtMs[waveId] ?: 0L) > 0L,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedActiveGestures(session: ViewerSession, gestures: List<ActiveGesture>) {
        val field = ViewerSession::class.java.getDeclaredField("_activeGestures")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<List<ActiveGesture>>
        flow.value = gestures
    }
}
