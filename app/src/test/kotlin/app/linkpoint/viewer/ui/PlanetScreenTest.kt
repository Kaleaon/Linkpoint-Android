package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.viewer.TestLinkpointApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class PlanetScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relPath"),
            File("app/src/main/kotlin/$relPath"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
    }

    @Test
    fun leaveButtonRequiresConfirmationBeforeLeavingWorld() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = LocalWorldSession(
            params = PlanetParams(seed = 42L, name = "Test World"),
            displayName = "Explorer",
        )
        app.host.worldSession.value = session

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        val _ = composeRule.onNodeWithTag("planet_leave").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertNotNull("Clicking Leave must not leave world before confirmation", app.host.worldSession.value)
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("planet_leave_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertNotNull("Dismissing confirmation must keep world session active", app.host.worldSession.value)
        composeRule.onNodeWithTag("planet_leave_confirm").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("planet_leave").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertNull("Confirming leave dialog must clear active world session", app.host.worldSession.value)
    }

    @Test
    fun systemBackOpensLeaveConfirmationInsteadOfExitingImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = LocalWorldSession(
            params = PlanetParams(seed = 99L, name = "Back Test World"),
            displayName = "Explorer",
        )
        app.host.worldSession.value = session

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertNotNull("System back must not leave world before confirmation", app.host.worldSession.value)
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("planet_leave_dismiss").performClick()
        composeRule.waitForIdle()
        assertNotNull("Dismissing confirmation after back press must keep world active", app.host.worldSession.value)

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertNull("Confirming leave after back press must clear world session", app.host.worldSession.value)
    }

    @Test
    fun planetScreenContractsAvoidRawJumpThreadAndGateLeaveWithBackHandler() {
        val src = readAppSource("app/linkpoint/viewer/ui/PlanetScreen.kt")

        assertFalse("PlanetScreen must not spawn raw Thread instances", src.contains("Thread {"))
        assertFalse("PlanetScreen must not sleep on a raw thread", src.contains("Thread.sleep("))
        assertTrue("PlanetScreen must manage HoldPad tap pulses via rememberCoroutineScope", src.contains("rememberCoroutineScope()"))
        assertTrue("PlanetScreen must register BackHandler", src.contains("BackHandler(enabled = !showLeaveConfirm)"))
        assertTrue("PlanetScreen must confirm leave via ConfirmDestructiveDialog", src.contains("ConfirmDestructiveDialog("))
        val leaveWorldCalls = Regex("""host\.leaveWorld\(\)""").findAll(src).count()
        assertTrue("host.leaveWorld() should only be invoked once (inside confirmation onConfirm)", leaveWorldCalls == 1)
    }

    private class TestInputModeManager(
        initialMode: InputMode,
    ) : InputModeManager {
        override var inputMode: InputMode by mutableStateOf(initialMode)
            private set

        @ExperimentalComposeUiApi
        override fun requestInputMode(inputMode: InputMode): Boolean {
            this.inputMode = inputMode
            return true
        }
    }

    @Test
    fun hudFocusBlocksHardwareKeyboardAndTouchRestoresViewportFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = LocalWorldSession(
            params = PlanetParams(seed = 101L, name = "Focus Touch World"),
            displayName = "Explorer",
        )
        app.host.worldSession.value = session
        val inputModeManager = TestInputModeManager(InputMode.Touch)

        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides inputModeManager) {
                LinkpointApp(app.host)
            }
        }
        composeRule.waitForIdle()

        assertTrue("Viewport should start focused in touch mode", app.host.worldInput.viewportFocused)

        // Focusing a HUD control via keyboard navigation clears viewportFocused and blocks hardware keyboard movement.
        @OptIn(ExperimentalComposeUiApi::class)
        composeRule.runOnUiThread {
            val _ = inputModeManager.requestInputMode(InputMode.Keyboard)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_fly").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_fly").assertIsFocused()
        assertFalse("Focusing a HUD control must set viewportFocused = false", app.host.worldInput.viewportFocused)
        assertFalse(
            "Hardware keyboard movement must be blocked while HUD control holds focus",
            app.host.worldInput.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)),
        )

        // Tapping a HUD control in touch mode completes a PointerEventPass.Final gesture and restores viewport focus.
        @OptIn(ExperimentalComposeUiApi::class)
        composeRule.runOnUiThread {
            val _ = inputModeManager.requestInputMode(InputMode.Touch)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_fly").performTouchInput {
            down(center)
            up()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_fly").assertIsNotFocused()
        assertTrue("Completing a touch tap must restore viewportFocused = true", app.host.worldInput.viewportFocused)
        assertTrue(
            "Hardware keyboard movement must resume once viewport focus is restored",
            app.host.worldInput.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)),
        )
        val _ = app.host.worldInput.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_W))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun escapeKeyOnFocusedHudControlRestoresViewportFocusWithoutOpeningLeaveDialog() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = LocalWorldSession(
            params = PlanetParams(seed = 102L, name = "Focus Escape World"),
            displayName = "Explorer",
        )
        app.host.worldSession.value = session
        val inputModeManager = TestInputModeManager(InputMode.Keyboard)

        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides inputModeManager) {
                LinkpointApp(app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("planet_fly").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_fly").assertIsFocused()
        assertFalse("HUD focus must set viewportFocused = false", app.host.worldInput.viewportFocused)

        val _ = composeRule.onNodeWithTag("planet_fly").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("planet_fly").assertIsNotFocused()
        assertTrue("Key.Escape on focused HUD control must restore viewportFocused = true", app.host.worldInput.viewportFocused)
        composeRule.onNodeWithTag("planet_leave_confirm").assertDoesNotExist()
        assertTrue(
            "Hardware keyboard movement must resume after Key.Escape clears HUD focus",
            app.host.worldInput.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W)),
        )
        val _ = app.host.worldInput.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_W))
    }

    @Test
    fun dismissingLeaveConfirmInTouchModeRestoresViewportFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = LocalWorldSession(
            params = PlanetParams(seed = 103L, name = "Leave Focus World"),
            displayName = "Explorer",
        )
        app.host.worldSession.value = session
        val inputModeManager = TestInputModeManager(InputMode.Keyboard)

        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides inputModeManager) {
                LinkpointApp(app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("planet_leave").requestFocus()
        composeRule.waitForIdle()
        assertFalse("Focusing Leave button must set viewportFocused = false", app.host.worldInput.viewportFocused)

        val _ = composeRule.onNodeWithTag("planet_leave").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed()
        assertTrue("Opening leave confirmation must set overlayOpen = true", app.host.worldInput.overlayOpen)

        @OptIn(ExperimentalComposeUiApi::class)
        composeRule.runOnUiThread {
            val _ = inputModeManager.requestInputMode(InputMode.Touch)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_leave_dismiss").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("planet_leave_confirm").assertDoesNotExist()
        assertFalse("Dismissing leave confirmation must set overlayOpen = false", app.host.worldInput.overlayOpen)
        assertTrue(
            "Dismissing leave confirmation in touch mode must restore viewportFocused = true",
            app.host.worldInput.viewportFocused,
        )
    }

    @Test
    fun planetSurfaceViewIsFocusableAndNotifiesOnTouchDown() {
        val sv = PlanetSurfaceView(ApplicationProvider.getApplicationContext())
        assertTrue("PlanetSurfaceView must be focusable", sv.isFocusable)
        assertTrue("PlanetSurfaceView must be focusable in touch mode", sv.isFocusableInTouchMode)

        var touchDownCount = 0
        sv.onViewportTouchDown = { touchDownCount++ }

        val downEvent = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val upEvent = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_UP, 10f, 10f, 0)
        try {
            assertTrue("ACTION_DOWN should be handled", sv.onTouchEvent(downEvent))
            assertEquals("ACTION_DOWN must invoke onViewportTouchDown once", 1, touchDownCount)
            assertTrue("ACTION_UP should be handled", sv.onTouchEvent(upEvent))
            assertEquals("ACTION_UP must not re-invoke onViewportTouchDown", 1, touchDownCount)
        } finally {
            downEvent.recycle()
            upEvent.recycle()
        }
    }
}
