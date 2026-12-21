package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TransactionsAndGuardrailsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun transactionsScreenScrollsUnifiedLazyColumnOnCompactPortraitViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        val notices = (1L..8L).map { id ->
            PaymentNotice(
                id = id,
                targetId = UUID.randomUUID(),
                targetName = "Merchant $id",
                amount = 100 * id.toInt(),
                direction = if (id % 2L == 0L) PaymentDirection.INCOMING else PaymentDirection.OUTGOING,
                isResident = true,
                status = PaymentStatus.CONFIRMED,
                timestampMs = now - id * 1_000L,
            )
        }
        app.host.lindenLedger.onSessionNoticesChanged(accountKey, notices)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")
        app.host.lindenLedger.updateSpendGuardrails(
            accountKey,
            LindenSpendGuardrailConfig(
                dailyCapLinden = 500,
                singlePaymentThresholdLinden = 250,
                mode = SpendGuardrailMode.SOFT_WARNING,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 600.dp)) {
                    TransactionsScreen(host = app.host)
                }
            }
        }

        val list = composeRule.onNodeWithTag("transactions_notices_list")
        val _ = list.assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_subview_tabs").assertDoesNotExist()
        // Balance hero, primary actions, collapsed Insights toggle + over-budget pill, search,
        // and the first ledger row must be visible above the fold on 360x600 without scrolling.
        val _ = composeRule.onNodeWithTag("transactions_hero_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_balance_amount").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_send_linden_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_insights_toggle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_budget_alert_pill", useUnmergedTree = true).assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("transactions_search_input"))
        val _ = composeRule.onNodeWithTag("transactions_search_input").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_1"))
        val _ = composeRule.onNodeWithTag("transactions_notice_row_1").assertIsDisplayed()

        // Secondary analytics remain folded until Insights is expanded.
        composeRule.onNodeWithTag("transactions_daily_budget_card").assertDoesNotExist()
        composeRule.onNodeWithTag("transactions_top_recipients_card").assertDoesNotExist()

        val _ = list.performScrollToNode(hasTestTag("transactions_insights_toggle"))
        val _ = composeRule.onNodeWithTag("transactions_insights_toggle").performClick()
        composeRule.waitForIdle()

        val _ = list.performScrollToNode(hasTestTag("transactions_daily_budget_card"))
        val _ = composeRule.onNodeWithTag("transactions_daily_budget_card").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("transactions_top_recipients_card"))
        val _ = composeRule.onNodeWithTag("transactions_top_recipients_card").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_8"))
        val _ = composeRule.onNodeWithTag("transactions_notice_row_8").assertIsDisplayed()
    }

    @Test
    fun transactionsScreenUpdatesWindowAndFilteredTotalsLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 720.dp)) {
                    TransactionsScreen(host = app.host)
                }
            }
        }

        val list = composeRule.onNodeWithTag("transactions_notices_list")
        composeRule.onNodeWithTag("transactions_subview_tabs").assertDoesNotExist()
        val _ = list.performScrollToNode(hasTestTag("transactions_session_inflow_card"))
        val _ = composeRule
            .onNode(hasText("All-Time Inflow") and hasAnyAncestor(hasTestTag("transactions_session_inflow_card")))
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(hasText("All-Time Outflow") and hasAnyAncestor(hasTestTag("transactions_session_outflow_card")))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_net_flow_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_filtered_count_card").assertIsDisplayed()

        val _ = list.performScrollToNode(hasTestTag("transactions_window_7d"))
        val _ = composeRule.onNodeWithTag("transactions_window_7d").performClick()
        composeRule.waitForIdle()

        val _ = list.performScrollToNode(hasTestTag("transactions_session_inflow_card"))
        val _ = composeRule
            .onNode(hasText("7-Day Inflow") and hasAnyAncestor(hasTestTag("transactions_session_inflow_card")))
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(hasText("7-Day Outflow") and hasAnyAncestor(hasTestTag("transactions_session_outflow_card")))
            .assertIsDisplayed()

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "payments")
        composeRule.waitForIdle()

        val _ = list.performScrollToNode(hasTestTag("transactions_session_inflow_card"))
        val _ = composeRule
            .onNode(hasText("7-Day Inflow (Filtered)") and hasAnyAncestor(hasTestTag("transactions_session_inflow_card")))
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(hasText("7-Day Outflow (Filtered)") and hasAnyAncestor(hasTestTag("transactions_session_outflow_card")))
            .assertIsDisplayed()
    }

    @Test
    fun spendGuardrailsConfigDialogShowsRangeErrorAndDisablesSaveInsteadOfClamping() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var savedConfig: LindenSpendGuardrailConfig? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpendGuardrailsConfigDialog(
                    host = app.host,
                    initialConfig = LindenSpendGuardrailConfig(
                        dailyCapLinden = 1000,
                        singlePaymentThresholdLinden = 500,
                        mode = SpendGuardrailMode.HARD_BLOCK,
                        duplicateWindowSeconds = 60,
                    ),
                    onDismiss = {},
                    onSave = { savedConfig = it },
                )
            }
        }

        val dailyCapField = composeRule.onNodeWithTag("guardrails_daily_cap_input")
        dailyCapField.performTextClearance()
        dailyCapField.performTextInput("10000001")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("guardrails_save_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithText("Enter 0 to L$ 10000000.", substring = true).assertExists()

        dailyCapField.performTextClearance()
        dailyCapField.performTextInput("2500")
        composeRule.waitForIdle()

        val duplicateField = composeRule.onNodeWithTag("guardrails_duplicate_window_input")
        duplicateField.performTextClearance()
        duplicateField.performTextInput("3601")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("guardrails_save_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithText("Enter 0 to 3600 seconds.", substring = true).assertExists()

        duplicateField.performTextClearance()
        duplicateField.performTextInput("120")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("guardrails_save_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("guardrails_save_button").performClick()
        composeRule.waitForIdle()

        assertEquals(2500, savedConfig?.dailyCapLinden)
        assertEquals(120, savedConfig?.duplicateWindowSeconds)
    }

    @Test
    fun spendGuardrailBannerHardBlockShowsInlineAdjustButtonAndInvokesCallback() {
        var adjustClicked = false
        val evaluation = LindenSpendGuardrailEvaluator.evaluate(
            amount = 600,
            targetId = UUID.randomUUID(),
            targetName = "Vendor",
            ledger = emptyList(),
            config = LindenSpendGuardrailConfig(
                dailyCapLinden = 500,
                singlePaymentThresholdLinden = 500,
                mode = SpendGuardrailMode.HARD_BLOCK,
            ),
        )
        assertTrue(evaluation.isHardBlocked)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpendGuardrailBanner(
                    evaluation = evaluation,
                    paymentAmount = 600,
                    acknowledged = false,
                    onAcknowledgedChange = {},
                    bannerTestTag = "test_guardrail_banner",
                    ackToggleTestTag = "test_guardrail_ack",
                    onAdjustGuardrails = { adjustClicked = true },
                    adjustGuardrailsTestTag = "test_guardrail_adjust_button",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("test_guardrail_adjust_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_guardrail_adjust_button").performClick()
        composeRule.waitForIdle()

        assertTrue(adjustClicked)
    }

    @Test
    fun lindenPaymentModalHardBlockInlineAdjustOpensDialogAndReEvaluates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val balanceField = app.host.session.javaClass.getDeclaredField("_balance").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val balanceFlow = balanceField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<Int?>
        balanceFlow.value = 1000

        // The confirm gate requires a CONNECTED session; the shared test host
        // may be left RECONNECTING by an earlier test class, so pin the state
        // for this test and restore it afterwards.
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(app.host.session) as MutableStateFlow<ConnectionState>
        val originalState = stateFlow.value
        stateFlow.value = ConnectionState.CONNECTED
        try {
            app.host.updateLindenSpendGuardrails(
                LindenSpendGuardrailConfig(
                    dailyCapLinden = 50,
                    singlePaymentThresholdLinden = 50,
                    mode = SpendGuardrailMode.HARD_BLOCK,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LindenPaymentModal(
                        host = app.host,
                        target = PaymentTarget.AssetUploadFee(
                            assetName = "Mesh Chair",
                            assetTypeLabel = "Mesh",
                            quotedFeeLinden = 100,
                            onConfirmUpload = {},
                        ),
                        onDismiss = {},
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("payment_guardrail_banner").assertExists()
            val _ = composeRule.onNodeWithTag("payment_confirm_send_button").assertIsNotEnabled()
            val adjustButton = composeRule.onNodeWithTag("payment_guardrail_adjust_button")
            val _ = adjustButton.performScrollTo()
            val _ = adjustButton.assertIsDisplayed()
            val _ = adjustButton.performClick()
            composeRule.waitForIdle()

            val dailyCapField = composeRule.onNodeWithTag("guardrails_daily_cap_input")
            dailyCapField.performTextClearance()
            dailyCapField.performTextInput("500")
            val singleLimitField = composeRule.onNodeWithTag("guardrails_single_limit_input")
            singleLimitField.performTextClearance()
            singleLimitField.performTextInput("500")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("guardrails_save_button").performClick()
            composeRule.waitForIdle()

            assertEquals(500, app.host.lindenLedger.spendGuardrails.value.dailyCapLinden)
            assertEquals(500, app.host.lindenLedger.spendGuardrails.value.singlePaymentThresholdLinden)
            composeRule.onNodeWithTag("payment_guardrail_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("payment_confirm_send_button").assertIsEnabled()
        } finally {
            stateFlow.value = originalState
        }
    }

    @Test
    fun transactionLedgerCardRendersDirectionalBadgesUsdAndResidentGatedActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        val residentInId = UUID.randomUUID()
        val residentOutId = UUID.randomUUID()
        val objectVendorId = UUID.randomUUID()
        val notices = listOf(
            PaymentNotice(
                id = 101L,
                targetId = residentInId,
                targetName = "Alice Resident",
                amount = 500,
                direction = PaymentDirection.INCOMING,
                isResident = true,
                status = PaymentStatus.RECEIVED,
                timestampMs = now - 1_000L,
            ),
            PaymentNotice(
                id = 102L,
                targetId = residentOutId,
                targetName = "Bob Merchant",
                amount = 250,
                direction = PaymentDirection.OUTGOING,
                isResident = true,
                status = PaymentStatus.CONFIRMED,
                timestampMs = now - 2_000L,
            ),
            PaymentNotice(
                id = 103L,
                targetId = objectVendorId,
                targetName = "Tip Jar Object",
                amount = 100,
                direction = PaymentDirection.OUTGOING,
                isResident = false,
                ownerName = "Venue Owner",
                status = PaymentStatus.CONFIRMED,
                timestampMs = now - 3_000L,
            ),
            PaymentNotice(
                id = 104L,
                targetId = null,
                targetName = "Grid Stipend",
                amount = 0,
                direction = PaymentDirection.SYSTEM,
                isResident = false,
                status = PaymentStatus.CONFIRMED,
                timestampMs = now - 4_000L,
            ),
            PaymentNotice(
                id = 105L,
                targetId = null,
                targetName = "Failed Vendor",
                amount = 75,
                direction = PaymentDirection.OUTGOING,
                isResident = true,
                status = PaymentStatus.FAILED,
                timestampMs = now - 5_000L,
            ),
        )
        app.host.lindenLedger.onSessionNoticesChanged(accountKey, notices)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")
        app.host.dismissProfile()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    TransactionsScreen(host = app.host)
                }
            }
        }

        val list = composeRule.onNodeWithTag("transactions_notices_list")

        // Incoming resident credit: badge, USD subtitle, View Receipt, and Profile.
        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_101"))
        val _ = composeRule.onNodeWithTag("transactions_notice_direction_badge_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_notice_usd_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_notice_receipt_button_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_notice_profile_button_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_notice_profile_button_101").performClick()
        composeRule.waitForIdle()
        assertEquals(residentInId to "Alice Resident", app.host.profileTarget.value)
        app.host.dismissProfile()

        // Outgoing resident debit: badge, USD subtitle, View Receipt, and Profile -> receipt dialog View Profile.
        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_102"))
        val _ = composeRule.onNodeWithTag("transactions_notice_direction_badge_102").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_notice_usd_102").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_notice_profile_button_102").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_notice_receipt_button_102").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("transactions_copy_receipt_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_receipt_view_profile_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_receipt_view_profile_button").performClick()
        composeRule.waitForIdle()
        assertEquals(residentOutId to "Bob Merchant", app.host.profileTarget.value)
        composeRule.onNodeWithTag("transactions_copy_receipt_button").assertDoesNotExist()
        app.host.dismissProfile()

        // Non-resident object purchase: View Receipt exists, Profile button is gated off on card and receipt dialog.
        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_103"))
        val _ = composeRule.onNodeWithTag("transactions_notice_direction_badge_103").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_notice_receipt_button_103").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_notice_profile_button_103").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("transactions_notice_receipt_button_103").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("transactions_copy_receipt_button").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_receipt_view_profile_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()

        // System notice with zero amount: badge shown, no USD subtitle, no Profile button.
        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_104"))
        val _ = composeRule.onNodeWithTag("transactions_notice_direction_badge_104").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_notice_usd_104").assertDoesNotExist()
        composeRule.onNodeWithTag("transactions_notice_profile_button_104").assertDoesNotExist()

        // Failed notice with null targetId even when isResident=true: badge shown, Profile gated off.
        val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_105"))
        val _ = composeRule.onNodeWithTag("transactions_notice_direction_badge_105").assertIsDisplayed()
        composeRule.onNodeWithTag("transactions_notice_profile_button_105").assertDoesNotExist()
    }

    @Test
    fun transactionsHeroCardShowsApproxUsdWhenConnectedAndScrollsAllWindowChipsOn360dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val balanceField = app.host.session.javaClass.getDeclaredField("_balance").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val balanceFlow = balanceField.get(app.host.session) as MutableStateFlow<Int?>
        val originalBalance = balanceFlow.value
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(app.host.session) as MutableStateFlow<ConnectionState>
        val originalState = stateFlow.value
        balanceFlow.value = 2500
        stateFlow.value = ConnectionState.CONNECTED
        try {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 360.dp, height = 600.dp)) {
                        TransactionsScreen(host = app.host)
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("transactions_hero_card").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("transactions_balance_amount").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("transactions_balance_usd").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("transactions_insights_toggle").assertIsDisplayed()

            val chipsRow = composeRule.onNodeWithTag("transactions_time_window_chips")
            val _ = chipsRow.assertIsDisplayed()
            for (suffix in listOf("session", "today", "7d", "30d", "all")) {
                val _ = chipsRow.performScrollToNode(hasTestTag("transactions_window_$suffix"))
                val _ = composeRule.onNodeWithTag("transactions_window_$suffix").assertIsDisplayed()
            }
        } finally {
            balanceFlow.value = originalBalance
            stateFlow.value = originalState
        }
    }
}
