package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun transactionsBuyOpensInViewerSheetAndWebHistoryLaunchesGridPortalOnSecondLife() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val originalGridKey = app.host.prefs.gridKey
        app.host.prefs.gridKey = Grid.AGNI.key
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_balance", 4250)
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearNextStartedActivities()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    TransactionsScreen(host = app.host)
                }
            }

            // Portal disclosure banner is shown and legacy package/keypad dialogs never open.
            val _ = composeRule.onNodeWithTag("transactions_portal_disclosure")
                .assertIsDisplayed()
                .assertTextContains("web portal", substring = true)

            // Open Buy L$ (collapsed into overflow menu on compact phone width) -> opens in-viewer BuyLindenSheet on Second Life.
            composeRule.onNodeWithTag("transactions_actions_more_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("transactions_buy_linden_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("transactions_buy_linden_sheet").assertDoesNotExist()
            composeRule.onNodeWithTag("block_keypad_dialog").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("buy_linden_sheet").assertIsDisplayed()
            composeRule.onNodeWithText("FIN-01-BUY", substring = true).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("buy_linden_current_balance").assertTextContains("4,250", substring = true)
            val _ = composeRule.onNodeWithTag("buy_linden_amount_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("buy_linden_quote_card").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("buy_linden_preset_500").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("buy_linden_preset_1000").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("buy_linden_preset_2500").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("buy_linden_preset_5000").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

            // Selecting a preset updates the in-viewer sheet without launching an external browser.
            composeRule.onNodeWithTag("buy_linden_preset_2500").performClick()
            composeRule.waitForIdle()
            assertNull("In-viewer BuyLindenSheet must not launch a browser intent on preset tap", shadowApp.nextStartedActivity)

            // Dismissing closes the in-viewer sheet cleanly.
            composeRule.onNodeWithTag("buy_linden_cancel_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("buy_linden_sheet").assertDoesNotExist()

            // Open Web History -> launches activeGrid.transactionHistoryUrl directly.
            composeRule.onNodeWithTag("transactions_actions_more_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("transactions_web_history_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val historyIntent = shadowApp.nextStartedActivity
            assertNotNull("Expected ACTION_VIEW intent for active grid transactionHistoryUrl", historyIntent)
            assertEquals(Intent.ACTION_VIEW, historyIntent.action)
            assertEquals(Grid.AGNI.transactionHistoryUrl, historyIntent.dataString)
            val _ = composeRule.onNodeWithTag("transactions_status_banner")
                .assertIsDisplayed()
                .assertTextContains(Grid.AGNI.label, substring = true)
        } finally {
            app.host.prefs.gridKey = originalGridKey
        }
    }

    @Test
    fun transactionsHidesPortalActionsAndNeverLaunchesSecondLifeUrlOnOpenSimGrid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val originalGridKey = app.host.prefs.gridKey
        app.host.prefs.gridKey = Grid.OSGRID.key
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_balance", 4250)
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearNextStartedActivities()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    TransactionsScreen(host = app.host)
                }
            }

            val _ = composeRule.onNodeWithTag("transactions_portal_disclosure")
                .assertIsDisplayed()
                .assertTextContains("unavailable", substring = true)
            val _ = composeRule.onNodeWithTag("transactions_send_linden_button").assertIsDisplayed()
            composeRule.onNodeWithTag("transactions_buy_linden_button").assertDoesNotExist()
            composeRule.onNodeWithTag("transactions_web_history_button").assertDoesNotExist()

            // Even if Export CSV is in the overflow menu, Buy L$ and Web History remain absent.
            val moreNodes = composeRule.onAllNodesWithTag("transactions_actions_more_button").fetchSemanticsNodes()
            if (moreNodes.isNotEmpty()) {
                composeRule.onNodeWithTag("transactions_actions_more_button").performClick()
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("transactions_buy_linden_button").assertDoesNotExist()
                composeRule.onNodeWithTag("transactions_web_history_button").assertDoesNotExist()
                val _ = composeRule.onNodeWithTag("transactions_export_csv_button").assertIsDisplayed()
            } else {
                val _ = composeRule.onNodeWithTag("transactions_export_csv_button").assertIsDisplayed()
            }
            assertNull("OpenSim grid must never launch a Second Life portal intent", shadowApp.nextStartedActivity)
        } finally {
            app.host.prefs.gridKey = originalGridKey
        }
    }
}
