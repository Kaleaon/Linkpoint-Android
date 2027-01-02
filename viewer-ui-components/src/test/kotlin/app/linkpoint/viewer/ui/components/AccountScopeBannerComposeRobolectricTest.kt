package app.linkpoint.viewer.ui.components

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountScopeBannerComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun defaultBannerConfirmationNamesResidentAndGridAndGatesReset() {
        var resetCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AccountScopeBanner(
                    residentName = "Aria Vance",
                    gridLabel = "Second Life",
                    onResetForAccount = { resetCount++ },
                    resetButtonTestTag = "banner_reset_btn",
                )
            }
        }

        // First tap opens confirmation dialog without resetting
        composeRule.onNodeWithTag("banner_reset_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(0, resetCount)
        composeRule.onNodeWithText("Reset account settings?").assertIsDisplayed()
        composeRule.onNodeWithText("Aria Vance on Second Life", substring = true).assertIsDisplayed()

        // Dismiss leaves state intact
        composeRule.onNodeWithTag("confirm_destructive_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(0, resetCount)

        // Confirm invokes onResetForAccount
        composeRule.onNodeWithTag("banner_reset_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_destructive_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, resetCount)
    }

    @Test
    fun customConfirmationCopyOverridesDefaults() {
        var resetCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AccountScopeBanner(
                    residentName = "Luna Vance",
                    gridLabel = "OSGrid",
                    onResetForAccount = { resetCount++ },
                    resetButtonTestTag = "custom_banner_reset_btn",
                    confirmResetTitle = "Reset RLVa settings?",
                    confirmResetMessage = "Reset RLVa rules for Luna Vance on OSGrid?",
                    confirmDialogConfirmTestTag = "custom_confirm_btn",
                    confirmDialogDismissTestTag = "custom_dismiss_btn",
                )
            }
        }

        composeRule.onNodeWithTag("custom_banner_reset_btn").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Reset RLVa settings?").assertIsDisplayed()
        composeRule.onNodeWithText("Reset RLVa rules for Luna Vance on OSGrid?").assertIsDisplayed()

        composeRule.onNodeWithTag("custom_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(1, resetCount)
    }
}
