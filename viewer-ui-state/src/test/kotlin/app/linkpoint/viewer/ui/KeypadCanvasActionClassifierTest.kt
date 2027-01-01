package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class KeypadCanvasActionClassifierTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun classifyKeypadCanvasActionKeyMapsPrimaryActivationKeysOnKeyDownOnly() {
        val primaryKeys = listOf(
            Key.Five,
            Key.DirectionCenter,
            Key.Enter,
            Key.NumPadEnter,
            Key.Spacebar,
            Key.ButtonA,
        )

        for (key in primaryKeys) {
            assertEquals(
                "Expected PRIMARY_ACTIVATE for $key on KeyDown",
                KeypadCanvasAction.PRIMARY_ACTIVATE,
                classifyKeypadCanvasActionKey(key, KeyEventType.KeyDown),
            )
            assertNull(
                "Expected KeyUp ignored for $key",
                classifyKeypadCanvasActionKey(key, KeyEventType.KeyUp),
            )
            assertNull(
                "Expected Unknown event ignored for $key",
                classifyKeypadCanvasActionKey(key, KeyEventType.Unknown),
            )
        }
    }

    @Test
    fun classifyKeypadCanvasActionKeyMapsT9ItemCycleAndNudgeKeysOnKeyDownOnly() {
        val expected = listOf(
            Key.One to KeypadCanvasAction.PREVIOUS_ITEM,
            Key.Three to KeypadCanvasAction.NEXT_ITEM,
            Key.Four to KeypadCanvasAction.NUDGE_BACKWARD,
            Key.Six to KeypadCanvasAction.NUDGE_FORWARD,
        )

        for ((key, action) in expected) {
            assertEquals(
                "Expected $action for $key on KeyDown",
                action,
                classifyKeypadCanvasActionKey(key, KeyEventType.KeyDown),
            )
            assertNull(
                "Expected KeyUp ignored for $key",
                classifyKeypadCanvasActionKey(key, KeyEventType.KeyUp),
            )
        }
    }

    @Test
    fun classifyKeypadCanvasActionKeyIgnoresExitZoomAndNavigationKeys() {
        val ignoredKeys = listOf(
            Key.Back,
            Key.Escape,
            Key.ButtonB,
            Key.Two,
            Key.Eight,
            Key.Zero,
            Key.R,
            Key.DirectionUp,
            Key.DirectionDown,
            Key.DirectionLeft,
            Key.DirectionRight,
            Key.Plus,
            Key.Minus,
            Key.Pound,
            Key.Multiply,
        )

        for (key in ignoredKeys) {
            assertNull(
                "Expected null for non-action key $key",
                classifyKeypadCanvasActionKey(key, KeyEventType.KeyDown),
            )
        }
    }
}
