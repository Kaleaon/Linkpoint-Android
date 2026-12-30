package app.linkpoint.viewer.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ModalTransitionAudioController
import app.linkpoint.viewer.ui.components.ProvideModalTransitionAudioScope
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import app.linkpoint.viewer.world.CameraPassthroughState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import android.view.KeyEvent as AndroidKeyEvent

@RunWith(RobolectricTestRunner::class)
class PreviewKeyHandlerAudioComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun keyDown(
        keyCode: Int,
        metaState: Int = 0,
    ): KeyEvent = KeyEvent(
        AndroidKeyEvent(0L, 0L, AndroidKeyEvent.ACTION_DOWN, keyCode, 0, metaState),
    )

    private fun keyUp(
        keyCode: Int,
        metaState: Int = 0,
    ): KeyEvent = KeyEvent(
        AndroidKeyEvent(0L, 0L, AndroidKeyEvent.ACTION_UP, keyCode, 0, metaState),
    )

    @Test
    fun desktopTaskbarChatInputPlaysSubmitSoundOnEnterAndStaysQuietOnEscapeAndKeyUp() {
        val sounds = mutableListOf<UiInteractionSound>()
        var submissions = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    DesktopInlineChatInput(
                        value = "Hello world",
                        onValueChange = {},
                        onSubmit = { submissions++ },
                        minWidth = 180.dp,
                        maxWidth = 320.dp,
                        height = 48.dp,
                        submitSound = UiInteractionSound.BUTTON_TAP,
                    )
                }
            }
        }

        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        sounds.clear()

        val _ = input.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ENTER))
        val _ = input.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ENTER))
        val _ = input.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_NUMPAD_ENTER))
        val _ = input.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_NUMPAD_ENTER))
        val _ = input.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ESCAPE))
        val _ = input.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ESCAPE))
        composeRule.waitForIdle()

        assertEquals(2, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.BUTTON_TAP), sounds)
    }

    @Test
    fun transcriptSearchKeyShortcutsEmitDrawerOpenAndCloseOnHandledKeyDownOnly() {
        val sounds = mutableListOf<UiInteractionSound>()
        var isOpen by mutableStateOf(false)
        var openCount = 0
        var closeCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .transcriptSearchKeyShortcuts(
                                isOpen = isOpen,
                                onOpen = {
                                    openCount++
                                    isOpen = true
                                },
                                onClose = {
                                    closeCount++
                                    isOpen = false
                                },
                            )
                            .focusable()
                            .testTag("transcript_search_audio_host"),
                    )
                }
            }
        }

        val host = composeRule.onNodeWithTag("transcript_search_audio_host")
        val _ = host.requestFocus()
        composeRule.waitForIdle()

        // Escape while closed stays quiet
        val _ = host.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ESCAPE))
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), sounds)
        assertEquals(0, closeCount)

        // Ctrl+F opens and plays DRAWER_OPEN once (KeyUp stays quiet)
        val _ = host.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_F, AndroidKeyEvent.META_CTRL_ON))
        val _ = host.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_F, AndroidKeyEvent.META_CTRL_ON))
        composeRule.waitForIdle()
        assertEquals(1, openCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), sounds)

        // Escape while open closes and plays DRAWER_CLOSE once (KeyUp stays quiet)
        val _ = host.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ESCAPE))
        val _ = host.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ESCAPE))
        composeRule.waitForIdle()
        assertEquals(1, closeCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), sounds)
    }

    @Test
    fun themedHudSurfaceEscapeEmitsDrawerCloseOnceAndDeduplicatesInsideModalScope() {
        val standaloneSounds = mutableListOf<UiInteractionSound>()
        var standaloneDismisses = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { standaloneSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedHudSurface(
                        onDismissRequest = { standaloneDismisses++ },
                        modifier = Modifier.size(120.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .focusable()
                                .testTag("hud_surface_focus_child"),
                        )
                    }
                }
            }
        }

        val child = composeRule.onNodeWithTag("hud_surface_focus_child")
        val _ = child.requestFocus()
        composeRule.waitForIdle()

        val _ = child.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ESCAPE))
        val _ = child.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ESCAPE))
        composeRule.waitForIdle()

        assertEquals(1, standaloneDismisses)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), standaloneSounds)
    }

    @Test
    fun themedHudSurfaceEscapeInsideModalTransitionScopeDoesNotDoubleFire() {
        val sounds = mutableListOf<UiInteractionSound>()
        var dismisses = 0
        val modalController = ModalTransitionAudioController(
            performAudio = { sounds += it },
            initialEnabled = true,
            initialCanDismiss = true,
            initialOpenEmitted = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                ProvideModalTransitionAudioScope(modalController) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ThemedHudSurface(
                            onDismissRequest = {
                                modalController.emitCloseOnce()
                                dismisses++
                            },
                            modifier = Modifier.size(120.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .focusable()
                                    .testTag("hud_surface_modal_child"),
                            )
                        }
                    }
                }
            }
        }

        val child = composeRule.onNodeWithTag("hud_surface_modal_child")
        val _ = child.requestFocus()
        composeRule.waitForIdle()

        val _ = child.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ESCAPE))
        val _ = child.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ESCAPE))
        composeRule.waitForIdle()

        assertEquals(1, dismisses)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)
    }

    @Test
    fun worldCameraPassthroughOverlayEscapeEmitsDrawerCloseOnKeyDownOnly() {
        val sounds = mutableListOf<UiInteractionSound>()
        var exits = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldCameraPassthroughOverlay(
                        state = CameraPassthroughState(),
                        notice = null,
                        captureMode = PhototoolsCaptureMode.PHOTO,
                        videoRecordingSupported = false,
                        isVideoRecording = false,
                        isCapturingPhoto = false,
                        onExitPassthrough = { exits++ },
                        onResetAnchor = {},
                        onRecenter = {},
                        onToggleLiveLightMatch = {},
                        onToggleLens = {},
                        onOpenPhototools = {},
                        onSelectCaptureMode = {},
                        onShutterClick = {},
                    )
                }
            }
        }

        val exitButton = composeRule.onNodeWithTag("ar_passthrough_exit")
        val _ = exitButton.requestFocus()
        composeRule.waitForIdle()
        sounds.clear()

        val _ = exitButton.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ESCAPE))
        val _ = exitButton.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ESCAPE))
        composeRule.waitForIdle()

        assertEquals(1, exits)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)
    }

    @Test
    fun worldChatBarEscapeEmitsDrawerCloseWithoutDoubleFiringInModalScope() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sounds = mutableListOf<UiInteractionSound>()
        var dismisses = 0
        val modalController = ModalTransitionAudioController(
            performAudio = { sounds += it },
            initialEnabled = true,
            initialCanDismiss = true,
            initialOpenEmitted = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                ProvideModalTransitionAudioScope(modalController) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        WorldChatBar(
                            host = app.host,
                            focusRequester = remember { FocusRequester() },
                            onOpenFullChat = {},
                            onDismissed = {
                                modalController.emitCloseOnce()
                                dismisses++
                            },
                        )
                    }
                }
            }
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        sounds.clear()

        val _ = input.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_ESCAPE))
        val _ = input.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_ESCAPE))
        composeRule.waitForIdle()

        assertTrue(dismisses >= 1)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)
    }

    @Test
    fun chatComposerAssistEmitsAudioForEmojiGestureAndHistoryShortcuts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.chatSentHistory.clearAll()
        app.host.chatSentHistory.record(ChatDraftKey.Local, "First message")
        app.host.chatSentHistory.record(ChatDraftKey.Local, "Second message")
        setActiveGestures(
            app.host.session,
            listOf(
                ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "Wave Hello",
                    trigger = "/wave",
                ),
            ),
        )

        val sounds = mutableListOf<UiInteractionSound>()
        var draft by mutableStateOf("")

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Composer(
                        host = app.host,
                        text = draft,
                        onText = { draft = it },
                        hint = "Say something",
                        dictationKey = ChatDraftKey.Local,
                        isLocalChat = true,
                        onSend = {},
                    )
                }
            }
        }

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        sounds.clear()

        // History recall Up & Down emit BUTTON_TAP on KeyDown only
        val _ = input.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_DPAD_UP))
        val _ = input.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_DPAD_UP))
        val _ = input.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_DPAD_DOWN))
        val _ = input.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_DPAD_DOWN))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.BUTTON_TAP), sounds)

        // Emoji autocomplete Tab emits SELECTION_TICK
        sounds.clear()
        input.performTextInput(":smi")
        composeRule.waitForIdle()
        val _ = input.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_TAB))
        val _ = input.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_TAB))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), sounds)

        // Gesture trigger autocomplete Tab emits SELECTION_TICK
        sounds.clear()
        draft = ""
        composeRule.waitForIdle()
        input.performTextInput("/wa")
        composeRule.waitForIdle()
        val _ = input.performKeyPress(keyDown(AndroidKeyEvent.KEYCODE_TAB))
        val _ = input.performKeyPress(keyUp(AndroidKeyEvent.KEYCODE_TAB))
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), sounds)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setActiveGestures(
        session: app.linkpoint.core.ViewerSession,
        gestures: List<ActiveGesture>,
    ) {
        val field = session.javaClass.getDeclaredField("_activeGestures").apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<List<ActiveGesture>>
        flow.value = gestures
    }
}
