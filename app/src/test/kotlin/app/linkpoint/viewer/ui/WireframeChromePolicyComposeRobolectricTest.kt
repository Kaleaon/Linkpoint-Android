package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.SpeechRecognitionCallback
import app.linkpoint.viewer.voice.SpeechRecognizerClient
import app.linkpoint.viewer.voice.VoiceMicCoordinator
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WireframeChromePolicyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeSpeechRecognizerClient : SpeechRecognizerClient {
        var activeCallback: SpeechRecognitionCallback? = null

        override fun setCallback(callback: SpeechRecognitionCallback?) {
            activeCallback = callback
        }

        override fun startListening(languageTag: String?) {
            activeCallback?.onReadyForSpeech()
        }

        override fun stopListening() = Unit

        override fun cancel() = Unit

        override fun destroy() {
            activeCallback = null
        }
    }

    private class FakeVoiceMicCoordinator : VoiceMicCoordinator {
        override fun isVoiceSessionActive(): Boolean = false

        override fun isVoiceMicLive(): Boolean = false

        override fun setVoiceMicMuted(muted: Boolean) = Unit
    }

    @Test
    fun commandPaletteVoiceHaloIsSuppressedForBrutalistTerminalAndPipBoy() {
        val policy = McpPolicyController()
        val recognizer = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(
            clientFactory = { recognizer },
            voiceMicCoordinator = FakeVoiceMicCoordinator(),
        )
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = activePack,
            ) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    CommandPaletteSheetContent(
                        routines = BuiltInRoutines.ALL,
                        toolPermissions = policy.permissions.value,
                        killSwitchEngaged = false,
                        pendingApprovals = emptyList(),
                        recentIds = emptyList(),
                        canUndo = false,
                        dictationController = controller,
                        onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                        onStartRoutine = { QuickRoutineStartResult.Started },
                        onDispatchShortcut = {},
                        onRecordRecent = {},
                        onResolveApproval = { _, _ -> },
                        onUndo = {},
                        onDismissSheet = {},
                    )
                }
            }
        }

        // Start voice listening so the halo branch is evaluated.
        composeRule.onNodeWithTag("command_palette_voice_button").performClick()
        composeRule.waitForIdle()

        // Standard pack renders the pulsing halo box.
        composeRule.onNodeWithTag("command_palette_voice_halo", useUnmergedTree = true).assertExists()

        // All wireframe packs (BRUTALIST, BOTTOM_TERMINAL, PIP_BOY) suppress the pulsing halo box.
        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            composeRule.runOnUiThread {
                activePack = pack
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("command_palette_voice_halo", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun skeletonCardListRendersUnderTerminalAndPipBoyWireframePacks() {
        var activePack by mutableStateOf(LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = activePack,
            ) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    SkeletonCardList(contentDescription = "Loading results")
                }
            }
        }

        composeRule.onNodeWithTag("skeleton_card_list").assertIsDisplayed()

        composeRule.runOnUiThread {
            activePack = LayoutPacks.PIP_BOY
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skeleton_card_list").assertIsDisplayed()
    }
}
