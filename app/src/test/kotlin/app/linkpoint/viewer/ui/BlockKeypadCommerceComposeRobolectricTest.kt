package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BlockKeypadCommerceComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFlow(session: Any, fieldName: String, value: Any?) {
        val field = session.javaClass.getDeclaredField(fieldName).apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<Any?>).value = value
    }

    @Test
    fun paymentModalCustomAmountOpensGeneralizedKeypadEnforcesBalanceAndPopulatesDraft() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_balance", 300)
        val initialNoticesCount = app.host.session.paymentNotices.value.size
        val recipient = PaymentTarget.Resident(
            id = UUID.fromString("99999999-9999-4999-8999-000000000001"),
            name = "Linden Merchant",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LindenPaymentModal(
                    host = app.host,
                    target = recipient,
                    onDismiss = {},
                )
            }
        }

        // Tapping custom L$ amount opens the in-app Send L$ keypad without raw internal codes
        val customTrigger = composeRule.onNodeWithTag("payment_custom_amount_input")
        val _ = customTrigger.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("block_keypad_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("block_keypad_system_code").assertDoesNotExist()
        composeRule.onNodeWithText("FIN-01-SEND", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_keypad_unit").assertTextContains("L$")

        // Verify touch targets >= 48.dp on presets, digits, and actions
        val _ = composeRule.onNodeWithTag("block_keypad_preset_50").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("block_keypad_digit_7").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("block_keypad_clear").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("block_keypad_backspace").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("block_keypad_cancel").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("block_keypad_confirm").assertHeightIsAtLeast(48.dp)

        // Entering 500 exceeds known balance of L$ 300 -> inline error shown, confirm disabled
        composeRule.onNodeWithTag("block_keypad_digit_5").performClick()
        composeRule.onNodeWithTag("block_keypad_digit_0").performClick()
        composeRule.onNodeWithTag("block_keypad_digit_0").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_bounds_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_keypad_confirm").assertIsNotEnabled()

        // Tapping preset 250 is within balance -> error clears, confirm enabled
        composeRule.onNodeWithTag("block_keypad_preset_250").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_keypad_bounds_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_keypad_confirm").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        // Keypad closes, draft populated with 250, still at ENTRY step (never auto-transmits)
        composeRule.onNodeWithTag("block_keypad_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("payment_custom_amount_input")
            .performScrollTo()
            .assertTextContains("250")
        composeRule.onNodeWithTag("payment_confirmation_summary").assertDoesNotExist()
        assertEquals(initialNoticesCount, app.host.session.paymentNotices.value.size)

        // Advancing to review enters CONFIRM step cleanly
        composeRule.onNodeWithTag("payment_review_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("payment_confirmation_summary").assertIsDisplayed()
    }

    @Test
    fun transactionsBuyLindenOpensPackageSheetAndCustomKeypadBeforeLaunchingLindex() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_balance", 4250)
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearNextStartedActivities()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TransactionsScreen(host = app.host)
            }
        }

        // Open Buy L$ (collapsed into overflow menu on compact phone width)
        composeRule.onNodeWithTag("transactions_actions_more_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transactions_buy_linden_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("transactions_buy_linden_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_buy_linden_system_code").assertDoesNotExist()
        composeRule.onNodeWithText("FIN-01-BUY", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("transactions_buy_package_1000").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("transactions_buy_package_2500").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("transactions_buy_custom_amount").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Choose custom L$ amount -> opens generalized BlockKeypadDialog with LindeX presets and no raw internal codes
        composeRule.onNodeWithTag("transactions_buy_custom_amount").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transactions_buy_linden_sheet").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_keypad_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("block_keypad_system_code").assertDoesNotExist()
        composeRule.onNodeWithText("FIN-01-BUY", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_keypad_preset_500").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_keypad_preset_1000").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_keypad_preset_2500").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_keypad_preset_5000").assertIsDisplayed()

        // Tap +2500 preset and confirm Open LindeX
        composeRule.onNodeWithTag("block_keypad_preset_2500").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_keypad_display").assertTextContains("2,500", substring = true)
        composeRule.onNodeWithTag("block_keypad_confirm").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        // Keypad closes, validated HTTPS LindeX URL intent launched, handoff status banner shown
        composeRule.onNodeWithTag("block_keypad_dialog").assertDoesNotExist()
        val startedIntent = shadowApp.nextStartedActivity
        assertNotNull("Expected ACTION_VIEW intent for LindeX checkout", startedIntent)
        assertEquals(Intent.ACTION_VIEW, startedIntent.action)
        assertEquals(TransactionsLogic.LINDEX_BUY_URL, startedIntent.dataString)
        val _ = composeRule.onNodeWithTag("transactions_status_banner")
            .assertIsDisplayed()
            .assertTextContains("2,500", substring = true)
    }

    @Test
    fun transactionsBuyLindenPresetPackageLaunchesValidatedLindexUrl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_balance", 4250)
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearNextStartedActivities()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TransactionsScreen(host = app.host)
            }
        }

        composeRule.onNodeWithTag("transactions_actions_more_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transactions_buy_linden_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("transactions_buy_linden_sheet").assertIsDisplayed()

        composeRule.onNodeWithTag("transactions_buy_package_1000").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("transactions_buy_linden_sheet").assertDoesNotExist()
        val startedIntent = shadowApp.nextStartedActivity
        assertNotNull("Expected ACTION_VIEW intent for LindeX package checkout", startedIntent)
        assertEquals(Intent.ACTION_VIEW, startedIntent.action)
        assertEquals(TransactionsLogic.LINDEX_BUY_URL, startedIntent.dataString)
        val _ = composeRule.onNodeWithTag("transactions_status_banner")
            .assertIsDisplayed()
            .assertTextContains("1,000", substring = true)
    }
}
