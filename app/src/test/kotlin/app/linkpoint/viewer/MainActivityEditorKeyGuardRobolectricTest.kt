package app.linkpoint.viewer

import android.view.KeyEvent
import android.view.View
import android.webkit.WebView
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.viewer.input.CapturedInput
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.input.WorldInputController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MainActivityEditorKeyGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun newWorldInputWithBareAndModifiedMuteBindings(): WorldInputController {
        val controller = WorldInputController().apply {
            worldActive = true
            viewportFocused = true
            overlayOpen = false
        }
        val base = InputConfig()
        val updatedBindings = base.keyBindings
            .mapValues { (_, chords) -> chords.filterNot { it.keyCode == KeyEvent.KEYCODE_M } }
            .toMutableMap()
            .apply {
                this[WorldAction.TOGGLE_MASTER_MUTE] = listOf(
                    KeyChord(KeyEvent.KEYCODE_M),
                    KeyChord(KeyEvent.KEYCODE_M, ctrl = true),
                    KeyChord(KeyEvent.KEYCODE_M, alt = true),
                )
            }
        controller.updateConfig(base.copy(keyBindings = updatedBindings))
        return controller
    }

    private fun bareGesture(): ActiveGesture = ActiveGesture(
        itemId = UUID.fromString("00000000-0000-4000-8000-000000000901"),
        assetId = UUID.fromString("00000000-0000-4000-8000-000000000902"),
        name = "Wave",
        loaded = true,
        key = GestureEngine.KEY_F2,
        mask = 0,
    )

    private fun keyEvent(keyCode: Int, metaState: Int = 0): KeyEvent = KeyEvent(
        0L,
        0L,
        KeyEvent.ACTION_DOWN,
        keyCode,
        0,
        metaState,
    )

    @Test
    fun blocksWorldMovementBareMuteAndGesturesWhenWebViewTextEditorOrImeIsActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val cases = listOf<Pair<View?, Boolean>>(
            WebView(app) to false,
            EditText(app) to false,
            View(app) to true,
        )

        for ((focusView, imeVisible) in cases) {
            val worldInput = newWorldInputWithBareAndModifiedMuteBindings()
            val gesture = bareGesture()
            var muteToggles = 0
            var gesturesPlayed = 0

            assertTrue(isTextEditorOrImeActive(focusView, imeVisible))

            // Bare movement key is blocked.
            assertFalse(
                dispatchWorldWindowKeyEvent(
                    event = keyEvent(KeyEvent.KEYCODE_W),
                    worldInput = worldInput,
                    currentFocus = focusView,
                    isImeVisible = imeVisible,
                    onToggleMasterMute = { muteToggles++ },
                    activeGestures = { listOf(gesture) },
                    onPlayGesture = { gesturesPlayed++ },
                ),
            )
            assertEquals(0f, worldInput.axes.value.moveForward, 0.001f)

            // Bare-key TOGGLE_MASTER_MUTE is blocked.
            assertFalse(
                dispatchWorldWindowKeyEvent(
                    event = keyEvent(KeyEvent.KEYCODE_M),
                    worldInput = worldInput,
                    currentFocus = focusView,
                    isImeVisible = imeVisible,
                    onToggleMasterMute = { muteToggles++ },
                    activeGestures = { listOf(gesture) },
                    onPlayGesture = { gesturesPlayed++ },
                ),
            )
            assertEquals(0, muteToggles)

            // Gesture hotkey is blocked.
            assertFalse(
                dispatchWorldWindowKeyEvent(
                    event = keyEvent(KeyEvent.KEYCODE_F2),
                    worldInput = worldInput,
                    currentFocus = focusView,
                    isImeVisible = imeVisible,
                    onToggleMasterMute = { muteToggles++ },
                    activeGestures = { listOf(gesture) },
                    onPlayGesture = { gesturesPlayed++ },
                ),
            )
            assertEquals(0, gesturesPlayed)
        }
    }

    @Test
    fun preservesCtrlAndAltMasterMuteShortcutsAndRebindCaptureDuringWebViewOrEditorFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val webView = WebView(app)
        val worldInput = newWorldInputWithBareAndModifiedMuteBindings()
        val gesture = bareGesture()
        var muteToggles = 0

        // Ctrl+M still triggers global mute while WebView is focused.
        assertTrue(
            dispatchWorldWindowKeyEvent(
                event = keyEvent(KeyEvent.KEYCODE_M, KeyEvent.META_CTRL_ON),
                worldInput = worldInput,
                currentFocus = webView,
                isImeVisible = true,
                onToggleMasterMute = { muteToggles++ },
                activeGestures = { listOf(gesture) },
                onPlayGesture = {},
            ),
        )
        assertEquals(1, muteToggles)

        // Alt+M still triggers global mute while WebView is focused.
        assertTrue(
            dispatchWorldWindowKeyEvent(
                event = keyEvent(KeyEvent.KEYCODE_M, KeyEvent.META_ALT_ON),
                worldInput = worldInput,
                currentFocus = webView,
                isImeVisible = true,
                onToggleMasterMute = { muteToggles++ },
                activeGestures = { listOf(gesture) },
                onPlayGesture = {},
            ),
        )
        assertEquals(2, muteToggles)

        // Key-rebind capture still intercepts keys even when an editor/WebView/IME is active.
        val captured = mutableListOf<CapturedInput>()
        worldInput.captureListener = { captured += it }
        assertTrue(
            dispatchWorldWindowKeyEvent(
                event = keyEvent(KeyEvent.KEYCODE_W),
                worldInput = worldInput,
                currentFocus = webView,
                isImeVisible = true,
                onToggleMasterMute = { muteToggles++ },
                activeGestures = { listOf(gesture) },
                onPlayGesture = {},
            ),
        )
        assertEquals(1, captured.size)
        assertEquals(2, muteToggles)
    }

    @Test
    fun routesMovementBareMuteAndGesturesNormallyWhenNoEditorWebViewOrImeIsActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val plainView = View(app)
        val worldInput = newWorldInputWithBareAndModifiedMuteBindings()
        val gesture = bareGesture()
        var muteToggles = 0
        var gesturesPlayed = 0

        assertFalse(isTextEditorOrImeActive(plainView, isImeVisible = false))

        assertTrue(
            dispatchWorldWindowKeyEvent(
                event = keyEvent(KeyEvent.KEYCODE_W),
                worldInput = worldInput,
                currentFocus = plainView,
                isImeVisible = false,
                onToggleMasterMute = { muteToggles++ },
                activeGestures = { listOf(gesture) },
                onPlayGesture = { gesturesPlayed++ },
            ),
        )
        assertTrue(worldInput.axes.value.moveForward > 0.5f)
        worldInput.clearHeld()

        // Unfocus viewport so onKeyEvent returns false and global mute fallback handles bare M.
        worldInput.viewportFocused = false
        assertTrue(
            dispatchWorldWindowKeyEvent(
                event = keyEvent(KeyEvent.KEYCODE_M),
                worldInput = worldInput,
                currentFocus = plainView,
                isImeVisible = false,
                onToggleMasterMute = { muteToggles++ },
                activeGestures = { listOf(gesture) },
                onPlayGesture = { gesturesPlayed++ },
            ),
        )
        assertEquals(1, muteToggles)

        // Re-focus viewport so gesture hotkey F2 triggers.
        worldInput.viewportFocused = true
        assertTrue(
            dispatchWorldWindowKeyEvent(
                event = keyEvent(KeyEvent.KEYCODE_F2),
                worldInput = worldInput,
                currentFocus = plainView,
                isImeVisible = false,
                onToggleMasterMute = { muteToggles++ },
                activeGestures = { listOf(gesture) },
                onPlayGesture = { gesturesPlayed++ },
            ),
        )
        assertEquals(1, gesturesPlayed)
    }
}
