package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.FakeTextInputFocusController
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.NotecardFindReplaceBar
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InlineFindBarBackAndSoftKeyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val activeKeypadMode = KeypadModeState(
        hasNoTouchscreen = true,
        hasDpadNavigation = true,
        has12KeyKeyboard = true,
    )

    private class FakeBackOwner : OnBackPressedDispatcherOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle
            get() = registry
        override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
    }

    @Composable
    private fun KeypadTestShell(
        softKeyHost: SoftKeyHost,
        content: @Composable () -> Unit,
    ) {
        val inputModeManager = LocalInputModeManager.current
        LaunchedEffect(activeKeypadMode.isKeypadActive) {
            if (activeKeypadMode.isKeypadActive) {
                inputModeManager.requestInputMode(InputMode.Keyboard)
            }
        }
        CompositionLocalProvider(
            LocalKeypadMode provides activeKeypadMode,
            LocalSoftKeyRegistry provides softKeyHost,
        ) {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                content()
            }
        }
    }

    @Test
    fun inlineTranscriptSearchBarInsidePredictiveBackContentHostClosesFirstOnRightSoftKeyAndSystemBack() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = FakeTextInputFocusController()
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { false },
            isExternalTextInputFocused = { worldInput.textInputFocused },
            externalTextInputFocusedFlowProvider = { worldInput.textInputFocusedState },
        )
        val backOwner = FakeBackOwner()
        var conversationOpen by mutableStateOf(true)
        var searchOpen by mutableStateOf(true)
        var query by mutableStateOf("")
        var conversationBackCount = 0
        var searchCloseCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides backOwner,
                LocalWorldInputController provides worldInput,
            ) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    if (conversationOpen) {
                        PredictiveBackContentHost(
                            enabled = true,
                            onBack = {
                                conversationBackCount++
                                conversationOpen = false
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Column {
                                InlineTranscriptSearchBar(
                                    visible = searchOpen,
                                    query = query,
                                    onQueryChange = { query = it },
                                    activeMatchIndex = 0,
                                    totalMatches = 0,
                                    onPrevious = {},
                                    onNext = {},
                                    onClose = {
                                        searchCloseCount++
                                        searchOpen = false
                                    },
                                    worldInput = worldInput,
                                    testTagPrefix = "conversation_find",
                                )
                                Text("Conversation Transcript")
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        // Right soft key closes the inline find bar without exiting the enclosing conversation.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        }
        composeRule.waitForIdle()
        assertEquals(1, searchCloseCount)
        assertEquals(0, conversationBackCount)
        assertFalse(searchOpen)
        assertTrue(conversationOpen)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // Re-open the inline find bar: Android system Back closes only the find bar.
        composeRule.runOnUiThread { searchOpen = true }
        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        composeRule.runOnUiThread {
            backOwner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, searchCloseCount)
        assertEquals(0, conversationBackCount)
        assertFalse(searchOpen)
        assertTrue(conversationOpen)

        // Once closed, system Back exits the enclosing conversation normally.
        composeRule.runOnUiThread {
            backOwner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, searchCloseCount)
        assertEquals(1, conversationBackCount)
        assertFalse(conversationOpen)
    }

    @Test
    fun notecardFindReplaceBarInsideThemedDialogClosesFirstOnRightSoftKeyAndSystemBack() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp")
        val worldInput = FakeTextInputFocusController()
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { false },
            isExternalTextInputFocused = { worldInput.textInputFocused },
            externalTextInputFocusedFlowProvider = { worldInput.textInputFocusedState },
        )
        var dialogOpen by mutableStateOf(true)
        var findOpen by mutableStateOf(true)
        var query by mutableStateOf("")
        var matchCase by mutableStateOf(false)
        var dialogDismissCount = 0
        var findCloseCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    if (dialogOpen) {
                        ThemedDialog(
                            title = "Notecard Editor",
                            onDismissRequest = {
                                dialogDismissCount++
                                dialogOpen = false
                            },
                            playTransitionSound = false,
                        ) {
                            NotecardFindReplaceBar(
                                visible = findOpen,
                                query = query,
                                onQueryChange = { query = it },
                                matchCase = matchCase,
                                onToggleMatchCase = { matchCase = !matchCase },
                                activeMatchIndex = 0,
                                totalMatches = 0,
                                onPrevious = {},
                                onNext = {},
                                onClose = {
                                    findCloseCount++
                                    findOpen = false
                                },
                                testTagPrefix = "notecard_dialog",
                                worldInput = worldInput,
                            )
                            Text("Notecard Body")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        // Right soft key closes the find bar without dismissing ThemedDialog.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        }
        composeRule.waitForIdle()
        assertEquals(1, findCloseCount)
        assertEquals(0, dialogDismissCount)
        assertFalse(findOpen)
        assertTrue(dialogOpen)

        // Re-open the find bar: modal system Back closes only the find bar.
        composeRule.runOnUiThread { findOpen = true }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, findCloseCount)
        assertEquals(0, dialogDismissCount)
        assertFalse(findOpen)
        assertTrue(dialogOpen)

        // Once closed, right soft key dismisses ThemedDialog normally.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        }
        composeRule.waitForIdle()
        assertEquals(2, findCloseCount)
        assertEquals(1, dialogDismissCount)
        assertFalse(dialogOpen)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun notecardFindReplaceBarInsideThemedBottomSheetClosesFirstOnRightSoftKeyAndSystemBack() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        val worldInput = FakeTextInputFocusController()
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { false },
            isExternalTextInputFocused = { worldInput.textInputFocused },
            externalTextInputFocusedFlowProvider = { worldInput.textInputFocusedState },
        )
        var sheetOpen by mutableStateOf(true)
        var findOpen by mutableStateOf(true)
        var query by mutableStateOf("")
        var matchCase by mutableStateOf(false)
        var sheetDismissCount = 0
        var findCloseCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    if (sheetOpen) {
                        ThemedBottomSheet(
                            title = "Notecard Reader",
                            onDismissRequest = {
                                sheetDismissCount++
                                sheetOpen = false
                            },
                            playTransitionSound = false,
                        ) {
                            NotecardFindReplaceBar(
                                visible = findOpen,
                                query = query,
                                onQueryChange = { query = it },
                                matchCase = matchCase,
                                onToggleMatchCase = { matchCase = !matchCase },
                                activeMatchIndex = 0,
                                totalMatches = 0,
                                onPrevious = {},
                                onNext = {},
                                onClose = {
                                    findCloseCount++
                                    findOpen = false
                                },
                                testTagPrefix = "notecard_sheet",
                                worldInput = worldInput,
                            )
                            Text("Notecard Reader Body")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        // Right soft key closes the find bar without dismissing ThemedBottomSheet.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        }
        composeRule.waitForIdle()
        assertEquals(1, findCloseCount)
        assertEquals(0, sheetDismissCount)
        assertFalse(findOpen)
        assertTrue(sheetOpen)

        // Re-open the find bar: modal system Back closes only the find bar.
        composeRule.runOnUiThread { findOpen = true }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, findCloseCount)
        assertEquals(0, sheetDismissCount)
        assertFalse(findOpen)
        assertTrue(sheetOpen)

        // Once closed, right soft key dismisses ThemedBottomSheet normally.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        }
        composeRule.waitForIdle()
        assertEquals(2, findCloseCount)
        assertEquals(1, sheetDismissCount)
        assertFalse(sheetOpen)
    }

    @Test
    fun inlineTranscriptSearchBarFocusUpdatesSoftKeyHostAndBlocksDefaultSoftKeys() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val worldInput = FakeTextInputFocusController()
        val softKeyHost = SoftKeyHost(
            isInterceptBlocked = { false },
            isExternalTextInputFocused = { worldInput.textInputFocused },
            externalTextInputFocusedFlowProvider = { worldInput.textInputFocusedState },
        )
        var visible by mutableStateOf(true)
        var query by mutableStateOf("")
        var leftCount = 0
        var rightCount = 0
        var closeCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides worldInput) {
                KeypadTestShell(softKeyHost = softKeyHost) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") { leftCount++ },
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back", allowDuringTextInput = true) { rightCount++ },
                    )
                    Column {
                        InlineTranscriptSearchBar(
                            visible = visible,
                            query = query,
                            onQueryChange = { query = it },
                            activeMatchIndex = 0,
                            totalMatches = 0,
                            onPrevious = {},
                            onNext = {},
                            onClose = {
                                closeCount++
                                visible = false
                            },
                            worldInput = worldInput,
                            testTagPrefix = "transcript",
                        )
                        SoftKeyBar(registry = softKeyHost, applySystemBarPadding = false)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("transcript_search_input").performClick()
        composeRule.waitForIdle()

        assertTrue("InlineTranscriptSearchBar must register focus with WorldInputController", worldInput.textInputFocused)
        assertTrue("InlineTranscriptSearchBar must register focus with SoftKeyHost", softKeyHost.isTextInputFocused.value)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertFalse(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_MENU, KeyEvent.ACTION_DOWN, isImeVisible = false))
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        composeRule.waitForIdle()
        assertEquals(0, leftCount)
        assertEquals(1, closeCount)
        assertEquals(0, rightCount)
        assertFalse(visible)

        // Once the find bar closes, right soft key falls back to the parent host.
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN, isImeVisible = false))
        composeRule.waitForIdle()
        assertEquals(1, closeCount)
        assertEquals(1, rightCount)
    }
}
