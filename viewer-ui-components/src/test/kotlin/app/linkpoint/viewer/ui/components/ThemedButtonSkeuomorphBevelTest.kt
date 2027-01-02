package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ThemedButtonSkeuomorphBevelTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun inactiveAndUnpressedButtonIsRaised() {
        assertTrue(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = null,
                selected = null,
                isPressed = false,
            ),
        )
        assertTrue(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = false,
                selected = null,
                isPressed = false,
            ),
        )
        assertTrue(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = null,
                selected = false,
                isPressed = false,
            ),
        )
        assertTrue(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = false,
                selected = false,
                isPressed = false,
            ),
        )
    }

    @Test
    fun checkedOrSelectedButtonIsDepressedEvenWhenUnpressed() {
        assertFalse(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = true,
                selected = null,
                isPressed = false,
            ),
        )
        assertFalse(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = null,
                selected = true,
                isPressed = false,
            ),
        )
        assertFalse(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = true,
                selected = false,
                isPressed = false,
            ),
        )
        assertFalse(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = false,
                selected = true,
                isPressed = false,
            ),
        )
        assertFalse(
            resolveThemedButtonSkeuomorphBevelRaised(
                checked = true,
                selected = true,
                isPressed = false,
            ),
        )
    }

    @Test
    fun pressedButtonIsAlwaysDepressed() {
        val flagValues = listOf(null, false, true)
        for (checked in flagValues) {
            for (selected in flagValues) {
                assertFalse(
                    "Expected depressed bevel when pressed (checked=$checked, selected=$selected)",
                    resolveThemedButtonSkeuomorphBevelRaised(
                        checked = checked,
                        selected = selected,
                        isPressed = true,
                    ),
                )
            }
        }
    }
}
