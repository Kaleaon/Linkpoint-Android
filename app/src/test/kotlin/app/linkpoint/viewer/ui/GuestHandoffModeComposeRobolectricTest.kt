package app.linkpoint.viewer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuestHandoffModeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun guestHandoffHeaderPillDisplaysLockedIndicatorAndTriggersUnlockOnClick() {
        var unlockClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                GuestHandoffHeaderPill(
                    compact = false,
                    onClick = { unlockClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("topbar_guest_handoff_pill")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, unlockClicks)
    }

    @Test
    fun guestHandoffHeaderPillCompactModeRendersAndTriggersUnlock() {
        var unlockClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                GuestHandoffHeaderPill(
                    compact = true,
                    onClick = { unlockClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("topbar_guest_handoff_pill")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, unlockClicks)
    }

    @Test
    fun guestHandoffBlocksZeroThresholdPaymentGateInAppLayer() {
        val decision = BiometricGatePolicy.evaluatePaymentGate(
            enabled = true,
            thresholdLinden = 0,
            amountLinden = 1,
            capability = BiometricCapability.AVAILABLE,
            guestHandoffActive = true,
        )
        assertTrue(decision is GateDecision.BlockedByGuestHandoff)
    }

    @Test
    fun win95GuestHandoffHeaderPillInvertsBevelOnPressAndRendersSingleFocusRing() {
        var unlockClicks = 0
        var inputModeManager: InputModeManager? = null
        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                GuestHandoffHeaderPill(
                    compact = false,
                    onClick = { unlockClicks++ },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        composeRule.waitForIdle()

        val pill = composeRule.onNodeWithTag("topbar_guest_handoff_pill")
        val _ = pill.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        val _ = pill.requestFocus().assertIsFocused()
        val focusedMods = collectSubtreeModifiers(pill.fetchSemanticsNode().layoutInfo)
        assertEquals(
            "GuestHandoffHeaderPill must attach exactly one LinkpointFocusRingElement",
            1,
            focusedMods.count { it.javaClass.simpleName == "LinkpointFocusRingElement" },
        )
        assertEquals(
            "GuestHandoffHeaderPill must not pair LocalIndication LinkpointFocusIndication with LinkpointFocusRingElement",
            0,
            focusedMods.count { it.toString().contains("LinkpointFocusIndication") },
        )

        val idleMods = collectSubtreeModifiers(pill.fetchSemanticsNode().layoutInfo)
        val idleBevels = idleMods.filterIsInstance<Bevel3DFrameElement>()
        assertEquals("Win95 GuestHandoffHeaderPill must attach one Bevel3DFrameElement", 1, idleBevels.size)
        assertEquals(2.dp, idleBevels.single().strokeWidth)
        assertTrue(idleBevels.single().doubleBevel)
        assertFalse("Idle Win95 GuestHandoffHeaderPill bevel must be raised", idleBevels.single().sunken)

        val _ = pill.performTouchInput { down(center) }
        composeRule.waitForIdle()

        val pressedBevels = collectSubtreeModifiers(pill.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<Bevel3DFrameElement>()
        assertEquals(1, pressedBevels.size)
        assertTrue("Pressed Win95 GuestHandoffHeaderPill bevel must be sunken", pressedBevels.single().sunken)

        val _ = pill.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(1, unlockClicks)

        val releasedBevels = collectSubtreeModifiers(pill.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<Bevel3DFrameElement>()
        assertFalse("Released Win95 GuestHandoffHeaderPill bevel must return to raised", releasedBevels.single().sunken)
    }

    private fun collectSubtreeModifiers(root: LayoutInfo): List<Modifier.Element> {
        val out = mutableListOf<Modifier.Element>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    out += element
                }
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = runCatching { childrenMethod?.invoke(current) as? List<*> }.getOrNull().orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return out
    }
}
