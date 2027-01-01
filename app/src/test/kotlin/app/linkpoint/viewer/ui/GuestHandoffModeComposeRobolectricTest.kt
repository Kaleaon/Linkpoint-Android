package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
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
}
